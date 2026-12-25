using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Documents;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;

namespace Sukut;

public sealed partial class ShellView
{
    private const int PhoneStepCount = 4;
    private const double PhoneIconSize = 24, PhoneSmallIconSize = 16;
    private enum PhoneTask { Choices, FullSetup, UsbHelp, ActivateWorker, SmartSukut }
    private PhoneTask _phoneTask;
    // The Store redirects ordinary LocalAppData writes. Launch ADB from the actual
    // package LocalState directory so its native DLL loader sees the same files.
    private readonly PhoneTools _phoneTools = new(AppLocations.IsPackaged ? AppLocations.DataRoot : null);
    private List<PhoneDevice> _phoneKnown = [];
    private Button? _phoneDevices;
    private InfoBar? _phoneMessage;
    private StackPanel? _phoneActions;
    private StackPanel? _phonePageHost;
    private TextBlock? _phoneStepLabel;
    private Button? _phoneBack, _phoneNext;
    private PhoneDevice? _phoneSelected;
    private int _phoneStep;
    private bool _phoneBusy;
    private ProgressBar? _phoneProgress;
    private TextBlock? _phoneProgressLabel;

    private static Style PhoneText(string key) => (Style)Application.Current.Resources[key];
    private Brush? PhoneBrush(string key)
    {
        // An unattached TextBlock resolves ThemeResource against the app default,
        // which can be dark while this window explicitly uses Light.
        string resource = key switch
        {
            "AccentText" => "SukutAccentBrush", "ModeOffText" => "ModeOffBrush",
            "ModeHalalText" => "ModeHalalBrush", "ModeOptimizedText" => "ModeOptimizedBrush",
            "ModeStrictText" => "ModeStrictBrush", "GainRaised" => "GainRaisedBrush",
            "GainMuted" => "GainMutedBrush", "GainReduced" => "GainReducedBrush", _ => ""
        };
        return resource.Length != 0 ? ThemeBrush(resource) : new TextBlock { Style = PhoneText(key) }.Foreground;
    }
    private Brush ThemeBrush(string resource)
    {
        string theme = new Windows.UI.ViewManagement.AccessibilitySettings().HighContrast ? "HighContrast"
            : Root.ActualTheme == ElementTheme.Light ? "Light" : "Default";
        var palette = (ResourceDictionary)Application.Current.Resources.ThemeDictionaries[theme];
        return (Brush)palette[resource];
    }
    private static TextBlock PhoneBody(string text) => new() { Text = text, TextWrapping = TextWrapping.Wrap };

    private void PhonePanel_Loaded(object sender, RoutedEventArgs args) { FitPageViewport(); RenderPhone(); if (_page == 3) _=RefreshPhoneQuietly(); }
    private void PhonePanel_Unloaded(object sender, RoutedEventArgs args)
    {
        if (PhonePanel != null && !ReferenceEquals(sender, PhonePanel)) return;
        // x:Load releases the page; these managed fields must not retain its pictures/controls.
        ClearPhoneArt();
        _phonePageHost?.Children.Clear();
        _phonePageHost = null; _phoneActions = null; _phoneDevices = null; _phoneMessage = null;
        _phoneProgress = null; _phoneProgressLabel = null;
        _phoneStepLabel = null; _phoneBack = null; _phoneNext = null;

    }

    private void RenderPhone()
    {
        if (PhoneContent == null) return;
        _phoneLook = PhoneLook;
        PhonePanel.FontFamily = (FontFamily)Application.Current.Resources[Arabic ? "SukutArabicFontFamily" : "ContentControlThemeFontFamily"];
        PhoneContent.Children.Clear();
        // The shell provides the title; step navigation lives only in the footer.
        _phonePageHost = new StackPanel { Spacing = 10 };
        PhoneContent.Children.Add(_phonePageHost);

        var footer = new Grid { ColumnSpacing = 8, Margin = new Thickness(0, 6, 0, 0) };
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        footer.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        _phoneBack = new Button { MinWidth = 110, MinHeight = 44, CornerRadius = new CornerRadius(11) };
        SetPhoneButtonLabel(_phoneBack, L("\uE72B", "\uE72A"), L("Back", "السابق"));
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetAutomationId(_phoneBack, "PhonePrevious");
        _phoneBack.Click += (_, _) => PhoneGoBack();
        _phoneStepLabel = new TextBlock { HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center, Style = PhoneText("CaptionTextBlockStyle") };
        _phoneNext = new Button { MinWidth = 130, MinHeight = 44, CornerRadius = new CornerRadius(11), Style = (Style)Application.Current.Resources["AccentButtonStyle"] };
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetAutomationId(_phoneNext, "PhoneNext");
        _phoneNext.Click += (_, _) => { if (_phoneBusy) return; if (_phoneStep < PhoneStepCount - 1) { _phoneStep++; RenderPhonePage(animate: true); } else SelectPhoneTask(PhoneTask.Choices); };
        Grid.SetColumn(_phoneStepLabel, 1); Grid.SetColumn(_phoneNext, 2);
        footer.Children.Add(_phoneBack); footer.Children.Add(_phoneStepLabel); footer.Children.Add(_phoneNext);
        PhoneFooter.Child = footer;
        RenderPhonePage();
    }

