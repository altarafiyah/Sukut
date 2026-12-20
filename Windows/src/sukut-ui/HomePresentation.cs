using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Shapes;
using Windows.Foundation;
using Windows.UI;
using Microsoft.UI.Xaml.Media.Animation;

namespace Sukut;

public sealed partial class ShellView
{
    private int _selectedMode = 1;
    private WindowModeIcons? _windowModeIcons;
    private static uint ModeRgb(int mode, bool dark) => mode switch
    {
        1 => dark ? 0x80DCFFu : 0x155F89u,
        2 => dark ? 0x96E8C1u : 0x116747u,
        3 => dark ? 0xC5ACFFu : 0x64439Au,
        _ => dark ? 0xACBBD5u : 0x4F607Du
    };
    private string HomeModeName(int mode) => mode switch
    {
        2 => L("Custom Mix", "مزج مخصّص"), 3 => L("Strict","صارم"),
        _ => L("Music Filter","مرشّح الموسيقى")
    };
    private static Color Rgb(uint rgb,byte alpha=255) =>
        Color.FromArgb(alpha,(byte)(rgb>>16),(byte)(rgb>>8),(byte)rgb);
    private static SolidColorBrush Ink(uint rgb,byte alpha=255) => new(Rgb(rgb,alpha));
    private bool Dark => Root.ActualTheme != ElementTheme.Light;
    private readonly Windows.UI.ViewManagement.AccessibilitySettings _accessibility = new();

    private void RefreshHomeAppearance(bool refreshIcons=false)
    {
        _windowModeIcons?.SetMode(_mode,refreshIcons);
        if (PowerButton == null || Pillars == null) return;
        bool attention = _status=="Attention";
        bool busy = _command || _status is "Preparing" or "Reconnecting" or "Recovering";
        bool on = _mode!=0 && !attention;
        bool starting = !on && busy && !attention;
        bool contrast = _accessibility.HighContrast;
        uint tone = attention ? (Dark ? 0xF5C487u : 0x844F04u) : ModeRgb(_selectedMode,Dark);
        var key = (tone,Dark,contrast,on,busy,_selectedMode,MixLevel(),_selectedMode==2?MixBands():default);
        StatusLabel.Text = _status is "Active" or "Off" && !_command
            ? on ? L("Sukut is on","سُكوت يعمل") : L("Sukut is off","سُكوت متوقف")
            : StatusText();
        var action = _mode==0 ? L("Start ","تشغيل ")+HomeModeName(_selectedMode) : L("Stop Sukut","إيقاف سُكوت");
        AutomationProperties.SetName(PowerButton,action);
        if(!Equals(ToolTipService.GetToolTip(PowerButton),action)) ToolTipService.SetToolTip(PowerButton,action);
        if (!refreshIcons && Equals(PowerButton.Tag,key)) return;
        PowerButton.Tag = key;
        var accent = contrast ? new SolidColorBrush(new Windows.UI.ViewManagement.UISettings().GetColorValue(Windows.UI.ViewManagement.UIColorType.Foreground)) : Ink(tone);
        var inside = contrast ? new SolidColorBrush(new Windows.UI.ViewManagement.UISettings().GetColorValue(Windows.UI.ViewManagement.UIColorType.Background))
                              : Ink(Dark ? 0x071923u : 0xffffffu);
        PowerCard.BorderBrush = contrast ? accent : Ink(tone,56);
        OuterRing.Fill = InnerRing.Stroke = InnerRing.Fill = accent;
        PowerButton.Background = on || starting ? accent : inside;
        PowerButton.BorderBrush = accent;
        PowerButton.BorderThickness = new Thickness(on?0:1.5);
        PowerGlyph.Foreground = on ? inside : accent;
        PowerGlyph.Glyph = attention ? "\uE7BA" : "\uE7E8";
        PowerGlyph.Visibility = on || starting ? Visibility.Collapsed : Visibility.Visible;
        PillarBox.Visibility = on || starting ? Visibility.Visible : Visibility.Collapsed;
        _startingBars = starting;
        double mix=MixLevel();
        // Retain the brushes during a mode change. Changing the background
        // and the button in one transition prevents a single-frame colour jump.
        if (!contrast) {
            OuterRing.Fill=InnerRing.Stroke=InnerRing.Fill=PowerButton.BorderBrush=_waveAccent;
            // Opaque idle face keeps the resting trace behind the power symbol.
            var card=Rgb(Dark?0x191919u:0xf5f6f8u);
            PowerButton.Background=on ? _waveAccent : new SolidColorBrush(Blend(card,Rgb(tone),starting?.82:.14));
            PowerCard.BorderBrush=_waveOutline;
            if (!on) PowerGlyph.Foreground=_waveAccent;
        }
        double[] heights = _selectedMode switch {
            2 => [ .19+.49*mix, 1, .59, 1, .19+.49*mix ],
            3 => [ .16,.34,1,.34,.16 ], _ => [ .38,.70,1,.70,.38 ]
        };
        bool animate = _visible && !Minimized && _page==0 && _uiSettings.AnimationsEnabled && !contrast;
        if(!starting) StopStartingBars();
        var previous=Pillars.Children.OfType<Rectangle>().ToArray();
        var tween=new Storyboard();
        for (int i=0;i<heights.Length;i++)
        {
            var bar=i<previous.Length?previous[i]:new Rectangle { Width=9, RadiusX=5, RadiusY=5,
                RenderTransformOrigin=new Point(.5,.5), VerticalAlignment=VerticalAlignment.Center };
            if(i>=previous.Length) Pillars.Children.Add(bar);
            double h=70*heights[i], old=bar.Height;
            bar.Fill=inside;
            if(starting)
            {
                if(i>=previous.Length || !_barsRunning)
                {
                    bar.RenderTransform=null;
                    bar.Height=70*(.3+.7*Math.Abs(Math.Sin(i*.75)));
                }
                continue;
            }
            bar.Height=h;
            if(animate && on && old>0 && Math.Abs(old-h)>.01)
            {
                var transform=new ScaleTransform();
                bar.RenderTransform=transform;
                Motion(tween,transform,"ScaleY",old/h,1,.27);
            }
        }
        if(tween.Children.Count>0)tween.Begin();
        WaveHost.Opacity = contrast ? 0 : 1;
        DrawTraces(_selectedMode,on,animate,tone,mix);
        UpdateWave();
    }

