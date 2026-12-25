using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls.Primitives;

namespace Sukut;

public sealed partial class ShellView
{
    private bool _gainBusy, _paintingGain;
    private bool _gainTween;
    private long _gainStart;
    private double _gainFrom,_gainHeight;
    private void RenderAmplification(bool animate=false)
    {
        if (AmplificationSlider == null || GainSwitch == null) return;
        _paintingGain=true;
        int gain=_preferences.AmplificationDb=Math.Clamp(_preferences.AmplificationDb,0,20);
        _preferences.LastGain=gain>0?gain:Math.Clamp(_preferences.LastGain,1,20);
        AmplificationHeading.Text=L("Audio amplification","تضخيم الصوت");
        GainSwitch.IsOn=gain>0;
        // Hidden, not collapsed: the switch and heading stay where they are.
        AmplificationValue.Opacity=gain>0?1:0;
        AutomationProperties.SetAccessibilityView(AmplificationValue,gain>0?Microsoft.UI.Xaml.Automation.Peers.AccessibilityView.Content:Microsoft.UI.Xaml.Automation.Peers.AccessibilityView.Raw);
        ValueWidth.Reserve(AmplificationValue,Arabic,"+20 dB","+18 dB");
        if(animate && AmplificationSlider.IsLoaded && _uiSettings.AnimationsEnabled && !_accessibility.HighContrast)
        {
            _gainFrom=AmplificationSlider.Visibility==Visibility.Visible ? AmplificationSlider.ActualHeight : 0;
            AmplificationSlider.Visibility=Visibility.Visible;
            AmplificationSlider.IsHitTestVisible=gain>0;
            AmplificationSlider.MinHeight=0;
            AmplificationSlider.Height=_gainFrom;
            _gainHeight=gain>0?36:0;
            _gainStart=Environment.TickCount64;
            if(!_gainTween)Microsoft.UI.Xaml.Media.CompositionTarget.Rendering+=GainFrame;
            _gainTween=true;
        }
        else if(!_gainTween) FinishGain();
        if (!AmplificationSlider.IsInteracting) AmplificationSlider.Value=_preferences.LastGain;
        RenderAmplificationValue();
        AmplificationNote.Text=L("Boost quiet audio. Loud peaks are limited automatically.","ارفع الصوت الهادئ مع الحدّ من القمم العالية تلقائيًا.");
        AutomationProperties.SetName(GainSwitch,AmplificationHeading.Text);
        AutomationProperties.SetName(AmplificationSlider,AmplificationHeading.Text);
        _paintingGain=false;
    }
    private void GainFrame(object? sender,object args)
    {
        double t=(Environment.TickCount64-_gainStart)/215d;
        if (t>=1 || _quitting || AmplificationSlider?.IsLoaded!=true) { FinishGain();return; }
        double h=_gainFrom+(_gainHeight-_gainFrom)*t*t*(3-2*t);
        AmplificationSlider.Height=h;
        AmplificationSlider.Opacity=Math.Clamp(h/36,0,1);
    }
    private void FinishGain()
    {
        if(_gainTween)Microsoft.UI.Xaml.Media.CompositionTarget.Rendering-=GainFrame;
        _gainTween=false;
        if(AmplificationSlider==null)return;
        AmplificationSlider.Visibility=_preferences.AmplificationDb>0?Visibility.Visible:Visibility.Collapsed;
        AmplificationSlider.IsHitTestVisible=true;
        AmplificationSlider.Opacity=1;
        AmplificationSlider.ClearValue(FrameworkElement.HeightProperty);
        AmplificationSlider.ClearValue(FrameworkElement.MinHeightProperty);
    }
    private void RenderAmplificationValue(int? preview=null)
    {
        if (AmplificationValue!=null) AmplificationValue.Text="+"+(preview??_preferences.AmplificationDb).ToString(System.Globalization.CultureInfo.InvariantCulture)+" dB";
    }
    private void Amplification_Changed(object sender,RangeBaseValueChangedEventArgs args)
    {
        if (!_applying && !_quitting) RenderAmplificationValue((int)Math.Round(args.NewValue));
    }
    private void Gain_Toggled(object sender,RoutedEventArgs args) =>
        CommitGain(GainSwitch.IsOn?Math.Clamp(_preferences.LastGain,1,20):0);
    private void Amplification_Committed(object? sender,EventArgs args)
    {
        if (GainSwitch.IsOn && sender is ReleasedSlider slider) CommitGain(Math.Clamp((int)Math.Round(slider.Value),1,20));
    }
    private async void CommitGain(int value)
    {
        if (_paintingGain || _applying || _quitting || _gainBusy || value==_preferences.AmplificationDb) return;
        _gainBusy=true;
        GainSwitch.IsEnabled=false;
        try
        {
            if (_setupEngineReady) await _engine.SetAmplification(value);
            _preferences.AmplificationDb=value;
            if(value>0) _preferences.LastGain=value;
            Save();
        }
        catch(Exception error) { Error(error.Message); }
        finally
        {
            _gainBusy=false;
            if(GainSwitch!=null) { GainSwitch.IsEnabled=!_command; RenderAmplification(animate:true); }
        }
    }
}