    private void PhoneGoBack()
    {
        if (_phoneBusy) return;
        if (_phoneTask == PhoneTask.FullSetup && _phoneStep > 0) { _phoneStep--; RenderPhonePage(animate: true); }
        else SelectPhoneTask(PhoneTask.Choices);
    }

    private void SelectPhoneTask(PhoneTask task)
    {
        if (_phoneBusy) return;
        _phoneTask = task;
        if (task == PhoneTask.FullSetup) _phoneStep = 0;
        RenderPhonePage(animate: true);
    }

    private void PhoneChoicesPage()
    {
        _phoneActions = new StackPanel { Spacing = 14 };
        _phonePageHost!.Children.Add(_phoneActions);
        PhoneSection(L("Get started","ابدأ هنا"));
        PhoneChoice(PhoneTask.FullSetup,"\uE713","ModeHalalText",L("Set up a phone","إعداد هاتف"),
            L("Follow the steps to connect your phone, install Sukut and activate it.","اتبع الخطوات لتوصيل هاتفك وتثبيت سُكوت وتفعيله."),"PhoneFullSetupOption");
        PhoneSection(L("Quick actions","إجراءات سريعة"));
        var tools=new Grid { ColumnSpacing=14,RowSpacing=12 };
        tools.ColumnDefinitions.Add(new ColumnDefinition());
        tools.ColumnDefinitions.Add(new ColumnDefinition());
        tools.RowDefinitions.Add(new RowDefinition { Height=GridLength.Auto });
        tools.RowDefinitions.Add(new RowDefinition { Height=GridLength.Auto });
        tools.SizeChanged+=(_,args)=>{
            bool stack=args.NewSize.Width<640;
            tools.ColumnDefinitions[1].Width=new GridLength(stack?0:1,GridUnitType.Star);
            if(tools.Children.Count==2)
            {
                Grid.SetColumn((FrameworkElement)tools.Children[1],stack?0:1);
                Grid.SetRow((FrameworkElement)tools.Children[1],stack?1:0);
            }
        };
        PhoneChoice(PhoneTask.ActivateWorker,"\uE90F","GainRaised",L("Activate Sukut","تفعيل سُكوت"),
            L("Activate the audio worker over USB.","تفعيل عامل الصوت عبر USB."),"PhoneActivateWorkerOption",tools);
        PhoneChoice(PhoneTask.SmartSukut,"\uE895","ModeStrictText",L("Install or update Sukut","تثبيت سُكوت أو تحديثه"),
            L("Open Google Play on your phone.","افتح جوجل بلاي على هاتفك."),"PhoneSmartSukutOption",tools);
        _phoneActions.Children.Add(tools);
        var connection=new HyperlinkButton { Content=L("USB connection help","المساعدة في اتصال USB"), HorizontalAlignment=HorizontalAlignment.Left, Padding=new Thickness(4,6,4,6) };
        connection.Click+=(_,_)=>SelectPhoneTask(PhoneTask.UsbHelp);
        _phoneActions.Children.Add(connection);
    }

    private void PhoneSection(string title) => _phoneActions!.Children.Add(new TextBlock {
        Text = title, FontSize=18, FontWeight=Microsoft.UI.Text.FontWeights.SemiBold, Margin = new Thickness(0, 12, 0, 0), TextWrapping = TextWrapping.Wrap });

