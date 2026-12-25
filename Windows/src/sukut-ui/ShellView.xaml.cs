using System.Text.Json;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media.Imaging;
using Microsoft.UI.Windowing;
using Windows.System;

namespace Sukut;

public sealed partial class ShellView : UserControl
{
    private readonly Window _window;
    private AppWindow AppWindow => _window.AppWindow;
    public ShellState View { get; } = new();
    private readonly Engine _engine = new();
    private readonly DispatcherTimer _poll = new();
    private readonly string _root, _settingsFile;
    private readonly SettingsStore _settings;
    private HostLink _host = null!;
    private UiPreferences _preferences = new();
    private List<Endpoint> _endpoints = [], _outputs = [], _sources = [], _captures = [];
    private List<SourceApp> _apps = [];
    private readonly SourceAppIcons _sourceAppIcons = new();
    private EngineState? _state;
    private bool _applying = true, _command, _initialized, _polling, _visible = true, _allowExit, _loaded, _quitting;
    private bool? _controlsEnabled, _modesEnabled;
    private int _mode, _page;
    private readonly Stack<int> _pageHistory = new();
    private string _status = "Preparing", _statusText = "", _rawError = "";
    private bool _errorOpen;
    private bool _appearanceQueued, _inUse = true;
    private readonly HostSettingsRevision _hostSettings = new();
    private bool Arabic => _preferences.Language == "ar";
    private string L(string en, string ar) => Arabic ? ar : en;
    private bool Minimized => AppWindow.Presenter is OverlappedPresenter { State: OverlappedPresenterState.Minimized };
    private bool UsingSukutCable => _sources.Exists(x => x.Id == _preferences.Source && x.SukutCableAdapter.Length > 0);
    private bool CableReady
    {
        get
        {
            var source = _sources.Find(x => x.Id == _preferences.Source);
            var capture = _captures.Find(x => x.Id == _preferences.Capture);
            return source != null && capture != null &&
                string.Equals(source.SukutCableAdapter, capture.SukutCableAdapter, StringComparison.OrdinalIgnoreCase);
        }
    }
    private Endpoint? SelectedOutput => _outputs.Find(x => x.Id == _preferences.Output);
    private bool ModeSetupReady => CableReady && OutputReady;
    private bool OutputReady => SelectedOutput != null;

    public static AudioModePreset GetModePreset(int mode) => AudioModePreset.ForMode(mode);

    public ShellView(Window owner)
    {
        App.DiagnosticStage = "shell constructor";
        _window = owner;
        _root = AppLocations.DataRoot;
        _settingsFile = Path.Combine(_root, "runtime", "sukut-ui.json");
        try { if (File.Exists(_settingsFile)) _preferences = JsonSerializer.Deserialize(File.ReadAllBytes(_settingsFile), SukutJsonContext.Default.UiPreferences) ?? new(); }
        catch { }
        MigrateLegacyRoute();
        int previousBackground = _preferences.OptimizedBackgroundDb;
        _preferences = _preferences.Copy();
        _selectedMode = _preferences.PreferredMode;
        _settings = new SettingsStore(_settingsFile);
        _settings.Failed += error => DispatcherQueue.TryEnqueue(() => Error(error.Message));
        InitializeComponent();
        _tintTimer.Tick+=(_,_)=>SaveAppearance();
        _window.Activated += (_,e)=> { if(e.WindowActivationState==WindowActivationState.Deactivated)_mixClicks.ResetClicks(); };
        _restartTimer.Tick += async (_, _) => await RunAutomaticRestart();
        if (previousBackground != _preferences.OptimizedBackgroundDb) Save();
    }

    internal void InitializeWindow()
    {
        App.DiagnosticStage = "window sizing and tray";
        _window.ExtendsContentIntoTitleBar = true;
        _window.SetTitleBar(AppTitleBar);
        // Give high contrast a system backdrop before the first page loads.
        if (new Windows.UI.ViewManagement.AccessibilitySettings().HighContrast)
            Root.Background = (Microsoft.UI.Xaml.Media.Brush)Application.Current.Resources["ApplicationPageBackgroundThemeBrush"];
        WindowSizing.Initialize(_window,1);
        _windowModeIcons=new WindowModeIcons(WinRT.Interop.WindowNative.GetWindowHandle(_window));
        var (mark, color) = AppIcons.Load();
        ApplyAppIcon(mark, color);
        // The tray icon and flyout live in the native host (Sukut.exe).
        _host = new HostLink(_window, ShowWindow, () => _ = CloseWindow(), UpdateLifecycle);
        // Closing ends this window process entirely, so no GUI stays in memory.
        // With "Keep running in system tray" the host keeps filtering; without
        // it, Sukut exits and restores the original audio routes.
        AppWindow.Closing += (sender, args) =>
        {
            if (_allowExit) return;
            args.Cancel = true;
            if (_quitting) return;
            DispatcherQueue.TryEnqueue(async () =>
            {
                if (_filePage != null && !await _filePage.MayClose()) return;
                if (_preferences.CloseToTray) _ = CloseWindow(); else _ = Quit();
            });
        };
        AppWindow.Changed += (_, _) => UpdateLifecycle();
        _window.Activated += (_, args) => { bool used = args.WindowActivationState != WindowActivationState.Deactivated; if (used && !_inUse) StirWaves(); _inUse = used; UpdateWave(); };
        _window.Activated += (_, args) => { if (args.WindowActivationState != WindowActivationState.Deactivated && HomePanel != null && _page == 0) _ = RefreshRoutingChoices(includeApps: true); };
        Root.ActualThemeChanged += (_, _) => {LocalizeNavigation();UpdateLifecycle();ApplySurfaceColors();RefreshHomeAppearance(refreshIcons:true);if(SettingsPanel!=null)RenderPreferencePages();};
        _poll.Tick += async (_, _) => await Poll();
        ApplyLanguageAndTheme();
        App.DiagnosticStage = "shell constructed";
        _applying = false;
        Root.Loaded += async (_, _) =>
        {
            if (_loaded) return;
            _loaded = true;
            App.DiagnosticStage = "root loaded";
            ApplyLanguageAndTheme();
            if (_preferences.SetupCompleted) Navigate(0); else ShowSetup();
#if SUKUT_TIMING
            if (WaveBench.On) { await RunWaveBench(); return; }
#endif
            App.DiagnosticStage = "engine initializing";
            try
            {
                await _engine.Initialize(_root, AppLocations.ResourceRoot, _host.Handle);
                await _engine.SetAmplification(Math.Clamp(_preferences.AmplificationDb, 0, 20));
                // The host may already be filtering (started from the tray).
                var first = await _engine.Read();
                if (first.Mode is >= 0 and <= 3) { _mode = first.Mode; SyncModeSelection(); }
                _setupEngineReady = true;
                UpdatePoll();
                await Poll();
                // Populate the current route once the engine answers.
                if (HomePanel != null) _ = RefreshRoutingChoices(includeApps: true);
                App.DiagnosticStage = "ready";
                if (_preferences.SetupCompleted) await WelcomeToUpdate();
            }
            catch (Exception error) { Error(error.Message); }
        };
    }

