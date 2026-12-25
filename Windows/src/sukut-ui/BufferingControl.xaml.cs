using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Sukut;

public sealed partial class BufferingControl : UserControl
{
    private static int _instances;
    private bool _rendering;
    private int _level;
    public int Level => _level;
    public int CpuSavings { get; private set; }
    public event EventHandler? ValueCommitted;
    private RadioButton[] CpuChoices => [CpuNone,CpuLight,CpuModerate,CpuMax];
    private RadioButton[] BufferChoices => [LowestChoice,BalancedChoice,HighChoice,MaximumChoice];
    internal void ShowTiles()
    {
        Frame.BorderThickness=new Thickness(0);
        Frame.Background=null;
        Frame.Padding=new Thickness(0);
        Heading.HorizontalAlignment=HorizontalAlignment.Left;
    }

    private bool? _narrow;
    private void ResizeOptions(double width)
    {
        bool narrow=width<406;
        if(_narrow==narrow)return;
        _narrow=narrow;
        void Arrange(Grid grid,RadioButton[] buttons)
        {
            int columns=narrow?2:4;
            grid.RowDefinitions.Clear();
            grid.ColumnDefinitions.Clear();
            for(int i=0;i<columns;i++) grid.ColumnDefinitions.Add(new ColumnDefinition());
            for(int i=0;i<4/columns;i++) grid.RowDefinitions.Add(new RowDefinition {Height=GridLength.Auto});
            grid.RowSpacing=8;
            for(int i=0;i<4;i++)
            {
                Grid.SetColumn(buttons[i],i%columns);
                Grid.SetRow(buttons[i],i/columns);
            }
        }
        Arrange(Options,BufferChoices);
        Arrange(CpuOptions,CpuChoices);
    }

    public BufferingControl()
    {
        InitializeComponent();
        string group = "SukutBuffering" + (++_instances);
        foreach(var button in BufferChoices)
        {
            button.GroupName=group;
            button.HorizontalAlignment=HorizontalAlignment.Stretch;
            button.Padding=new Thickness(1,10,1,8);
            button.MinHeight=84;
        }
        foreach(var button in CpuChoices) button.GroupName=group+"Cpu";
        ContentStack.SizeChanged+=(_,args)=>ResizeOptions(args.NewSize.Width);
        Render(false, 0);
        Loaded+=(_,_)=>UpdateHint();
        Unloaded+=(_,_)=>Settle();
        ActualThemeChanged+=(_,_)=>{ if(_moving)StartNameColor();else UpdateHint(); };
    }
    private void Typography_Loaded(object sender, RoutedEventArgs args)
    {
        if (sender is DependencyObject element) ArabicTypography.Apply(element, Language == "ar");
    }
    public int ManualLevel { get; private set; }
    public void Render(bool arabic, int value,int manual=0,int cpu=0)
    {
        _rendering = true;
        _level = Math.Clamp(value, 0, 4);
        ManualLevel=_level==3?(manual is 1 or 2 or 4 ? manual : 0):_level;
        CpuSavings=Math.Clamp(cpu,0,3);
        SmartSwitch.IsOn=_level==3;
        FlowDirection = arabic ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
        Language = arabic ? "ar" : "en";
        FontFamily = (Microsoft.UI.Xaml.Media.FontFamily)Application.Current.Resources[arabic ? "SukutArabicFontFamily" : "ContentControlThemeFontFamily"];
        CpuTitle.Text=arabic?"توفير المعالج":"CPU saving";
        CpuLabel0.Text=arabic?"إيقاف":"Off";
        CpuLabel1.Text=arabic?"خفيف":"Light";
        CpuLabel2.Text=arabic?"متوسط":"Moderate";
        CpuLabel3.Text=arabic?"أقصى":"Maximum";
        var labels=CpuLabels;
        for(int i=0;i<labels.Length;i++) AutomationProperties.SetName(CpuChoices[i],labels[i].Text);
        CpuChoices[CpuSavings].IsChecked=true;
        High.Text=arabic?"مرتفع":"High";
        AutomationProperties.SetName(HighChoice,High.Text);
        HighChoice.IsChecked=ManualLevel==4;
        Heading.Text = arabic ? "التخزين المؤقت للصوت" : "Audio buffering";
        Lowest.Text = arabic ? "الأقل" : "Lowest";
        Balanced.Text = arabic ? "متوازن" : "Balanced";
        Maximum.Text = arabic ? "الأكبر" : "Maximum";
        SmartName.Text=arabic?"الوضع الذكي":"Smart mode";
        SmartSummary.Text="";
        SmartDescription.Text=arabic
            ?"يختار سُكوت مستوى التخزين المؤقت وتوفير المعالج تلقائيًا حسب سرعة جهازك والضغط عليه."
            :"Sukut automatically adjusts audio buffering and CPU saving to match your PC’s speed and workload.";
        AutomationProperties.SetName(SmartSwitch,SmartName.Text);
        UpdateHint();
        AutomationProperties.SetName(LowestChoice, Lowest.Text.TrimEnd());
        AutomationProperties.SetName(BalancedChoice, Balanced.Text.TrimEnd());
        AutomationProperties.SetName(MaximumChoice, Maximum.Text.TrimEnd());
        LowestChoice.IsChecked = ManualLevel == 0;
        BalancedChoice.IsChecked = ManualLevel == 1;
        MaximumChoice.IsChecked = ManualLevel == 2;
        ArabicTypography.Apply(Content, arabic);
        _rendering = false;
    }
    private TextBlock[] CpuLabels => [CpuLabel0,CpuLabel1,CpuLabel2,CpuLabel3];
    private void UpdateHint(bool animate=false)
    {
        SmartSummary.Visibility=SmartSummary.Text.Length!=0?Visibility.Visible:Visibility.Collapsed;
        if (animate) MoveTo(_level==3?1:0);
        else if (_moving) _target=_level==3?1:0;
        else Settle();
    }

