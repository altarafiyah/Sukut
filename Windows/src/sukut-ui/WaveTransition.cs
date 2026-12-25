using System.Numerics;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Animation;
using Windows.UI;
namespace Sukut;

/// <summary>Which look the waves have for a mode, and the colour the button and its rings share with them.</summary>
public sealed partial class ShellView
{
    private static uint[] TraceColors(int mode) => mode switch {
        2=>[0x3485dc,0x48dbab,0x23bdc1],3=>[0x766dfe,0xe97fff,0x9983ff],
        _=>[0x586fff,0x47dfff,0x55aaff] };

    private readonly SolidColorBrush _waveAccent=Ink(0), _waveOutline=Ink(0);
    private WaveScene? _waves;
    private WaveLook _waveLook;
    private Storyboard? _tint;

    // One ribbon per stem. The basic mixer moves only the background ribbon.
    private Vector3 MixBands()
    {
        float Read(int i,int value)
        {
            double db=_selectedMode==2 && !_applying && _advancedSliders.Count==3?_advancedSliders[i].Value:value;
            return (float)Math.Clamp((db+21)/31,0,1);
        }
        if(!_preferences.AdvancedOptimized)return new(21/31f,0,(float)MixLevel());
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
    // What a mode takes away lies flat: the music in all of them, and in Strict the background too.
    private const float Flat=.07f;
    private static WaveLook LookOf(int mode,bool on,uint tone,double mix,Vector3 bands)
    {
        var palette=TraceColors(mode);
        double squeeze=mode switch {3=>1,2=>.25+.36*(1-mix),_=>0};
        var levels=mode switch {3=>new Vector3(.86f,Flat,Flat),2=>new Vector3(Flat)+bands*1.2f,_=>new Vector3(1.08f,Flat,.95f)};
        return new(squeeze,levels,on,Rgb(tone),Rgb(palette[0]),Rgb(palette[1]),Rgb(palette[2]));
    }
    private void DrawTraces(int mode,bool on,bool animate,uint tone,double mix)
    {
        bool fresh=_waves?.Host!=WaveCanvas; // Home can be made again
        if(fresh)_waves=new WaveScene(WaveCanvas,19);
        var look=LookOf(mode,on,tone,mix,MixBands());
        if(!fresh && look==_waveLook)return;
        var before=_waveLook;_waveLook=look;
        StirWaves();
        _waves!.Show(look,animate && !fresh);
        if(fresh || before.Accent!=look.Accent || before.On!=on)Tint(look,animate && !fresh,before.On!=on?420:460);
    }
    // The waves move for a few seconds after something changed, and then come to rest. A window
    // that only stands there has nothing to draw.
    private readonly Microsoft.UI.Xaml.DispatcherTimer _calm=new();
    private int _calmStep;
    private bool _wavesCalm;
    private static bool Spare
    {
        // Older computers and ones that save energy keep the change of mode, but nothing drifts after it.
        get { try { return Environment.ProcessorCount<=4 || Windows.System.Power.PowerManager.EnergySaverStatus==Windows.System.Power.EnergySaverStatus.On; } catch(Exception) { return false; } }
    }
    private void StirWaves()
    {
        if(Spare){_calm.Stop();_wavesCalm=true;return;}
        if(_calmStep==0){_calm.Tick+=CalmWaves;}
        _calmStep=1;_wavesCalm=false;
        _calm.Stop();_calm.Interval=TimeSpan.FromSeconds(5);_calm.Start();
        _waves?.Slow(1);
    }
    private void CalmWaves(object? sender,object args)
    {
        if(++_calmStep<20)
        {
            _calm.Interval=TimeSpan.FromMilliseconds(110);
            _waves?.Slow((20-_calmStep)/20f);
            return;
        }
        _calm.Stop();_wavesCalm=true;UpdateWave();
    }
    // The button, its rings, the outline and the resting line. These run outside the window's own thread too.
    private void Tint(WaveLook look,bool animate,int milliseconds)
    {
        var outline=look.Accent;outline.A=56;
        double rest=look.On?0:.28;
        Color from=_waveAccent.Color,edge=_waveOutline.Color;double line=RestLine.Opacity;
        RestLine.Stroke=_waveAccent;
        _tint?.Stop();_tint=null;
        _waveAccent.Color=look.Accent;_waveOutline.Color=outline;RestLine.Opacity=rest;
        if(!animate)return;
        var story=new Storyboard { FillBehavior=FillBehavior.Stop };
        var time=new Microsoft.UI.Xaml.Duration(TimeSpan.FromMilliseconds(milliseconds));
        foreach(var (brush,a,b) in new[]{(_waveAccent,from,look.Accent),(_waveOutline,edge,outline)})
        {
            var step=new ColorAnimation { From=a,To=b,Duration=time,EasingFunction=new CubicEase { EasingMode=EasingMode.EaseOut } };
            Storyboard.SetTarget(step,brush);Storyboard.SetTargetProperty(step,"Color");story.Children.Add(step);
        }
        var fade=new DoubleAnimation { From=line,To=rest,Duration=time };
        Storyboard.SetTarget(fade,RestLine);Storyboard.SetTargetProperty(fade,"Opacity");story.Children.Add(fade);
        _tint=story;story.Begin();
    }
    private static Color Blend(Color from,Color to,double t)
    {
        byte Channel(byte a,byte b)=>(byte)Math.Round(a+(b-a)*t);
        return Color.FromArgb(255,Channel(from.R,to.R),Channel(from.G,to.G),Channel(from.B,to.B));
    }
}
