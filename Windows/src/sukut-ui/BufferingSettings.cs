using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Sukut;

public sealed partial class ShellView
{
    private long _recoveryUntil, _recoverySession = -1, _pausedSince;
    private long _lastFallbacks, _lastRecoveries, _lastBypasses, _lastCovered;
    private readonly Queue<long> _overloadEvents = new();
    private bool _overloadTipOpen, _overloadTipDismissed, _overloadDetected;

    private void RenderBufferingSettings()
    {
        _preferences.Buffering = Math.Clamp(_preferences.Buffering, 0, 4);
        if (PerformanceLabel != null)
        {
            bool smart = _preferences.Buffering == 3;
            PerformanceLabel.Text = smart ? L("Smart mode","الوضع الذكي") : L("Performance","الأداء");
            var palette = (ResourceDictionary)Application.Current.Resources.ThemeDictionaries[_accessibility.HighContrast ? "HighContrast" : Dark ? "Default" : "Light"];
            PerformanceLabel.Foreground = smart ? (Microsoft.UI.Xaml.Media.Brush)palette["Spectrum"] : PhoneBrush("ModeOffText");
            BrainIcon.Opacity = smart ? 1 : .55;
            string help=L("About engine performance","شرح إعدادات الأداء");
            AutomationProperties.SetName(PerformanceHelp,help);
            ToolTipService.SetToolTip(PerformanceHelp,help);
            AutomationProperties.SetName(PerformanceButton,L("Engine performance","أداء المحرّك"));
            ToolTipService.SetToolTip(PerformanceButton,L("Engine performance","أداء المحرّك"));
        }
        SetupBuffering?.Render(Arabic, _preferences.Buffering, _preferences.ManualBuffer,_preferences.CpuSavings);
        RenderEngineRow();

    }

    private async void Buffering_Committed(object? sender, EventArgs args)
    {
        if (_applying || _command || sender is not BufferingControl control) return;
        int previous = _preferences.Buffering, level = control.Level;
        int last = _preferences.ManualBuffer, previousCpu=_preferences.CpuSavings;
        _preferences.CpuSavings=control.CpuSavings;
        _preferences.ManualBuffer = control.ManualLevel;
        if (previous == level && previousCpu==control.CpuSavings) { if (last != control.ManualLevel) Save(); return; }
        _preferences.Buffering = level;
        if (_mode != 0 && !await ChangeMode(_mode, true))
        {
            string failure = _rawError;
            _preferences.Buffering = previous;
            _preferences.ManualBuffer = last;
            _preferences.CpuSavings=previousCpu;
            // Restore the previous route/profile after a failed reconfiguration.
            await ChangeMode(_mode, true);
            Error(failure);
        }
        else
        {
            Save();
            _overloadEvents.Clear(); _overloadTipOpen = false; _overloadTipDismissed = false;
        }
        RenderBufferingSettings();
        RenderOverloadTip();
    }

    private void ObserveRecovery(EngineState state)
    {
        if (state.State != 1 || state.Session != _recoverySession)
        {
            _recoverySession = state.Session;
            _lastFallbacks = _lastRecoveries = _lastBypasses = _lastCovered = 0;
            _recoveryUntil = 0; _overloadEvents.Clear();
            _pausedSince = 0;
            _overloadTipOpen = _overloadTipDismissed = _overloadDetected = false;
        }
        if (state.State == 1)
        {
            long now = Environment.TickCount64;
            if (state.Paused == 0) _pausedSince = 0;
            else if (_pausedSince == 0) _pausedSince = now;
            long fallbacks = Math.Max(0, state.Fallbacks - _lastFallbacks);
            long covered = Math.Max(0, state.CoveredOverruns - _lastCovered);
            // Counters survive a short recovery between GUI snapshots. Keep
            // its indication visible for two seconds without increasing polling.
            if (state.Paused != 0 || fallbacks > 0 || state.Recoveries > _lastRecoveries || state.Bypasses > _lastBypasses)
                _recoveryUntil = now + 2000;
            while (_overloadEvents.TryPeek(out long time) && now - time > 30000) _overloadEvents.Dequeue();
            // Three actual fallbacks in 30 seconds, or 5 seconds paused,
            // indicate pressure. Covered spikes alone do not trigger the tip.
            // Successfully buffered spikes are diagnostics, not audible overload.
            int events = (int)Math.Min(6, Math.Min(fallbacks, 3) * 2);
            for (int i = 0; i < events && _overloadEvents.Count < 12; ++i) _overloadEvents.Enqueue(now);
            if ((_overloadEvents.Count >= 6 || _pausedSince != 0 && now - _pausedSince >= 5000) && !_overloadTipDismissed) _overloadDetected = true;
            _lastFallbacks = state.Fallbacks; _lastRecoveries = state.Recoveries;
            _lastBypasses = state.Bypasses; _lastCovered = state.CoveredOverruns;
        }
        RenderOverloadTip();
    }

    private void RenderOverloadTip()
    {
        if (OverloadTip == null) return;
        OverloadTip.Title = L("Audio needs more headroom", "الصوت يحتاج إلى هامش أكبر");
        OverloadTip.Message = _preferences.Buffering is 0 or 1 or 4
            ? L("Audio still needs more headroom after automatic restarts. Try more Audio buffering for steadier playback; it adds some delay.", "ما زال الصوت يحتاج إلى هامش أكبر بعد محاولات إعادة التشغيل. جرّب زيادة التخزين المؤقت لتشغيل أثبت، مع زيادة بسيطة في التأخير.")
            : _preferences.Buffering==2 && _preferences.CpuSavings==0
            ? L("Buffering is already at Maximum. Try Light CPU saving.", "التخزين المؤقت عند أقصى مستوى. جرّب التوفير الخفيف للمعالج.")
            : L("Try closing demanding apps or restarting audio.", "جرّب إغلاق التطبيقات الثقيلة أو إعادة تشغيل الصوت.");
        BufferTipButton.Content = L("Buffering settings", "إعدادات التخزين المؤقت");
        RestartOverloadButton.Content = L("Restart audio", "إعادة تشغيل الصوت");
        BufferTipButton.Visibility = Visibility.Visible;
        bool open = _overloadTipOpen;
        OverloadTip.Visibility = open ? Visibility.Visible : Visibility.Collapsed;
        OverloadTip.IsOpen = open;
    }

    private void OverloadTip_Closed(InfoBar sender, InfoBarClosedEventArgs args)
    {
        // Only a user's close suppresses subsequent tips for this session.
        if (args.Reason == InfoBarCloseReason.CloseButton) _overloadTipDismissed = true;
        _overloadTipOpen = false;
        sender.Visibility = Visibility.Collapsed;
    }

    private void OpenBufferingSettings_Click(object sender, RoutedEventArgs args)
    {
        Performance_Click(sender,args);
    }
}
