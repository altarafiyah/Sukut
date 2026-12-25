param(
    [string]$Jdk=$(if ($env:JAVA_HOME) { $env:JAVA_HOME } else { 'C:\Program Files\Microsoft\jdk-17.0.20.8-hotspot' }),
    [string]$SigningProperties=(Join-Path (Split-Path -Parent $PSScriptRoot) 'Sukutkey\release-signing.properties'),
    [switch]$PlayBundle,
    [switch]$AppGallery, # The version for Huawei AppGallery.
    [switch]$ReuseDaemon,
    [string]$OutputDirectory
)
$ErrorActionPreference='Stop'
$projectRoot=Split-Path -Parent $PSScriptRoot
$androidRoot=Join-Path $projectRoot 'Android'
$sdkRoot=if($env:ANDROID_SDK_ROOT){$env:ANDROID_SDK_ROOT}elseif($env:ANDROID_HOME){$env:ANDROID_HOME}else{Join-Path $env:LOCALAPPDATA 'Android\Sdk'}
$configuration=[IO.File]::ReadAllText((Join-Path $androidRoot 'app\build.gradle.kts'))
$version=[regex]::Match($configuration,'versionName\s*=\s*"([^"]+)"').Groups[1].Value
$code=[regex]::Match($configuration,'versionCode\s*=\s*(\d+)').Groups[1].Value
if(-not $version -or -not $code){throw 'Version was not found in Android/app/build.gradle.kts'}
if (-not $OutputDirectory) {
    $OutputDirectory=if($AppGallery){Join-Path $androidRoot "build\appgallery-releases\$code"}elseif($PlayBundle){Join-Path $androidRoot "build\play-releases\$code"}else{Join-Path $androidRoot 'releases'}
}
$OutputDirectory=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDirectory)
if(-not(Test-Path -LiteralPath $SigningProperties -PathType Leaf)){throw 'Supply -SigningProperties with your private Android release-signing properties file.'}
$previousJavaHome=$env:JAVA_HOME
$previousSigningPath=$env:SUKUT_ANDROID_SIGNING_PROPERTIES
$env:JAVA_HOME=$Jdk
$env:SUKUT_ANDROID_SIGNING_PROPERTIES=(Resolve-Path -LiteralPath $SigningProperties).Path
Push-Location $androidRoot
try {
    if($AppGallery -and $PlayBundle){throw 'Build the AppGallery version and the Play bundle separately.'}
    $tasks=@(':app:assembleEngine')
    if($AppGallery){$tasks+='-PsukutStore=appgallery'}
    if ($PlayBundle) {
        # Refresh these inputs before Gradle extracts the symbol tables.
        & (Join-Path $PSScriptRoot 'build-worker-memory.ps1') -Sdk $sdkRoot
        & (Join-Path $PSScriptRoot 'build-local-adb-crypto.ps1') -Sdk $sdkRoot
        $tasks+=@(':app:bundleEngine')
    }
    $daemon=if($ReuseDaemon){'--daemon'}else{'--no-daemon'}
    & .\gradlew.bat @tasks --offline $daemon --max-workers=2
    if($LASTEXITCODE -ne 0){throw 'Sukut Android build failed'}
    $buildTools=Get-ChildItem -LiteralPath (Join-Path $sdkRoot 'build-tools') -Directory | Where-Object {$_.Name -match '^\d+\.\d+\.\d+$'} | Sort-Object {[version]$_.Name} -Descending | Select-Object -First 1
    if(-not $buildTools){throw 'Android SDK build-tools were not found'}
    $builtApk=Join-Path $projectRoot 'Android\app\build\outputs\apk\engine\app-engine.apk'
    $badging=& (Join-Path $buildTools.FullName 'aapt.exe') dump badging $builtApk
    if($LASTEXITCODE -ne 0 -or $badging -match 'application-debuggable'){throw 'APK must be non-debuggable before release packaging'}
    $certificateReport=& (Join-Path $buildTools.FullName 'apksigner.bat') verify --verbose --print-certs $builtApk
    if($LASTEXITCODE -ne 0 -or $certificateReport -match 'CN=Android Debug'){throw 'APK must have a valid production signature'}
    if ($PlayBundle) {
        $builtBundle=Join-Path $androidRoot 'app\build\outputs\bundle\engine\app-engine.aab'
        $ndkVersion=[regex]::Match($configuration,'ndkVersion\s*=\s*"([^"]+)"').Groups[1].Value
        if (-not $ndkVersion) { throw 'The Android build does not pin an NDK version.' }
        $readelf=Join-Path $sdkRoot "ndk\$ndkVersion\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-readelf.exe"
        $symbolDirectory=Join-Path $androidRoot 'build\native\verified-symbols'
        New-Item -ItemType Directory -Force -Path $symbolDirectory | Out-Null
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip=[IO.Compression.ZipFile]::OpenRead($builtBundle)
        try {
            foreach ($library in @('libsukut_memory.so', 'libsukut_pairing.so')) {
                $prefix='BUNDLE-METADATA/com.android.tools.build.debugsymbols/arm64-v8a/'
                $entry=$zip.GetEntry("$prefix$library.sym")
                if ($null -eq $entry -or $entry.Length -eq 0) {
                    throw "Missing native symbols for $library. No release files were copied."
                }
                $symbolFile=Join-Path $symbolDirectory "$library.sym"
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $symbolFile, $true)
                $sections=& $readelf --sections --wide $symbolFile
                if ($LASTEXITCODE -ne 0 -or -not ($sections -match '\s\.symtab\s+SYMTAB\s')) {
                    throw "The AAB contains a stripped symbol file for $library. No release files were copied."
                }
            }
        } finally {
            $zip.Dispose()
        }
        $verifyReport=& (Join-Path $Jdk 'bin\jarsigner.exe') '-J-Duser.language=en' '-J-Duser.country=US' -verify $builtBundle
        if($LASTEXITCODE -ne 0 -or $verifyReport -notcontains 'jar verified.'){throw 'AAB signature verification failed'}
    }
    $baseName="Sukut-$version-code$code-android-arm64"
    if($AppGallery){$baseName+='-AppGallery'}
    $destination=Join-Path $OutputDirectory "$baseName.apk"
    New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
    Copy-Item -LiteralPath $builtApk -Destination $destination -Force
    Write-Output ('APK: '+$destination)
    if ($PlayBundle) {
        $bundleDestination=Join-Path $OutputDirectory "$baseName.aab"
        $mappingDestination=Join-Path $OutputDirectory "Sukut-$version-code$code-mapping.txt"
        Copy-Item -LiteralPath $builtBundle -Destination $bundleDestination
        Copy-Item -LiteralPath (Join-Path $androidRoot 'app\build\outputs\mapping\engine\mapping.txt') -Destination $mappingDestination
        Write-Output "AAB with embedded native symbols: $bundleDestination"
        Write-Output "R8 mapping: $mappingDestination"
    }
    Write-Output 'Build only. No tests, installation, playback or device settings changes.'
} finally {
    Pop-Location
    $env:JAVA_HOME=$previousJavaHome
    $env:SUKUT_ANDROID_SIGNING_PROPERTIES=$previousSigningPath
}