    // One value drives everything: 0 shows the manual controls, 1 is Smart mode.
    // A spring keeps its speed when the switch is flipped halfway, so a quick
    // reversal continues from what is on screen.
    private const double Pace=23;
    private bool _moving;
    private double _smart,_speed,_target,_manualHeight,_detailsHeight;
    private long _lastFrame;
    private LinearGradientBrush? _nameBrush;
    private Windows.UI.Color[] _nameSmart=[];
    private Windows.UI.Color _nameManual;

    private void MoveTo(double target)
    {
        _target=target;
        if(!IsLoaded || ActualWidth<=0 || !new Windows.UI.ViewManagement.UISettings().AnimationsEnabled ||
            new Windows.UI.ViewManagement.AccessibilitySettings().HighContrast)
        { Settle();return; }
        if(!_moving)
        {
            _smart=1-target;_speed=0;
            ManualClip.Visibility=SmartDetails.Visibility=Visibility.Visible;
            ManualClip.ClearValue(HeightProperty);SmartDetails.ClearValue(HeightProperty);
            // Measure both once. Their contents keep this size while the space opens or closes.
            ManualControls.Measure(new Windows.Foundation.Size(ContentStack.ActualWidth,double.PositiveInfinity));
            _manualHeight=ManualControls.DesiredSize.Height;
            SmartDetails.Measure(new Windows.Foundation.Size(Math.Max(60,((FrameworkElement)SmartDetails.Parent).ActualWidth),double.PositiveInfinity));
            _detailsHeight=SmartDetails.DesiredSize.Height;
            ManualControls.Height=_manualHeight;
            StartNameColor();
            _moving=true;
            _lastFrame=System.Diagnostics.Stopwatch.GetTimestamp();
            CompositionTarget.Rendering+=MoveFrame;
        }
        ManualClip.IsHitTestVisible=target==0;
        PaintMove();
    }
    private void MoveFrame(object? sender,object args)
    {
        long now=System.Diagnostics.Stopwatch.GetTimestamp();
        // A stalled frame continues the motion instead of skipping to the end.
        double dt=Math.Min((now-_lastFrame)/(double)System.Diagnostics.Stopwatch.Frequency,.034);
        _lastFrame=now;
        double offset=_smart-_target,push=_speed+Pace*offset,decay=Math.Exp(-Pace*dt);
        _smart=_target+(offset+push*dt)*decay;
        _speed=(_speed-Pace*push*dt)*decay;
        if(!IsLoaded || Math.Abs(_smart-_target)<.002 && Math.Abs(_speed)<.06){Settle();return;}
        PaintMove();
    }
    private void PaintMove()
    {
        double k=Math.Clamp(_smart,0,1);
        SmartDetails.Height=_detailsHeight*k;
        ManualClip.Height=_manualHeight*(1-k);
        // Each side fades out before the other fades in.
        SmartDetails.Opacity=Math.Clamp((k-.35)/.65,0,1);
        ManualControls.Opacity=Math.Clamp((.75-k)/.75,0,1);
        SmartIcon.Opacity=k;OffBrain.Opacity=1-k;
        if(_nameBrush==null)return;
        for(int i=0;i<_nameSmart.Length;i++)
        {
            var from=_nameManual;var to=_nameSmart[i];
            byte Mix(byte a,byte b)=>(byte)Math.Round(a+(b-a)*k);
            _nameBrush.GradientStops[i].Color=Windows.UI.Color.FromArgb(Mix(from.A,to.A),Mix(from.R,to.R),Mix(from.G,to.G),Mix(from.B,to.B));
        }
    }
    private void StartNameColor()
    {
        _nameBrush=null;
        if(SpectrumBrush() is not LinearGradientBrush smart || SmartDescription.Foreground is not SolidColorBrush manual)return;
        _nameManual=manual.Color;
        _nameSmart=smart.GradientStops.Select(stop=>stop.Color).ToArray();
        _nameBrush=new LinearGradientBrush { StartPoint=smart.StartPoint,EndPoint=smart.EndPoint };
        foreach(var stop in smart.GradientStops)_nameBrush.GradientStops.Add(new GradientStop { Offset=stop.Offset,Color=stop.Color });
        SmartName.Foreground=_nameBrush;
    }
    private void Settle()
    {
        if(_moving) CompositionTarget.Rendering-=MoveFrame;
        _moving=false;_nameBrush=null;_speed=0;
        bool smart=_level==3;
        _smart=_target=smart?1:0;
        SmartIcon.Opacity=smart?1:0;OffBrain.Opacity=smart?0:1;
        SmartName.Foreground=smart?SpectrumBrush():SmartDescription.Foreground;
        SmartDetails.Opacity=1;
        SmartDetails.ClearValue(HeightProperty);
        SmartDetails.Visibility=smart?Visibility.Visible:Visibility.Collapsed;
        ManualClip.Visibility=smart?Visibility.Collapsed:Visibility.Visible;
        ManualClip.IsHitTestVisible=!smart;
        ManualClip.ClearValue(HeightProperty);
        ManualControls.ClearValue(HeightProperty);
        ManualControls.Opacity=1;
    }
    private Microsoft.UI.Xaml.Media.Brush SpectrumBrush()
    {
        string theme=new Windows.UI.ViewManagement.AccessibilitySettings().HighContrast?"HighContrast":ActualTheme==ElementTheme.Light?"Light":"Default";
        return (Microsoft.UI.Xaml.Media.Brush)((ResourceDictionary)Application.Current.Resources.ThemeDictionaries[theme])["Spectrum"];
    }
    private void Smart_Toggled(object sender,RoutedEventArgs args)
    {
        if(_rendering || ManualClip==null)return;
        _level=SmartSwitch.IsOn?3:ManualLevel;
        UpdateHint(animate:true);
        ValueCommitted?.Invoke(this,EventArgs.Empty);
    }
    private void Cpu_Checked(object sender,RoutedEventArgs args)
    {
        if (_rendering || SmartSwitch.IsOn) return;
        int index=Array.IndexOf(CpuChoices,(RadioButton)sender);
        if(index<0 || index==CpuSavings)return;
        CpuSavings=index;
        ValueCommitted?.Invoke(this, EventArgs.Empty);
    }
    internal void ShowCurrent(int profile,int cpu)
    {
        bool ar=Language=="ar";
        string buffer=profile==1?Balanced.Text:profile==4?High.Text:Maximum.Text;
        string saving=CpuLabels[Math.Clamp(cpu,0,3)].Text;
        SmartSummary.Visibility=Visibility.Visible;
        SmartSummary.Text=ar?$"التخزين {buffer}  ·  توفير المعالج {saving}":$"Buffering {buffer}  ·  CPU saving {saving}";
    }
    private void Choice_Checked(object sender, RoutedEventArgs args)
    {
        if (_rendering) return;
        var button = (RadioButton)sender;
        int index = button==HighChoice ? 4 : ReferenceEquals(button, MaximumChoice) ? 2 : ReferenceEquals(button, BalancedChoice) ? 1 : 0;
        if (index == _level) return;
        if(SmartSwitch.IsOn)return;
        if (IsLoaded && new Windows.UI.ViewManagement.UISettings().AnimationsEnabled)
        {
            var scale=new Microsoft.UI.Xaml.Media.ScaleTransform();
            button.RenderTransformOrigin=new Windows.Foundation.Point(.5,.5);
            button.RenderTransform=scale;
            var press=new Microsoft.UI.Xaml.Media.Animation.Storyboard();
            foreach(var axis in new[]{"ScaleX","ScaleY"})
            {
                var lift=new Microsoft.UI.Xaml.Media.Animation.DoubleAnimation { From=.94,To=1,Duration=TimeSpan.FromMilliseconds(155),
                    EasingFunction=new Microsoft.UI.Xaml.Media.Animation.SineEase { EasingMode=Microsoft.UI.Xaml.Media.Animation.EasingMode.EaseOut } };
                Microsoft.UI.Xaml.Media.Animation.Storyboard.SetTarget(lift,scale);
                Microsoft.UI.Xaml.Media.Animation.Storyboard.SetTargetProperty(lift,axis);
                press.Children.Add(lift);
            }
            press.Begin();
        }
        ManualLevel=_level=index;
        UpdateHint();
        ValueCommitted?.Invoke(this, EventArgs.Empty);
    }
}