    // Same stagger and smoothing as PowerButton.kt. Animate only while waiting
    // for the audio worker. Settled playback keeps the five rounded bars still.
    private bool _startingBars, _barsRunning;
    private long _lastBarTime;
    private double _barPhase;
    private void StartStartingBars()
    {
        if (_barsRunning || Pillars==null || Pillars.Children.Count!=5) return;
        _barsRunning=true;
        _barPhase=0;
        _lastBarTime=Environment.TickCount64;
        CompositionTarget.Rendering+=AnimateStartingBars;
    }
    private void StopStartingBars()
    {
        if (!_barsRunning)return;
        CompositionTarget.Rendering-=AnimateStartingBars;
        _barsRunning=false;
    }
    private void AnimateStartingBars(object? sender,object args)
    {
        if (!_startingBars || _quitting || !_visible || _page!=0 || Minimized || _setupVisible ||
            Pillars==null || !_uiSettings.AnimationsEnabled || _accessibility.HighContrast)
        { StopStartingBars(); return; }
        long now=Environment.TickCount64;
        double dt=Math.Clamp((now-_lastBarTime)/1000d,0,.05);
        _lastBarTime=now;
        _barPhase=(_barPhase+.6*dt)%1;
        double k=1-Math.Exp(-dt/.09);
        for(int i=0;i<Pillars.Children.Count;i++)
        {
            var bar=(Rectangle)Pillars.Children[i];
            double height=70*(.30+.70*Math.Abs(Math.Sin(_barPhase*2*Math.PI+i*.75)));
            bar.Height+=(height-bar.Height)*k;
        }
    }

