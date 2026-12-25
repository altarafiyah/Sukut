using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Media;
using Windows.ApplicationModel.DataTransfer;
using Windows.Storage;

namespace Sukut;

/// <summary>What the page needs from the window.</summary>
public interface IFilePageHost
{
    bool Arabic { get; }
    Microsoft.UI.WindowId Window { get; }
    string Resources { get; }
    string Runtime { get; }
    /// <summary>The speaker behind live filtering while it is on, otherwise empty.</summary>
    string LiveOutput { get; }
    (int Mode, int Background, int[]? Advanced) CurrentMix { get; }
    /// <summary>The width of the page inside the window; the scroll bar stays at the window's edge.</summary>
    double PageWidth { get; }
    /// <summary>A colour of the theme the window shows now.</summary>
    Brush Paint(string key);
    /// <summary>Applies the language's font and the chosen interface size to new parts.</summary>
    void Dress(FrameworkElement part);
    Task<ContentDialogResult> Ask(ContentDialog dialog);
}

/// <summary>
/// "Filter a file": a list of videos and audio recordings. Each has its own settings and can be
/// played before and after filtering. Copies are made one after the other in the background, while
/// the page stays usable. Everything stays on this computer and the originals are only read.
/// This part is the work; FilePageView.cs draws it.
/// </summary>
public sealed partial class FilePage : UserControl
{
    private readonly IFilePageHost _host;
    private readonly DispatcherTimer _tick = new() { Interval = TimeSpan.FromMilliseconds(100) };
    private readonly List<FileItem> _items = [];
    private FileItem? _current;
    private FileEngine? _file;
    private FilePreview? _preview;
    private string _problem = "", _folder = "";
    private bool _opening, _closed, _painting, _resume, _trimOpen, _reading, _picking, _working, _wide;
    private int _generation;
    private TimeSpan _position;

    public bool Saving => _working;
    private string L(string en, string ar) => _host.Arabic ? ar : en;
    private FileChoices Live { get { var (mode, background, advanced) = _host.CurrentMix; return new(mode, background, advanced, false); } }
    /// <summary>The files a copy can be made of now.</summary>
    private List<FileItem> Open => [.. _items.Where(x => !x.Unreadable && !x.Busy && x.State != FileState.Saved)];

    public FilePage(IFilePageHost host)
    {
        _host = host;
        AllowDrop = true;
        AutomationProperties.SetAutomationId(this, "FilePage");
        Content = Frame();
        DragOver += (_, args) =>
        {
            if (_picking || !args.DataView.Contains(StandardDataFormats.StorageItems)) return;
            args.AcceptedOperation = DataPackageOperation.Copy;
            args.DragUIOverride.Caption = L("Add to the list", "إضافة إلى القائمة");
            _dropHint.Visibility = Visibility.Visible;
        };
        DragLeave += (_, _) => _dropHint.Visibility = Visibility.Collapsed;
        Drop += async (_, args) =>
        {
            _dropHint.Visibility = Visibility.Collapsed;
            if (_picking || !args.DataView.Contains(StandardDataFormats.StorageItems)) return;
            var wait = args.GetDeferral();
            try { Add((await args.DataView.GetStorageItemsAsync()).OfType<StorageFile>().Select(x => x.Path)); }
            catch (Exception) { Show("unavailable"); }
            finally { wait.Complete(); }
        };
        _tick.Tick += (_, _) => Follow();
        // Leaving the page pauses it. Copies that are being saved continue.
        Unloaded += (_, _) => { _preview?.Pause(); _tick.Stop(); Keep(); };
        _later.Tick += (_, _) => Keep();
        CleanUp();
        var before = Recall();
        Render();
        if (before != null) _ = Select(before);
        if (_items.Count > 0) _ = Read();
    }

    // The list is still there the next time, with every setting. Only paths and settings are written down.

