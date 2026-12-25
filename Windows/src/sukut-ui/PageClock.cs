namespace Sukut;

/// <summary>Measures how long a page switch keeps the window busy. Only in test builds made with SUKUT_TIMING.</summary>
internal static class PageClock
{
#if SUKUT_TIMING
    private static readonly System.Diagnostics.Stopwatch Watch = System.Diagnostics.Stopwatch.StartNew();
    private static double _start, _sync, _last, _worst;
    private static int _frames, _page;
    private static bool _on;
    public static void Begin(int page) { _page = page; _start = Watch.Elapsed.TotalMilliseconds; _last = _start; _worst = 0; _frames = 0; if (!_on) { _on = true; Microsoft.UI.Xaml.Media.CompositionTarget.Rendering += Frame; } }
    public static void Built() => _sync = Watch.Elapsed.TotalMilliseconds - _start;
    private static double _first;
    private static void Frame(object? sender, object args)
    {
        double now = Watch.Elapsed.TotalMilliseconds; _worst = Math.Max(_worst, now - _last); _last = now; _frames++;
        if (_frames == 2) _first = now - _start;
        if (now - _start < 900) return;
        Microsoft.UI.Xaml.Media.CompositionTarget.Rendering -= Frame; _on = false;
        try { File.AppendAllText(Path.Combine(AppLocations.RuntimeDirectory, "page-clock.txt"), FormattableString.Invariant($"page {_page} built {_sync:0} shown {_first:0} longest-gap {_worst:0} frames {_frames}\n")); } catch (IOException) { }
    }
#else
    [System.Diagnostics.Conditional("SUKUT_TIMING")] public static void Begin(int page) { }
    [System.Diagnostics.Conditional("SUKUT_TIMING")] public static void Built() { }
#endif
}
