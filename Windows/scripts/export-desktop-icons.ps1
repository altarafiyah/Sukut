# Compile the published Android marks into Windows window icons without writing to other platforms.
using namespace System.Windows
using namespace System.Windows.Media
using namespace System.Windows.Media.Imaging
param(
    [string]$Destination = (Join-Path $PSScriptRoot '../src/sukut-ui/Assets')
)
$ErrorActionPreference='Stop'
Add-Type -AssemblyName PresentationCore
$source = (Resolve-Path (Join-Path $PSScriptRoot '../../docs/releases/release-0.6.0/port/icons')).Path
$destination = [IO.Path]::GetFullPath($Destination)
$icons = Join-Path $destination 'AppIcons'
[IO.Directory]::CreateDirectory($icons) | Out-Null
$palette = [ordered]@{black='#000000';graphite='#2B2E33';navy='#0E2238';forest='#0F3B2E';teal='#063C48';plum='#2E1A47';burgundy='#4A1420';raspberry='#431D3B'}
$marks = [ordered]@{blue='icon_mark_blue.png';pulse='home_seen.xml';soft='home_soft.xml';wave='home_wave.xml';wordmark='home_orbit.xml';gold='home_gold.xml'}
$ns='http://schemas.android.com/apk/res/android'
function New-SukutMark([string]$file) {
    $visual=[DrawingVisual]::new()
    $context=$visual.RenderOpen()
    if ($file.EndsWith('.png')) {
        $bitmap=[BitmapImage]::new([uri]$file)
        $context.DrawImage($bitmap,[Rect]::new(0,0,108,108))
    } else {
        [xml]$vector=Get-Content -LiteralPath $file -Raw
        foreach ($part in $vector.vector.path) {
            $path=[Geometry]::Parse($part.GetAttribute('pathData',$ns))
            $gradient=$part.SelectSingleNode('.//gradient')
            if ($null -ne $gradient) {
                $fill=[LinearGradientBrush]::new()
                $fill.MappingMode='Absolute'
                $fill.StartPoint=[Point]::new(39,62)
                $fill.EndPoint=[Point]::new(79,46)
                foreach($stop in $gradient.item) {
                    $fill.GradientStops.Add([GradientStop]::new([ColorConverter]::ConvertFromString($stop.GetAttribute('color',$ns)),[double]$stop.GetAttribute('offset',$ns)))
                }
                $context.DrawGeometry($fill,$null,$path)
            } else {
                $stroke=[Pen]::new([BrushConverter]::new().ConvertFromString($part.GetAttribute('strokeColor',$ns)),[double]$part.GetAttribute('strokeWidth',$ns))
                $stroke.StartLineCap='Round'
                $stroke.EndLineCap='Round'
                $stroke.LineJoin='Round'
                $context.DrawGeometry($null,$stroke,$path)
            }
        }
    }
    $context.Close()
    return $visual.Drawing
}

function ConvertTo-SukutFrame([Drawing]$mark,[string]$hex,[int]$size) {
    $visual=[DrawingVisual]::new()
    $context=$visual.RenderOpen()
    $context.PushTransform([ScaleTransform]::new($size/72,$size/72))
    $rect=[Rect]::new(0,0,72,72)
    if($hex) { $context.DrawRoundedRectangle([BrushConverter]::new().ConvertFromString($hex),$null,$rect,16.2,16.2) }
    $context.PushTransform([TranslateTransform]::new(-18,-18))
    $context.DrawDrawing($mark)
    $context.Pop()
    $context.Pop()
    $context.Close()
    $target=[RenderTargetBitmap]::new($size,$size,96,96,[PixelFormats]::Pbgra32)
    $target.Render($visual)
    $png=[PngBitmapEncoder]::new()
    $png.Frames.Add([BitmapFrame]::Create($target))
    $stream=[IO.MemoryStream]::new()
    $png.Save($stream)
    return ,$stream.ToArray()
}

foreach ($id in $marks.Keys) {
    $drawing=New-SukutMark (Join-Path $source $marks[$id])
    [IO.File]::WriteAllBytes("$icons/mark-$id.png",(ConvertTo-SukutFrame $drawing '' 192))
    foreach ($color in $palette.Keys) {
        $frames=[ordered]@{}
        foreach ($size in 16,20,24,32,40,48,64,96,128,256) {
            $frames.Add($size,(ConvertTo-SukutFrame $drawing $palette[$color] $size))
        }
        $file="$icons/$id-$color.ico"
        $out=[IO.BinaryWriter]::new([IO.File]::Create($file))
        try {
            $out.Write([uint16]0)
            $out.Write([uint16]1)
            $out.Write([uint16]$frames.Count)
            $offset=6 + 16*$frames.Count
            foreach($entry in $frames.GetEnumerator()) {
                $side=[byte]($entry.Key % 256)
                $out.Write([byte[]]@($side,$side,0,0))
                $out.Write([uint16]1)
                $out.Write([uint16]32)
                $out.Write([uint32]$entry.Value.Length)
                $out.Write([uint32]$offset)
                $offset+=$entry.Value.Length
            }
            foreach($frame in $frames.Values) { $out.Write([byte[]]$frame) }
        } finally { $out.Dispose() }
        if ($id -eq 'blue' -and $color -eq 'black') {
            [IO.File]::WriteAllBytes("$destination/Sukut.png",$frames[([object]256)])
            [IO.File]::Copy($file,"$destination/Sukut.ico",$true)
        }
    }
}