    private readonly DispatcherTimer _later = new() { Interval = TimeSpan.FromMilliseconds(700) };
    private string ListFile => Path.Combine(_host.Runtime, "sukut-files.json");
    private void KeepSoon() { if (!_closed) { _later.Stop(); _later.Start(); } }
    private void Keep()
    {
        _later.Stop();
        try
        {
            if (_items.Count == 0 && _folder.Length == 0) { File.Delete(ListFile); return; }
            var kept = new KeptFiles(_folder, [.. _items.Where(x => !x.Unreadable).Select(x => x.Keep(x == _current))]);
            Directory.CreateDirectory(_host.Runtime);
            File.WriteAllText(ListFile + ".new", System.Text.Json.JsonSerializer.Serialize(kept, SukutJsonContext.Default.KeptFiles));
            File.Move(ListFile + ".new", ListFile, overwrite: true);
        }
        catch (Exception) { /* A list that can't be written down is only gone the next time. */ }
    }
    private FileItem? Recall()
    {
        FileItem? open = null;
        try
        {
            if (!File.Exists(ListFile) || System.Text.Json.JsonSerializer.Deserialize(File.ReadAllText(ListFile), SukutJsonContext.Default.KeptFiles) is not { } kept) return null;
            if (!string.IsNullOrEmpty(kept.Folder) && Directory.Exists(kept.Folder)) _folder = kept.Folder;
            // Files that were moved or deleted meanwhile are left out.
            foreach (var file in kept.Files ?? [])
            {
                if (string.IsNullOrEmpty(file.Path) || !File.Exists(file.Path) || _items.Any(x => x.Path.Equals(file.Path, StringComparison.OrdinalIgnoreCase))) continue;
                var item = FileItem.From(file); _items.Add(item);
                if (file.Current) open = item;
            }
        }
        catch (Exception) { return null; }
        return open ?? _items.FirstOrDefault();
    }

    private void Show(string reason) { if (_closed) return; _problem = reason == "cancelled" ? "" : reason; PaintProblem(); }

    // The list

    public void Add(IEnumerable<string> paths)
    {
        if (_closed) return;
        var added = FileQueue.Add(_items, paths, Live);
        if (added.Count == 0) return;
        _problem = "";
        if (_current == null) _ = Select(added[0]); else { PaintList(); ShowOptions(); }
        _ = Read();
    }

    private void Clear()
    {
        foreach (var item in _items) item.Work?.Cancel();
        ++_generation; Release();
        _items.Clear(); _current = null; _opening = false; _problem = ""; KeepSoon();
        Render();
    }

    private void Remove(FileItem item)
    {
        int at = _items.IndexOf(item);
        if (at < 0) return;
        item.Work?.Cancel();
        _items.RemoveAt(at);
        if (_items.Count == 0) { Clear(); return; }
        if (item != _current) { PaintList(); ShowOptions(); return; }
        if (Next(at) is { } next) { _current = null; _ = Select(next); }
        else { ++_generation; Release(); _current = null; _opening = false; Render(); }
    }
    private FileItem? Next(int from) => _items.Skip(from).Concat(_items.Take(Math.Max(0, from))).FirstOrDefault(x => !x.Unreadable);

    /// <summary>Finds the length of the other files, one at a time, so the list can show it.</summary>
    private async Task Read()
    {
        if (_reading) return;
        _reading = true;
        try
        {
            while (!_closed && _items.FirstOrDefault(x => !x.Known && !x.Unreadable && !x.Busy && x != _current) is { } item)
            {
                string resources = _host.Resources, problem = "";
                try { using var file = await Task.Run(() => new FileEngine(item.Path, resources)); item.Learn(file.Duration, file.HasVideo, file.KeepsVideo); }
                catch (FileProblem error) { problem = error.Reason; }
                catch (Exception) { problem = "unavailable"; }
                if (problem.Length > 0 && item != _current && !item.Known) item.Fail(problem, unreadable: true);
                if (!_closed) { PaintList(); PaintActions(); }
            }
        }
        finally { _reading = false; }
    }

    /// <summary>
    /// Opens one recording of the list in the player. The page keeps its shape: the earlier picture
    /// stays, dimmed, until the new one is ready.
    /// </summary>
    private async Task Select(FileItem item)
    {
        if (_closed || item == _current && (_file != null || _opening)) return;
        int turn = ++_generation;
        _preview?.Pause(); _resume = false; _tick.Stop();
        bool first = _current == null && _file == null;
        _current = item; _problem = ""; _opening = true; _trimOpen = false;
        if (first || _columns == null) Render(); else { PaintProblem(); PaintList(); PaintWait(); if (item.Known) ShowOptions(); }
        FileEngine? file = null; FilePreview? preview = null; string problem = "";
        try
        {
            string resources = _host.Resources;
            file = await Task.Run(() => new FileEngine(item.Path, resources));
            preview = new FilePreview(file, item.Choices.Mix);
            await preview.Open(_host.LiveOutput);
        }
        catch (FileProblem error) { problem = error.Reason; }
        catch (Exception) { problem = "unavailable"; }
        if (problem.Length > 0 || turn != _generation || _closed) { preview?.Dispose(); if (file != null) _ = Task.Run(file.Dispose); file = null; preview = null; }
        if (turn != _generation || _closed) return;
        _opening = false;
        Release();
        if (file == null || preview == null) { Unreadable(item, problem); return; }
        _file = file; _preview = preview;
        item.Learn(file.Duration, file.HasVideo, file.KeepsVideo);
        _position = item.Start; _trimOpen = !item.Whole;
        if (_position > TimeSpan.Zero) preview.Seek(_position);
        preview.Changed += () => DispatcherQueue.TryEnqueue(() => { if (_preview == preview) Follow(); });
        preview.Failed += reason => DispatcherQueue.TryEnqueue(() => { if (_preview == preview) { ++_generation; Release(); Unreadable(item, reason); } });
        ShowPlayer(); ShowOptions(); PaintList();
    }

