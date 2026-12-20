param([string]$Destination=(Join-Path $PSScriptRoot '..\src\sukut-ui\Assets'))
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Drawing
# The bowl of the Arabic seen rises into two short audio peaks. Keep one
# continuous stroke for legibility on a 16 pixel Windows notification icon.
$segments=@(
 @(4.4,9.5,0.6,15.5,1.8,19.4,6.1,19.4),
 @(6.1,19.4,9.9,19.4,11.4,16.1,11.5,8.5),
 @(11.5,8.5,11.5,15.5,16.8,15.9,16.8,7.5),
 @(16.8,7.5,16.8,14.6,23.4,15.5,21.6,4.7)
)
$glyph=[Drawing.Drawing2D.GraphicsPath]::new()
foreach($p in $segments){$glyph.AddBezier($p[0],$p[1],$p[2],$p[3],$p[4],$p[5],$p[6],$p[7])}
$sizes=16,20,24,28,32,36,40,48,64,96,128,256
foreach($pair in @{'on-dark'='#80DCFF';'off-dark'='#FFFFFF';'on-light'='#155F89';'off-light'='#15191D'}.GetEnumerator()){
    $stem=Join-Path $Destination ('Tray-'+$pair.Key)
    $rgb=$pair.Value
    $pen=[Drawing.Pen]::new([Drawing.ColorTranslator]::FromHtml($rgb),2.75)
    $pen.StartCap=$pen.EndCap=[Drawing.Drawing2D.LineCap]::Round
    $pen.LineJoin=[Drawing.Drawing2D.LineJoin]::Round
    $source=[Drawing.Bitmap]::new(768,768)
    $g=[Drawing.Graphics]::FromImage($source)
    $g.SmoothingMode='AntiAlias';$g.ScaleTransform(32,32)
    $g.DrawPath($pen,$glyph)
    $g.Dispose();$pen.Dispose()
    $source.Save("$stem.png",[Drawing.Imaging.ImageFormat]::Png)
    $path='M4.4 9.5 '+(($segments|ForEach-Object {'C'+($_[2..7] -join ' ')}) -join ' ')
    [IO.File]::WriteAllText("$stem.svg",('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><path d="'+$path+'" stroke="'+$rgb+'" stroke-width="2.75" fill="none" stroke-linecap="round" stroke-linejoin="round"/></svg>'))
    $out=[IO.BinaryWriter]::new([IO.File]::Create("$stem.ico"))
    $out.Write([uint16]0);$out.Write([uint16]1);$out.Write([uint16]$sizes.Count)
    $entries=[Collections.Generic.List[byte[]]]::new()
    $offset=6+16*$sizes.Count
    foreach($n in $sizes){
        $frame=[Drawing.Bitmap]::new($n,$n)
        $gfx=[Drawing.Graphics]::FromImage($frame)
        $gfx.InterpolationMode='HighQualityBicubic';$gfx.PixelOffsetMode='HighQuality'
        $gfx.DrawImage($source,0,0,$n,$n);$gfx.Dispose()
        $buffer=[IO.MemoryStream]::new()
        $frame.Save($buffer,[Drawing.Imaging.ImageFormat]::Png)
        $entries.Add($buffer.ToArray());$frame.Dispose()
        $out.Write([byte]($n%256));$out.Write([byte]($n%256));$out.Write([uint16]0)
        $out.Write([uint16]1);$out.Write([uint16]32);$out.Write([uint32]$buffer.Length);$out.Write([uint32]$offset)
        $offset+=$buffer.Length;$buffer.Dispose()
    }
    foreach($entry in $entries){$out.Write($entry)}
    $out.Dispose();$source.Dispose()
}
$glyph.Dispose()