    private Storyboard? _wavePulse;
    private void StopWave()
    {
        StopStartingBars();
        EndTransition();
        StopBackdrop();
    }
    private void StopBackdrop()
    {
        _wavePulse?.Stop();
        _wavePulse=null;
    }
    private void UpdateWave()
    {
        if (WaveCanvas==null || _page!=0 || !_visible || Minimized || _setupVisible ||
            _accessibility.HighContrast || !_uiSettings.AnimationsEnabled)
        {
            StopWave();
            return;
        }
        if (_mode==0 || _status=="Attention")
        {
            if(!_changingWaves)StopBackdrop();
            if(_startingBars) StartStartingBars();
            return;
        }
        StopStartingBars();
        if (_wavePulse!=null) return;
        _wavePulse=new Storyboard();
        int n=0;
        foreach(var wave in WaveCanvas.Children.OfType<Canvas>())
        {
            var transform=new CompositeTransform { CenterY=98,CenterX=450 };
            wave.RenderTransform=transform;
            Motion(_wavePulse,transform,"ScaleY",.79+n*.016,1.075,1.7+n*.27,true);
            Motion(_wavePulse,transform,"TranslateX",n%2==0?-14:16,n%2==0?16:-14,2.3+n*.34,true);
            n++;
        }
        Motion(_wavePulse,OuterRing,"Opacity",.045,.115,1.55,true);
        _wavePulse.Begin();
    }

    private void AddIllustration(Border target)
    {
        var content=new Grid();
        target.Background=new SolidColorBrush(Rgb(0x0e2438));
        var art=new Canvas { Width=900, Height=196 };
        RenderTraces(art,1,true);
        content.Children.Add(new Viewbox { Child=art, Stretch=Stretch.Fill,Opacity=.9,FlowDirection=FlowDirection.LeftToRight });
        var (mark,color)=AppIcons.Load();
        content.Children.Add(AppIcons.Preview(mark,color,76));
        target.Child=content;
    }
    private static void RenderTraces(Canvas surface,int mode,bool dark)
    {
        surface.Children.Clear();
        var gridInk=Ink(dark ? 0xffffffu : 0x153854u,8);
        var random=new Random(42);
        for(int i=0;i<112;i++)
        {
            var speck=new Ellipse { Width=1.5,Height=1.5,Fill=Ink(ModeRgb(mode,dark), (byte)random.Next(30,115)) };
            Canvas.SetLeft(speck,random.Next(8,892)); Canvas.SetTop(speck,random.Next(22,171));
            surface.Children.Add(speck);
        }
        for(int i=0;i<33;i++) surface.Children.Add(new Line { X1=i*28,X2=i*28,Y2=232,Stroke=gridInk });
        for(int i=0;i<9;i++) surface.Children.Add(new Line { Y1=i*28,Y2=i*28,X2=900,Stroke=gridInk });
        var inks=TraceColors(mode);
        for (int side=0;side<2;side++)
        for (int band=0;band<3;band++)
        {
            var layer=new Canvas();
            surface.Children.Add(layer);
            var stroke=new LinearGradientBrush { StartPoint=new Point(side,0),EndPoint=new Point(1-side,0) };
            layer.Tag=stroke;
            uint primary=inks[(band+side*2)%3], secondary=inks[(band+1)%3];
            foreach(var (offset,color) in new[]{(0d,Rgb(primary,55)),(.29,Rgb(primary,212)),(.58,Rgb(secondary)),(1d,Rgb(secondary,0))})
                stroke.GradientStops.Add(new GradientStop { Offset=offset,Color=color });
            for(int variant=0;variant<(surface.Name=="WaveCanvas"?2:1);variant++)
            {
            var pattern=new Canvas { Opacity=variant==0?1:0 };
            layer.Children.Add(pattern);
            for(int j=0;j<9;j++)
            {
                double q=j/8d;
                var path=new Polyline { Stroke=stroke,StrokeThickness=j==0?1.25:.8,Opacity=j==0?.92:.065+.19*Math.Pow(1-q,3) };
                for(int step=-5;step<=96;step++)
                {
                    double u=step/96d;
                    double env=(.13+.87*Math.Pow(Math.Sin(Math.PI*Math.Pow(Math.Max(0,u),1.16)),1.7))*Math.Min(1,(1-u)/.23);
                    double phase=u*(variant==0?1:1.48)*(band==1?11.6:9.3)+(band==0?.28:band==1?1.82:3.55)+side*.9;
                    double a=Math.Sin(phase)*(.85+.15*Math.Sin(phase*1.4))+.17*Math.Sin(phase*1.71);
                    double b=Math.Sin(phase+1.85+.42*Math.Sin(u*6+side))*.52;
                    double y=env*(side==0?-75:75)*(1-band*.19)*(a*(1-q)+b*q+q*(1-q)*Math.Cos(phase*.63+side)*.82);
                    path.Points.Add(new Point(side==0?450*u:900-450*u,98+y));
                }
                pattern.Children.Add(path);
            }
            }
        }
    }

