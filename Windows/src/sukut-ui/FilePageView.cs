using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Markup;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using Microsoft.UI.Xaml.Shapes;
using Windows.Storage;
using Windows.Storage.FileProperties;

namespace Sukut;

public sealed partial class FilePage
{
    // Windows' own symbols. The mode pictures are the ones Home uses.
    private const string Film = "\uE8B2", Note8 = "\uE8D6", Plus = "\uE710", Cross = "\uE711", Tick = "\uE73E", Disk = "\uE74E", Folder = "\uE838", Speaker = "\uE767",
        PlaySign = "\uE768", PauseSign = "\uE769", Scissors = "\uE8C6", Warning = "\uE7BA", Shield = "\uEA18", Many = "\uE8C8", Microphone = "\uE720", Trash = "\uE74D", List = "\uEA37", Compare = "\uE7F6";
    private const string FilterMark = "M2,11V13 M6,7V17 M10,3V21 M14,8V16 M18,11V13 M22,12v0.1",
        MixMark = "M5,3V9 M5,14V21 M12,3V14 M12,19V21 M19,3V5 M19,10V21 M3,11H7 M10,16H14 M17,7H21",
        StrictMark = "M7,10V7 A5,5 0 0 1 17,7V10 M6,10H18 Q20,10 20,12V19 Q20,21 18,21H6 Q4,21 4,19V12 Q4,10 6,10Z M12,14V17";

    private readonly StackPanel _body = new() { Spacing = 14, Padding = new Thickness(0, 0, 0, 18), HorizontalAlignment = HorizontalAlignment.Center };
    private readonly Border _bar = new() { Visibility = Visibility.Collapsed, BorderThickness = new Thickness(0, 1, 0, 0), Padding = new Thickness(0, 14, 0, 16) };
    private readonly Border _dropHint = new() { Visibility = Visibility.Collapsed, IsHitTestVisible = false, CornerRadius = new CornerRadius(15), BorderThickness = new Thickness(2) };
    private Grid _root = null!;
    private Grid? _columns, _stage;
    private Border? _listCard, _playerCard, _optionsCard, _notice;
    private Action? _fitPicture;
    private MediaPlayerElement? _screen;
    private StackPanel? _list;
    private TextBlock? _listTitle;
    private Button? _clear;
    private readonly Dictionary<FileItem, RowView> _rows = [];
    private Slider? _seek;
    private TextBlock? _time, _percent;
    private ProgressBar? _part;
    private Button? _play;
    private Control? _next;
    private int _group;

    private Grid Frame()
    {
        _root = new Grid();
        _root.RowDefinitions.Add(new RowDefinition { Height = new GridLength(1, GridUnitType.Star) });
        _root.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        _root.Children.Add(new ScrollViewer { Content = _body, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, VerticalScrollBarVisibility = ScrollBarVisibility.Auto });
        Grid.SetRow(_bar, 1); _root.Children.Add(_bar);
        Grid.SetRowSpan(_dropHint, 2); _root.Children.Add(_dropHint);
        _root.Loaded += (_, _) => { Fit(); _host.Dress(_root); };
        _root.SizeChanged += (_, _) => Fit();
        return _root;
    }