    private void MigrateLegacyRoute()
    {
        if (!string.IsNullOrEmpty(_preferences.Output)) return;
        string path = Path.Combine(_root, "docs", "steps", "step-08", "evidence", "ui-settings.ini");
        if (!File.Exists(path)) return;
        foreach (string line in File.ReadLines(path))
        {
            int equals = line.IndexOf('='); if (equals < 0) continue;
            string key = line[..equals], value = line[(equals + 1)..];
            if (key == "physical_render_id") _preferences.Output = value;
            else if (key == "source_render_id") _preferences.Source = value;
            else if (key == "capture_id") _preferences.Capture = value;
        }
    }

    private void Save() => _settings.Schedule(_preferences);
    private async Task<bool> SaveNow()
    {
        try { await _settings.Flush(_preferences); return true; }
        catch (Exception error) { Error(error.Message); return false; }
    }

    private void ApplyAppIcon(string mark, string color)
    {
        string path = AppIcons.IconPath(mark, color);
        TitleMark.Child=AppIcons.Preview(mark,color,28);
        AppWindow.SetIcon(path);
        _windowModeIcons?.Refresh();
    }

    private void RenderAppIcons()
    {
        AppIconHeading.Text = L("App icon", "أيقونة التطبيق");
        AppIconNote.Text = AppLocations.IsPackaged
            ? L("Changes the window icon. Windows uses the Store icon for pinned and grouped taskbar buttons.",
                "تتغيّر أيقونة النافذة. يستخدم ويندوز أيقونة المتجر للأزرار المثبّتة والمجمّعة في شريط المهام.")
            : L("Changes the window icon. The tray keeps the س icon.", "تتغيّر أيقونة النافذة. تبقى أيقونة س في منطقة الإشعارات.");
        var (mark,color)=AppIcons.Load();
        CurrentIcon.Child=AppIcons.Preview(mark,color,58);
        ChangeIcon.Content=L("Customize","تخصيص");
    }

    private void ApplyLanguageAndTheme()
    {
        Root.Language = Arabic ? "ar" : "en";
        Root.FlowDirection = Arabic ? FlowDirection.RightToLeft : FlowDirection.LeftToRight;
        FontFamily = (Microsoft.UI.Xaml.Media.FontFamily)Application.Current.Resources[Arabic ? "SukutArabicFontFamily" : "ContentControlThemeFontFamily"];
        RequestedTheme = _preferences.Theme == "dark" ? ElementTheme.Dark : _preferences.Theme == "light" ? ElementTheme.Light : ElementTheme.Default;
        AppWindow.TitleBar.PreferredTheme = RequestedTheme == ElementTheme.Dark ? TitleBarTheme.Dark : RequestedTheme == ElementTheme.Light ? TitleBarTheme.Light : TitleBarTheme.UseDefaultAppMode;
        ApplySurfaceColors();
        LocalizeNavigation();
        if (HomePanel != null) { ApplyHomeTypography(); RenderHome(); }
        if (SettingsPanel != null) RenderSettings();
        if (AboutPanel != null) RenderAbout();
        _filePage?.Render();
        if (SetupPanel != null) ApplySetupLanguage();
        RenderStatus(); RenderError();
        ApplyDensity(); UpdateDesktopChrome();
        QueueTypography();
    }

    private void HomePanel_Loaded(object sender, RoutedEventArgs args)
    {
        FitPageViewport(); ApplySurfaceColors(); ApplyHomeTypography(); AttachMixClicks();
        if (_apps.Count == 0) _apps.Add(new SourceApp { Name = L("All system audio", "صوت النظام بالكامل") });
        RenderHome(); RenderStatus(); RenderError(); QueueTypography();
        _ = RefreshRoutingChoices(includeApps: true);
    }
    private void SettingsPanel_Loaded(object sender, RoutedEventArgs args)
    {
        FitPageViewport(); RenderSettings();
        QueueTypography();
    }
    private void AboutPanel_Loaded(object sender, RoutedEventArgs args) { RenderAbout(); if (_page == 2) StartBrand(); QueueTypography(); }
    private void SettingsPanel_ViewChanged(object? sender, ScrollViewerViewChangedEventArgs args) => UpdateBrandInView();
    private void AboutPanel_Unloaded(object sender, RoutedEventArgs args) => StopBrand();

