using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Documents;

namespace Sukut;

/// <summary>Settings → Advanced audio routing. It already says how things are while it is closed.</summary>
public sealed partial class ShellView
{
    private void RenderAdvancedRouting()
    {
        if (AdvancedDrawer == null) return;
        AdvancedDrawer.Header = L("Advanced audio routing", "توجيه الصوت المتقدم");
        AutomationProperties.SetName(AdvancedDrawer, (string)AdvancedDrawer.Header);
        bool ready = CableReady;
        var state = new TextBlock { TextWrapping = TextWrapping.Wrap };
        state.Inlines.Add(new Run { Text = "● ", Foreground = ready ? PhoneBrush("ModeOptimizedText") : ThemeBrush("SukutWarningBrush") });
        string cable = _sources.Find(x => x.Id == _preferences.Source)?.ShortName ?? "";
        state.Inlines.Add(new Run { Text = !ready ? L("Needs attention", "يحتاج إلى انتباه")
            : (_preferences.ManualRouting ? L("Manual", "يدوي") : L("Automatic", "تلقائي")) + " · " + cable });
        ArabicTypography.Text(state, Arabic);
        AdvancedDrawer.Description = state;
        AutomationProperties.SetHelpText(AdvancedDrawer, state.Text);
        string refresh = L("Refresh devices", "تحديث الأجهزة");
        AutomationProperties.SetName(RefreshButton, refresh); ToolTipService.SetToolTip(RefreshButton, refresh);
        AutomaticCard.Header = L("Automatic", "تلقائي");
        AutomaticCard.Description = L("Sukut chooses the right cable by itself.", "يختار سُكوت الوصلة الصحيحة بنفسه.");
        AutomaticSwitch.IsOn = !_preferences.ManualRouting;
        AutomaticSwitch.OnContent = L("On", "تشغيل"); AutomaticSwitch.OffContent = L("Off", "إيقاف");
        AutomationProperties.SetName(AutomaticSwitch, (string)AutomaticCard.Header);
        InputCard.Header = L("Virtual input", "الإدخال الافتراضي"); CaptureCard.Header = L("Audio capture", "التقاط الصوت");
        InputCard.Visibility = CaptureCard.Visibility = _preferences.ManualRouting ? Visibility.Visible : Visibility.Collapsed;
        InputChoice.ItemsSource = _sources; InputChoice.SelectedItem = _sources.Find(x => x.Id == _preferences.Source);
        CaptureChoice.ItemsSource = _captures; CaptureChoice.SelectedItem = _captures.Find(x => x.Id == _preferences.Capture);
        AutomationProperties.SetName(InputChoice, (string)InputCard.Header); AutomationProperties.SetName(CaptureChoice, (string)CaptureCard.Header);
    }

    private async void Automatic_Toggled(object sender, RoutedEventArgs args)
    {
        if (_applying || AutomaticSwitch == null || _preferences.ManualRouting != AutomaticSwitch.IsOn) return;
        _preferences.ManualRouting = !AutomaticSwitch.IsOn;
        string source = _preferences.Source, capture = _preferences.Capture;
        if (!_preferences.ManualRouting && CableChoice.Choose(_endpoints, "", "") is { } pair) { _preferences.Source = pair.Source.Id; _preferences.Capture = pair.Capture.Id; }
        Save(); RenderSettings();
        if (_mode != 0 && (source != _preferences.Source || capture != _preferences.Capture)) await ChangeMode(_mode, true);
    }

    // Choosing one side sets the other side of the same cable.
    private async void Route_Changed(object sender, SelectionChangedEventArgs args)
    {
        if (_applying || (sender as ComboBox)?.SelectedItem is not Endpoint chosen) return;
        bool input = ReferenceEquals(sender, InputChoice);
        if (chosen.Id == (input ? _preferences.Source : _preferences.Capture)) return;
        var other = (input ? _captures : _sources).Find(x => input ? CableChoice.Pair(chosen, x) : CableChoice.Pair(x, chosen));
        if (other == null) { RenderSettings(); return; }
        _preferences.Source = (input ? chosen : other).Id; _preferences.Capture = (input ? other : chosen).Id;
        Save();
        // After this event: changing the lists while one is reporting its choice confuses it.
        DispatcherQueue.TryEnqueue(RenderSettings);
        if (_mode != 0) await ChangeMode(_mode, true);
    }
}
