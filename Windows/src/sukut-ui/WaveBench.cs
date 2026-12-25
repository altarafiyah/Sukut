namespace Sukut;

/// <summary>
/// A window without the engine that only goes from mode to mode, to see how smooth that is.
/// Only in test builds made with SUKUT_TIMING, and only when SUKUT_WAVE_BENCH names a folder for the results.
/// </summary>
internal static class WaveBench
{
#if SUKUT_TIMING
    internal static readonly string? Folder = Environment.GetEnvironmentVariable("SUKUT_WAVE_BENCH");
    internal static bool On => !string.IsNullOrEmpty(Folder);
#else
    internal const bool On = false;
#endif
}

public sealed partial class ShellView
{
#if SUKUT_TIMING
    private async Task RunWaveBench()
    {
        var lines = new List<string>();
        var watch = System.Diagnostics.Stopwatch.StartNew();
        var gaps = new List<double>(); double last = 0;
        void Frame(object? sender, object args) { double now = watch.Elapsed.TotalMilliseconds; if (last > 0) gaps.Add(now - last); last = now; }
        double Cpu() { var me = System.Diagnostics.Process.GetCurrentProcess(); me.Refresh(); return me.TotalProcessorTime.TotalMilliseconds; }
        async Task Measure(string name, int milliseconds, Action change)
        {
            gaps.Clear(); last = 0; double cpu = Cpu(), start = watch.Elapsed.TotalMilliseconds;
            Microsoft.UI.Xaml.Media.CompositionTarget.Rendering += Frame;
            double begin = watch.Elapsed.TotalMilliseconds; change(); double busy = watch.Elapsed.TotalMilliseconds - begin;
            await Task.Delay(milliseconds);
            Microsoft.UI.Xaml.Media.CompositionTarget.Rendering -= Frame;
            double took = watch.Elapsed.TotalMilliseconds - start; gaps.Sort();
            lines.Add(FormattableString.Invariant($"{name}: call {busy:0.0} ms, window frames {gaps.Count * 1000 / took:0}/s, middle gap {gaps[gaps.Count / 2]:0.0}, longest {gaps[^1]:0.0} ms, cpu {(Cpu() - cpu) * 100 / took:0}%"));
        }
        void Mode(int mode) { _mode = _selectedMode = mode; _status = "Active"; RenderModeDetails(mode); RefreshHomeAppearance(); }
        // A picture for the stores: Sukut on, with a neutral device name and no sound.
        if (Environment.GetEnvironmentVariable("SUKUT_PICTURE") == "1")
        {
            var speakers = new Endpoint { Id = "picture", Name = "Speakers (Realtek Audio)" };
            _outputs = [speakers]; _endpoints = [speakers]; _preferences.Output = speakers.Id;
            Mode(1); RenderEngineRow(); RenderSourceAppChoices();
            await Task.Delay(1500);
            File.WriteAllText(Path.Combine(WaveBench.Folder!, "bench-begin.txt"), "picture");
            await Task.Delay(12000); Environment.Exit(0);
        }
        await Task.Delay(3500);
        File.WriteAllText(Path.Combine(WaveBench.Folder!, "bench-begin.txt"), $"{AppWindow.Position.X} {AppWindow.Position.Y} {AppWindow.Size.Width} {AppWindow.Size.Height}");
        await Measure("turn on", 700, () => Mode(1));
        await Task.Delay(900);
        for (int round = 0; round < 3; round++)
            foreach (int mode in new[] { 3, 2, 1 }) { await Measure("to mode " + mode, 520, () => Mode(mode)); await Task.Delay(480); }
        File.WriteAllText(Path.Combine(WaveBench.Folder!, "bench-rest.txt"), "");
        foreach (string name in new[] { "just after a change", "at rest", "behind other windows" })
        {
            if (name[0] == 'j') { Mode(3); await Task.Delay(700); }
            if (name[0] == 'a') await Task.Delay(4500);
            if (name[0] == 'b') { _inUse = false; StirWaves(); UpdateWave(); await Task.Delay(200); }
            double before = Cpu(); await Task.Delay(2500);
            lines.Add(FormattableString.Invariant($"{name}: cpu {(Cpu() - before) / 25:0.0}%"));
        }
        File.WriteAllLines(Path.Combine(WaveBench.Folder!, "bench.txt"), lines);
        await Task.Delay(300); Environment.Exit(0);
    }
#endif
}
