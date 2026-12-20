using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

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
        Unloaded+=(_,_)=>FinishResize();
        ActualThemeChanged+=(_,_)=>UpdateHint();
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
        bool smart=_level==3;
        SmartIcon.Visibility=smart?Visibility.Visible:Visibility.Collapsed;
        OffBrain.Visibility=smart?Visibility.Collapsed:Visibility.Visible;
        SmartName.Foreground=smart?SpectrumBrush():SmartSummary.Foreground;
        SmartSummary.Visibility=SmartSummary.Text.Length!=0?Visibility.Visible:Visibility.Collapsed;
        if (animate) ResizeManual(!smart);
        else if (!_resizing) FinishResize();
    }

    private bool _resizing;
    private long _resizeTime;
    private double _fromHeight,_toHeight,_fromOpacity,_detailsFrom,_detailsTo;
    private void ResizeManual(bool open)
    {
        if(!IsLoaded || ActualWidth<=0 || !new Windows.UI.ViewManagement.UISettings().AnimationsEnabled ||
            new Windows.UI.ViewManagement.AccessibilitySettings().HighContrast)
        { FinishResize();return; }
        _detailsFrom=SmartDetails.Visibility==Visibility.Collapsed ? 0 : SmartDetails.ActualHeight;
        SmartDetails.Visibility=Visibility.Visible;
        SmartDetails.ClearValue(HeightProperty);
        SmartDetails.Measure(new Windows.Foundation.Size(Math.Max(60,SmartName.ActualWidth),double.PositiveInfinity));
        _detailsTo=open?0:SmartDetails.DesiredSize.Height;
        SmartDetails.Height=_detailsFrom;
        _fromHeight=ManualClip.Visibility==Visibility.Collapsed ? 0 : ManualClip.ActualHeight;
        _fromOpacity=_fromHeight==0 ? 0 : ManualControls.Opacity;
        ManualClip.Visibility=Visibility.Visible;
        ManualClip.IsHitTestVisible=open;
        ManualControls.Measure(new Windows.Foundation.Size(ContentStack.ActualWidth,double.PositiveInfinity));
        _toHeight=open?ManualControls.DesiredSize.Height:0;
        ManualClip.Height=_fromHeight;
        ManualControls.Opacity=_fromOpacity;
        _resizeTime=Environment.TickCount64;
        if(_resizing)return;
        _resizing=true;
        Microsoft.UI.Xaml.Media.CompositionTarget.Rendering+=ResizeFrame;
    }
    private void ResizeFrame(object? sender,object args)
    {
        double t=(Environment.TickCount64-_resizeTime)/240d;
        if(t>=1 || !IsLoaded){FinishResize();return;}
        double k=t*t*(3-2*t);
        SmartDetails.Height=_detailsFrom+(_detailsTo-_detailsFrom)*k;
        SmartDetails.Opacity=_level==3?k:1-k;
        ManualClip.Height=_fromHeight+(_toHeight-_fromHeight)*k;
        ManualControls.Opacity=_fromOpacity+((_level==3?0:1)-_fromOpacity)*k;
    }
    private void FinishResize()
    {
        if (_resizing) Microsoft.UI.Xaml.Media.CompositionTarget.Rendering-=ResizeFrame;
        _resizing=false;
        SmartDetails.Opacity=1;
        SmartDetails.Height=double.NaN;
        SmartDetails.Visibility=_level==3?Visibility.Visible:Visibility.Collapsed;
        ManualClip.Visibility=_level==3?Visibility.Collapsed:Visibility.Visible;
        ManualClip.IsHitTestVisible=_level!=3;
        ManualClip.Height=double.NaN;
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
