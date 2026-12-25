using System.Runtime.InteropServices;
using System.Text;

namespace Sukut;

/// <summary>Why a recording cannot be opened or saved; each reason has its own message.</summary>
public sealed class FileProblem(string reason) : Exception(reason)
{
    public string Reason { get; } = reason;
}

/// <summary>The levels for one file, in dB. They are separate from the live settings. Boost makes the filtered sound louder.</summary>
public readonly record struct FileMix(int Voice, int Music, int Background, int Boost = 0)
{
    /// <summary>The same gains the live modes use. Advanced sliders mute at -21.</summary>
    public static FileMix For(int mode, int background, int[]? advanced) => mode switch
    {
        3 => new(0, -100, -100),
        2 when advanced is [var voice, var music, var other] => new(Mute(voice), Mute(music), Mute(other)),
        2 => new(0, -100, Math.Clamp(background, -20, 10)),
        _ => new(0, -100, 0)
    };
    private static int Mute(int db) => db <= -21 ? -100 : Math.Min(db, 10);
}

public static class FileNames
{
    /// <summary>"Lecture.mp4" becomes "Lecture – Sukut".</summary>
    public static string Suggestion(string original)
    {
        string stem = Path.GetFileNameWithoutExtension(original).Trim();
        if (stem.EndsWith("– Sukut", StringComparison.Ordinal)) stem = stem[..^7].Trim();
        return (stem.Length == 0 ? "Sukut" : stem) + " – Sukut";
    }
    public static string Time(TimeSpan time)
    {
        if (time < TimeSpan.Zero) time = TimeSpan.Zero;
        var c = System.Globalization.CultureInfo.InvariantCulture;
        return time.TotalHours >= 1 ? ((int)time.TotalHours).ToString(c) + time.ToString(@"\:mm\:ss", c) : time.ToString(@"m\:ss", c);
    }
    /// <summary>The chosen name with the ending that matches the content.</summary>
    public static string WithEnding(string path, string ending) =>
        path.EndsWith(ending, StringComparison.OrdinalIgnoreCase) ? path : path + ending;
}

/// <summary>One open recording in the native engine. It needs neither the audio host nor a cable.</summary>
public sealed class FileEngine : IDisposable
{
    private const string Library = "SukutEngine.dll";
    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)] private static extern int Sukut_FileError(byte[] output, int capacity);
    [DllImport(Library, CallingConvention = CallingConvention.Cdecl, CharSet = CharSet.Unicode)] private static extern IntPtr Sukut_FileOpen(string path, string resources, out long duration, out int video);
    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)] private static extern void Sukut_FileClose(IntPtr file);
    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)] private static extern long Sukut_FileCut(IntPtr file, long time);
    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)] private static extern int Sukut_FileSeek(IntPtr file, long time, int voice, int music, int background, int boost);
    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)] private static extern int Sukut_FileRead(IntPtr file, short[] filtered, short[] original, int frames);
    private delegate int Progress(double part);
    [DllImport(Library, CallingConvention = CallingConvention.Cdecl, CharSet = CharSet.Unicode)]
    private static extern int Sukut_FileSave(IntPtr file, string target, long start, long end, int video, int voice, int music, int background, int boost, Progress progress);

    private readonly ReaderWriterLockSlim _life = new();
    private IntPtr _file;
    public string Path { get; }
    public TimeSpan Duration { get; }
    public bool HasVideo { get; }
    /// <summary>The picture can be copied without encoding it again.</summary>
    public bool KeepsVideo { get; }

    /// <summary>Slow: call it away from the window's thread.</summary>
    public FileEngine(string path, string resources)
    {
        Path = path;
        _file = Sukut_FileOpen(path, resources, out long duration, out int video);
        if (_file == IntPtr.Zero) throw Problem();
        Duration = TimeSpan.FromTicks(duration); HasVideo = video != 0; KeepsVideo = video == 2;
    }

    // The reason is kept per thread, so it is read right after the failed call.
    private static FileProblem Problem()
    {
        var text = new byte[64];
        int length = Sukut_FileError(text, text.Length);
        return new FileProblem(length > 1 && length <= text.Length ? Encoding.ASCII.GetString(text, 0, length - 1) : "unsupported");
    }
    private T Use<T>(Func<IntPtr, T> work, T closed)
    {
        _life.EnterReadLock();
        try { return _file == IntPtr.Zero ? closed : work(_file); }
        finally { _life.ExitReadLock(); }
    }
    public TimeSpan Cut(TimeSpan time) => TimeSpan.FromTicks(Use(file => Sukut_FileCut(file, time.Ticks), time.Ticks));
    public void Seek(TimeSpan time, FileMix mix) { if (Use(file => Sukut_FileSeek(file, time.Ticks, mix.Voice, mix.Music, mix.Background, mix.Boost), 0) < 0) throw Problem(); }
    public int Read(short[] filtered, short[] original)
    {
        int frames = Use(file => Sukut_FileRead(file, filtered, original, Math.Min(filtered.Length, original.Length) / 2), 0);
        return frames >= 0 ? frames : throw Problem();
    }
    public void Save(string target, TimeSpan start, TimeSpan end, bool video, FileMix mix, IProgress<double> progress, CancellationToken cancel)
    {
        Progress report = part => { progress.Report(part); return cancel.IsCancellationRequested ? 0 : 1; };
        int result = Use(file => Sukut_FileSave(file, target, start.Ticks, end.Ticks, video ? 1 : 0, mix.Voice, mix.Music, mix.Background, mix.Boost, report), 0);
        GC.KeepAlive(report);
        if (result < 0) throw Problem();
    }
    public void Dispose()
    {
        _life.EnterWriteLock();
        try { if (_file != IntPtr.Zero) Sukut_FileClose(_file); _file = IntPtr.Zero; }
        finally { _life.ExitWriteLock(); }
    }
}
