# Makes the tray icons for Windows from the س in tray-letter.ps1.
using namespace System.Windows.Media
using namespace System.Windows.Media.Imaging
param([string]$Destination=(Join-Path $PSScriptRoot '..\src\sukut-ui\Assets'))
$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'tray-letter.ps1')
$covers=@{}
function Get-Frame([string]$Color,[int]$Size) {
    if(-not $covers[$Size]){$covers[$Size]=Get-TrayCover $Size};$cover=$covers[$Size];$tone=[ColorConverter]::ConvertFromString($Color);$raw=[byte[]]::new($Size*$Size*4)
    for($i=0;$i -lt $cover.Length;$i++){$a=$cover[$i];if($a){$raw[$i*4]=[byte]($tone.B*$a/255);$raw[$i*4+1]=[byte]($tone.G*$a/255);$raw[$i*4+2]=[byte]($tone.R*$a/255);$raw[$i*4+3]=$a}}
    $image=[BitmapSource]::Create($Size,$Size,96,96,[PixelFormats]::Pbgra32,$null,$raw,$Size*4)
    $png=[PngBitmapEncoder]::new();$png.Frames.Add([BitmapFrame]::Create($image));$stream=[IO.MemoryStream]::new();$png.Save($stream);,$stream.ToArray()
}
$sizes=16,20,24,28,32,36,40,48,64,96,128,256
foreach($pair in @{'on-dark'='#80DCFF';'off-dark'='#FFFFFF';'on-light'='#155F89';'off-light'='#15191D'}.GetEnumerator()) {
    $stem=Join-Path $Destination ('Tray-'+$pair.Key)
    [IO.File]::WriteAllBytes("$stem.png",(Get-Frame $pair.Value 512))
    [IO.File]::WriteAllText("$stem.svg",('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><path d="'+$TrayPath+'" fill="'+$pair.Value+'" stroke="'+$pair.Value+'" stroke-width="'+$TrayThicker.ToString([cultureinfo]::InvariantCulture)+'" stroke-linejoin="round"/></svg>'))
    $frames=@($sizes|ForEach-Object {,(Get-Frame $pair.Value $_)})
    $out=[IO.BinaryWriter]::new([IO.File]::Create("$stem.ico"))
    $out.Write([uint16]0);$out.Write([uint16]1);$out.Write([uint16]$sizes.Count);$offset=6+16*$sizes.Count
    for($i=0;$i -lt $sizes.Count;$i++){$n=$sizes[$i]%256;$out.Write([byte]$n);$out.Write([byte]$n);$out.Write([uint16]0);$out.Write([uint16]1);$out.Write([uint16]32);$out.Write([uint32]$frames[$i].Length);$out.Write([uint32]$offset);$offset+=$frames[$i].Length}
    foreach($frame in $frames){$out.Write([byte[]]$frame)}
    $out.Dispose()
}
