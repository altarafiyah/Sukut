using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;

namespace Sukut;

public sealed partial class ShellView
{
    private StartupState _startup;
    private bool _startupBusy;

    private void RenderStartup()
    {
        if (StartupSwitch == null) return;
        StartupCard.Header = L("Start with Windows", "التشغيل مع ويندوز");
        StartupCard.Description = _startup switch
        {
            StartupState.BlockedByUser => L("Turned off in Windows. Turn it on in Settings › Apps › Startup.", "أُوقف من إعدادات ويندوز. فعّله من الإعدادات › التطبيقات › بدء التشغيل."),
            StartupState.BlockedByPolicy => L("Your organization manages this setting.", "تدير مؤسستك هذا الإعداد."),
            _ => L("Open Sukut in the tray when you sign in. Filtering stays off.", "افتح سُكوت في منطقة الإشعارات عند تسجيل الدخول. يبقى الترشيح متوقفًا.")
        };
        StartupSwitch.OnContent = L("On", "تشغيل"); StartupSwitch.OffContent = L("Off", "إيقاف");
        AutomationProperties.SetName(StartupSwitch, (string)StartupCard.Header);
        bool previous = _applying; _applying = true;
        StartupSwitch.IsOn = _startup == StartupState.On;
        _applying = previous;
        StartupSwitch.IsEnabled = !_startupBusy && _startup != StartupState.BlockedByPolicy;
    }

    // Task Manager or Windows Settings can change it while Sukut is open.
    private async void RefreshStartup()
    {
        if (_startupBusy || Engine.HostExecutable() is not string host) return;
        try { _startup = await WindowsStartup.Get(host); }
        catch (Exception) { return; }
        if (!_quitting && !_startupBusy) RenderStartup();
    }

    private async void Startup_Toggled(object sender, RoutedEventArgs args)
    {
        if (_applying || _startupBusy || _quitting || StartupSwitch.IsOn == (_startup == StartupState.On)) return;
        if (Engine.HostExecutable() is not string host) { RenderStartup(); return; }
        _startupBusy = true;
        StartupSwitch.IsEnabled = false;
        try
        {
            _startup = await WindowsStartup.Set(host, StartupSwitch.IsOn);
            if (_startup == StartupState.BlockedByUser)
                await Windows.System.Launcher.LaunchUriAsync(new Uri("ms-settings:startupapps"));
        }
        catch (Exception) { Error(L("Couldn’t change the startup setting.", "تعذّر تغيير إعداد بدء التشغيل.")); }
        finally { _startupBusy = false; if (!_quitting) RenderStartup(); }
    }
}
