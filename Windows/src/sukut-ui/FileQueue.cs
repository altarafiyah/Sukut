namespace Sukut;

public enum FileState { Ready, Waiting, Saving, Saved, Failed }

/// <summary>What one file's copy becomes. Every file in the list has its own.</summary>
public sealed record FileChoices(int Mode, int Background, int[]? Advanced, bool AudioOnly, bool Louder = false, int Boost = 6)
{
    public const int MostBoost = 20;
    public FileMix Mix => FileMix.For(Mode, Background, Advanced) with { Boost = Louder ? Math.Clamp(Boost, 0, MostBoost) : 0 };
}

/// <summary>What is written down about one file, so the list is still there the next time.</summary>
public sealed record KeptFile(string Path, int Mode, int Background, int[]? Advanced, bool AudioOnly, bool Louder, int Boost, long Start, long End, string Saved, bool Current);
public sealed record KeptFiles(string Folder, List<KeptFile> Files);

/// <summary>One recording in the list of "Filter a file".</summary>
public sealed class FileItem(string path, FileChoices choices)
{
    public string Path { get; } = path;
    public string Name => System.IO.Path.GetFileName(Path);
    public FileState State { get; set; }
    /// <summary>Why it can't be opened or saved.</summary>
    public string Problem { get; set; } = "";
    /// <summary>It can't be opened at all, so there is nothing to choose or save.</summary>
    public bool Unreadable { get; private set; }
    public FileChoices Choices { get; private set; } = choices;
    public double Progress { get; set; }
    /// <summary>Stops this file's copy while it waits or is being made.</summary>
    public CancellationTokenSource? Work { get; set; }
    public bool Busy => State is FileState.Waiting or FileState.Saving;
    public bool SavesVideo => KeepsVideo && !Choices.AudioOnly;
    /// <summary>True once the file was opened and the facts below are filled in.</summary>
    public bool Known { get; private set; }
    public TimeSpan Duration { get; private set; }
    public bool HasVideo { get; private set; }
    public bool KeepsVideo { get; private set; }
    public TimeSpan Start { get; private set; }
    public TimeSpan End { get; private set; }
    /// <summary>The chosen name of a single copy; empty when it goes to the folder under its own name.</summary>
    public string Target { get; set; } = "";
    public string Saved { get; set; } = "";
    /// <summary>The small picture in the list, kept so it is made only once.</summary>
    public object? Picture { get; set; }
    public bool Whole => Start == TimeSpan.Zero && End == Duration;

    public void Learn(TimeSpan duration, bool video, bool keeps)
    {
        if (Known) return;
        Known = true; Duration = End = duration; HasVideo = video; KeepsVideo = keeps;
        // The trimmed part from the last time, if it still fits.
        if (_kept is { } part && part.End > part.Start && part.End <= duration) (Start, End) = part;
        _kept = null;
    }
    private (TimeSpan Start, TimeSpan End)? _kept;
    public KeptFile Keep(bool current) => new(Path, Choices.Mode, Choices.Background, Choices.Advanced, Choices.AudioOnly, Choices.Louder, Choices.Boost,
        (_kept?.Start ?? Start).Ticks, (_kept?.End ?? End).Ticks, State == FileState.Saved ? Saved : "", current);
    public static FileItem From(KeptFile kept)
    {
        static int Level(int db, int least, int most) => Math.Clamp(db, least, most);
        var advanced = kept.Advanced is { Length: 3 } stems ? stems.Select(db => Level(db, -21, 10)).ToArray() : null;
        var item = new FileItem(kept.Path, new(Level(kept.Mode, 1, 3), Level(kept.Background, -20, 10), advanced, kept.AudioOnly, kept.Louder, Level(kept.Boost, 1, FileChoices.MostBoost)));
        if (kept.End > 0) item._kept = (TimeSpan.FromTicks(Math.Max(0, kept.Start)), TimeSpan.FromTicks(kept.End));
        if (!string.IsNullOrEmpty(kept.Saved) && File.Exists(kept.Saved)) { item.State = FileState.Saved; item.Saved = kept.Saved; }
        return item;
    }
    public void Fail(string reason, bool unreadable) { State = FileState.Failed; Problem = reason; Unreadable = unreadable; }

    // A finished copy no longer matches after a change, so the file can be filtered again. The copy itself stays.
    public void Choose(FileChoices choices) { if (Choices == choices) return; Choices = choices; Reopen(); }
    public void Cut(TimeSpan start, TimeSpan end) { if (Start == start && End == end) return; Start = start; End = end; Reopen(); }
    public void Reopen() { if (Busy || Unreadable) return; State = FileState.Ready; Problem = ""; }
}

public static class FileQueue
{
    public static readonly string[] Endings = [".mp4", ".m4v", ".mov", ".mkv", ".avi", ".wmv", ".webm", ".3gp", ".m4a", ".mp3", ".wav", ".aac", ".flac", ".wma", ".ogg", ".opus"];

    /// <summary>Adds the files that are not in the list yet, in their order, and returns the new ones.</summary>
    public static List<FileItem> Add(List<FileItem> list, IEnumerable<string> paths, FileChoices choices)
    {
        var added = new List<FileItem>();
        foreach (string path in paths)
        {
            if (path.Length == 0 || list.Any(x => x.Path.Equals(path, StringComparison.OrdinalIgnoreCase))) continue;
            var item = new FileItem(path, choices);
            list.Add(item); added.Add(item);
        }
        return added;
    }

    /// <summary>A name in the folder that nothing uses yet: "Lecture – Sukut.mp4", then "Lecture – Sukut (2).mp4".</summary>
    public static string Target(string folder, string original, string ending, Func<string, bool> used)
    {
        string stem = FileNames.Suggestion(original), path = System.IO.Path.Combine(folder, stem + ending);
        for (int i = 2; used(path); i++) path = System.IO.Path.Combine(folder, stem + " (" + i.ToString(System.Globalization.CultureInfo.InvariantCulture) + ")" + ending);
        return path;
    }
}