    private void RenderHome()
    {
        if (HomePanel == null) return;
        
        RenderOverloadTip();
        HomeTitle.Text = L("Audio","الصوت");
        OutputLabel.Text = L("Output device", "جهاز الإخراج");
        PlaybackHeading.Text = L("Playback", "التشغيل");
        OutputSourceAppTitle.Text = L("Audio source", "مصدر الصوت");
        string modeHelp = L("Audio modes and buffering help", "شرح أوضاع الصوت والتخزين المؤقت");
        AutomationProperties.SetName(ModeHelpButton, modeHelp); ToolTipService.SetToolTip(ModeHelpButton, modeHelp);
        ModeHeading.Text = L("Audio mode", "وضع الصوت");
        HalalLabel.Text = L("Music Filter", "مرشّح الموسيقى");
        OptimizedLabel.Text = L("Custom Mix", "مزج مخصّص");
        StrictLabel.Text = L("Strict", "صارم");
        HalalDescription.Text=L("Remove music, keep speech","إزالة الموسيقى وإبقاء الكلام");
        OptimizedDescription.Text=L("Adjust background sounds","ضبط مستوى أصوات الخلفية");
        StrictDescription.Text=L("Isolate speech only","عزل الكلام فقط");
        AutomationProperties.SetName(HalalCard, HalalLabel.Text); AutomationProperties.SetName(OptimizedCard, OptimizedLabel.Text);
        AutomationProperties.SetName(StrictCard, StrictLabel.Text);
        bool previous = _applying; _applying = true;
        RenderSourceAppChoices();
        ModeChoices.SelectedIndex = _selectedMode-1;
        RenderBufferingSettings();
        RenderModeDetails(_selectedMode);
        RenderEngineRow();
        _applying = previous;
        SetEnabled(true);
    }

    private void RenderModeDetails(int mode)
    {
        if (OptimizedBackgroundPanel == null) return;
        var preset = AudioModePreset.ForMode(mode, _preferences.OptimizedBackgroundDb,_preferences.AdvancedOptimized,_preferences.AdvancedVoiceDb,_preferences.AdvancedMusicDb,_preferences.AdvancedBackgroundDb);
        string Gain(float db, bool muted) => muted ? L("Muted", "مكتوم") : (db > 0 ? "+" : "") + db.ToString("0", System.Globalization.CultureInfo.InvariantCulture) + " dB";
        OptimizedBackgroundPanel.Visibility = mode == 2 && !_preferences.AdvancedOptimized ? Visibility.Visible : Visibility.Collapsed;
        OptimizedBackgroundHeading.Text = L("Background level", "مستوى الخلفية");

        AutomationProperties.SetName(OptimizedBackgroundSlider, OptimizedBackgroundHeading.Text);
        bool applying = _applying; _applying = true;
        if (!OptimizedBackgroundSlider.IsInteracting) OptimizedBackgroundSlider.Value = Math.Clamp(_preferences.OptimizedBackgroundDb, -20, 10);
        OptimizedBackgroundValue.Text = Gain((float)OptimizedBackgroundSlider.Value, false);
        ValueWidth.Reserve(OptimizedBackgroundValue,Arabic,"-20 dB","+10 dB",Gain(-20,false),Gain(10,false));
        RenderAdvancedMix(mode);
        _applying = applying;
    }

    private void RenderSettings()
    {
        if (SettingsPanel == null) return;
        bool previous = _applying; _applying = true;
        RenderPreferencePages();
        SettingsHeading.Text = L("Settings", "الإعدادات");
        AppSectionTitle.Text=L("Application","التطبيق");
        GeneralSettingsHeading.Text = L("Language and theme", "اللغة والسمات"); AudioSettingsHeading.Text = L("Audio", "الصوت"); HelpSettingsHeading.Text = L("Shortcuts", "اختصارات");
        RenderAmplification();
        RenderVolumeTools();
        LanguageCard.Header = L("Language", "اللغة"); ThemeCard.Header = L("App theme", "المظهر");
        RenderSizeChoice();
        RenderStartup(); RefreshStartup();
        TrayCard.Header = L("Close to tray", "الإغلاق إلى منطقة الإشعارات");
        TrayCard.Description = L("Keep filtering when the window closes.", "استمر في الترشيح بعد إغلاق النافذة.");
        if (_page == 4) RenderAppIcons();
        SetupCard.Header = L("Setup guide", "دليل الإعداد"); RunSetupLabel.Text = L("Open guide", "فتح الدليل");
        AutomationProperties.SetName(RunSetupButton, RunSetupLabel.Text);
        LanguageChoice.SelectedIndex = Arabic ? 1 : 0;
        SystemTheme.Content = L("System", "النظام"); LightTheme.Content = L("Light", "فاتح"); DarkTheme.Content = L("Dark", "داكن");

        ThemeChoice.SelectedIndex = _preferences.Theme == "light" ? 1 : _preferences.Theme == "dark" ? 2 : 0;
        TraySwitch.IsOn = _preferences.CloseToTray; TraySwitch.OnContent = L("On", "تشغيل"); TraySwitch.OffContent = L("Off", "إيقاف");
        AdvancedHeader.Text = L("Advanced audio routing", "توجيه الصوت المتقدم");
        AutomationProperties.SetName(AdvancedSection, AdvancedHeader.Text);
        InputCard.Text = L("Virtual input", "الإدخال الافتراضي"); CaptureCard.Text = L("Audio capture", "التقاط الصوت");
        RefreshLabel.Text = L("Refresh devices", "تحديث الأجهزة");
        RenderBufferingSettings();
        InputChoice.ItemsSource = _sources; InputChoice.SelectedItem = _sources.Find(x => x.Id == _preferences.Source);
        CaptureChoice.ItemsSource = _captures; CaptureChoice.SelectedItem = _captures.Find(x => x.Id == _preferences.Capture);
        AutomationProperties.SetName(LanguageChoice, (string)LanguageCard.Header); AutomationProperties.SetName(ThemeChoice, (string)ThemeCard.Header);
        AutomationProperties.SetName(TraySwitch, (string)TrayCard.Header);
        AutomationProperties.SetName(InputChoice, InputCard.Text); AutomationProperties.SetName(CaptureChoice, CaptureCard.Text);
        _applying = previous;
        SetEnabled(true);
    }

