# Android release builds

## Build a Google Play update

Use JDK 17, Android SDK 36, CMake 3.22.1 and NDK 28.2.13676358. Install the native tools through SDK Manager or use the command below.

```powershell
sdkmanager "cmake;3.22.1" "ndk;28.2.13676358"
```

Restore the maintainer-supplied Android assets and vendor inputs described in [AGENTS.md](https://github.com/altarafiyah/Sukut/blob/main/AGENTS.md) if you are building from the public checkout. Set `JAVA_HOME` and `ANDROID_HOME` to your toolchain. Keep the signing properties and key outside the public checkout. If this is a fresh build environment, sync Gradle once with network access to populate the dependency cache.

1. Set `versionCode` in `Android/app/build.gradle.kts` to a code higher than any code already uploaded to Play. Set `versionName` for the new release.
2. Build the signed release from the project root.

```powershell
.\tools\build-sukut-android.ps1 -PlayBundle -SigningProperties 'C:/path/to/release-signing.properties'
```

The script rebuilds Sukut's two native libraries with symbol tables, then runs the `engine` APK and bundle builds. Android Gradle Plugin strips the runtime copies and embeds function-name symbols in the AAB. The script verifies that both entries contain symbol tables and checks the bundle signature before copying the APK, AAB and R8 mapping to `Android/build/play-releases/<versionCode>/`. Use `-OutputDirectory` to set another destination. The APK-only command continues to use `Android/releases/`.

3. Upload the AAB through **Test and release → Production** in Play Console. Play reads the embedded native symbols. Keep the signed release and the matching R8 mapping together.
4. If Play reports missing symbols, open the AAB as a ZIP and check for both `libsukut_memory.so.sym` and `libsukut_pairing.so.sym` under `BUNDLE-METADATA/com.android.tools.build.debugsymbols/arm64-v8a/`. Use the release script to rebuild when the entries are absent.

The vendor LiteRT library is already stripped in its supplied AAR. The build preserves Sukut's symbols, and LiteRT function names require matching symbols from the vendor. [Android native symbols guide](https://developer.android.com/build/include-native-symbols)

Version code 80 was uploaded before this change. Play accepts it with the optional symbols warning. Its signed AAB and exact R8 mapping are retained privately. The 0.5.11 bundle, code 81, passed bundle validation with matching native symbols for both Sukut libraries. [Google Play symbolication guide](https://support.google.com/googleplay/android-developer/answer/9848633)

## Huawei AppGallery

`tools/build-sukut-android.ps1 -AppGallery` makes a signed APK for AppGallery. Only **Rate Sukut** differs: it opens AppGallery. The version and signing key are the same as for the GitHub APK. It is for phones that run Android apps, not for HarmonyOS 5 or newer.

## إصدار أندرويد على Google Play

ارفع رقم `versionCode` قبل الإصدار التالي، ثم شغّل سكربت البناء مع الخيار `-PlayBundle`. يتحقق السكربت من وجود رموز تصحيح مكتبتي سُكوت داخل حزمة AAB. ارفع حزمة AAB من قسم **الاختبار والإصدار ← الإنتاج**، واحتفظ بملف المطابقة الخاص بالإصدار.
