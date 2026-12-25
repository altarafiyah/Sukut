using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Sukut;

/// <summary>
/// Pages are made once and then only shown and hidden. Making a page again for every visit kept the
/// window busy each time. The pages that were not visited yet are made while nothing else happens,
/// so the first visit is quick as well.
/// </summary>
public sealed partial class ShellView
{
    private bool _pagesReady, _preparing;
    private (bool, bool, int) _phoneLook;
    private (bool, bool, int) PhoneLook => (Arabic, Dark, _preferences.InterfaceScale);

    /// <summary>Shows one page. True when it had to be made first.</summary>
    private bool ShowPages(int page)
    {
        bool home = page == 0, settings = page is 1 or 2 or 4 or 5, phone = page == 3;
        bool built = home && !View.HomeLoaded || settings && !View.SettingsLoaded || phone && !View.PhoneLoaded;
        if (home) View.HomeLoaded = true;
        if (settings) View.SettingsLoaded = true;
        if (phone) View.PhoneLoaded = true;
        Present(HomePanel, home); Present(SettingsPanel, settings); Present(PhonePanel, phone);
        if (built) { if (_loaded) PreparePages(); return true; }
        if (home) ReturnHome();
        // The phone page is drawn for one language, theme and size.
        if (phone) { if (_phoneLook != PhoneLook) RenderPhone(); _ = RefreshPhoneQuietly(); }
        return false;
    }
    private static void Present(FrameworkElement? page, bool shown)
    {
        if (page == null) return;
        page.Opacity = 1; page.IsHitTestVisible = true;
        page.Visibility = shown ? Visibility.Visible : Visibility.Collapsed;
    }
    private void ReturnHome()
    {
        RenderStatus(); RenderError(); RefreshHomeAppearance(); StirWaves(); UpdateWave();
        // Lists and names can wait until the page is on the screen.
        DispatcherQueue.TryEnqueue(DispatcherQueuePriority.Low, () =>
        {
            if (_page != 0 || _quitting || HomePanel == null) return;
            RenderHome(); _ = RefreshRoutingChoices(includeApps: true);
        });
    }
    private void LetGoOfPages() { _pagesReady = false; View.HomeLoaded = View.SettingsLoaded = View.PhoneLoaded = false; }

    /// <summary>Makes the other pages out of sight, one at a time, each only when the window is idle.</summary>
    private async void PreparePages()
    {
        if (_pagesReady || _preparing) return;
        _preparing = true;
        try
        {
            await Task.Delay(1400);
            foreach (int page in new[] { 1, 3, 6 })
            {
                await Task.Delay(260);
                if (_quitting || _setupVisible || !_visible || Minimized) return;
                if (!await Idle()) return;
                Prepare(page);
            }
            _pagesReady = true;
        }
        finally { _preparing = false; }
    }
    private Task<bool> Idle()
    {
        var turn = new TaskCompletionSource<bool>();
        if (!DispatcherQueue.TryEnqueue(DispatcherQueuePriority.Low, () => turn.SetResult(true))) turn.SetResult(false);
        return turn.Task;
    }
    private void Prepare(int page)
    {
        if (page == 6) { _filePage ??= new FilePage(this); return; }
        FrameworkElement? made = null;
        if (page == 1 && !View.SettingsLoaded) { View.SettingsLoaded = true; made = SettingsPanel; }
        if (page == 3 && !View.PhoneLoaded) { View.PhoneLoaded = true; made = PhonePanel; }
        if (made == null) return;
        // It is laid out once without being seen, because that is most of the work.
        made.Opacity = 0; made.IsHitTestVisible = false; made.Visibility = Visibility.Visible;
        DispatcherQueue.TryEnqueue(DispatcherQueuePriority.Low, async () =>
        {
            await Task.Delay(60);
            bool wanted = page == 1 ? _page is 1 or 2 or 4 or 5 : _page == page;
            Present(made, wanted && !_setupVisible);
        });
    }
}