    /// <summary>Follows the window: two columns when there is room, one below the other when there is not.</summary>
    public void Fit()
    {
        double room = _host.PageWidth;
        if (_closed || room < 1) return;
        double width = _columns != null ? room : Math.Min(room, 1040);
        _body.Width = width;
        if (_bar.Child is FrameworkElement inside) inside.Width = width;
        bool wide = room >= 760;
        if (_columns != null && (wide != _wide || _columns.ColumnDefinitions.Count == 0))
        {
            _wide = wide; Arrange(); PaintActions();
        }
        if (_columns != null && _wide) _columns.ColumnDefinitions[1].Width = new GridLength(Math.Round(Math.Clamp(room * .3, 286, 400)));
        _fitPicture?.Invoke();
    }
    // Children: the list, the player, the options.
    private void Arrange()
    {
        var parts = _columns!.Children.Cast<FrameworkElement>().ToArray();
        _columns.ColumnDefinitions.Clear(); _columns.RowDefinitions.Clear();
        _columns.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
        if (_wide) _columns.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(300) });
        for (int i = 0; i < 3; i++) _columns.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
        (int Row, int Column, int Rows)[] places = _wide ? [(1, 0, 1), (0, 0, 1), (0, 1, 3)] : [(0, 0, 1), (1, 0, 1), (2, 0, 1)];
        for (int i = 0; i < parts.Length; i++) { Grid.SetRow(parts[i], places[i].Row); Grid.SetColumn(parts[i], places[i].Column); Grid.SetRowSpan(parts[i], places[i].Rows); }
    }

    /// <summary>
    /// Builds the page again: for the first file, after the last one is gone, and after a change of
    /// language, theme or interface size. Everything else changes only its own part, so nothing moves.
    /// </summary>
    public void Render()
    {
        if (_closed) return;
        bool here = HasFocus();
        _next = null; _seek = null; _time = _percent = null; _part = null; _play = null; _list = null; _listTitle = null; _clear = null; _rows.Clear();
        _columns = _stage = null; _listCard = _playerCard = _optionsCard = null; _fitPicture = null;
        _screen?.SetMediaPlayer(null); _screen = null;
        _body.Children.Clear(); _bar.Child = null; _bar.Visibility = Visibility.Collapsed;
        _dropHint.BorderBrush = _host.Paint("SukutAccentBrush");
        _dropHint.Child = Hint();
        _notice = new Border { Visibility = Visibility.Collapsed };
        _body.Children.Add(_notice); PaintProblem();
        if (_items.Count == 0) StartPart();
        else
        {
            _listCard = ListPart();
            _playerCard = new Border { Style = (Style)Application.Current.Resources["SurfaceCard"], Padding = new Thickness(16) };
            _optionsCard = new Border { Style = (Style)Application.Current.Resources["SurfaceCard"], Padding = new Thickness(18), VerticalAlignment = VerticalAlignment.Top };
            _columns = new Grid { ColumnSpacing = 14, RowSpacing = 14 };
            foreach (var part in new[] { _listCard, _playerCard, _optionsCard }) _columns.Children.Add(part);
            _wide = _host.PageWidth >= 760; Arrange();
            ShowPlayer(); ShowOptions();
            _body.Children.Add(_columns);
        }
        Fit();
        _host.Dress(_root);
        // The button that was pressed may be gone, so the keyboard goes on from the main control of the new view.
        if (here && _next is { } next) DispatcherQueue.TryEnqueue(() => { if (next.IsLoaded) next.Focus(FocusState.Programmatic); });
    }
    private void PaintProblem()
    {
        if (_notice == null) return;
        _notice.Visibility = _problem.Length > 0 ? Visibility.Visible : Visibility.Collapsed;
        _notice.Child = null;
        if (_problem.Length == 0) return;
        var bar = new InfoBar { IsOpen = true, IsClosable = true, Severity = InfoBarSeverity.Warning, Message = Explain(_problem) };
        AutomationProperties.SetAutomationId(bar, "FileProblem");
        bar.Closed += (_, _) => { _problem = ""; PaintProblem(); };
        _notice.Child = bar;
    }
    // A pressed button may be replaced. The keyboard then goes on from what took its place.
    private void KeepFocus(bool here, FrameworkElement part)
    {
        if (here) DispatcherQueue.TryEnqueue(() => { if (part.IsLoaded) (Microsoft.UI.Xaml.Input.FocusManager.FindFirstFocusableElement(part) as Control)?.Focus(FocusState.Programmatic); });
    }
    private bool HasFocus(DependencyObject? part = null)
    {
        part ??= this;
        if (XamlRoot == null) return false;
        for (var at = Microsoft.UI.Xaml.Input.FocusManager.GetFocusedElement(XamlRoot) as DependencyObject; at != null; at = VisualTreeHelper.GetParent(at)) if (at == part) return true;
        return false;
    }

    private string Explain(string reason) => reason switch
    {
        "no_sound" => L("This video has no sound to filter.", "لا يوجد في هذا المقطع صوت لترشيحه."),
        "protected" => L("This file is protected, so it can’t be filtered.", "هذا الملف محمي، فلا يمكن ترشيحه."),
        "no_space" => L("There isn’t enough free space. Free some space and try again.", "المساحة الفارغة لا تكفي. وفّر مساحة ثم حاول مرة أخرى."),
        "save_failed" => L("The copy couldn’t be saved there. Try another folder.", "تعذّر حفظ النسخة هناك. جرّب مجلدًا آخر."),
        "same_file" => L("Choose another name. Sukut doesn’t replace your original.", "اختر اسمًا آخر. لا يستبدل سُكوت ملفك الأصلي."),
        "no_player" => L("This copy can’t be opened here. It may have been moved.", "تعذّر فتح هذه النسخة هنا، وربما نُقلت."),
        "unavailable" => L("This file can’t be opened. Choose it again.", "تعذّر فتح هذا الملف. اختره مرة أخرى."),
        _ => L("Windows can’t play this type of file.", "لا يستطيع ويندوز تشغيل هذا النوع من الملفات.")
    };

    // Small pieces

    // Gets the language's font at once. Changing it after the page is shown would move everything.
    private TextBlock Text(string text, double size = 14, bool bold = false, bool quiet = false, bool center = false)
    {
        var block = new TextBlock { Text = text, FontSize = size, TextWrapping = TextWrapping.Wrap };
        if (bold) block.FontWeight = Microsoft.UI.Text.FontWeights.SemiBold;
        if (quiet) block.Opacity = .72;
        if (center) { block.TextAlignment = TextAlignment.Center; block.HorizontalAlignment = HorizontalAlignment.Center; }
        ArabicTypography.Text(block, _host.Arabic);
        return block;
    }
    private static TextBlock OneLine(TextBlock block) { block.TextWrapping = TextWrapping.NoWrap; block.TextTrimming = TextTrimming.CharacterEllipsis; block.TextReadingOrder = TextReadingOrder.DetectFromContent; return block; }
    private static Border Card(params UIElement[] parts)
    {
        var stack = new StackPanel { Spacing = 14 };
        foreach (var part in parts) stack.Children.Add(part);
        return new Border { Style = (Style)Application.Current.Resources["SurfaceCard"], Padding = new Thickness(18), Child = stack };
    }
    /// <summary>A Windows symbol, or a line drawing on a 24 × 24 grid.</summary>
    private static FrameworkElement Icon(string sign, double size, Brush? colour = null)
    {
        if (sign.Length == 1)
        {
            var symbol = new FontIcon { Glyph = sign, FontSize = size };
            if (colour != null) symbol.Foreground = colour;
            return symbol;
        }
        var line = new Microsoft.UI.Xaml.Shapes.Path
        {
            Data = (Geometry)XamlBindingHelper.ConvertValue(typeof(Geometry), sign), Stroke = colour, StrokeThickness = 1.9,
            StrokeLineJoin = PenLineJoin.Round, StrokeStartLineCap = PenLineCap.Round, StrokeEndLineCap = PenLineCap.Round
        };
        var canvas = new Canvas { Width = 24, Height = 24 };
        canvas.Children.Add(line);
        return new Viewbox { Width = size + 4, Height = size + 4, Child = canvas, FlowDirection = FlowDirection.LeftToRight };
    }
    private static StackPanel Labelled(FrameworkElement icon, TextBlock text, double gap = 9)
    {
        icon.VerticalAlignment = text.VerticalAlignment = VerticalAlignment.Center;
        var row = new StackPanel { Orientation = Orientation.Horizontal, Spacing = gap };
        row.Children.Add(icon); row.Children.Add(text);
        return row;
    }
    private FrameworkElement Heading(string sign, string text) => Labelled(Icon(sign, 17, _host.Paint("SukutAccentBrush")), Text(text, 16, bold: true));
    private Border Badge(string sign, double size)
    {
        var icon = Icon(sign, size * .42, _host.Paint("SukutAccentBrush"));
        icon.HorizontalAlignment = HorizontalAlignment.Center; icon.VerticalAlignment = VerticalAlignment.Center;
        return new Border { Width = size, Height = size, CornerRadius = new CornerRadius(size * .3), Background = _host.Paint("SukutAccentContainerBrush"), Child = icon };
    }
    private Button Action(string sign, string text, string id, Action work, bool main = false)
    {
        var button = new Button
        {
            Content = Labelled(Icon(sign, 15, sign.Length > 1 ? _host.Paint(main ? "SukutOnAccentBrush" : "SukutAccentBrush") : null), Text(text)), MinHeight = 40, Padding = new Thickness(18, 8, 18, 8), CornerRadius = new CornerRadius(10),
            Style = (Style)Application.Current.Resources[main ? "AccentButtonStyle" : "SoftCard"], HorizontalContentAlignment = HorizontalAlignment.Center
        };
        AutomationProperties.SetName(button, text); AutomationProperties.SetAutomationId(button, id);
        button.Click += (_, _) => work();
        return button;
    }
    private Button Small(string sign, string name, string id, Action work)
    {
        var button = new Button { Content = Icon(sign, 13), Style = (Style)Application.Current.Resources["SoftCard"], Width = 32, Height = 32, MinWidth = 0, MinHeight = 0, Padding = new Thickness(0), CornerRadius = new CornerRadius(10), HorizontalContentAlignment = HorizontalAlignment.Center, Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent), BorderThickness = new Thickness(0), VerticalAlignment = VerticalAlignment.Center };
        AutomationProperties.SetName(button, name); AutomationProperties.SetAutomationId(button, id); ToolTipService.SetToolTip(button, name);
        button.Click += (_, _) => work();
        return button;
    }

    /// <summary>Choices of the same width, beside each other or in rows. Each has a picture and a name.</summary>
    private Grid Choices((string Sign, string Name, string Colour)[] names, int selected, string id, Action<int> chosen, bool rows = false)
    {
        var row = new Grid { ColumnSpacing = 8, RowSpacing = 8 };
        string group = id + ++_group;
        for (int i = 0; i < names.Length; i++)
        {
            int at = i; var (sign, name, colour) = names[i];
            if (rows) row.RowDefinitions.Add(new RowDefinition { Height = GridLength.Auto });
            else row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            var brush = _host.Paint(colour);
            var content = Labelled(Icon(sign, rows ? 18 : 15, brush), OneLine(Text(name, rows ? 15 : 14, bold: rows)), rows ? 12 : 9);
            content.HorizontalAlignment = rows ? HorizontalAlignment.Left : HorizontalAlignment.Center;
            var button = new RadioButton
            {
                Content = content, GroupName = group, IsChecked = i == selected, Style = (Style)Application.Current.Resources["Segment"], Width = double.NaN,
                MinHeight = rows ? 46 : 40, CornerRadius = new CornerRadius(rows ? 12 : 10), BorderBrush = brush, Padding = new Thickness(rows ? 14 : 8, 6, rows ? 14 : 8, 6),
                HorizontalContentAlignment = rows ? HorizontalAlignment.Left : HorizontalAlignment.Center
            };
            AutomationProperties.SetName(button, name); AutomationProperties.SetAutomationId(button, id + i);
            button.Checked += (_, _) => { if (!_painting) chosen(at); };
            if (rows) Grid.SetRow(button, i); else Grid.SetColumn(button, i);
            row.Children.Add(button);
        }
        return row;
    }

    // Start

    private void StartPart()
    {
        var accent = _host.Paint("SukutAccentBrush");
        var signs = new StackPanel { Orientation = Orientation.Horizontal, Spacing = 12, HorizontalAlignment = HorizontalAlignment.Center };
        signs.Children.Add(Badge(Film, 58)); signs.Children.Add(Badge(Note8, 58));
        var choose = Action(Plus, L("Choose files", "اختيار ملفات"), "FileChoose", () => _ = Pick(), main: true);
        choose.HorizontalAlignment = HorizontalAlignment.Center; choose.MinWidth = 190; _next = choose;
        var inside = new StackPanel { Spacing = 14, Padding = new Thickness(24, 34, 24, 30) };
        foreach (var part in new UIElement[] { signs, Text(L("Drop videos or recordings here", "أفلت المقاطع أو التسجيلات هنا"), 20, bold: true, center: true), choose,
            Text(L("MP4, MOV, MKV, MP3, M4A, WAV and more", "‏MP4 وMOV وMKV وMP3 وM4A وWAV وغيرها"), 13, quiet: true, center: true) }) inside.Children.Add(part);
        var zone = new Grid { Background = _host.Paint("PanelFill"), CornerRadius = new CornerRadius(15) };
        zone.Children.Add(new Rectangle { Stroke = accent, StrokeThickness = 1.5, StrokeDashArray = [5, 4], RadiusX = 15, RadiusY = 15, Opacity = .55 });
        zone.Children.Add(inside);
        _body.Children.Add(zone);

        var facts = new Grid { ColumnSpacing = 12, RowSpacing = 12 };
        (string, string, string)[] three =
        [
            (List, L("One file or many", "ملف واحد أو عدة ملفات"), L("Add them to a list and filter them in one go.", "أضفها إلى قائمة ورشّحها دفعة واحدة.")),
            (Compare, L("Listen first", "استمع أولًا"), L("Compare the original with the filtered sound.", "قارن الصوت الأصلي بالصوت بعد الترشيح.")),
            (Shield, L("Your originals are safe", "ملفاتك الأصلية محفوظة"), L("Sukut works on this computer and saves separate copies.", "يعمل سُكوت على هذا الحاسوب ويحفظ نسخًا منفصلة."))
        ];
        for (int i = 0; i < three.Length; i++)
        {
            var (sign, title, detail) = three[i];
            facts.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) });
            var stack = new StackPanel { Spacing = 7 };
            var icon = Icon(sign, 20, accent); icon.HorizontalAlignment = HorizontalAlignment.Left;
            stack.Children.Add(icon); stack.Children.Add(Text(title, 15, bold: true)); stack.Children.Add(Text(detail, 13, quiet: true));
            var card = new Border { Style = (Style)Application.Current.Resources["SurfaceCard"], Padding = new Thickness(18, 16, 18, 16), Child = stack };
            Grid.SetColumn(card, i); facts.Children.Add(card);
        }
        _body.Children.Add(facts);
    }
    private Border Hint()
    {
        var stack = new StackPanel { Spacing = 10, HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
        stack.Children.Add(Badge(Plus, 58)); stack.Children.Add(Text(L("Drop to add", "أفلت للإضافة"), 18, bold: true, center: true));
        return new Border { Background = _host.Paint("PanelFill"), Opacity = .95, CornerRadius = new CornerRadius(14), Child = stack };
    }

    // The list

    private Border ListPart()
    {
        var head = new Grid { ColumnSpacing = 8 };
        foreach (var width in new[] { new GridLength(1, GridUnitType.Star), GridLength.Auto, GridLength.Auto }) head.ColumnDefinitions.Add(new ColumnDefinition { Width = width });
        _listTitle = Text("", 16, bold: true);
        var title = Labelled(Icon(List, 17, _host.Paint("SukutAccentBrush")), _listTitle);
        title.VerticalAlignment = VerticalAlignment.Center; head.Children.Add(title);
        var add = Action(Plus, L("Add files", "إضافة ملفات"), "FileAdd", () => _ = Pick()); add.MinHeight = 34; add.Padding = new Thickness(14, 6, 14, 6); _next = add;
        Grid.SetColumn(add, 1); head.Children.Add(add);
        _clear = Action(Trash, L("Clear", "مسح القائمة"), "FileClear", Clear); _clear.MinHeight = 34; _clear.Padding = new Thickness(14, 6, 14, 6);
        Grid.SetColumn(_clear, 2); head.Children.Add(_clear);
        _list = new StackPanel { Spacing = 6 };
        PaintList();
        return Card(head, new ScrollViewer { Content = _list, MaxHeight = 330, HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled, VerticalScrollBarVisibility = ScrollBarVisibility.Auto });
    }

    /// <summary>Brings the rows in line with the list. Rows that stay are only updated, so nothing flickers.</summary>
    private void PaintList()
    {
        if (_list == null) return;
        foreach (var gone in _rows.Keys.Except(_items).ToList()) { _list.Children.Remove(_rows[gone].Root); _rows.Remove(gone); }
        foreach (var item in _items)
        {
            if (!_rows.ContainsKey(item)) { var row = _rows[item] = new RowView(this, item); _host.Dress(row.Root); _list.Children.Add(row.Root); }
            _rows[item].Paint();
        }
        KeepSoon();
        // The scroll bar gets its own room beside the buttons.
        _list.Margin = new Thickness(0, 0, _items.Count > 6 ? 18 : 0, 0);
        if (_listTitle != null) _listTitle.Text = _items.Count == 1 ? L("Your file", "ملفك") : L($"Your files ({_items.Count})", $"ملفاتك ({_items.Count})");
        if (_clear != null) _clear.Visibility = _items.Count > 1 ? Visibility.Visible : Visibility.Collapsed;
    }
    private void PaintRow(FileItem item) { KeepSoon(); if (_rows.TryGetValue(item, out var row)) row.Paint(); }

    private string ModeName(int mode) => mode switch { 2 => L("Custom Mix", "مزج مخصّص"), 3 => L("Strict", "صارم"), _ => L("Music Filter", "مرشّح الموسيقى") };
    private string Detail(FileItem item)
    {
        if (item.State == FileState.Failed) return Explain(item.Problem);
        if (item.State == FileState.Waiting) return L("Waiting", "في الانتظار");
        if (item.State == FileState.Saving) return L("Filtering…", "جارٍ الترشيح…");
        if (item.State == FileState.Saved) return L("Your copy is ready", "نسختك جاهزة");
        if (!item.Known) return L("Reading…", "جارٍ القراءة…");
        string time = item.Whole ? FileNames.Time(item.Duration) : FileNames.Time(item.Start) + " – " + FileNames.Time(item.End);
        return "\u2066" + time + "\u2069  ·  " + ModeName(item.Choices.Mode) + (item.HasVideo && !item.SavesVideo ? "  ·  " + L("Audio only", "الصوت فقط") : "");
    }

    /// <summary>One line of the list. It is made once and then only changes what is different.</summary>
    private sealed class RowView
    {
        private readonly FilePage _page;
        private readonly FileItem _item;
        private readonly Button _choose;
        private readonly Border _tile, _mark = new() { VerticalAlignment = VerticalAlignment.Center }, _side = new() { VerticalAlignment = VerticalAlignment.Center };
        private readonly TextBlock _detail;
        private readonly ProgressBar _part = new() { Maximum = 1, VerticalAlignment = VerticalAlignment.Bottom, Margin = new Thickness(12, 0, 12, -4), IsHitTestVisible = false };
        private TextBlock? _percent;
        private string _shown = "";
        public Grid Root { get; } = new() { ColumnSpacing = 4 };

        public RowView(FilePage page, FileItem item)
        {
            (_page, _item) = (page, item);
            var line = new Grid { ColumnSpacing = 14 };
            foreach (var width in new[] { GridLength.Auto, new GridLength(1, GridUnitType.Star), GridLength.Auto }) line.ColumnDefinitions.Add(new ColumnDefinition { Width = width });
            _tile = new Border { Width = 60, Height = 36, CornerRadius = new CornerRadius(8), Background = page._host.Paint("SukutAccentContainerBrush") };
            line.Children.Add(_tile);
            var texts = new StackPanel { Spacing = 1, VerticalAlignment = VerticalAlignment.Center };
            var name = OneLine(page.Text(item.Name, 14, bold: true)); name.Tag = ArabicTypography.AsIs; name.FontSize = 14; name.FontFamily = (FontFamily)Application.Current.Resources["ContentControlThemeFontFamily"];
            _detail = OneLine(page.Text("", 13)); _detail.Language = "en-US";  // the same digits as in the player
            texts.Children.Add(name); texts.Children.Add(_detail);
            Grid.SetColumn(texts, 1); line.Children.Add(texts);
            Grid.SetColumn(_mark, 2); line.Children.Add(_mark);
            _choose = new Button
            {
                Content = line, Style = (Style)Application.Current.Resources["SoftCard"], HorizontalAlignment = HorizontalAlignment.Stretch, HorizontalContentAlignment = HorizontalAlignment.Stretch,
                Padding = new Thickness(8, 5, 14, 5), MinHeight = 48, CornerRadius = new CornerRadius(12)
            };
            AutomationProperties.SetName(_choose, item.Name);
            _choose.Click += (_, _) => { if (!_item.Unreadable) _ = _page.Select(_item); };
            Root.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) }); Root.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            Root.Children.Add(_choose); Root.Children.Add(_part); Grid.SetColumn(_side, 1); Root.Children.Add(_side);
            Symbol();
            _ = Thumbnail();
        }

        public void Paint()
        {
            int at = _page._items.IndexOf(_item);
            bool selected = _item == _page._current;
            AutomationProperties.SetAutomationId(_choose, "FileRow" + at);
            AutomationProperties.SetItemStatus(_choose, selected ? _page.L("Selected", "محدّد") : _page.Detail(_item));
            _choose.Background = selected ? _page._host.Paint("SukutAccentContainerBrush") : new SolidColorBrush(Microsoft.UI.Colors.Transparent);
            _choose.BorderBrush = selected ? _page._host.Paint("SukutAccentBrush") : new SolidColorBrush(Microsoft.UI.Colors.Transparent);
            bool failed = _item.State == FileState.Failed;
            _detail.Text = _page.Detail(_item);
            _detail.Foreground = _page._host.Paint(failed ? "SukutWarningBrush" : _item.State == FileState.Saved ? "ModeOptimizedBrush" : "SecondaryText");
            _part.Visibility = _item.State == FileState.Saving ? Visibility.Visible : Visibility.Collapsed;
            Progress();
            string now = _item.State + (_item.Known ? "k" : "") + (_item.Unreadable ? "u" : "") + at;
            if (now == _shown) return;
            _shown = now; _percent = null;
            if (_item.Known) Symbol();
            _mark.Child = _item.State switch
            {
                FileState.Failed => Icon(Warning, 17, _page._host.Paint("SukutWarningBrush")),
                FileState.Saved => Icon(Tick, 17, _page._host.Paint("ModeOptimizedBrush")),
                FileState.Saving => _percent = _page.Text("", 14, bold: true),
                FileState.Ready when !_item.Known => new ProgressRing { IsActive = true, Width = 18, Height = 18 },
                _ => null
            };
            bool here = _page.HasFocus(_side);
            var buttons = new StackPanel { Orientation = Orientation.Horizontal };
            if (_item.Busy) buttons.Children.Add(_page.Small(Cross, _page.L("Cancel", "إلغاء"), "FileCancel" + at, () => _page.Cancel(_item)));
            else
            {
                if (_item.State == FileState.Saved)
                {
                    buttons.Children.Add(_page.Small(PlaySign, _page.L("Play the copy", "تشغيل النسخة"), "FileOpenCopy" + at, () => _page.Launch(_item.Saved, false)));
                    buttons.Children.Add(_page.Small(Folder, _page.L("Show in folder", "إظهار في المجلد"), "FileShowCopy" + at, () => _page.Launch(_item.Saved, true)));
                }
                buttons.Children.Add(_page.Small(Cross, _page.L("Remove from the list", "إزالة من القائمة"), "FileRemove" + at, () => _page.Remove(_item)));
            }
            _side.Child = buttons; _page.KeepFocus(here, _side);
            Progress();
        }
        public void Progress()
        {
            _part.Value = _item.Progress;
            if (_percent != null) _percent.Text = Percent(_item.Progress);
        }

        private bool Video => _item.Known ? _item.HasVideo : FileQueue.Endings.TakeWhile(x => x != ".m4a").Contains(System.IO.Path.GetExtension(_item.Path).ToLowerInvariant());
        private void Symbol()
        {
            if (_item.Picture is ImageSource kept) { Cover(kept); return; }
            var icon = Icon(Video ? Film : Note8, 18, _page._host.Paint("SukutAccentBrush"));
            icon.HorizontalAlignment = HorizontalAlignment.Center; icon.VerticalAlignment = VerticalAlignment.Center;
            _tile.Child = icon;
        }
        private void Cover(ImageSource picture) { _tile.Child = null; _tile.Background = new ImageBrush { ImageSource = picture, Stretch = Stretch.UniformToFill }; }

        /// <summary>A small picture from the video or its cover, when there is one.</summary>
        private async Task Thumbnail()
        {
            if (_item.Picture != null) return;
            try
            {
                var file = await StorageFile.GetFileFromPathAsync(_item.Path);
                var picture = new BitmapImage();
                using (var small = await file.GetThumbnailAsync(Video ? ThumbnailMode.VideosView : ThumbnailMode.MusicView, 190, ThumbnailOptions.UseCurrentScale))
                {
                    if (small is { Type: ThumbnailType.Image }) await picture.SetSourceAsync(small);
                    else if (!Video) return;
                    else
                    {
                        // Windows has no picture for this video yet. One is taken a little after the start.
                        var film = new Windows.Media.Editing.MediaComposition();
                        film.Clips.Add(await Windows.Media.Editing.MediaClip.CreateFromFileAsync(file));
                        using var frame = await film.GetThumbnailAsync(film.Duration * .1, 0, 120, Windows.Media.Editing.VideoFramePrecision.NearestKeyFrame);
                        await picture.SetSourceAsync(frame);
                    }
                }
                _item.Picture = picture; Cover(picture);
            }
            catch (Exception) { }
        }
    }
    private static string Percent(double part) => ((int)(part * 100)).ToString(System.Globalization.CultureInfo.InvariantCulture) + "%";

    // One recording

    /// <summary>The player: the picture, its controls, before and after, and trimming on the same timeline.</summary>
    private void ShowPlayer()
    {
        if (_playerCard == null) return;
        _painting = true;
        _seek = null; _time = null; _play = null; _fitPicture = null;
        var item = _current;
        var stack = new StackPanel { Spacing = 12 };
        // Every file gets the same room for its picture, so the page doesn't move from one to the next.
        _stage = Screen(item);
        stack.Children.Add(_stage);
        if (item is { Known: true })
        {
            stack.Children.Add(Controls(item));
            var under = new Grid { ColumnSpacing = 10 };
            under.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) }); under.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            const string accent = "SukutAccentBrush";
            under.Children.Add(Choices([(Speaker, L("Original", "الأصل"), accent), (FilterMark, L("Filtered", "بعد الترشيح"), accent)], _preview?.Original == true ? 0 : 1, "FileCompare",
                i => { if (_preview != null) _preview.Original = i == 0; }));
            stack.Children.Add(under);
            if (item.Duration.TotalSeconds >= 2 && _file is { } file)
            {
                var trim = Trim(file, item); trim.Visibility = _trimOpen ? Visibility.Visible : Visibility.Collapsed;
                var open = new ToggleButton { Content = Labelled(Icon(Scissors, 15), Text(L("Trim", "قص"))), IsChecked = _trimOpen, MinHeight = 40, Padding = new Thickness(16, 6, 16, 6), CornerRadius = new CornerRadius(10) };
                AutomationProperties.SetName(open, L("Trim", "قص")); AutomationProperties.SetAutomationId(open, "FileTrim");
                open.Click += (_, _) => { _trimOpen = open.IsChecked == true; trim.Visibility = _trimOpen ? Visibility.Visible : Visibility.Collapsed; };
                Grid.SetColumn(open, 1); under.Children.Add(open); stack.Children.Add(trim);
            }
        }
        _host.Dress(stack);
        _playerCard.Child = stack; _playerCard.Opacity = 1; _playerCard.IsHitTestVisible = true;
        _painting = false;
        Fit(); Follow(); PaintPlay(false); PaintWait();
    }
    /// <summary>While the next file opens, the player keeps its shape and shows that it is busy only if it takes a moment.</summary>
    private void PaintWait()
    {
        if (_playerCard == null) return;
        _playerCard.IsHitTestVisible = !_opening;
        if (!_opening || _stage == null) return;
        int turn = _generation; var stage = _stage;
        async void Later()
        {
            await Task.Delay(250);
            if (!_opening || turn != _generation || stage != _stage) return;
            stage.Children.Add(new Border { Background = _host.Paint("PanelFill"), Opacity = .6 });
            stage.Children.Add(new ProgressRing { IsActive = true, Width = 40, Height = 40 });
        }
        Later();
    }

    /// <summary>One panel holds everything that decides what this file's copy becomes.</summary>
    private void ShowOptions()
    {
        if (_optionsCard == null) return;
        _painting = true;
        var options = new StackPanel { Spacing = 14 };
        if (_current is { } item)
        {
            const string accent = "SukutAccentBrush";
            var levels = new StackPanel { Spacing = 10 };
            options.Children.Add(Text(L("Mode", "الوضع"), 16, bold: true));
            options.Children.Add(Choices([(FilterMark, ModeName(1), "ModeHalalBrush"), (MixMark, ModeName(2), "ModeOptimizedBrush"), (StrictMark, ModeName(3), "ModeStrictBrush")],
                item.Choices.Mode - 1, "FileMode", i => { Choose(item.Choices with { Mode = i + 1 }); Levels(levels, item); }, rows: true));
            Levels(levels, item); options.Children.Add(levels);
            options.Children.Add(Louder(item));
            // The choice stays in its place for a sound file too, so the page doesn't move between files.
            options.Children.Add(Line());
            options.Children.Add(Text(L("Save as", "الحفظ بصيغة"), 16, bold: true));
            bool picture = item.KeepsVideo || !item.Known;
            var kinds = Choices([(Film, L("Video", "مقطع مرئي"), accent), (Note8, L("Audio only", "الصوت فقط"), accent)], picture && !item.Choices.AudioOnly ? 0 : 1, "FileKind", i => Choose(item.Choices with { AudioOnly = i == 1 }));
            if (!picture) { var video = (Control)kinds.Children[0]; video.IsEnabled = false; ((UIElement)((RadioButton)video).Content).Opacity = .4; }
            options.Children.Add(kinds);
            if (item is { HasVideo: true, KeepsVideo: false }) options.Children.Add(Text(L("This video type can only be saved as audio.", "لا يمكن حفظ هذا النوع من المقاطع إلا صوتًا."), 13, quiet: true));
            if (_items.Count > 1) { options.Children.Add(Line()); options.Children.Add(ForAll()); }
        }
        _host.Dress(options);
        _optionsCard.Child = options;
        _painting = false;
        PaintActions();
    }
    /// <summary>Amplification for this file: a switch, and the level while it is on. It is heard at once and goes into the copy.</summary>
    private Border Louder(FileItem item)
    {
        var part = new StackPanel { Spacing = 6 };
        var head = new Grid { ColumnSpacing = 10, MinHeight = 34 };
        head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) }); head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        string name = L("Audio amplification", "تضخيم الصوت");
        var title = Labelled(Icon("\uE994", 17, _host.Paint("SukutAccentBrush")), Text(name, 14, bold: true)); title.VerticalAlignment = VerticalAlignment.Center;
        var on = new ToggleSwitch { IsOn = item.Choices.Louder, OnContent = "", OffContent = "", MinWidth = 42, VerticalAlignment = VerticalAlignment.Center };
        AutomationProperties.SetName(on, name); AutomationProperties.SetAutomationId(on, "FileLouder");
        Grid.SetColumn(on, 1); head.Children.Add(title); head.Children.Add(on);
        var level = Level("", L("Level", "المستوى"), "FileBoost", 1, FileChoices.MostBoost, item.Choices.Boost, x => "+" + x.ToString(System.Globalization.CultureInfo.InvariantCulture) + " dB", x => Choose(item.Choices with { Boost = x }));
        level.Visibility = item.Choices.Louder ? Visibility.Visible : Visibility.Collapsed;
        on.Toggled += (_, _) => { if (_painting) return; level.Visibility = on.IsOn ? Visibility.Visible : Visibility.Collapsed; Choose(item.Choices with { Louder = on.IsOn }); };
        part.Children.Add(head); part.Children.Add(level);
        return new Border { BorderBrush = _host.Paint("PanelStroke"), BorderThickness = new Thickness(1), CornerRadius = new CornerRadius(12), Padding = new Thickness(14, 8, 12, 8), Child = part };
    }
    /// <summary>Passes these settings on. The button says so for a moment, because the other files only change in the list.</summary>
    private Button ForAll()
    {
        string name = L("Use for all files", "تطبيقها على كل الملفات");
        var all = Action(Many, name, "FileSame", () => { }); all.HorizontalAlignment = HorizontalAlignment.Stretch; all.MinHeight = 42;
        all.Click += async (_, _) =>
        {
            ChooseForAll();
            var label = (StackPanel)all.Content; label.Children[0] = Icon(Tick, 15, _host.Paint("ModeOptimizedBrush")); ((FrameworkElement)label.Children[0]).VerticalAlignment = VerticalAlignment.Center;
            await Task.Delay(1500);
            label.Children[0] = Icon(Many, 15); ((FrameworkElement)label.Children[0]).VerticalAlignment = VerticalAlignment.Center;
        };
        ToolTipService.SetToolTip(all, L("The other files get this mode, amplification and format", "تأخذ بقية الملفات هذا الوضع والتضخيم والصيغة"));
        return all;
    }
    private Border Line() => new() { Height = 1, Background = _host.Paint("PanelStroke"), Margin = new Thickness(0, 6, 0, 6) };

    private Grid Screen(FileItem? item)
    {
        var place = new Grid();
        MediaPlayerElement? screen = null; Grid? frame = null;
        var session = _preview?.Picture.PlaybackSession;
        if (_preview != null && item is { HasVideo: true })
        {
            screen = _screen = new MediaPlayerElement { AreTransportControlsEnabled = false, Stretch = Stretch.Uniform, FlowDirection = FlowDirection.LeftToRight };
            AutomationProperties.SetAccessibilityView(screen, AccessibilityView.Raw);
            frame = new Grid { CornerRadius = new CornerRadius(12), HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center };
            frame.Children.Add(screen);
            screen.SetMediaPlayer(_preview.Picture);
            if (item.Picture is ImageSource still)
            {
                // The small picture stands in until the video's own first picture is there, instead of a black flash.
                var cover = new Border { Background = new ImageBrush { ImageSource = still, Stretch = Stretch.UniformToFill } };
                frame.Children.Add(cover);
                var player = _preview.Picture;
                async void Uncover() { await Task.Delay(180); frame.Children.Remove(cover); }
                void Opened(Windows.Media.Playback.MediaPlayer sender, object args) { player.MediaOpened -= Opened; DispatcherQueue.TryEnqueue(Uncover); }
                player.MediaOpened += Opened;
                if (session is { NaturalVideoWidth: > 0 }) Uncover();
            }
            place.Children.Add(frame);
        }
        else if (item != null)
        {
            var cover = new StackPanel { Spacing = 12, VerticalAlignment = VerticalAlignment.Center };
            bool sound = !item.Known || !item.HasVideo;
            var badge = Badge(sound ? Note8 : Film, 72); badge.HorizontalAlignment = HorizontalAlignment.Center;
            var name = OneLine(Text(item.Name, 15, bold: true, center: true)); name.Tag = ArabicTypography.AsIs;
            cover.Children.Add(badge); cover.Children.Add(name); place.Children.Add(cover);
        }
        _fitPicture = () =>
        {
            if (place.ActualWidth < 1 || _root.ActualHeight < 1) return;
            double tallest = Math.Round(Math.Min(Math.Clamp(_root.ActualHeight * (_wide ? .52 : .36), 180, 640), place.ActualWidth * 9 / 16));
            if (place.Height != tallest) place.Height = tallest;
            if (frame == null) return;
            double shape = session is { NaturalVideoWidth: > 0, NaturalVideoHeight: > 0 } ? (double)session.NaturalVideoWidth / session.NaturalVideoHeight : 16 / 9d;
            double width = Math.Round(Math.Min(place.ActualWidth, tallest * shape));
            if (frame.Width != width) { frame.Width = width; frame.Height = Math.Round(width / shape); }
        };
        place.SizeChanged += (_, _) => { if (_stage == place) _fitPicture?.Invoke(); };
        if (session != null && screen != null) session.NaturalVideoSizeChanged += (_, _) => DispatcherQueue.TryEnqueue(() => { if (_screen == screen) { frame!.Width = double.NaN; _fitPicture?.Invoke(); } });
        // The new picture begins at the size the last one had.
        if (_playerCard?.Child is StackPanel { Children: [Grid { Height: > 0 } last, ..] }) place.Height = last.Height;
        return place;
    }

    // Time runs from left to right in every language, as in other players.
    private Grid Controls(FileItem item)
    {
        var row = new Grid { FlowDirection = FlowDirection.LeftToRight, ColumnSpacing = 12 };
        foreach (var width in new[] { GridLength.Auto, new GridLength(1, GridUnitType.Star), GridLength.Auto }) row.ColumnDefinitions.Add(new ColumnDefinition { Width = width });
        _play = new Button { Width = 46, Height = 46, Padding = new Thickness(0), CornerRadius = new CornerRadius(23), Style = (Style)Application.Current.Resources["AccentButtonStyle"], Content = new FontIcon { FontSize = 17, Glyph = PlaySign } };
        AutomationProperties.SetAutomationId(_play, "FilePlay");
        _play.Click += (_, _) => TogglePlay();
        row.Children.Add(_play); _next = _play;
        _seek = new Slider { Maximum = item.Duration.TotalSeconds, StepFrequency = .1, SmallChange = 5, LargeChange = 15, IsThumbToolTipEnabled = false, VerticalAlignment = VerticalAlignment.Center };
        AutomationProperties.SetName(_seek, L("Position", "الموضع")); AutomationProperties.SetAutomationId(_seek, "FilePosition");
        _seek.ValueChanged += (_, args) =>
        {
            if (_painting) return;
            _position = TimeSpan.FromSeconds(args.NewValue);
            if (_preview is { Playing: true } playing) { playing.Pause(); _resume = true; }
            _preview?.Seek(_position); PaintTime();
        };
        void Released() { if (_resume) { _resume = false; _preview?.Play(); } }
        _seek.AddHandler(PointerReleasedEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler((_, _) => Released()), true);
        _seek.AddHandler(PointerCaptureLostEvent, new Microsoft.UI.Xaml.Input.PointerEventHandler((_, _) => Released()), true);
        _seek.AddHandler(KeyUpEvent, new Microsoft.UI.Xaml.Input.KeyEventHandler((_, _) => Released()), true);
        Grid.SetColumn(_seek, 1); row.Children.Add(_seek);
        _time = Text("", 13, quiet: true); _time.VerticalAlignment = VerticalAlignment.Center; _time.TextWrapping = TextWrapping.NoWrap;
        ValueWidth.Reserve(_time, false, FileNames.Time(item.Duration) + " / " + FileNames.Time(item.Duration));
        Grid.SetColumn(_time, 2); row.Children.Add(_time);
        return row;
    }
    private void PaintPlay(bool playing)
    {
        if (_play?.Content is not FontIcon icon) return;
        icon.Glyph = playing || _resume ? PauseSign : PlaySign;
        AutomationProperties.SetName(_play, playing ? L("Pause", "إيقاف مؤقت") : L("Play", "تشغيل"));
    }
    private void PaintTime()
    {
        if (_seek == null || _time == null || _current == null) return;
        bool previous = _painting; _painting = true;
        _seek.Value = _position.TotalSeconds; _painting = previous;
        _time.Text = FileNames.Time(_position) + " / " + FileNames.Time(_current.Duration);
        AutomationProperties.SetItemStatus(_seek, FileNames.Time(_position));
    }

    private void Levels(StackPanel panel, FileItem item)
    {
        panel.Children.Clear();
        panel.Visibility = item.Choices.Mode == 2 ? Visibility.Visible : Visibility.Collapsed;
        if (item.Choices.Mode != 2) return;
        if (item.Choices.Advanced is not { } stems)
            panel.Children.Add(Level(Speaker, L("Background sounds", "أصوات الخلفية"), "FileMix0", -20, 10, item.Choices.Background, x => Decibels(x, false), x => Choose(item.Choices with { Background = x })));
        else for (int i = 0; i < 3; i++)
        {
            int stem = i;
            panel.Children.Add(Level(i == 0 ? Microphone : i == 1 ? Note8 : Speaker, i == 0 ? L("Voice", "الصوت البشري") : i == 1 ? L("Music", "الموسيقى") : L("Background", "الخلفية"), "FileMix" + i, -21, 10, stems[i],
                x => Decibels(x, true), x => Choose(item.Choices with { Advanced = [.. item.Choices.Advanced!.Select((old, k) => k == stem ? x : old)] })));
        }
        _host.Dress(panel);
    }
    private string Decibels(int db, bool mutes) => mutes && db <= -21 ? L("Mute", "كتم") : (db > 0 ? "+" : "") + db.ToString(System.Globalization.CultureInfo.InvariantCulture) + " dB";

    private StackPanel Level(string sign, string name, string id, double least, double most, double value, Func<int, string> text, Action<int> commit)
    {
        var head = new Grid();
        head.Children.Add(sign.Length == 0 ? Text(name, 14, bold: true) : Labelled(Icon(sign, 15, _host.Paint("SukutAccentBrush")), Text(name, 14, bold: true)));
        var shown = Text(text((int)value), 14, bold: true); shown.HorizontalAlignment = HorizontalAlignment.Right; shown.FlowDirection = FlowDirection.LeftToRight;
        head.Children.Add(shown);
        var slider = new ReleasedSlider { Minimum = least, Maximum = most, StepFrequency = 1, Value = value, IsThumbToolTipEnabled = false, Style = (Style)Application.Current.Resources["LevelSlider"], Foreground = _host.Paint("SukutAccentBrush") };
        AutomationProperties.SetName(slider, name); AutomationProperties.SetAutomationId(slider, id); AutomationProperties.SetItemStatus(slider, shown.Text);
        slider.ValueChanged += (_, args) => { shown.Text = text((int)Math.Round(args.NewValue)); AutomationProperties.SetItemStatus(slider, shown.Text); };
        slider.ValueCommitted += (_, _) => { if (!_painting) commit((int)Math.Round(slider.Value)); };
        var part = new StackPanel { Spacing = 4, Tag = slider };
        part.Children.Add(head); part.Children.Add(slider);
        return part;
    }

    private StackPanel Trim(FileEngine file, FileItem item)
    {
        int seconds = (int)file.Duration.TotalSeconds;
        void Label() { PaintRow(item); PaintActions(); }
        string Clock(int x) => FileNames.Time(TimeSpan.FromSeconds(x));
        StackPanel? start = null, end = null;
        start = Level("", L("Start", "البداية"), "FileTrimStart", 0, seconds, Math.Floor(item.Start.TotalSeconds), Clock, async x =>
        {
            var slider = (ReleasedSlider)start!.Tag;
            int at = Math.Clamp(x, 0, Math.Max(0, (int)item.End.TotalSeconds - 1)); slider.Value = at;
            if ((int)item.Start.TotalSeconds == at) return;
            item.Cut(TimeSpan.FromSeconds(at), item.End); _position = item.Start; Label(); _preview?.Seek(item.Start); PaintTime();
            if (!item.SavesVideo || at == 0) return;
            // Show the point that will really be used when the picture is kept.
            var wanted = item.Start;
            var cut = await Task.Run(() => file.Cut(wanted));
            if (_file != file || item.Start != wanted || !item.SavesVideo) return;
            item.Cut(cut, item.End); _position = item.Start; slider.Value = Math.Floor(cut.TotalSeconds); Label(); _preview?.Seek(cut); PaintTime();
        });
        end = Level("", L("End", "النهاية"), "FileTrimEnd", 0, seconds, Math.Floor(item.End.TotalSeconds), Clock, x =>
        {
            int at = Math.Clamp(x, Math.Min(seconds, (int)item.Start.TotalSeconds + 1), seconds); ((ReleasedSlider)end!.Tag).Value = at;
            var chosen = at == seconds ? file.Duration : TimeSpan.FromSeconds(at);
            if (chosen == item.End) return;
            item.Cut(item.Start, chosen); Label();
        });
        foreach (var part in new[] { start, end }) ((ReleasedSlider)part.Tag).FlowDirection = FlowDirection.LeftToRight;
        var content = new StackPanel { Spacing = 8, Padding = new Thickness(2, 4, 2, 0) };
        content.Children.Add(start); content.Children.Add(end);
        if (file.KeepsVideo) content.Children.Add(Text(L("The start moves to the nearest earlier point where the picture can be cut.", "تنتقل البداية إلى أقرب نقطة سابقة يمكن قص الصورة عندها."), 13, quiet: true));
        return content;
    }

    /// <summary>
    /// What can be done with the open file and with the whole list. It stands below the page, where it
    /// always stays in sight and has room, however long the options are.
    /// </summary>
    private void PaintActions()
    {
        if (_columns == null) return;
        bool here = HasFocus(_bar);
        _percent = null; _part = null;
        _bar.Child = null;
        _bar.Visibility = _current == null ? Visibility.Collapsed : Visibility.Visible;
        if (_current is not { } item) return;
        var open = Open; int others = open.Count(x => x != item);
        FrameworkElement main;
        if (item.Busy)
        {
            var head = new Grid { ColumnSpacing = 10 };
            head.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) }); head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); head.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var text = Text(Detail(item), 14, bold: true); text.VerticalAlignment = VerticalAlignment.Center; head.Children.Add(text);
            _percent = Text("", 14, bold: true); _percent.VerticalAlignment = VerticalAlignment.Center; Grid.SetColumn(_percent, 1); head.Children.Add(_percent);
            var stop = Small(Cross, L("Cancel", "إلغاء"), "FileCancel", () => Cancel(item)); Grid.SetColumn(stop, 2); head.Children.Add(stop);
            _part = new ProgressBar { Maximum = 1 }; AutomationProperties.SetName(_part, L("Filtering…", "جارٍ الترشيح…"));
            main = new StackPanel { Spacing = 4, MinHeight = 46, Children = { head, _part } };
        }
        else if (item.State == FileState.Saved)
        {
            var title = Labelled(Icon(Tick, 16, _host.Paint("ModeOptimizedBrush")), Text(L("Your copy is ready", "نسختك جاهزة"), 14, bold: true));
            AutomationProperties.SetAutomationId(title.Children[1], "FileDone"); AutomationProperties.SetLiveSetting(title.Children[1], AutomationLiveSetting.Polite);
            var two = new Grid { ColumnSpacing = 8 }; two.ColumnDefinitions.Add(new ColumnDefinition()); two.ColumnDefinitions.Add(new ColumnDefinition());
            var play = Action(PlaySign, L("Play", "تشغيل"), "FileOpenCopy", () => Launch(item.Saved, false)); var show = Action(Folder, L("Folder", "المجلد"), "FileShowCopy", () => Launch(item.Saved, true));
            foreach (var button in new[] { play, show }) { button.HorizontalAlignment = HorizontalAlignment.Stretch; button.Padding = new Thickness(8, 6, 8, 6); }
            Grid.SetColumn(show, 1); two.Children.Add(play); two.Children.Add(show);
            main = new StackPanel { Spacing = 10, Children = { title, two } };
        }
        else
        {
            var start = Action(FilterMark, _items.Count == 1 ? L("Filter and save", "ترشيح وحفظ") : L("Filter this file", "ترشيح هذا الملف"), "FileSave", () => _ = Start([item]), main: true);
            start.HorizontalAlignment = HorizontalAlignment.Stretch; start.MinHeight = 46; start.IsEnabled = item.Known; main = start;
        }
        Button? every = null;
        if (others > 0)
        {
            every = Action(Many, L($"Filter all ({open.Count})", $"ترشيح الكل ({open.Count})"), "FileSaveAll", () => _ = Start(Open));
            every.HorizontalAlignment = HorizontalAlignment.Stretch; every.MinHeight = 44;
        }
        FrameworkElement foot;
        if (_items.Count > 1 && _folder.Length > 0)
        {
            var name = OneLine(Text(System.IO.Path.GetFileName(_folder.TrimEnd('\\')) is { Length: > 0 } last ? last : _folder, 13, quiet: true));
            var change = new HyperlinkButton { Content = Text(L("Change", "تغيير"), 13), Padding = new Thickness(6, 2, 6, 2) };
            AutomationProperties.SetName(change, L("Change the folder", "تغيير المجلد")); AutomationProperties.SetAutomationId(change, "FileFolder"); ToolTipService.SetToolTip(change, _folder);
            change.Click += (_, _) => _ = PickFolder();
            var row = new Grid { ColumnSpacing = 8 }; row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); row.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) }); row.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
            var icon = Icon(Folder, 15, _host.Paint("SukutAccentBrush")); icon.VerticalAlignment = name.VerticalAlignment = change.VerticalAlignment = VerticalAlignment.Center;
            Grid.SetColumn(name, 1); Grid.SetColumn(change, 2); row.Children.Add(icon); row.Children.Add(name); row.Children.Add(change); foot = row;
        }
        else { foot = Labelled(Icon(Shield, 14, _host.Paint("SukutAccentBrush")), Text(L("Your original stays as it is.", "يبقى الأصل كما هو."), 13, quiet: true)); foot.HorizontalAlignment = HorizontalAlignment.Left; }
        _bar.BorderBrush = _host.Paint("PanelStroke");
        var together = new Grid { ColumnSpacing = 14, Width = _body.Width, HorizontalAlignment = HorizontalAlignment.Center };
        together.ColumnDefinitions.Add(new ColumnDefinition { Width = new GridLength(1, GridUnitType.Star) }); together.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto }); together.ColumnDefinitions.Add(new ColumnDefinition { Width = GridLength.Auto });
        foot.VerticalAlignment = VerticalAlignment.Center; together.Children.Add(foot);
        if (every != null) { every.MinWidth = _wide ? 160 : 120; Grid.SetColumn(every, 1); together.Children.Add(every); }
        main.MinWidth = _wide ? 240 : 180; Grid.SetColumn(main, 2); together.Children.Add(main);
        _host.Dress(together); _bar.Child = together;
        PaintProgress(item);
        KeepFocus(here, _bar);
    }
    private void PaintProgress(FileItem item)
    {
        if (_rows.TryGetValue(item, out var row)) row.Progress();
        if (item != _current) return;
        if (_part != null) _part.Value = item.Progress;
        if (_percent != null) _percent.Text = item.State == FileState.Saving ? Percent(item.Progress) : "";
    }

    private void Launch(string path, bool folder)
    {
        try
        {
            using var started = folder
                ? System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo("explorer.exe") { UseShellExecute = false, Arguments = "/select,\"" + path + "\"" })
                : System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(path) { UseShellExecute = true });
        }
        catch (Exception) { Show("no_player"); }
    }
}