    private void HomeLayout_SizeChanged(object sender,SizeChangedEventArgs args) => SizeDashboard();
    private void SizeDashboard()
    {
        if (OutputPicker==null || HomeLayout == null) return;
        bool narrow=HomeLayout.ActualWidth<505;
        PerformanceLabel.Visibility=HomeLayout.ActualWidth<335?Visibility.Collapsed:Visibility.Visible;
        OutputColumn.Width=new GridLength(narrow?0:1,GridUnitType.Star);
        Grid.SetColumn(OutputPicker,narrow?0:1);
        Grid.SetRow(OutputPicker,narrow?1:0);
        bool compact=Root.ActualHeight<790;
        HomeLayout.Spacing=_preferences.Compact?18:compact?15:26;
        PowerCard.Margin=new Thickness(0,compact?0:-6,0,0);
        PowerCard.Height=compact ? Math.Clamp(Root.ActualHeight*.275,176,217) : Math.Clamp(Root.ActualHeight*.31,228,324);
        if(_preferences.Compact)PowerCard.Height=Math.Min(PowerCard.Height,230);
        PowerButton.Height=PowerButton.Width=Math.Round(PowerCard.Height*.555);
        PillarBox.Width=PowerButton.Width*.54;
        PillarBox.Height=PowerButton.Height*.45;
    }

    private async void Power_Click(object sender,RoutedEventArgs args)
    {
        if(_command || !_initialized || (_state?.HostCommand??0)!=0)return;
        if(_mode==0 && !ModeSetupReady){ShowSetup();return;}
        Emphasize(PowerButton,.86,1,.4);
        await ChangeMode(_mode==0?_selectedMode:0);
    }
    private Button[] NavigationLinks => [DesktopHomeItem,HomeSettingsButton,NewsNav,HomePhoneButton,AppearanceNav,HelpNav];
    private void Navigation_Click(object sender,RoutedEventArgs args)
    {
        if(_applying || _setupVisible || _quitting)return;
        if(sender is Button item && int.TryParse(item.Tag?.ToString(),out int page) && page!=_page)Navigate(page);
    }
    private static void Motion(Storyboard story,DependencyObject target,string property,double from,double to,double seconds,bool loop=false)
    {
        var segment=new DoubleAnimation { From=from,To=to,AutoReverse=loop,
            Duration=new Duration(TimeSpan.FromSeconds(seconds)),
            EasingFunction=new SineEase { EasingMode=loop?EasingMode.EaseInOut:EasingMode.EaseOut } };
        if(loop) segment.RepeatBehavior=RepeatBehavior.Forever;
        Storyboard.SetTarget(segment,target);
        Storyboard.SetTargetProperty(segment,property);
        story.Children.Add(segment);
    }
    private void Emphasize(FrameworkElement target,double from,double to,double duration)
    {
        if(!_uiSettings.AnimationsEnabled || _accessibility.HighContrast)return;
        var scale=new ScaleTransform();
        target.RenderTransformOrigin=new Point(.5,.5);
        target.RenderTransform=scale;
        var animation=new Storyboard();
        Motion(animation,scale,"ScaleX",from,to,duration);
        Motion(animation,scale,"ScaleY",from,to,duration);
        animation.Begin();
    }
    private void Power_Enter(object sender,Microsoft.UI.Xaml.Input.PointerRoutedEventArgs e)=>Emphasize(PowerButton,1,1.045,.19);
    private void Power_Leave(object sender,Microsoft.UI.Xaml.Input.PointerRoutedEventArgs e)=>Emphasize(PowerButton,1.035,1,.18);
}
