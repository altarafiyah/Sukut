# The tray's س: exactly Android's letter (ic_sukut_tile.xml), a little thicker, so it stays clear at 16 points.
Add-Type -AssemblyName PresentationCore,WindowsBase
$TrayThicker=.7
[xml]$vector=Get-Content -LiteralPath (Join-Path $PSScriptRoot '..\..\Android\app\src\main\res\drawable\ic_sukut_tile.xml') -Raw
$TrayPath=$vector.vector.path.GetAttribute('pathData','http://schemas.android.com/apk/res/android')
$TrayLetter=[Windows.Media.Geometry]::Parse($TrayPath)
Add-Type -TypeDefinition 'using System;public static class Fit{
 // big: cover of the letter at f points per pixel in a (n+2)*f square. Tries every shift and returns the sharpest icon.
 public static byte[] Best(byte[] big,int n,int f,out int bx,out int by,out double score){int w=(n+2)*f;bx=by=0;score=-1;byte[] best=null;
  var sum=new long[(w+1)*(w+1)];for(int y=0;y<w;y++){long r=0;for(int x=0;x<w;x++){r+=big[(y*w+x)*4+3];sum[(y+1)*(w+1)+x+1]=sum[y*(w+1)+x+1]+r;}}
  long all=sum[w*(w+1)+w];
  for(int sy=0;sy<=2*f;sy++)for(int sx=0;sx<=2*f;sx++){var o=new byte[n*n];double s=0;long kept=0;for(int y=0;y<n;y++)for(int x=0;x<n;x++){int a=sy+y*f,b=sx+x*f;long v=sum[(a+f)*(w+1)+b+f]-sum[a*(w+1)+b+f]-sum[(a+f)*(w+1)+b]+sum[a*(w+1)+b];kept+=v;double c=v/(255.0*f*f);o[y*n+x]=(byte)(c*255+.5);s+=c*c;}
   if(kept<all*.999)continue;if(s>score){score=s;best=o;bx=sx;by=sy;}}return best;}}'
# How much of every point the letter covers. Small sizes are tried in many positions and nearly full sizes, and the
# one whose edges fall best on whole points wins, because that is what makes a small icon crisp.
function Get-TrayCover([int]$N){
    $pen=[Windows.Media.Pen]::new([Windows.Media.Brushes]::White,$TrayThicker);$pen.LineJoin='Round';$box=$TrayLetter.GetRenderBounds($pen)
    $f=[Math]::Max(2,[int][Math]::Min(16,1024/$N));$w=($N+2)*$f;$top=$null;$high=-1
    $parts=if($N -le 48){1,.985,.97,.955,.94,.925}else{,.98}
    foreach($part in $parts){
        $s=$N*$f*$part/$box.Width;$drawing=[Windows.Media.DrawingVisual]::new();$c=$drawing.RenderOpen()
        $c.PushTransform([Windows.Media.MatrixTransform]::new($s,0,0,$s,($w-$box.Width*$s)/2-$box.X*$s,($w-$box.Height*$s)/2-$box.Y*$s));$c.DrawGeometry([Windows.Media.Brushes]::White,$pen,$TrayLetter);$c.Close()
        $target=[Windows.Media.Imaging.RenderTargetBitmap]::new($w,$w,96,96,[Windows.Media.PixelFormats]::Pbgra32);$target.Render($drawing);$raw=[byte[]]::new($w*$w*4);$target.CopyPixels($raw,$w*4,0)
        $x=0;$y=0;$score=0.0;$cover=[Fit]::Best($raw,$N,$f,[ref]$x,[ref]$y,[ref]$score);if(-not $cover){continue}
        $ink=0;foreach($point in $cover){$ink+=$point/255.0};if($score/$ink -gt $high){$high=$score/$ink;$top=$cover}
    }
    ,$top
}