    private void PhoneChoice(PhoneTask task, string glyph, string color, string title, string detail, string id, Panel? host = null)
    {
        var button = new Button { Style=PhoneText("SoftCard"), HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Stretch, Padding = new Thickness(18,10,18,10), MinHeight = task == PhoneTask.FullSetup ? 96 : 105, VerticalAlignment=VerticalAlignment.Stretch, VerticalContentAlignment=VerticalAlignment.Center, CornerRadius = new CornerRadius(14) };
        var row = new Grid { ColumnSpacing = 12 };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        var icon = new FontIcon { Glyph = glyph, FontSize = PhoneIconSize, Width = PhoneIconSize, Height = PhoneIconSize, VerticalAlignment = VerticalAlignment.Center, Foreground = PhoneBrush(color) };
        var words = new StackPanel { Spacing = 5 };
        words.Children.Add(new TextBlock { Text = title, FontWeight=Microsoft.UI.Text.FontWeights.SemiBold, FontSize = task == PhoneTask.FullSetup ? 18 : 16, TextWrapping = TextWrapping.Wrap });
        words.Children.Add(new TextBlock { Text = detail, FontWeight=Microsoft.UI.Text.FontWeights.Normal, FontSize=14, Opacity=.74, TextWrapping = TextWrapping.Wrap });
        var arrow = new FontIcon { Glyph = L("\uE76C", "\uE76B"), FontSize = PhoneSmallIconSize, VerticalAlignment = VerticalAlignment.Center };
        Grid.SetColumn(words, 1); Grid.SetColumn(arrow, 2);
        words.VerticalAlignment=VerticalAlignment.Center;
        if(task==PhoneTask.FullSetup)
        {
            row.ColumnDefinitions.Add(new ColumnDefinition { Width=GridLength.Auto });
            var art=PhoneHero();
            Grid.SetColumn(art,2);Grid.SetColumn(arrow,3);row.Children.Add(art);
            row.SizeChanged+=(_,e)=>art.Visibility=e.NewSize.Width>=540?Visibility.Visible:Visibility.Collapsed;
            button.Background=_accessibility.HighContrast?null:Ink(Dark?0x152731u:0xe7f4ffu);
            button.MinHeight=150;
        }
        row.Children.Add(icon); row.Children.Add(words); row.Children.Add(arrow); button.Content = row;
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(button, title);
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetAutomationId(button, id);
        button.Click += (_, _) => SelectPhoneTask(task);
        if (host is Grid grid) Grid.SetColumn(button, grid.Children.Count);
        (host ?? _phoneActions!).Children.Add(button);
    }

    private void RenderPhonePage(bool animate = false)
    {
        if (_phonePageHost == null) return;
        _phoneStep = Math.Clamp(_phoneStep, 0, PhoneStepCount - 1);
        ClearPhoneArt();
        _phonePageHost.Children.Clear();
        _phoneMessage = null; _phoneActions = null;
        _phoneProgress = null; _phoneProgressLabel = null;
        PhoneScroll.ChangeView(null, 0, null, true);
        PhoneFooter.Visibility = _phoneTask == PhoneTask.Choices ? Visibility.Collapsed : Visibility.Visible;
        if (_phoneTask == PhoneTask.Choices) PhoneChoicesPage();
        else if (_phoneTask == PhoneTask.UsbHelp) PhoneUsbHelpPage();
        else if (_phoneTask == PhoneTask.ActivateWorker) PhoneInstallPage();
        else if (_phoneTask == PhoneTask.SmartSukut) PhoneSukutPage();
        else switch (_phoneStep)
        {
            case 0: PhoneDeveloperPage(); break;
            case 1: PhoneDebuggingPage(); break;
            case 2: PhoneSukutPage(); break;
            default: PhoneInstallPage(); break;
        }
        if (_phoneStepLabel != null) _phoneStepLabel.Text = _phoneTask == PhoneTask.FullSetup ? L($"Step {_phoneStep + 1} of {PhoneStepCount}", $"الخطوة {_phoneStep + 1} من {PhoneStepCount}") : "";
        if (_phoneDevices!=null && animate) _=RefreshPhoneQuietly();
        if(_phoneStepLabel!=null)_phoneStepLabel.Visibility=_phoneTask==PhoneTask.FullSetup?Visibility.Visible:Visibility.Collapsed;
        if (_phoneNext != null) { _phoneNext.Visibility = _phoneTask == PhoneTask.FullSetup ? Visibility.Visible : Visibility.Collapsed; _phoneNext.Content = _phoneStep == PhoneStepCount - 1 ? L("Close guide", "إغلاق الدليل") : L("Next", "التالي"); }
        SetPhoneActionsEnabled(!_phoneBusy);
        ArabicTypography.Apply(PhonePanel, Arabic);
        QueueTypography();
        if(animate) AnimatePageContent(_phonePageHost);
    }