    // One file alone goes back to the start with the reason. In a longer list the file keeps its place and says why.
    private void Unreadable(FileItem item, string reason)
    {
        _current = null;
        if (_items.Count <= 1) { _items.Clear(); _problem = reason; Render(); return; }
        item.Fail(reason, unreadable: true);
        if (Next(_items.IndexOf(item)) is { } next) _ = Select(next); else Render();
    }

    /// <summary>A new choice for the open file. Its preview follows at once.</summary>
    private void Choose(FileChoices choices)
    {
        if (_painting || _current is not { } item) return;
        item.Choose(choices); KeepSoon();
        if (!_opening) _preview?.SetMix(choices.Mix);
        PaintRow(item); PaintActions();
    }
    private void ChooseForAll()
    {
        if (_current is not { } from) return;
        foreach (var item in _items) if (!item.Unreadable && !item.Busy) item.Choose(from.Choices);
        PaintList(); PaintActions();
    }

    // Playing

    private void TogglePlay()
    {
        if (_preview == null || _current == null || _opening) return;
        if (_preview.Playing) { _preview.Pause(); return; }
        if (_position < _current.Start || _position >= _current.End - TimeSpan.FromMilliseconds(100)) { _position = _current.Start; _preview.Seek(_position); }
        _preview.Play(); _tick.Start();
    }
    private void Follow()
    {
        if (_preview == null || _current == null || _opening) { _tick.Stop(); return; }
        bool playing = _preview.Playing;
        if (playing)
        {
            // The player reports "running" a little after Play, when the timer may have stopped again.
            if (!_tick.IsEnabled) _tick.Start();
            _position = _preview.Position;
            if (_position >= _current.End) { _position = _current.End; _preview.Pause(); playing = false; }
        }
        else if (!_resume) _tick.Stop();
        PaintPlay(playing); PaintTime();
    }

    // Choosing and saving

    private async Task Pick()
    {
        if (_picking) return;
        _preview?.Pause(); _picking = true;
        List<string> paths = [];
        try
        {
            var picker = new Microsoft.Windows.Storage.Pickers.FileOpenPicker(_host.Window);
            foreach (string type in FileQueue.Endings) picker.FileTypeFilter.Add(type);
            paths = [.. (await picker.PickMultipleFilesAsync()).Select(x => x.Path)];
        }
        catch (Exception) { Show("unavailable"); }
        finally { _picking = false; }
        if (paths.Count > 0) Add(paths);
    }

    private async Task<bool> PickFolder()
    {
        if (_picking) return false;
        _picking = true;
        try
        {
            var picker = new Microsoft.Windows.Storage.Pickers.FolderPicker(_host.Window);
            if (await picker.PickSingleFolderAsync() is not { } chosen) return false;
            _folder = chosen.Path; PaintActions(); return true;
        }
        catch (Exception) { Show("save_failed"); return false; }
        finally { _picking = false; }
    }

    /// <summary>
    /// Puts files in line to be filtered. One file alone gets a name and a place. In a list, the
    /// folder is asked for once and each copy gets its own name there.
    /// </summary>
    private async Task Start(List<FileItem> items)
    {
        items.RemoveAll(x => x.Busy || x.Unreadable || !_items.Contains(x));
        if (_picking || items.Count == 0) return;
        _preview?.Pause();
        string single = "";
        if (_items.Count == 1)
        {
            _picking = true;
            try
            {
                bool video = items[0].SavesVideo; string ending = Ending(items[0]);
                var picker = new Microsoft.Windows.Storage.Pickers.FileSavePicker(_host.Window) { SuggestedFileName = FileNames.Suggestion(items[0].Path), DefaultFileExtension = ending };
                picker.FileTypeChoices.Add(video ? L("Video", "مقطع مرئي") : L("Audio", "صوت"), new List<string> { ending });
                if (await picker.PickSaveFileAsync() is not { } chosen) return;
                single = FileNames.WithEnding(chosen.Path, ending);
            }
            catch (Exception) { Show("save_failed"); return; }
            finally { _picking = false; }
        }
        else if (!Directory.Exists(_folder) && !await PickFolder()) return;
        _problem = ""; PaintProblem();
        foreach (var item in items)
        {
            if (item.Busy || !_items.Contains(item)) continue;
            item.State = FileState.Waiting; item.Problem = ""; item.Progress = 0; item.Work = new CancellationTokenSource(); item.Target = single;
        }
        PaintList(); PaintActions();
        _ = WorkThrough();
    }
    private void Cancel(FileItem item)
    {
        if (item.State == FileState.Waiting) { item.Work = null; item.State = FileState.Ready; }
        else item.Work?.Cancel();
        PaintRow(item); PaintActions();
    }
    private static string Ending(FileItem item) => item.SavesVideo ? ".mp4" : ".m4a";

