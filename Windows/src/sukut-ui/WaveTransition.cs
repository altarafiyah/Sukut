using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Windows.UI;
using Microsoft.UI.Xaml.Hosting;
using System.Numerics;
namespace Sukut;

public sealed partial class ShellView
{
    private static uint[] TraceColors(int mode) => mode switch {
        2=>[0x3485dc,0x48dbab,0x23bdc1],3=>[0x766dfe,0xe97fff,0x9983ff],
        _=>[0x586fff,0x47dfff,0x55aaff] };

    private readonly SolidColorBrush _waveAccent=Ink(0), _waveOutline=Ink(0);
    private readonly List<Canvas> _ribbons=[];
    private readonly List<LinearGradientBrush> _traceBrushes=[];
    private readonly record struct WaveFrame(double Height,double Density,Vector3 Levels,double Power,Color Accent,Color A,Color B,Color C)
    {
        public Color Band(int i)=> (i%3) switch {0=>A,1=>B,_=>C};
    }
    private WaveFrame _startFrame, _presentFrame, _endFrame;
    private long _transitionStart;
    private bool _changingWaves;
    // One ribbon per stem. The basic mixer moves only the background ribbon.
    private Vector3 MixBands()
    {
        float Read(int i,int value)
        {
            double db=_selectedMode==2 && !_applying && _advancedSliders.Count==3?_advancedSliders[i].Value:value;
            return (float)Math.Clamp((db+21)/31,0,1);
        }
        if(!_preferences.AdvancedOptimized)return new(.70f,.40f,(float)MixLevel());
        return new(Read(0,_preferences.AdvancedVoiceDb),Read(1,_preferences.AdvancedMusicDb),Read(2,_preferences.AdvancedBackgroundDb));
    }
    private double MixLevel()
    {
        static double Unit(double db)=>Math.Clamp((db+21)/31,0,1);
        bool live=_selectedMode==2 && !_applying;
        if(!_preferences.AdvancedOptimized)
            return Unit(live && OptimizedBackgroundSlider!=null?OptimizedBackgroundSlider.Value:_preferences.OptimizedBackgroundDb);
        double Read(int i,int saved)=>Unit(live && _advancedSliders.Count==3?_advancedSliders[i].Value:saved);
        return .24*Read(0,_preferences.AdvancedVoiceDb)+.32*Read(1,_preferences.AdvancedMusicDb)+.44*Read(2,_preferences.AdvancedBackgroundDb);
    }
    private void PreviewMixWave()
    {
        if(_selectedMode==2 && _mode==2 && WaveCanvas!=null && !_quitting)
            RefreshHomeAppearance();
    }
    private void DrawTraces(int mode,bool on,bool animate,uint tone,double mix)
    {
        double height=mode switch { 3=>.53, 2=>.42+.68*mix, _=>1.08 };
        double density=mode switch {3=>1,2=>.25+.36*(1-mix),_=>0};
        var levels=mode==2 ? new Vector3(.34f)+MixBands()*1.03f : new Vector3((float)height);
        var palette=TraceColors(mode);
        var target=new WaveFrame(on?height:0,density,levels,on?1:0,Rgb(tone),Rgb(palette[0]),Rgb(palette[1]),Rgb(palette[2]));
        bool fresh=WaveCanvas.Tag==null;
        if(!fresh && target==_endFrame && Equals(WaveCanvas.Tag,Dark))return;
        if(fresh)
        {
            StopWave();
            _presentFrame=target;
            RestLine.Stroke=_waveAccent;
            // Keep WinUI path tessellation at full size. A near-zero layout
            // transform on first draw caches the traces as vertical streaks.
            ElementCompositionPreview.GetElementVisual(WaveCanvas).CenterPoint=new Vector3(450,98,0);
        }
        if(on && (WaveCanvas.Children.Count==0 || !Equals(WaveCanvas.Tag,Dark)))
        {
            _wavePulse?.Stop(); _wavePulse=null;
            RenderTraces(WaveCanvas,mode,Dark);
            _traceBrushes.Clear();
            _ribbons.Clear();
            foreach(var band in WaveCanvas.Children.OfType<Canvas>())
            {
                _ribbons.Add(band);
                ElementCompositionPreview.GetElementVisual(band).CenterPoint=new Vector3(450,98,0);
                _traceBrushes.Add((LinearGradientBrush)band.Tag);
            }
        }
        WaveCanvas.Tag=Dark;
        _startFrame=_presentFrame;_endFrame=target;
        if(fresh || !animate) { EndTransition();return; }
        _transitionStart=Environment.TickCount64;
        PaintFrame(_startFrame);
        if (_changingWaves)return;
        _changingWaves=true;
        CompositionTarget.Rendering+=TransitionFrame;
    }
    private static Color Blend(Color from,Color to,double t)
    {
        byte Channel(byte a,byte b)=>(byte)Math.Round(a+(b-a)*t);
        return Color.FromArgb(255,Channel(from.R,to.R),Channel(from.G,to.G),Channel(from.B,to.B));
    }
    private void TransitionFrame(object? sender,object args)
    {
        var a=_startFrame;var b=_endFrame;
        double duration=a.Power!=b.Power?390:a.Accent!=b.Accent?310:170;
        double t=(Environment.TickCount64-_transitionStart)/duration;
        if(t>=1 || _quitting || WaveCanvas==null || _page!=0 || !_visible || Minimized)
        {
            EndTransition();
            if(b.Power==0)StopBackdrop();
            return;
        }
        t=t*t*(3-2*t);
        PaintFrame(new(a.Height+(b.Height-a.Height)*t,a.Density+(b.Density-a.Density)*t,Vector3.Lerp(a.Levels,b.Levels,(float)t),a.Power+(b.Power-a.Power)*t,
            Blend(a.Accent,b.Accent,t),Blend(a.A,b.A,t),Blend(a.B,b.B,t),Blend(a.C,b.C,t)));
    }
    private void PaintFrame(WaveFrame frame)
    {
        _presentFrame=frame;
        if(WaveCanvas==null || RestLine==null)return;
        // Keep both horizontal edges and the grid fixed. Only the ribbons
        // change frequency, with a separate vertical envelope per stem.
        _waveAccent.Color=frame.Accent;
        var outline=frame.Accent;outline.A=56;_waveOutline.Color=outline;
        WaveCanvas.Opacity=frame.Power;
        RestLine.Opacity=.28*(1-frame.Power);
        for(int i=0;i<_traceBrushes.Count;i++)
        {
            var ribbon=_ribbons[i];
            var visual=ElementCompositionPreview.GetElementVisual(ribbon);
            float level=(i%3) switch { 0=>frame.Levels.X,1=>frame.Levels.Y,_=>frame.Levels.Z };
            visual.Scale=new Vector3(1,Math.Max(.015f,level*(float)frame.Power),1);
            ((Canvas)ribbon.Children[0]).Opacity=1-frame.Density;
            ((Canvas)ribbon.Children[1]).Opacity=frame.Density;
            var stops=_traceBrushes[i].GradientStops;
            for(int j=0;j<stops.Count;j++)
            {
                var next=frame.Band(i%3+(j<2?2*(i/3):1));
                next.A=stops[j].Color.A;
                if(stops[j].Color!=next)stops[j].Color=next;
            }
        }
    }
    private void EndTransition()
    {
        if(_changingWaves)CompositionTarget.Rendering-=TransitionFrame;
        _changingWaves=false;
        PaintFrame(_endFrame);
        if(_endFrame.Power==0 || WaveCanvas==null)
        {
            _traceBrushes.Clear();
            _ribbons.Clear();
            WaveCanvas?.Children.Clear();
        }
    }
}