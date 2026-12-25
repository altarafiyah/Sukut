# Makes the tray icons for Linux from the same س as on Windows (Windows/store/tray-letter.ps1), as one
# filled shape, because desktops recolour only the fill of symbolic icons.
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot '..\..\Windows\store\tray-letter.ps1')
$pen=[Windows.Media.Pen]::new([Windows.Media.Brushes]::Black,$TrayThicker);$pen.LineJoin='Round'
$whole=[Windows.Media.Geometry]::Combine($TrayLetter,$TrayLetter.GetWidenedPathGeometry($pen,.004,'Absolute'),'Union',$null,.004,'Absolute')
$c=[cultureinfo]::InvariantCulture
$data=($whole.GetFlattenedPathGeometry(.004,'Absolute').Figures|ForEach-Object {
    $points=@($_.StartPoint)+@($_.Segments|ForEach-Object {if($_.Points){$_.Points}else{$_.Point}})
    'M'+(($points|ForEach-Object {$_.X.ToString('0.##',$c)+' '+$_.Y.ToString('0.##',$c)}) -join 'L')+'Z'}) -join ''
$folder=Join-Path $PSScriptRoot '..\data\icons\hicolor\scalable\status\io.github.altarafiya.Sukut-tray-'
$head='<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="24" height="24">'
$files=@{
    'on'=$head+'<path fill="#1489d8" d="'+$data+'"/></svg>'
    'idle-symbolic'=$head.Replace('"24" height="24"','"16" height="16"')+'<style id="current-color-scheme" type="text/css">.ColorScheme-Text { color:#232629; }</style><path class="ColorScheme-Text" fill="currentColor" d="'+$data+'"/></svg>'
    'contrast'=$head+'<path fill="#181a20" stroke="#f7f5ef" stroke-width="1.35" stroke-linejoin="round" paint-order="stroke fill" d="'+$data+'"/></svg>'
}
foreach($name in $files.Keys){[IO.File]::WriteAllText($folder+$name+'.svg',$files[$name]+"`n",[Text.UTF8Encoding]::new($false))}
"$($data.Length) characters"
