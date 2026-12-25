using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Sukut;

public sealed partial class ShellView : IFilePageHost
{
    private FilePage? _filePage;
    bool IFilePageHost.Arabic => Arabic;
    Microsoft.UI.WindowId IFilePageHost.Window => AppWindow.Id;
    string IFilePageHost.Resources => AppLocations.ResourceRoot;
    string IFilePageHost.Runtime => AppLocations.RuntimeDirectory;
    string IFilePageHost.LiveOutput => _mode != 0 ? _state?.Output ?? "" : "";
    (int, int, int[]?) IFilePageHost.CurrentMix => (Math.Clamp(_selectedMode, 1, 3), _preferences.OptimizedBackgroundDb,
        _preferences.AdvancedOptimized ? [_preferences.AdvancedVoiceDb, _preferences.AdvancedMusicDb, _preferences.AdvancedBackgroundDb] : null);
    Microsoft.UI.Xaml.Media.Brush IFilePageHost.Paint(string key) => ThemeBrush(key);
    void IFilePageHost.Dress(FrameworkElement part) { ArabicTypography.Apply(part, Arabic); Density.Apply(part, Density.For(_preferences.InterfaceScale)); }
    async Task<ContentDialogResult> IFilePageHost.Ask(ContentDialog dialog)
    {
        if (_pickerOpen || Root.XamlRoot == null) return ContentDialogResult.None;
        dialog.XamlRoot = Root.XamlRoot; dialog.RequestedTheme = Root.ActualTheme; dialog.FlowDirection = Root.FlowDirection;
        dialog.Opened += (_, _) => TypographyPopup_Opened(dialog, dialog);
        _pickerOpen = true;
        try { return await dialog.ShowAsync(); }
        finally { _pickerOpen = false; }
    }

    // The open recording stays when another page is shown, so nothing has to be chosen again.
    private void ShowFilePage(bool shown)
    {
        if (shown) FilePanel.Content = _filePage ??= new FilePage(this);
        else FilePanel.Content = null;
        FilePanel.Visibility = shown ? Visibility.Visible : Visibility.Collapsed;
    }
    private void CloseFilePage() { _filePage?.Close(); _filePage = null; }
}
