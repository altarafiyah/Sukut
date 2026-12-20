using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Sukut;

public sealed partial class ShellView
{
    private bool _loadingAppearance;
    private readonly DesktopAppearance _appearance=DesktopAppearance.Load(AppLocations.RuntimeDirectory);
    private readonly DispatcherTimer _tintTimer=new() { Interval=TimeSpan.FromMilliseconds(300) };
    private void SaveAppearance()
    {
        if(!_tintTimer.IsEnabled)return;
        _tintTimer.Stop();
        try { _appearance.Save(AppLocations.RuntimeDirectory); }
        catch(Exception error) when (error is IOException or UnauthorizedAccessException)
        {
            if(_quitting)RecordShutdownError(error.Message);
            else Error(L("Couldn’t save the background color.","تعذّر حفظ لون الخلفية."));
        }
    }
    private void ApplyTint()
    {
        ApplySurfaceColors();
        _tintTimer.Stop();
        _tintTimer.Start();
    }
    private bool Tinted => Dark ? _appearance.TintDark : _appearance.TintLight;

    private void RenderPreferencePages()
    {
        if(SettingsPanel==null || NewsGroup==null)return;
        AppearanceGroup.Visibility = _page==4 ? Visibility.Visible : Visibility.Collapsed;
        AudioGroup.Visibility = AdvancedGroup.Visibility = _page==1 ? Visibility.Visible : Visibility.Collapsed;
        HelpGroup.Visibility = _page==5 ? Visibility.Visible : Visibility.Collapsed;
        NewsGroup.Visibility = _page==2 ? Visibility.Visible : Visibility.Collapsed;
        if(_page==2 && NewsArt.Child==null) AddIllustration(NewsArt);
        if(_page!=2) NewsArt.Child=null;
        HelpModes.Content = L("Audio modes and buffering","أوضاع الصوت والتخزين المؤقت");
        UpdateHeading.Text = L("A new home for your audio","واجهة جديدة للصوت");
        UpdateBody.Text = L("Start and stop Sukut with the round button. Choose an audio mode, then search for apps and output devices under Playback. Customize the look in Appearance.",
            "شغّل سُكوت وأوقفه بالزر الدائري. اختر وضع الصوت ثم ابحث عن التطبيقات وأجهزة الإخراج في قسم التشغيل. خصّص الواجهة من صفحة المظهر.");
        _loadingAppearance=true;
        try
        {
            BackgroundCard.Header=L("Background","الخلفية");
            TintSwitch.OffContent=L("Solid","سادة");
            TintSwitch.OnContent=L("Tinted","ملوّنة");
            TintSwitch.IsOn=Tinted;
            PickColorLabel.Text=L("Color","اللون");
            TintDot.Fill=Ink(_appearance.TintColor);
            TintButton.Visibility=Tinted?Visibility.Visible:Visibility.Collapsed;
        }
        finally { _loadingAppearance=false; }
    }

    private void Tint_Toggled(object sender,RoutedEventArgs args)
    {
        if(_loadingAppearance || _applying || TintButton==null)return;
        if(Dark)_appearance.TintDark=TintSwitch.IsOn;
        else _appearance.TintLight=TintSwitch.IsOn;
        TintButton.Visibility=Tinted?Visibility.Visible:Visibility.Collapsed;
        ApplyTint();
    }
    private async void TintButton_Click(object sender,RoutedEventArgs args)
    {
        if(_pickerOpen || !Tinted || _quitting)return;
        var picker=new ColorPicker { Color=Rgb(_appearance.TintColor), IsAlphaEnabled=false,
            IsHexInputVisible=true, IsMoreButtonVisible=true, HorizontalAlignment=HorizontalAlignment.Center };
        var dialog=NewPicker(L("Background color","لون الخلفية"),picker);
        dialog.PrimaryButtonText=L("Apply","تطبيق");
        _pickerOpen=true;
        try
        {
            if(await dialog.ShowAsync()!=ContentDialogResult.Primary || _quitting || !Tinted)return;
            var value=picker.Color;
            _appearance.TintColor=(uint)(value.R<<16|value.G<<8|value.B);
            if(TintDot!=null)TintDot.Fill=Ink(_appearance.TintColor);
            ApplyTint();
        }
        finally {_pickerOpen=false;}
    }

    private async void ChangeIcon_Click(object sender,RoutedEventArgs args)
    {
        if(_pickerOpen || _quitting)return;
        var (mark,color)=AppIcons.Load();
        var marks=new StackPanel { Spacing=9 };
        var colors=new StackPanel { Spacing=9 };
        var body=new StackPanel { Spacing=14,Width=Math.Clamp(Root.ActualWidth-130,240,456) };
        body.Children.Add(marks);
        body.Children.Add(new TextBlock { Text=L("Background color","لون الخلفية"),
            FontWeight=Microsoft.UI.Text.FontWeights.SemiBold, Margin=new Thickness(0,6,0,0) });
        body.Children.Add(colors);
        AppIcons.Render(marks,colors,Arabic,mark,color,PhoneBrush("ModeHalalText")!,
            (nextMark,nextColor)=>{ mark=nextMark; color=nextColor; });
        var dialog=NewPicker(L("App icon","أيقونة التطبيق"),body);
        dialog.PrimaryButtonText=L("Apply","تطبيق");
        _pickerOpen=true;
        try
        {
            if(await dialog.ShowAsync()!=ContentDialogResult.Primary || _quitting)return;
            AppIcons.Save(mark,color);
            ApplyAppIcon(mark,color);
            if(CurrentIcon!=null) RenderAppIcons();
        }
        catch(Exception e) when(e is IOException or UnauthorizedAccessException)
        { Error(L("Couldn’t save the icon.","تعذّر حفظ الأيقونة.")); }
        finally {_pickerOpen=false;}
    }

    private void ApplySurfaceColors()
    {
        if(DesktopContent==null)return;
        if(_accessibility.HighContrast)
        {
            DesktopContent.ClearValue(Panel.BackgroundProperty);
            Root.ClearValue(Panel.BackgroundProperty);
            PowerCard?.ClearValue(Border.BackgroundProperty);
            return;
        }
        uint Blend(int shade, double amount)
        {
            if(!Tinted)amount=0;
            var color=Rgb(_appearance.TintColor);
            uint Part(byte channel)=>(uint)Math.Round(shade*(1-amount)+channel*amount);
            return Part(color.R)<<16|Part(color.G)<<8|Part(color.B);
        }
        Root.Background=Ink(Blend(Dark?17:240,.09));
        DesktopContent.Background=Ink(Blend(Dark?(Tinted?9:0):(Tinted?250:255),Dark?.18:.19));
        if(PowerCard!=null)PowerCard.Background=Ink(Blend(Dark?(Tinted?21:25):(Tinted?255:245),Dark?.21:.045));
    }
}
