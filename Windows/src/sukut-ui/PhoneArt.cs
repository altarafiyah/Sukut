using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Text;
namespace Sukut;

public sealed partial class ShellView
{
    private Border? _workerSymbol;
    private TextBlock? _workerLabel;
    private Button? _playButton, _activateWorkerButton, _stopWorkerButton;
    private bool _activating;
    private static long? _includedApk;
    private void UpdatePhoneArt()
    {
        var info=_phoneSelected?.State=="device" && _phoneInfoSerial==_phoneSelected.Serial ? _phoneInfo:null;
        if (_playButton!=null)
        {
            try { _includedApk??=PhoneTools.ParseSukutBundleVersion(File.ReadAllText(System.IO.Path.Combine(AppContext.BaseDirectory,"Assets","Phone","Sukut.apk.version"))).Code; }
            catch (IOException) { }
            SetPhoneButtonLabel(_playButton,"\uE8A7",info?.SukutCode>=_includedApk
                ?L("Open Sukut","افتح سُكوت"):L("Open Google Play","افتح جوجل بلاي"));
        }
        if (_workerLabel==null || _workerSymbol==null) return;
        bool ready=info?.WorkerReady==true;
        if (_activateWorkerButton!=null) _activateWorkerButton.Visibility=ready&&!_activating?Visibility.Collapsed:Visibility.Visible;
        if (_stopWorkerButton!=null) _stopWorkerButton.Visibility=ready&&!_activating?Visibility.Visible:Visibility.Collapsed;
        _workerLabel.Text=_activating ? L("Activating…","جارٍ التفعيل…")
            :ready ? L("Worker ready","عامل الصوت جاهز")
            :info==null ? L("Audio worker","عامل الصوت")
            :info.SukutCode==null ? L("Install Sukut first","ثبّت سُكوت أولًا") : L("Activate over USB","التفعيل عبر USB");
        _workerSymbol.Child=_activating ? new ProgressRing { IsActive=true,Width=42,Height=42 }
            : new FontIcon { Glyph=ready?"\uE73E":"\uE88E",FontSize=32,Foreground=PhoneBrush(ready?"GainRaised":"ModeHalalText") };
    }
    private void ClearPhoneArt()
    {
        _phoneDevices=null;
        _phoneNameText=_phoneConnectionText=_phoneVersionText=null;
        _workerSymbol=null;
        _workerLabel=null;
        _playButton=_activateWorkerButton=_stopWorkerButton=null;
    }
    private FrameworkElement PhoneHero()
    {
        var art=new Grid { Width=208,Height=126,FlowDirection=FlowDirection.LeftToRight,IsHitTestVisible=false };
        foreach(int d in new[]{124,96,70})
            art.Children.Add(new Border { Width=d,Height=d,CornerRadius=new CornerRadius(d/2),BorderThickness=new Thickness(1),
                BorderBrush=Ink(0x58b9ed,90),Background=Ink(0x65c9ff,16) });
        var device=new Grid { Width=62,Height=108,RenderTransformOrigin=new(.5,.5),RenderTransform=new RotateTransform {Angle=12} };
        device.Children.Add(new Border { Background=Ink(0x102338),BorderThickness=new Thickness(2),BorderBrush=Ink(0x70c5fd),CornerRadius=new CornerRadius(14) });
        device.Children.Add(new Border { Background=Ink(0x75ccfa),Width=17,Height=3,CornerRadius=new CornerRadius(2),VerticalAlignment=VerticalAlignment.Top,Margin=new Thickness(0,8,0,0) });
        device.Children.Add(AppIcons.Preview("blue","black",40));
        art.Children.Add(device);
        foreach(int side in new[]{-1,1})
        {
            var sound=new StackPanel { Orientation=Orientation.Horizontal,Spacing=4,VerticalAlignment=VerticalAlignment.Center,HorizontalAlignment=side<0?HorizontalAlignment.Left:HorizontalAlignment.Right };
            foreach(int h in new[]{8,20,36,26,12}) sound.Children.Add(new Border { Width=4,Height=h,CornerRadius=new CornerRadius(2),Background=PhoneBrush(side<0?"ModeHalalText":"ModeOptimizedText") });
            art.Children.Add(sound);
        }
        return art;
    }
    private FrameworkElement PhoneIllustration(int step)
    {
        var screen=new StackPanel { Width=200,Spacing=12,VerticalAlignment=VerticalAlignment.Center };
        void Title(string label) => screen.Children.Add(new TextBlock { Text=label,FontWeight=FontWeights.SemiBold,
            FontSize=16,TextAlignment=TextAlignment.Center,TextWrapping=TextWrapping.Wrap });
        screen.Children.Add(new Border { Width=32,Height=4,CornerRadius=new CornerRadius(3),Background=PhoneBrush("ModeOffText"),Opacity=.5 });
        if(step<2)
        {
            Title(step==0?L("About phone","حول الهاتف"):L("Developer options","خيارات المطوّر"));
            foreach(int i in new[]{0,1,2})
            {
                if(i!=1)
                {
                    screen.Children.Add(new Border { Background=PhoneBrush("ModeOffText"),Opacity=.19,Width=i==0?109:72,Height=7,
                        CornerRadius=new CornerRadius(4),HorizontalAlignment=HorizontalAlignment.Left,Margin=new Thickness(8,2,8,2) });
                    continue;
                }
                var row=new Grid { ColumnSpacing=6 };
                row.ColumnDefinitions.Add(new());
                row.ColumnDefinitions.Add(new(){Width=GridLength.Auto});
                row.Children.Add(new TextBlock { Text=step==0?L("Build number","رقم الإصدار"):L("USB debugging","تصحيح USB"),
                    VerticalAlignment=VerticalAlignment.Center,TextWrapping=TextWrapping.Wrap,FontWeight=FontWeights.SemiBold });
                var badge=new Border { Width=38,Height=23,CornerRadius=new CornerRadius(12),VerticalAlignment=VerticalAlignment.Center,
                    Background=PhoneBrush("ModeHalalText"),Child=step==0
                    ? new TextBlock { Text="7×",HorizontalAlignment=HorizontalAlignment.Center,VerticalAlignment=VerticalAlignment.Center,Foreground=Ink(Dark?0u:0xffffffu),FontWeight=FontWeights.Bold }
                    : new Border { Width=17,Height=17,Margin=new Thickness(3),HorizontalAlignment=HorizontalAlignment.Right,CornerRadius=new CornerRadius(9),Background=Ink(Dark?0u:0xffffffu) } };
                Grid.SetColumn(badge,1);row.Children.Add(badge);
                screen.Children.Add(new Border { Background=Ink(ModeRgb(1,Dark),32),Padding=new Thickness(10,12,10,12),CornerRadius=new CornerRadius(12), Child=row });
            }
        }
        else if(step==2)
        {
            Title("Google Play");
            screen.Children.Add(AppIcons.Preview("blue","black",52));
            Title(L("Sukut","سُكوت"));

        }
        else
        {
            Title(L("Sukut","سُكوت"));
            _workerSymbol=new Border { Width=76,Height=76,CornerRadius=new CornerRadius(38),Background=Ink(0x59c7fd,30) };
            _workerLabel=new TextBlock { TextAlignment=TextAlignment.Center,TextWrapping=TextWrapping.Wrap,FontWeight=FontWeights.SemiBold };
            screen.Children.Add(_workerSymbol);screen.Children.Add(_workerLabel);UpdatePhoneArt();
        }
        var device=new Border { Width=228,Height=354,Padding=new Thickness(14,12,14,22),BorderThickness=new Thickness(0),
            HorizontalAlignment=HorizontalAlignment.Center,VerticalAlignment=VerticalAlignment.Center,CornerRadius=new CornerRadius(28),
            Child=new Viewbox { Stretch=Stretch.Uniform,StretchDirection=StretchDirection.DownOnly, Child=screen },IsHitTestVisible=false };
        return PhoneSelector(device,screen,step);
    }

    private void GuidePanel(StackPanel page,int step)
    {
        var content=new StackPanel { Spacing=18,VerticalAlignment=VerticalAlignment.Center };
        while(page.Children.Count>1)
        {
            var item=page.Children[1];
            page.Children.RemoveAt(1);content.Children.Add(item);
        }
        var panel=new Grid { ColumnSpacing=24,RowSpacing=12 };
        panel.ColumnDefinitions.Add(new());panel.ColumnDefinitions.Add(new(){Width=GridLength.Auto});
        panel.RowDefinitions.Add(new(){Height=GridLength.Auto});panel.RowDefinitions.Add(new(){Height=GridLength.Auto});
        var art=PhoneIllustration(step);
        Grid.SetColumn(art,1);
        panel.Children.Add(content);panel.Children.Add(art);
        panel.SizeChanged+=(_,args)=>{
            bool stack=args.NewSize.Width<560;
            Grid.SetColumn(art,stack?0:1);Grid.SetRow(art,stack?1:0);
            panel.ColumnSpacing=stack?0:24;
        };
        page.Children.Add(panel);
    }
}