    /// <summary>Makes the copies one after the other. More files can join the line meanwhile.</summary>
    private async Task WorkThrough()
    {
        if (_working) return;
        _working = true;
        try
        {
            while (!_closed && _items.FirstOrDefault(x => x.State == FileState.Waiting) is { Work: { } work } item)
            {
                string problem = "cancelled";
                if (!work.IsCancellationRequested)
                {
                    item.State = FileState.Saving; PaintRow(item); PaintActions();
                    problem = await Save(item, work.Token);
                }
                item.Work = null; item.State = FileState.Ready;
                if (problem.Length == 0) item.State = FileState.Saved;
                else if (problem != "cancelled") item.Fail(problem, unreadable: false);
                if (!_closed) { PaintList(); PaintActions(); }
            }
        }
        finally { _working = false; }
    }

    private async Task<string> Save(FileItem item, CancellationToken cancel)
    {
        FileEngine? file = null; string target = item.Target, problem = "", folder = _folder;
        try
        {
            string resources = _host.Resources;
            // Its own reader, so the player can move on to another file meanwhile.
            file = await Task.Run(() => new FileEngine(item.Path, resources));
            item.Learn(file.Duration, file.HasVideo, file.KeepsVideo);
            var (start, end, video, mix) = (item.Start, item.End, item.SavesVideo, item.Choices.Mix);
            if (target.Length == 0) target = FileQueue.Target(folder, item.Path, Ending(item), File.Exists);
            var progress = new Progress<double>(part => { if (item.State == FileState.Saving) { item.Progress = part; PaintProgress(item); } });
            Remember(target);
            await Task.Run(() => file.Save(target, start, end, video, mix, progress, cancel));
            item.Saved = target;
        }
        catch (FileProblem error) { problem = error.Reason; }
        catch (Exception) { problem = "save_failed"; }
        finally { if (file != null) _ = Task.Run(file.Dispose); }
        Forget();
        // The save dialog may have made an empty file with the chosen name.
        if (item.Target.Length > 0 && problem.Length > 0 && problem != "same_file") try { if (new FileInfo(target) is { Exists: true, Length: 0 } empty) empty.Delete(); } catch (Exception) { }
        return problem;
    }

    /// <summary>True when nothing is being saved, or when the person chose to stop.</summary>
    public async Task<bool> MayClose()
    {
        if (!Saving) return true;
        var dialog = new ContentDialog
        {
            Title = L("Stop saving?", "هل تريد إيقاف الحفظ؟"), Content = L("The unfinished copy will be removed. Your original stays as it is.", "ستُحذف النسخة غير المكتملة، ويبقى الأصل كما هو."),
            PrimaryButtonText = L("Stop", "إيقاف"), CloseButtonText = L("Keep saving", "متابعة الحفظ"), DefaultButton = ContentDialogButton.Close
        };
        if (await _host.Ask(dialog) != ContentDialogResult.Primary) return !Saving;
        await Stop();
        return true;
    }
    public async Task Stop()
    {
        foreach (var item in _items) item.Work?.Cancel();
        for (int i = 0; i < 100 && Saving; i++) await Task.Delay(50);
    }

    // The unfinished copy has its own name. If Windows closes Sukut meanwhile, the next visit removes it.
    private string Note => Path.Combine(_host.Runtime, "sukut-file-unfinished.txt");
    private void Remember(string target) { try { Directory.CreateDirectory(_host.Runtime); File.WriteAllText(Note, target + ".sukut-part"); } catch (Exception) { } }
    private void Forget() { try { File.Delete(Note); } catch (Exception) { } }
    private void CleanUp()
    {
        try
        {
            if (!File.Exists(Note)) return;
            string left = File.ReadAllText(Note);
            if (left.EndsWith(".sukut-part", StringComparison.Ordinal) && File.Exists(left)) File.Delete(left);
            File.Delete(Note);
        }
        catch (Exception) { }
    }

    private void Release()
    {
        _tick.Stop(); _resume = false;
        var (preview, file) = (_preview, _file); _preview = null; _file = null;
        // The player must let go of its element before the element goes away.
        _screen?.SetMediaPlayer(null); _screen = null; _fitPicture = null;
        preview?.Dispose();
        if (file != null) _ = Task.Run(file.Dispose);
    }
    public void Close() { if (_closed) return; Keep(); ++_generation; foreach (var item in _items) item.Work?.Cancel(); Release(); _closed = true; }
}
