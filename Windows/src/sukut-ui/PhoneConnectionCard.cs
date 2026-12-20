using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;

namespace Sukut;
public sealed partial class ShellView
{
    private TextBlock? _phoneNameText,_phoneConnectionText,_phoneVersionText;
    private PhoneConnectionInfo? _phoneInfo;
    private string? _phoneInfoSerial;
    private Task<string>? _phoneRefreshTask;
    // The device control is the illustration itself. It remains reachable when
    // no device is selected so users can scan and choose one without running an action.
    private FrameworkElement PhoneSelector(Border art,StackPanel screen,int step)
    {
        _phoneNameText=new TextBlock { FontSize=15,FontWeight=Microsoft.UI.Text.FontWeights.SemiBold,
            TextWrapping=TextWrapping.Wrap,TextAlignment=TextAlignment.Center,MaxLines=2,TextTrimming=TextTrimming.CharacterEllipsis };
        var name=new Grid { ColumnSpacing=6,HorizontalAlignment=HorizontalAlignment.Center,MaxWidth=186 };
        name.ColumnDefinitions.Add(new());name.ColumnDefinitions.Add(new(){Width=GridLength.Auto});
        name.Children.Add(_phoneNameText);
        var arrow=new FontIcon { Glyph="\uE70D",FontSize=11,VerticalAlignment=VerticalAlignment.Center };
        Grid.SetColumn(arrow,1);name.Children.Add(arrow);
        var header=new StackPanel { Spacing=4 };
        header.Children.Add(name);
        _phoneConnectionText=new TextBlock { FontSize=13,TextAlignment=TextAlignment.Center,TextWrapping=TextWrapping.Wrap };
        header.Children.Add(_phoneConnectionText);
        screen.Children.Insert(1,header);
        _phoneVersionText=new TextBlock { FontSize=13,Opacity=.8,TextAlignment=TextAlignment.Center,TextWrapping=TextWrapping.Wrap };
        if(step>=2)screen.Children.Add(_phoneVersionText);
        _phoneDevices=new Button {
            Style=PhoneText("SoftCard"), Content=art, HorizontalAlignment=HorizontalAlignment.Center,
            HorizontalContentAlignment=HorizontalAlignment.Stretch,VerticalAlignment=VerticalAlignment.Center,
            Padding=new Thickness(0),CornerRadius=new CornerRadius(30),BorderThickness=new Thickness(1),
            BorderBrush=PhoneBrush("ModeOffText"),Background=_accessibility.HighContrast?null:Ink(Dark?0x10151bu:0xffffffu)
        };
        AutomationProperties.SetAutomationId(_phoneDevices,"SelectPhone");
        ToolTipService.SetToolTip(_phoneDevices,L("Choose a phone or refresh USB","اختيار هاتف أو تحديث اتصال USB"));
        _phoneDevices.Click+=ChoosePhone_Click;
        UpdatePhoneConnectionCard();
        return _phoneDevices;
    }
    private void UpdatePhoneConnectionCard()
    {
        UpdatePhoneArt();
        if (_phoneDevices==null || _phoneNameText==null) return;
        var phone=_phoneSelected;
        bool linked=phone?.State=="device";
        var info=linked && _phoneInfoSerial==phone?.Serial?_phoneInfo:null;
        _phoneNameText.Text=info?.Name??phone?.Model??L("Choose a phone","اختر هاتفًا");
        _phoneConnectionText!.Text=linked?L("Connected","متصل")+(string.IsNullOrEmpty(info?.Android)?"":" · Android "+info.Android)
            :phone?.State=="unauthorized"?L("Allow USB debugging","اسمح بتصحيح USB")
            :phone!=null?L("Offline","غير متصل")
            :_phoneKnown.Count>0?L("Select device","حدّد الجهاز"):L("No USB connection","لا يوجد اتصال USB");
        _phoneConnectionText.Foreground=PhoneBrush(linked?"GainRaised":"ModeHalalText");
        _phoneVersionText!.Text=info?.SukutCode!=null?"Sukut "+(info.SukutVersion??info.SukutCode.ToString()):"";
        _phoneVersionText.Visibility=string.IsNullOrEmpty(_phoneVersionText.Text)?Visibility.Collapsed:Visibility.Visible;
        AutomationProperties.SetName(_phoneDevices,_phoneNameText.Text+" · "+_phoneConnectionText.Text+" · "+L("Choose phone","اختيار الهاتف"));
    }
    private async Task ReadPhoneInfo(PhoneDevice device)
    {
        if(device.State!="device"){if(_phoneSelected?.Serial==device.Serial)_phoneInfo=null;UpdatePhoneConnectionCard();return;}
        try {
            var info=await _phoneTools.InspectPhone(device);
            if(_phoneSelected?.Serial==device.Serial){_phoneInfo=info;_phoneInfoSerial=device.Serial;}
        } catch {if(_phoneSelected?.Serial==device.Serial)_phoneInfo=null;}
        UpdatePhoneConnectionCard();
    }
    private async Task RefreshPhoneQuietly()
    {
        if(!_phoneTools.AdbReady||_phoneBusy)return;
        try {await RefreshPhoneDevices();}catch{UpdatePhoneConnectionCard();}
    }
    private Task<string> RefreshPhoneDevices()
    {
        if(_phoneRefreshTask is {IsCompleted:false})return _phoneRefreshTask;
        return _phoneRefreshTask=RefreshPhoneDevicesCore();
    }
}