    private void RenderAbout()
    {
        if (AboutPanel == null) return;
        AboutHeading.Text = L("About", "حول");
        AboutVersion.Text = ReleaseVersion;
        DevelopedLabel.Text = L("Developed by", "تطوير"); FontCredit.Text = L("IBM Plex Sans Arabic · Readex Pro · Handjet · SIL OFL", "IBM Plex Sans Arabic · Readex Pro · Handjet · رخصة SIL OFL");
        RenderChangelog();
    }

    // Native desktop navigation; setup temporarily owns the full window.
    private string PageName(int page) => page switch
    {
        1 => L("Settings", "الإعدادات"), 2 => L("What’s new", "ما الجديد؟"),
        3 => L("Phone", "الهاتف"), 4 => L("Appearance", "المظهر"),
        5 => L("Help", "المساعدة"), 6 => L("Filter a file", "ترشيح ملف"), _ => L("Audio", "الصوت")
    };

    private void LocalizeNavigation()
    {
        void Name(FrameworkElement button, string text) { AutomationProperties.SetName(button, text); ToolTipService.SetToolTip(button, text); }
        Name(PageBackButton, L("Back", "رجوع"));
        ProductName.Text=L("Sukut","سُكوت");
        var links=NavigationLinks;
        for(int i=0;i<links.Length;i++)
        {
            var link=links[i];
            var caption=PageName(i);
            ((TextBlock)((Grid)link.Content).Children[1]).Text=caption;
            Name(link,caption);
            bool active=i==_page;
            var accent=Ink(ModeRgb(1,Dark));
            if (_accessibility.HighContrast)
            {
                link.ClearValue(Control.ForegroundProperty);
                link.ClearValue(Control.BackgroundProperty);
            }
            else
            {
                link.Foreground=active ? accent : Ink(Dark?0xb5bac4u:0x505660u);
                link.Background=Ink(ModeRgb(1,Dark),active ? (byte)25 : (byte)0);
            }
            link.BorderThickness=new Thickness(active ? 3 : 0,0,0,0);
            AutomationProperties.SetItemStatus(link,active ? L("Selected","محدّد") : "");
        }
        PageTitle.Text = PageName(_page);
    }

