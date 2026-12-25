using System.Diagnostics;
using System.Runtime.InteropServices;

namespace Sukut;

internal readonly record struct ProcessLink(uint Parent, string Executable);

// On-demand UI discovery only. The engine still captures the selected PID and
// its descendants; no capture, routes or audio-session lifetime changes here.
internal static class SourceAppDiscovery
{
    // Edge, Chrome, Discord and similar apps show a window in one process and
    // play audio in a child. Group them by process tree, not by name: separate
    // copies of one program stay separate choices.
    internal static List<SourceApp> Merge(IEnumerable<SourceApp> sessions, IEnumerable<SourceApp> windows,
        IReadOnlyDictionary<uint, ProcessLink>? processes = null, uint selected = 0)
    {
        var groups = new Dictionary<uint, SourceApp>();
        // Sessions come first and keep their own PID. Windows can refuse to
        // resolve an audio route from the main process (Discord does).
        foreach (var app in sessions.Concat(windows))
        {
            if (app.Pid == 0 || app.Name is "codex-computer-use" or "TextInputHost" or "SukutWindow" or "Sukut") continue;
            uint root = Root(app.Pid, processes);
            app.Name = DisplayName(app.Name);
            if (!groups.TryAdd(root, app) && app.Pid == selected)
            {
                app.Name = groups[root].Name;
                groups[root] = app;
            }
        }
        // A saved choice can be another process of a listed app. Keep it
        // selected instead of showing the app as unavailable.
        if (selected != 0 && processes?.ContainsKey(selected) == true && groups.TryGetValue(Root(selected, processes), out var match) && match.Pid != selected)
            groups[Root(selected, processes)] = new SourceApp { Pid = selected, Name = match.Name };
        return groups.Values.OrderBy(app => app.Name, StringComparer.CurrentCultureIgnoreCase).ToList();
    }

    // The furthest ancestor that runs the same program.
    internal static uint Root(uint pid, IReadOnlyDictionary<uint, ProcessLink>? processes)
    {
        if (processes == null || !processes.TryGetValue(pid, out var link)) return pid;
        for (int depth = 0; depth < 16; depth++)
        {
            if (link.Parent == 0 || link.Parent == pid || !processes.TryGetValue(link.Parent, out var parent) ||
                !string.Equals(parent.Executable, link.Executable, StringComparison.OrdinalIgnoreCase)) break;
            pid = link.Parent;
            link = parent;
        }
        return pid;
    }

    internal static string DisplayName(string name) => name switch
    {
        "msedge" => "Microsoft Edge", "chrome" => "Google Chrome", "firefox" => "Firefox",
        "steam" or "steamwebhelper" => "Steam", "ProtonVPN.Client" => "Proton VPN", _ => name
    };

    internal static Task<List<SourceApp>> RunningWindows() => Task.Run(() =>
    {
        var result = new List<SourceApp>();
        using var current = Process.GetCurrentProcess();
        int session = current.SessionId;
        foreach (var process in Process.GetProcesses())
        {
            using (process)
            {
                try
                {
                    if (process.Id == Environment.ProcessId || process.SessionId != session ||
                        process.MainWindowHandle == IntPtr.Zero || string.IsNullOrWhiteSpace(process.MainWindowTitle)) continue;
                    string name = process.ProcessName;
                    if (name is "Sukut" or "SukutWindow" or "explorer" or "ApplicationFrameHost" or "SystemSettings" or "TextInputHost" or "codex-computer-use") continue;
                    // An inaccessible or terminated process cannot be selected reliably.
                    if (string.IsNullOrEmpty(ProcessPath(checked((uint)process.Id)))) continue;
                    result.Add(new SourceApp { Pid = checked((uint)process.Id), Name = DisplayName(name) });
                }
                catch { /* Protected or closing windows do not hide other apps. */ }
            }
        }
        return result;
    });

    // Unlike Process.MainModule this needs no permission to read the process's
    // memory, so apps that run elevated or protected still have a path.
    internal static string? ProcessPath(uint pid)
    {
        IntPtr process = OpenProcess(0x1000, false, pid);
        if (process == IntPtr.Zero) return null;
        try
        {
            var buffer = new char[32768];
            uint length = (uint)buffer.Length;
            return QueryFullProcessImageName(process, 0, buffer, ref length) ? new string(buffer, 0, (int)length) : null;
        }
        finally { CloseHandle(process); }
    }

    internal static Dictionary<uint, ProcessLink> Processes()
    {
        var result = new Dictionary<uint, ProcessLink>();
        IntPtr snapshot = CreateToolhelp32Snapshot(2, 0);
        if (snapshot == new IntPtr(-1)) return result;
        try
        {
            var entry = new ProcessEntry { Size = (uint)Marshal.SizeOf<ProcessEntry>() };
            for (bool more = Process32First(snapshot, ref entry); more; more = Process32Next(snapshot, ref entry))
                result[entry.Pid] = new(entry.Parent, entry.Executable);
        }
        finally { CloseHandle(snapshot); }
        return result;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct ProcessEntry
    {
        internal uint Size, Usage, Pid;
        internal IntPtr Heap;
        internal uint Module, Threads, Parent;
        internal int Priority;
        internal uint Flags;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 260)] internal string Executable;
    }
    [DllImport("kernel32.dll")] private static extern IntPtr CreateToolhelp32Snapshot(uint flags, uint process);
    [DllImport("kernel32.dll", EntryPoint = "Process32FirstW", CharSet = CharSet.Unicode)] private static extern bool Process32First(IntPtr snapshot, ref ProcessEntry entry);
    [DllImport("kernel32.dll", EntryPoint = "Process32NextW", CharSet = CharSet.Unicode)] private static extern bool Process32Next(IntPtr snapshot, ref ProcessEntry entry);
    [DllImport("kernel32.dll")] private static extern IntPtr OpenProcess(uint access, bool inherit, uint process);
    [DllImport("kernel32.dll")] private static extern bool CloseHandle(IntPtr handle);
    [DllImport("kernel32.dll", EntryPoint = "QueryFullProcessImageNameW", CharSet = CharSet.Unicode)]
    private static extern bool QueryFullProcessImageName(IntPtr process, uint flags, [Out] char[] path, ref uint length);
}