    private StackPanel PhonePage(string heading)
    {
        var page = new StackPanel { Spacing = 12 };
        var title = new TextBlock { Text = heading, FontSize = 24, FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 2, 0, 4) };
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetHeadingLevel(title, Microsoft.UI.Xaml.Automation.Peers.AutomationHeadingLevel.Level2);
        page.Children.Add(title);
        _phonePageHost!.Children.Add(page);
        return page;
    }

    private TextBlock PhoneRich(params (string Text, string? Color)[] parts)
    {
        var block = new TextBlock { TextWrapping = TextWrapping.Wrap };
        foreach (var (text, color) in parts)
        {
            var run = new Run { Text = text };
            if (color != null)
            {
                run.FontWeight = Microsoft.UI.Text.FontWeights.SemiBold;
                if (PhoneBrush(color) is { } mark) run.Foreground = mark;
            }
            block.Inlines.Add(run);
        }
        return block;
    }

    private StackPanel PhoneBullets(params (string Glyph, string Color, string Title, string Detail)[] items)
    {
        var list = new StackPanel { Spacing = 12 };
        foreach (var item in items)
        {
            var row = new Grid { ColumnSpacing = 10 };
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            var icon = new FontIcon { Glyph = item.Glyph, FontSize = PhoneIconSize, Width = PhoneIconSize, Height = PhoneIconSize, VerticalAlignment = VerticalAlignment.Center };
            if (PhoneBrush(item.Color) is { } mark) icon.Foreground = mark;
            var text = new StackPanel { Spacing = 5 };
            text.Children.Add(new TextBlock { Text = item.Title, FontSize = 16, Style = PhoneText(item.Color), TextWrapping = TextWrapping.Wrap });
            text.Children.Add(new TextBlock { Text = item.Detail, FontSize = 14, Style = PhoneText("CaptionTextBlockStyle"), TextWrapping = TextWrapping.Wrap });
            Grid.SetColumn(text, 1);
            row.Children.Add(icon); row.Children.Add(text);
            list.Children.Add(new Border { Style=PhoneText("SetupGuideCard"), Padding=new Thickness(18), Child=row });
        }
        return list;
    }

    private Border PhoneNote(string color, string text)
    {
        var border = new Border { Padding = new Thickness(12), CornerRadius = new CornerRadius(8), BorderThickness = new Thickness(1) };
        if (PhoneBrush(color) is { } mark) border.BorderBrush = mark;
        var row = new Grid { ColumnSpacing = 10 };
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        var icon = new FontIcon { Glyph = "\uE946", FontSize = PhoneIconSize, Width = PhoneIconSize, Height = PhoneIconSize, VerticalAlignment = VerticalAlignment.Center };
        if (PhoneBrush(color) is { } mark2) icon.Foreground = mark2;
        var body = PhoneBody(text);
        Grid.SetColumn(body, 1);
        row.Children.Add(icon); row.Children.Add(body);
        border.Child = row;
        return border;
    }

    private void PhoneUsbHelpPage()
    {
        var page = PhonePage(L("USB connection help","المساعدة في اتصال USB"));
        page.Children.Add(PhoneBullets(
            ("\uE713","ModeHalalText",L("Enable developer options","فعّل خيارات المطوّر"),L("In About phone, tap Build number seven times. On Xiaomi, tap OS version.","في «حول الهاتف»، اضغط رقم الإصدار سبع مرات. في شاومي اضغط إصدار النظام.")),
            ("\uE88E","ModeOptimizedText",L("Turn on USB debugging","شغّل تصحيح USB"),L("Find it in Developer options and connect a USB data cable.","افتح خيارات المطوّر ثم وصّل كابل USB يدعم نقل البيانات.")),
            ("\uE72E","ModeStrictText",L("Unlock and approve","افتح القفل ووافق"),L("Allow this computer on your phone. Select the phone shown here to refresh or switch devices.","اسمح لهذا الكمبيوتر بالاتصال. اضغط على الهاتف المعروض هنا للتحديث أو لتغيير الجهاز."))));
        GuidePanel(page,1);
    }

    private void PhoneDeveloperPage()
    {
        var page = PhonePage(L("Enable developer options", "تفعيل خيارات المطوّر"));
        page.Children.Add(PhoneBullets(
            ("\uE713", "AccentText", L("Open Settings → About phone", "افتح الإعدادات ← حول الهاتف"), L("Find Build number. On Xiaomi, use OS version.", "ابحث عن رقم الإصدار. في شاومي استخدم إصدار النظام.")),
            ("\uE73E", "GainRaised", L("Tap seven times", "اضغط سبع مرات"), L("Enter your phone PIN if asked. Then open Developer options.", "أدخل رمز قفل هاتفك إذا طُلب، ثم افتح خيارات المطوّر."))));
        GuidePanel(page,0);
    }

    private void PhoneDebuggingPage()
    {
        var page = PhonePage(L("Allow USB debugging", "السماح بتصحيح USB"));
        page.Children.Add(PhoneBullets(
            ("\uE713", "AccentText", L("Turn on USB debugging", "شغّل تصحيح USB"), L("You’ll find it in Developer options.", "تجده في خيارات المطوّر.")),
            ("\uE88E", "GainRaised", L("Connect and allow this PC", "وصّل الهاتف واسمح لهذا الحاسوب"), L("Use a USB data cable. Keep the phone unlocked and tap Allow.", "استخدم كابل USB للبيانات، وأبقِ الهاتف مفتوحًا ثم اضغط السماح."))));
        GuidePanel(page,1);
    }

    private void PhoneInstallPage()
    {
        var page = PhonePage(L("Activate Sukut", "تفعيل سُكوت"));
        page.Children.Add(PhoneBody(L("Keep your phone unlocked. Once the worker is ready, press Start in Sukut on your phone.","أبقِ هاتفك مفتوحًا. عندما يصبح عامل الصوت جاهزًا، اضغط زر التشغيل في سُكوت على الهاتف.")));
        _activateWorkerButton=PhoneToolActions(page,"Activate Sukut","تفعيل سُكوت",async device=>{
            _activating=true;UpdatePhoneArt();
            try { return await _phoneTools.ActivateSukut(device,ConfirmPhoneInstall); }
            finally { _activating=false;UpdatePhoneArt(); }
        },"\uE768");
        var stop = PhoneActionButton("Deactivate worker", "إلغاء تفعيل عامل الصوت", async () => await _phoneTools.DeactivateSukut(await GetPhone()), "\uE71A", confirmStop:true);
        stop.HorizontalAlignment=HorizontalAlignment.Left;
        stop.Style=PhoneText("SoftCard");
        _stopWorkerButton=stop;
        _phoneActions!.Children.Add(stop);
        GuidePanel(page,3);
        page.Children.Add(PhoneNote("AccentText", L("Turning off Developer options stops the worker. You’ll need the computer to activate it again.", "إيقاف خيارات المطوّر يوقف عامل الصوت. ستحتاج إلى الكمبيوتر لتفعيله من جديد.")));
    }


    private async Task<bool> ConfirmPhoneInstall()
    {
        if (_quitting || PhonePanel==null || Root.XamlRoot==null || _pickerOpen) return false;
        var dialog=NewPicker(L("Install over USB?","تثبيت عبر USB؟"),
            PhoneBody(L("Google Play couldn’t open. Install the copy of Sukut included with this PC app on the connected phone?",
                "تعذّر فتح جوجل بلاي. هل تريد تثبيت نسخة سُكوت المرفقة بتطبيق الكمبيوتر على الهاتف المتصل؟")));
        dialog.PrimaryButtonText=L("Install","تثبيت");
        _pickerOpen=true;
        try { return await dialog.ShowAsync()==ContentDialogResult.Primary; }
        finally { _pickerOpen=false; }
    }

    private void PhoneSukutPage()
    {
        var page=PhonePage(L("Sukut for Android","سُكوت لأندرويد"));
        page.Children.Add(PhoneBullets(
            ("\uE8A7","ModeHalalText",L("Open the store on your phone","افتح المتجر على هاتفك"),L("Connect and unlock your phone. If Sukut is up to date, it opens directly.","وصّل هاتفك وافتح قفله. إذا كان سُكوت محدّثًا، فسيفتح مباشرةً.")),
            ("\uE73E","ModeOptimizedText",L("Tap Install or Update","اضغط تثبيت أو تحديث"),L("Wait until Google Play shows Open, then return here for activation.","انتظر ظهور «فتح» في جوجل بلاي، ثم عُد إلى هنا للتفعيل."))));
        _playButton=PhoneToolActions(page,"Open Google Play","افتح جوجل بلاي",device=>_phoneTools.SetupSukut(device,ConfirmPhoneInstall),"\uE8A7");
        UpdatePhoneArt();
        GuidePanel(page,2);
    }

    private Button PhoneToolActions(StackPanel page, string en, string ar, Func<PhoneDevice, Task<string>> action, string? glyph = null)
    {
        _phoneActions = new StackPanel { Spacing = 12 };
        var primary = PhoneActionButton(en, ar, async () => await action(await GetPhone()), glyph);
        primary.Style = (Style)Application.Current.Resources["AccentButtonStyle"];
        primary.HorizontalAlignment=HorizontalAlignment.Left; primary.MinHeight = 44; primary.FontSize = 15; primary.Padding = new Thickness(18, 10, 18, 10);
        _phoneActions.Children.Add(primary);
        page.Children.Add(_phoneActions);
        _phoneProgress = new ProgressBar { Visibility = Visibility.Collapsed, IsIndeterminate = true };
        _phoneProgressLabel = PhoneBody("");
        _phoneProgressLabel.Visibility = Visibility.Collapsed;
        page.Children.Add(_phoneProgress); page.Children.Add(_phoneProgressLabel);
        _phoneMessage = new InfoBar { IsOpen = false, IsClosable = false, Severity = InfoBarSeverity.Informational };
        page.Children.Add(_phoneMessage);
        SetPhoneActionsEnabled(!_phoneBusy);
        return primary;
    }

    private IProgress<PhoneTransfer> PhoneDownloadProgress() => new Progress<PhoneTransfer>(transfer =>
    {
        if (!_phoneBusy || _phoneProgress == null) return;
        _phoneProgress.Visibility = _phoneProgressLabel!.Visibility = Visibility.Visible;
        _phoneProgress.IsIndeterminate = transfer.Total is not > 0;
        double received = transfer.Received / 1048576d;
        string item = L("USB tools", "أدوات USB");
        if (transfer.Total is > 0)
        {
            _phoneProgress.Value = Math.Clamp(100d * transfer.Received / transfer.Total.Value, 0, 100);
            _phoneProgressLabel.Text = L($"Downloading {item} · {received:0.0} / {transfer.Total / 1048576d:0.0} MB", $"تنزيل {item} · {received:0.0} / {transfer.Total / 1048576d:0.0} م.ب");
        }
        else _phoneProgressLabel.Text = L($"Downloading {item} · {received:0.0} MB", $"تنزيل {item} · {received:0.0} م.ب");
    });

    private async Task<PhoneDevice> GetPhone()
    {
        if (!_phoneTools.AdbReady) await _phoneTools.Prepare(PhoneDownloadProgress());
        var expected = _phoneSelected?.Serial;
        await RefreshPhoneDevices();
        var device = PhoneSelected();
        if (expected!=null && expected!=device.Serial)
            throw new IOException(L("The connected phone changed. Check the selected phone and try again.","تغيّر الهاتف المتصل. تحقّق من الهاتف المختار ثم أعد المحاولة."));
        if (device.State != "device") throw new IOException(device.State == "unauthorized"
            ? L("Allow USB debugging on the phone, then try again.", "وافق على تصحيح USB في الهاتف، ثم أعد المحاولة.")
            : L("The phone is offline. Reconnect the USB cable.", "الهاتف غير متصل. أعد توصيل كابل USB."));
        if (_phoneProgress != null) _phoneProgress.Visibility = Visibility.Collapsed;
        if (_phoneProgressLabel != null) _phoneProgressLabel.Visibility = Visibility.Collapsed;
        return device;
    }

    private static void SetPhoneButtonLabel(Button button, string glyph, string text)
    {
        var content = new Grid { ColumnSpacing = 8, HorizontalAlignment = HorizontalAlignment.Stretch };
        content.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        content.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        content.Children.Add(new FontIcon { Glyph = glyph, FontSize = PhoneIconSize, Width = PhoneIconSize, Height = PhoneIconSize, VerticalAlignment = VerticalAlignment.Center });
        var label = PhoneBody(text); label.VerticalAlignment = VerticalAlignment.Center; Grid.SetColumn(label, 1);
        content.Children.Add(label); button.Content = content; button.HorizontalContentAlignment = HorizontalAlignment.Stretch;
        Microsoft.UI.Xaml.Automation.AutomationProperties.SetName(button, text);
    }

    private Button PhoneActionButton(string en, string ar, Func<Task<string>> action, string? glyph = null, bool confirmStop=false)
    {
        var button = new Button { Content = L(en, ar), MinHeight = 44, Padding = new Thickness(14, 10, 14, 10), CornerRadius = new CornerRadius(11), HorizontalAlignment = HorizontalAlignment.Stretch };
        if (glyph != null) SetPhoneButtonLabel(button, glyph, L(en, ar));
        button.Click += async (_, _) =>
        {
            if(confirmStop)
            {
                var question=NewPicker(L("Deactivate the audio worker?","هل تريد إيقاف عامل الصوت؟"),
                    PhoneBody(L("Filtering will stop on your phone. You’ll need to activate again.",
                        "سيتوقف الترشيح على هاتفك وستحتاج إلى التفعيل من جديد.")));
                question.PrimaryButtonText=L("Deactivate","إيقاف");
                if(await question.ShowAsync()!=ContentDialogResult.Primary)return;
            }
            await PhoneAction(action);
        };
        return button;
    }

    private async void ChoosePhone_Click(object sender,RoutedEventArgs args)
    {
        if(_phoneBusy || _pickerOpen || _quitting || Root.XamlRoot==null)return;
        var rows=new StackPanel { Spacing=10, Width=Math.Clamp(Viewport.ActualWidth-124,224,424) };
        var dialog=NewPicker(L("Choose a phone","اختر هاتفًا"),rows);
        PhoneDevice? selected=null;
        var scan=new Button { Style=PhoneText("SoftCard"),HorizontalAlignment=HorizontalAlignment.Stretch,MinHeight=44 };
        SetPhoneButtonLabel(scan,"\uE72C",L("Refresh devices","تحديث الأجهزة"));
        void Populate()
        {
            rows.Children.Clear();
            foreach(var phone in _phoneKnown)
            {
                string detail=phone.State switch {
                    "device"=>L("Connected via USB","متصل عبر USB")+(phone.Model!=phone.Label.Replace('_',' ')?" · \u2066"+phone.Model+"\u2069":""),
                    "unauthorized"=>L("Approve USB debugging on this phone","وافق على تصحيح USB في هذا الهاتف"),
                    _=>L("Offline · check cable","غير متصل · تحقّق من الكابل") };
                var button=PickerRow(phone.LabelAmong(_phoneKnown),"\uE8EA",_phoneSelected?.Serial==phone.Serial,null,detail);
                button.Click+=(_,_)=>{selected=phone;dialog.Hide();};
                rows.Children.Add(button);
            }
            if(_phoneKnown.Count==0)rows.Children.Add(PhoneBody(L("Connect an unlocked phone with USB debugging enabled.","وصّل هاتفًا مفتوح القفل مع تفعيل تصحيح USB.")));
            rows.Children.Add(scan);
        }
        Populate();
        scan.Click+=async (_,_)=>{
            scan.IsEnabled=false;
            SetPhoneButtonLabel(scan,"\uE895",L("Checking USB…","جارٍ التحقّق من USB…"));
            try { await RefreshPhoneDevices(); Populate(); }
            catch(Exception) {
                Populate();
                if (_phoneKnown.Count!=0 || !_phoneTools.AdbReady)
                    rows.Children.Insert(0,PhoneBody(L("Couldn’t refresh. Check the USB cable and internet connection.","تعذّر التحديث. تحقّق من كابل USB واتصال الإنترنت.")));
            }
            finally { scan.IsEnabled=true; SetPhoneButtonLabel(scan,"\uE72C",L("Refresh devices","تحديث الأجهزة")); }
        };
        _pickerOpen=true;
        try {await dialog.ShowAsync();}
        finally {_pickerOpen=false;}
        if(selected==null || _quitting || _phoneBusy || PhonePanel==null)return;
        var device=_phoneKnown.FirstOrDefault(d=>d.Serial==selected.Serial);
        if(device==null)return;
        _phoneSelected=device;
        if(_phoneMessage!=null)_phoneMessage.IsOpen=false;
        UpdatePhoneConnectionCard();
        await ReadPhoneInfo(device);
    }

    private PhoneDevice PhoneSelected() => _phoneSelected ?? throw new IOException(L("Select your phone first.", "اختر هاتفك أولًا."));

    private async Task<string> RefreshPhoneDevicesCore()
    {
        if (!_phoneTools.AdbReady) await _phoneTools.Prepare(PhoneDownloadProgress());
        var devices = await _phoneTools.Devices();
        _phoneKnown = devices;
        _phoneSelected = devices.Find(d=>d.Serial==_phoneSelected?.Serial) ?? PhoneTools.SelectDevice(devices, null);
        if(_phoneSelected?.Serial!=_phoneInfoSerial)_phoneInfo=null;
        UpdatePhoneConnectionCard();
        if(_phoneSelected is {} selected)await ReadPhoneInfo(selected);
        if (devices.Count == 0) throw new IOException(L("Connect your phone by USB and allow debugging.", "وصّل الهاتف عبر USB واسمح بتصحيح USB."));
        return L("Phone connected.", "الهاتف متصل.");
    }

    private void SetPhoneActionsEnabled(bool enabled)
    {
        if (_phoneActions != null) { _phoneActions.IsHitTestVisible = enabled; _phoneActions.Opacity = enabled ? 1 : .6; }
        if(_phoneDevices!=null)_phoneDevices.IsEnabled=enabled;
        if (_phoneBack != null) _phoneBack.IsEnabled = enabled;
        if (_phoneNext != null) _phoneNext.IsEnabled = enabled;
    }
    private async Task PhoneAction(Func<Task<string>> action)
    {
        if (_phoneBusy) return;
        _phoneBusy = true;
        SetPhoneActionsEnabled(false);
        var message = _phoneMessage;
        if (message != null) { message.IsOpen = true; message.Severity = InfoBarSeverity.Informational; message.Message = L("Working… Check the phone for prompts.", "جارٍ التنفيذ… تحقّق من طلبات الهاتف."); }
        try { string result = await action(); if (message != null) { message.Severity = result == PhoneTools.InstallCancelled ? InfoBarSeverity.Informational : result == PhoneTools.ComputerShortcutUnavailable ? InfoBarSeverity.Warning : InfoBarSeverity.Success; message.Message = Arabic ? result switch {
            "Sukut is already installed. Your settings are kept." => "سُكوت مثبّت بالفعل. إعداداتك محفوظة.",
            "Sukut installed. Continue to open it on the phone." => "تم تثبيت سُكوت. تابع لفتحه في الهاتف.",
            "Sukut updated. Your settings are kept." => "تم تحديث سُكوت. إعداداتك محفوظة.",
            "Sukut is already up to date. Your settings are kept." => "سُكوت محدّث بالفعل. إعداداتك محفوظة.",
            "Sukut opened. Activate its audio worker, then press Start on the phone." => "تم فتح سُكوت. فعّل عامل الصوت، ثم اضغط زر التشغيل في الهاتف.",
            "Tools ready. Refresh devices." => "الأدوات جاهزة. حدّث قائمة الأجهزة.",
            "Sukut is installed and ready for activation." => "سُكوت مثبّت وجاهز للتفعيل.",
            PhoneTools.InstallCancelled => "أُلغي التثبيت.",
            PhoneTools.PlayInstallMessage => "جوجل بلاي مفتوح على هاتفك. اضغط «تثبيت» (أو «تحديث»)، وانتظر حتى ينتهي، ثم عُد واختر «تفعيل سُكوت».",
            PhoneTools.PlayActivationMessage => "سُكوت غير مثبّت بعد. جوجل بلاي مفتوح على هاتفك: اضغط «تثبيت»، وانتظر حتى ينتهي، ثم اضغط «تفعيل سُكوت» مجددًا.",
            "Sukut audio worker is already ready. Press Start on the phone." => "عامل الصوت جاهز بالفعل. اضغط زر التشغيل في الهاتف.",
            "Sukut audio worker is ready. You can unplug USB, then press Start on the phone. Repeat activation after a phone restart." => "عامل الصوت جاهز. يمكنك فصل USB والضغط على زر التشغيل في الهاتف. أعد التفعيل بعد إعادة تشغيل الهاتف.",
            PhoneTools.ComputerShortcutReady => "عامل الصوت جاهز. اختر وضعًا واضغط التشغيل في الهاتف. يمكنك فصل USB.",
            PhoneTools.ComputerShortcutUnavailable => "عامل الصوت جاهز، لكن تعذّر إعداد اختصار خيارات المطوّر. يمكنك استخدام عامل الصوت دون الاختصار.",
            "Sukut audio worker deactivated. Activate it again before using Start." => "أُلغي تفعيل عامل الصوت. فعّله مجدّدًا قبل استخدام زر التشغيل.",
            _ => result } : result; } }
        catch (Exception error) { if (message != null) {
            message.Severity = InfoBarSeverity.Warning;
            string detail = error.Message.Length > 800 ? error.Message[..800] + "…" : error.Message;
            message.Message = error switch {
                OperationCanceledException => L("Timed out. Check the phone and connection, then retry.", "انتهت المهلة. تحقّق من الهاتف والاتصال، ثم أعد المحاولة."),
                System.Net.Http.HttpRequestException => L("Couldn’t download the tools. Check this PC’s internet connection, then retry.", "تعذّر تنزيل الأدوات. تحقّق من اتصال الحاسوب بالإنترنت، ثم أعد المحاولة."),
                _ when detail == "Sukut audio worker is no longer ready. Keep the phone unlocked and activate again."
                    => L("Sukut audio worker is no longer ready. Keep the phone unlocked and activate again.", "عامل الصوت في سُكوت لم يعد جاهزًا. أبقِ الهاتف مفتوحًا وأعد التفعيل."),
                _ when detail.Contains("INSTALL_FAILED_USER_RESTRICTED", StringComparison.OrdinalIgnoreCase)
                    => L("Approve the installation on your phone. On Xiaomi, enable Install via USB in Developer options, then retry.", "وافق على التثبيت في هاتفك. في شاومي، فعّل «التثبيت عبر USB» من خيارات المطوّر، ثم أعد المحاولة."),
                _ when detail.Contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE", StringComparison.OrdinalIgnoreCase)
                    => L("The installed app has a different signing key. Use an update signed with the same key; your installed app and data have been kept.", "للنسخة المثبّتة مفتاح توقيع مختلف. استخدم تحديثًا بالمفتاح نفسه. احتُفظ بالتطبيق المثبّت وبياناته."),
                _ when detail.Contains("Sukut APK", StringComparison.OrdinalIgnoreCase)
                    => L("The included Sukut APK is missing or damaged. Use the complete Sukut folder.", "ملف تثبيت سُكوت المرفق مفقود أو تالف. استخدم مجلد سُكوت كاملًا."),
                _ when detail.Contains("Sukut is not installed", StringComparison.OrdinalIgnoreCase)
                    => L("Sukut is not installed. Open Google Play to install it first.", "سُكوت غير مثبّت. افتح جوجل بلاي لتثبيته أولًا."),
                _ => detail
            };
        } }
        finally {
            _phoneBusy = false; SetPhoneActionsEnabled(true);
            _=RefreshPhoneQuietly();
            if (_phoneProgress != null) _phoneProgress.Visibility = Visibility.Collapsed;
            if (_phoneProgressLabel != null) _phoneProgressLabel.Visibility = Visibility.Collapsed;
            if (_phoneMessage != null && message != null && !ReferenceEquals(message, _phoneMessage))
            { _phoneMessage.Severity = message.Severity; _phoneMessage.Message = message.Message; _phoneMessage.IsOpen = message.IsOpen; }
        }
    }
}