    private void Navigate(int page, bool remember = true)
    {
        PageClock.Begin(page);
        bool animate=_loaded && page!=_page;
        if (remember && _loaded && page != _page) _pageHistory.Push(_page);
        if (page != 2) StopBrand();
        bool previous = _applying; _applying = true;
        if (page != 0) StopWave();
        _page = page;
        bool built = ShowPages(page);
        ShowFilePage(page == 6);
        SubPageHeader.Visibility = page == 0 ? Visibility.Collapsed : Visibility.Visible;
        // Phone has one Back command in its fixed footer, with setup-step semantics. "Filter a file" is reached from the side menu only.
        PageBackButton.Visibility = page is 3 or 6 ? Visibility.Collapsed : Visibility.Visible;
        SubPageHeader.ColumnSpacing = page is 3 or 6 ? 0 : 10;
        FitPageViewport();
        LocalizeNavigation();
        if (SettingsPanel != null && page is 1 or 2 or 4 or 5)
        {
            RenderSettings();
            SettingsPanel.ChangeView(null,0,null,true);
            if(page==2) DispatcherQueue.TryEnqueue(StartBrand);
        }
        // Pages keep their shape. Only what was just made has to be fitted to the chosen size.
        if (built) ApplyDensity(); else if (page is not (0 or 6)) ApplyDensity(page == 3 ? PhonePanel : SettingsPanel);
        _applying = previous;
        if(animate) AnimatePageContent(PageHost);
        PageClock.Built();
        // Keep keyboard focus useful after a page swap: Back on sub-pages.
        if (page is 1 or 2 or 4 or 5 && _loaded) DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () => PageBackButton.Focus(FocusState.Programmatic));
    }

    private void GoBack()
    {
        if (_setupVisible || _quitting) return;
        if (_page == 3 && _phoneTask != PhoneTask.Choices) { PhoneGoBack(); return; }
        if (_pageHistory.TryPop(out int previous)) Navigate(previous, remember: false);
        else if (_page != 0) Navigate(0, remember: false);
    }
    private void PageBack_Click(object sender, RoutedEventArgs args) => GoBack();

    private void DesktopBack_Invoked(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args)
    {
        if (_setupVisible || _quitting || _page == 0 || _modeHelpOpen) return;
        if (Root.XamlRoot != null && Microsoft.UI.Xaml.Media.VisualTreeHelper.GetOpenPopupsForXamlRoot(Root.XamlRoot).Any(popup => popup.Child is not ToolTip)) return;
        args.Handled = true;
        GoBack();
    }

    private void SetEnabled(bool force = false)
    {
        bool enabled = _initialized && !_command && (_state?.Busy ?? 0) == 0 && (_state?.HostCommand ?? 0) == 0;
        if (force || _controlsEnabled != enabled)
        {
            _controlsEnabled = enabled;
            if (OutputPicker != null) OutputPicker.IsEnabled = enabled;
            if(PowerButton!=null)PowerButton.IsEnabled=enabled;
            if (SourcePicker != null) SourcePicker.IsEnabled = enabled;
            if (InputChoice != null) InputChoice.IsEnabled = enabled;
            if (CaptureChoice != null) CaptureChoice.IsEnabled = enabled;
            if (RefreshButton != null) RefreshButton.IsEnabled = enabled;
            if (PerformanceButton != null) PerformanceButton.IsEnabled = enabled;
            if (SetupBuffering != null) SetupBuffering.IsEnabled = enabled;
            if (AmplificationSlider != null) AmplificationSlider.IsEnabled = enabled;
            if (GainSwitch != null) GainSwitch.IsEnabled = enabled && !_gainBusy;
        }
        bool modesEnabled = enabled;
        if (RestartErrorButton != null) RestartErrorButton.IsEnabled = enabled && _mode != 0;
        if (RestartOverloadButton != null) RestartOverloadButton.IsEnabled = enabled && _mode != 0;
        if (OptimizedBackgroundSlider != null) OptimizedBackgroundSlider.IsEnabled = enabled;
        foreach(var slider in _advancedSliders) slider.IsEnabled = enabled;
        if (force || _modesEnabled != modesEnabled)
        {
            _modesEnabled = modesEnabled;
            if (ModeChoices != null) ModeChoices.IsEnabled = modesEnabled;
        }
    }

    private string StatusText() => _status switch
    {
        // Standby (nothing playing) is not shown: Sukut stays On. Setup explains it once.
        "Active" => L("On", "يعمل"),
        "Preparing" => _command ? L("Starting…", "جارٍ التشغيل…") : L("Preparing", "جارٍ التجهيز"),
        "Reconnecting" => L($"Reconnecting {Math.Min(3, _audioRestart.Attempts + (_automaticRestarting ? 0 : 1))}/3", $"إعادة الاتصال {Math.Min(3, _audioRestart.Attempts + (_automaticRestarting ? 0 : 1))}/3"),
        "Recovering" => _state?.Paused != 0 ? L("Recovering", "جارٍ الاستعادة") : L("Recently recovered", "استُعيد الصوت مؤخرًا"), "Attention" => L("Attention", "تنبيه"), _ => L("Off", "متوقف")
    };
    private void Status(string state)
    {
        string previous = _status; _status = state;
        string text = StatusText();
        if (previous == state && _statusText == text) return;
        RenderStatus();
    }
    private void RenderStatus()
    {
        _statusText = StatusText();
        if (StatusLabel != null) StatusLabel.Text = _statusText;
        RefreshHomeAppearance();
    }

    private string ErrorText(string raw) => !Arabic ? raw : raw switch
    {
        "close the CleanWave preview before starting Sukut" => "أغلق نافذة CleanWave قبل تشغيل سُكوت.",
        "selected source app is no longer running" => "التطبيق المصدر لم يعد يعمل.",
        "reopen the source app to restore its audio route" => "أعد فتح التطبيق المصدر لاستعادة مسار صوته.",
        "bridge is still stopping" => "جارٍ إيقاف الصوت، انتظر قليلًا.", "audio engine is preparing" => "جارٍ تجهيز محرك الصوت.",
        "audio route is still switching" => "جارٍ تبديل مسار الصوت.", _ => raw
    };
    private void Error(string message)
    {
        if (_rawError == message) return;
        _rawError = message; _errorOpen = true;
        if (!_setupVisible && _page != 0) Navigate(0);
        RenderError(); Status("Attention");
    }
    private void RenderError()
    {
        if (RestartErrorButton != null) RestartErrorButton.Content = L("Restart audio", "إعادة تشغيل الصوت");
        foreach (var bar in new[] { ErrorBar, SetupErrorBar })
            if (bar != null) { bar.Title = L("Attention", "تنبيه"); bar.Message = ErrorText(_rawError); bar.Visibility = _errorOpen ? Visibility.Visible : Visibility.Collapsed; bar.IsOpen = _errorOpen; }
    }
    private void ErrorBar_Closed(InfoBar sender, InfoBarClosedEventArgs args) { _errorOpen = false; sender.Visibility = Visibility.Collapsed; }

    private async Task Poll(bool force = false)
    {
        if (_polling || _command || _quitting || !force && !_visible && _mode == 0) return;
        _polling = true;
        try
        {
            _state = await _engine.Read();
            if (_quitting) return;
            // A mode chosen from the tray flyout while this window is open.
            if (!_command && _state.HostCommand == 0 && _state.Mode is >= 0 and <= 3 && _state.Mode != _mode)
            {
                _mode = _state.Mode; CancelAutomaticRestart(); SyncModeSelection();
            }
            _initialized = _state.Initialized != 0; _setupScanned = _state.Busy == 0;
            if (!_command && _hostSettings.TryAdopt(_state, _preferences))
            {
                CancelAutomaticRestart();
                Save();
                RenderEngineRow(); RenderBufferingSettings(); RenderSourceAppChoices(); RenderModeDetails(_selectedMode);
            }
            UpdateEndpoints(_state); SetEnabled();
            // The host owns a device/tray switch even while the window is open.
            // Do not launch a competing recovery while that command is running.
            if (_state.HostCommand != 0) { Status("Preparing"); return; }
            ObserveRecovery(_state);
            if (_state.Error == "selected source app is no longer running" && _state.Busy == 0 && _state.State == 0 && _state.PipelineActive == 0)
            {
                // Closing the chosen source ends that session, not Sukut.
                // Do not silently start filtering other apps. The next explicit
                // mode click can use All system audio, or another app under Playback.
                if (_preferences.SourcePid != 0 || _mode != 0)
                {
                    CancelAutomaticRestart(); _preferences.SourcePid = 0;
                    Save();
                    // Apply normal OFF too, so the selected physical output
                    // remains the playback device after the source disappears.
                    await ChangeMode(0, force: true);
                    if (SettingsPanel != null) RenderSettings();
                }
                Error(L("Source app closed. Select a mode for all system audio, or choose a different audio source under Playback.", "أُغلق التطبيق المصدر. اختر وضعًا لصوت النظام بالكامل، أو اختر مصدرًا آخر ضمن التشغيل."));
            }
            else if (!string.IsNullOrWhiteSpace(_state.Error)) AudioFault(_state.Error);
            else if (_mode != 0 && _state.Busy == 0 && (_state.State != 1 || _state.PipelineActive == 0 || _state.ControllerAgeMs > 5000))
                AudioFault(L("Audio stopped responding. Restart the audio bridge.", "توقف الصوت عن الاستجابة. أعد تشغيل جسر الصوت."));
            else if (_mode != 0 && _overloadDetected && !_overloadTipDismissed)
                AudioFault(L("Repeated processing overload detected.", "رُصد ضغط متكرر على معالجة الصوت."), overload: true);
            else
            {
                if (_state.State == 1 && _state.PipelineActive != 0 && _state.Busy == 0 && _state.Paused == 0)
                {
                    _audioRestart.Healthy(Environment.TickCount64); CancelAutomaticRestart(reset: false);
                }
                Status(_automaticRestarting || _audioRestart.Pending ? "Reconnecting" : _state.Busy != 0 || !_initialized ? "Preparing" : _state.State == 2 ? "Attention" : _state.State == 1 ? _state.Paused != 0 || Environment.TickCount64 < _recoveryUntil ? "Recovering" : "Active" : "Off");
            }
            if (SetupPanel != null) UpdateSetupState();
        }
        catch (Exception error) { AudioFault(error.Message); }
        finally { _polling = false; UpdatePoll(); }
    }

    private void UpdateEndpoints(EngineState state)
    {
        if (state.EndpointsVersion < _lastEndpointVersion) return;
        _lastEndpointVersion = state.EndpointsVersion;
        bool same = _endpoints.Count == state.Endpoints.Count;
        for (int index = 0; same && index < _endpoints.Count; index++)
        {
            var a = _endpoints[index]; var b = state.Endpoints[index];
            same = a.Id == b.Id && a.Name == b.Name && a.Flow == b.Flow && a.Virtual == b.Virtual
                && a.DefaultMultimedia == b.DefaultMultimedia && a.SukutCableAdapter == b.SukutCableAdapter;
        }
        if (same) return;
        _endpoints = state.Endpoints; _outputs = []; _sources = []; _captures = [];
        foreach (var endpoint in _endpoints)
            if (endpoint.Flow == 1 && endpoint.Virtual == 0) _outputs.Add(endpoint);
            else if (endpoint.Flow == 1 && endpoint.Virtual != 0) _sources.Add(endpoint);
            else if (endpoint.Flow == 0 && endpoint.Virtual != 0) _captures.Add(endpoint);
        var output = _outputs.Find(x => x.Id == _preferences.Output)
            ?? _outputs.Find(x => x.Id == state.Output)
            ?? _outputs.Find(x => x.DefaultMultimedia != 0)
            ?? _outputs.FirstOrDefault();
        bool Matches(Endpoint sourceEndpoint, Endpoint captureEndpoint) =>
            string.Equals(sourceEndpoint.SukutCableAdapter, captureEndpoint.SukutCableAdapter, StringComparison.OrdinalIgnoreCase);
        var usableSources = _sources.Where(x => _captures.Exists(y => Matches(x, y))).ToList();
        var source = usableSources.Find(x => x.Id == _preferences.Source)
            ?? usableSources.Find(x => x.Id == state.Source)
            ?? usableSources.Find(x => x.SukutCableAdapter.Length > 0)
            ?? usableSources.Find(x => x.Name.StartsWith("CABLE Input", StringComparison.OrdinalIgnoreCase))
            ?? usableSources.FirstOrDefault();
        var captures = source == null ? [] : _captures.Where(x => Matches(source, x)).ToList();
        var capture = captures.Find(x => x.Id == _preferences.Capture)
            ?? captures.Find(x => x.Id == state.Capture)
            ?? captures.Find(x => x.Name.StartsWith("CABLE Output", StringComparison.OrdinalIgnoreCase))
            ?? captures.FirstOrDefault();
        bool dirty = output != null && output.Id != _preferences.Output || source != null && source.Id != _preferences.Source || capture != null && capture.Id != _preferences.Capture;
        if (output != null && state.HostCommand == 0) _preferences.Output = output.Id; if (source != null) _preferences.Source = source.Id; if (capture != null) _preferences.Capture = capture.Id;
        if (dirty) Save();
        if (HomePanel != null) RenderHome(); if (SettingsPanel != null) RenderSettings(); if (SetupPanel != null) RenderSetupOutput();
    }

    private Task? _appsLoading;
    private Task LoadApps() => _appsLoading is { IsCompleted: false } ? _appsLoading : _appsLoading = LoadAppsCore();
    private async Task LoadAppsCore()
    {
        var windows = SourceAppDiscovery.RunningWindows();
        var processes = Task.Run(SourceAppDiscovery.Processes);
        var apps = SourceAppDiscovery.Merge(await _engine.Apps(), await windows, await processes, _preferences.SourcePid);
        await _sourceAppIcons.Populate(apps);
        if (_quitting) return;
        _apps = apps; _apps.Insert(0, new SourceApp { Name = L("All system audio", "صوت النظام بالكامل") });
        RenderSourceAppChoices();
        
    }

    private void RenderSourceAppChoices()
    {
        if (_apps.Count > 0 && _apps[0].Pid == 0) _apps[0].Name = AllAudio;
        var selected = _apps.Find(x => x.Pid == _preferences.SourcePid);
        string value = _preferences.SourcePid == 0 ? AllAudio : selected?.Name ?? L("App unavailable","التطبيق غير متاح");
        if (SourceValue == null) return;
        SourceValue.Text = value;
        SourceIcon.Source = selected?.Icon;
        SourceSymbol.Visibility = selected?.Icon == null ? Visibility.Visible : Visibility.Collapsed;
        AutomationProperties.SetName(SourcePicker, OutputSourceAppTitle.Text + ", " + value);
        ToolTipService.SetToolTip(SourcePicker, value);
    }

    private async Task<bool> ChangeMode(int mode, bool force = false, bool restart = false, bool automatic = false)
    {
        if (_command || !_initialized) return false;
        if (_mode == mode && !force) { SyncModeSelection(); return true; }
        if (!automatic && (mode == 0 || mode != _mode || restart)) CancelAutomaticRestart();
        if (mode != 0 && !ModeSetupReady)
        {
            ShowSetup(); SyncModeSelection();
            return false;
        }
        if (mode != 0 && UsingSukutCable && _preferences.SourcePid == 0)
        {
            Error(L("Choose a Source app to test Sukut Virtual Cable. All system audio requires VB-CABLE in this beta.",
                "اختر تطبيقًا مصدرًا لتجربة وصلة سُكوت. صوت النظام بالكامل يتطلب VB-CABLE في هذه النسخة."));
            SyncModeSelection();
            return false;
        }
        _command = true; _poll.Stop(); SetEnabled(); _rawError = ""; _errorOpen = false; RenderError(); Status(automatic ? "Reconnecting" : "Preparing");
        bool success = false;
        try
        {
            if (!await SaveNow()) return false;
            await _engine.Select(mode, _preferences.Source, _preferences.Capture, _preferences.Output, _preferences.SourcePid, Math.Clamp(_preferences.Buffering, 0, 4), _preferences.CableVolumeDisabledConfirmed, _preferences.OptimizedBackgroundDb, restart,_preferences.AdvancedOptimized,_preferences.AdvancedVoiceDb,_preferences.AdvancedMusicDb,_preferences.AdvancedBackgroundDb,_preferences.CpuSavings);
            _mode = mode; success = true;
        }
        catch (Exception error) { if (_quitting) RecordShutdownError(error.Message); else if (automatic) _automaticFailure = error.Message; else Error(error.Message); }
        finally
        {
            _command = false;
            if (!_quitting)
            {
                SyncModeSelection();
                if (!automatic) await Poll(force: true);
                if (_backgroundCommitPending) await ApplyCommittedBackground();
            }
        }
        return success;
    }
    private void SyncModeSelection()
    {
        if(_mode!=0) {
            _selectedMode=_mode;
            if(_preferences.PreferredMode!=_mode){_preferences.PreferredMode=_mode;Save();}
        }
        RefreshHomeAppearance();
        if(ModeChoices==null)return;
        bool previous=_applying;_applying=true;ModeChoices.SelectedIndex=_selectedMode-1;_applying=previous;
        RenderModeDetails(_selectedMode);
    }
    private void Modes_SizeChanged(object sender,SizeChangedEventArgs args)
    {
        if (ModeChoices == null || args.NewSize.Width < 1) return;
        FitModes(args.NewSize.Width);
    }
    private void FitModes(double room)
    {
        if (ModeChoices == null || room < 1) return;
        int columns = room >= 600 ? 3 : 1;
        // In the two smallest sizes the picture stands beside the text, which makes the cards low.
        bool flat = columns == 1 || _preferences.InterfaceScale <= 82;
        ModeChoices.MaxColumns = columns;
        double width=Math.Max(0,Math.Floor((room - (columns-1)*8 - 2)/columns));
        foreach(var card in new[]{HalalCard,OptimizedCard,StrictCard})
        {
            card.MinHeight=Math.Round((flat?68:Root.ActualHeight>=790?129:110)*Spacing.Height);
            card.Width=Math.Max(0,width-6);
            card.Padding=flat?new Thickness(16,Math.Round(14*Spacing.Gap),16,Math.Round(14*Spacing.Gap)):new Thickness(20,Math.Round(17*Spacing.Gap),20,Math.Round(17*Spacing.Gap));
        }
        foreach(var content in new[]{HalalContent,OptimizedContent,StrictContent})
        {
            content.Orientation = flat ? Orientation.Horizontal : Orientation.Vertical;
            content.Spacing = flat ? 14 : Math.Round(14*Spacing.Gap);
            if(content.Children[1] is StackPanel labels)
                labels.MaxWidth=flat?Math.Max(0,width-81):double.PositiveInfinity;
        }
    }
    private async void Modes_SelectionChanged(object sender,SelectionChangedEventArgs args)
    {
        if(_applying || ModeChoices==null)return;
        if(_command || !_initialized){SyncModeSelection();return;}
        int mode=ModeChoices.SelectedIndex+1;
        // Deferred RadioButtons can raise SelectionChanged after RenderHome has returned.
        if(mode<1 || mode>3 || mode==_selectedMode)return;
        Emphasize(mode==2?OptimizedCard:mode==3?StrictCard:HalalCard,.958,1,.24);
        Emphasize(PowerButton,.94,1,.28);
        _selectedMode=mode;_preferences.PreferredMode=mode;Save();RenderModeDetails(mode);RefreshHomeAppearance();
        if(_mode!=0)await ChangeMode(mode);
    }
    private void RenderEngineRow()
    {
        if (OutputValue == null) return;
        var selected = SelectedOutput;
        OutputValue.Text = selected?.Name ?? L("Choose an output", "اختر مخرج الصوت");
        OutputSymbol.Glyph = selected?.Glyph ?? "\uE767";
        ToolTipService.SetToolTip(OutputPicker, OutputValue.Text);
        AutomationProperties.SetName(OutputPicker, OutputLabel.Text+", "+OutputValue.Text);
    }
    private async void Route_Changed(object sender, SelectionChangedEventArgs args)
    {
        if (_applying) return;
        bool dirty = false;
        if (InputChoice?.SelectedItem is Endpoint source && source.Id != _preferences.Source) { _preferences.Source = source.Id; dirty = true; }
        if (CaptureChoice?.SelectedItem is Endpoint capture && capture.Id != _preferences.Capture) { _preferences.Capture = capture.Id; dirty = true; }
        if (!dirty) return; Save(); if (_mode != 0) await ChangeMode(_mode, true);
    }
    private void Language_Changed(object sender, SelectionChangedEventArgs args)
    {
        if (_applying || LanguageChoice == null || LanguageChoice.SelectedIndex<0) return;
        SetLanguage(LanguageChoice.SelectedIndex == 1 ? "ar" : "en");
    }
    private void SetLanguage(string language)
    {
        if (_preferences.Language == language) return;
        _preferences.Language = language; QueueAppearance(); Save();
    }
    private void Theme_Changed(object sender, SelectionChangedEventArgs args)
    {
        if (_applying || ThemeChoice == null || ThemeChoice.SelectedIndex<0) return;
        string theme = ThemeChoice.SelectedIndex == 1 ? "light" : ThemeChoice.SelectedIndex == 2 ? "dark" : "system";
        if (_preferences.Theme == theme) return;
        _preferences.Theme = theme; QueueAppearance(); Save();
    }
    private void QueueAppearance()
    {
        if (_appearanceQueued) return;
        _appearanceQueued = true;
        DispatcherQueue.TryEnqueue(Microsoft.UI.Dispatching.DispatcherQueuePriority.Low, () =>
        {
            _appearanceQueued = false;
            if (_quitting) return;
            bool previous = _applying; _applying = true;
            ApplyLanguageAndTheme(); _applying = previous;
        });
    }
    private void TraySwitch_Toggled(object sender, RoutedEventArgs args)
    {
        if (_applying || TraySwitch == null || _preferences.CloseToTray == TraySwitch.IsOn) return;
        _preferences.CloseToTray = TraySwitch.IsOn; Save();
    }
    private async void Refresh_Click(object sender, RoutedEventArgs args)
    {
        try { await _engine.Refresh(); _endpoints = []; await LoadApps(); await Poll(); }
        catch (Exception error) { Error(error.Message); }
    }

    private void UpdatePoll()
    {
        if (!_setupEngineReady || _command || _quitting || !_visible && _mode == 0) { _poll.Stop(); return; }
        var interval = TimeSpan.FromMilliseconds(_visible && !Minimized && (_mode != 0 || !_initialized) ? 800 : 2500);
        if (_poll.Interval != interval) _poll.Interval = interval;
        if (!_poll.IsEnabled) _poll.Start();
    }
    private void UpdateLifecycle() { WindowSizing.UpdateMinimum(_window); UpdateWave(); UpdatePoll(); TrimWhenMinimized();if (_visible && !Minimized && _page == 2 && !_setupVisible && AboutPanel != null) StartBrand(); else StopBrand(); }
    private void ShowWindow()
    {
        _visible = true;
        if (AppWindow.Presenter is OverlappedPresenter { State: OverlappedPresenterState.Minimized } presenter) presenter.Restore();
        AppWindow.Show(); _window.Activate();
        if (_setupVisible) View.SetupLoaded = true; else Navigate(_page);
        UpdateLifecycle(); if (_setupEngineReady) _ = Poll();
    }
    // Close this window process; the tray host keeps Sukut running.
    private Task CloseWindow() => Shutdown(exitSukut: false);
    // Exit Sukut entirely; the host restores the original audio routes.
    private Task Quit() => Shutdown(exitSukut: true);
    private async Task Shutdown(bool exitSukut)
    {
        if (_quitting) return;
        _quitting = true; _poll.Stop(); CancelAutomaticRestart(); StopBrand(); StopWave(); SaveAppearance();
        // Disappear at once; saving and disconnecting finish in the background.
        AppWindow.Hide();
        if (_filePage != null) { await _filePage.Stop(); CloseFilePage(); }
        // Exit is a teardown command, not another filtering/route-selection
        // request. Old capture faults and a closed source app cannot veto it.
        try { await _settings.Flush(_preferences).WaitAsync(TimeSpan.FromSeconds(2)); }
        catch (Exception error) { RecordShutdownError(error.Message); }
        if (exitSukut)
        {
            try { await _engine.ExitHost().WaitAsync(TimeSpan.FromSeconds(3)); }
            catch (Exception error) { RecordShutdownError(error.Message); }
        }
        try { await _engine.DisposeAsync().AsTask().WaitAsync(TimeSpan.FromSeconds(3)); }
        catch (Exception error) { RecordShutdownError(error.Message); }
        try { await _settings.DisposeAsync().AsTask().WaitAsync(TimeSpan.FromSeconds(2)); }
        catch (Exception error) { RecordShutdownError(error.Message); }
        _windowModeIcons?.Dispose(); _host.Dispose(); _allowExit = true; (Application.Current as App)?.ReleaseInstance();
        _window.Close(); Application.Current.Exit();
    }
    private void RecordShutdownError(string error)
    {
        try { Directory.CreateDirectory(Path.Combine(_root, "runtime")); File.AppendAllText(Path.Combine(_root, "runtime", "shutdown-last-error.txt"), error + Environment.NewLine); }
        catch { /* A failed optional diagnostic must not prevent Exit. */ }
    }
}
