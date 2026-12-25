using Microsoft.Win32;

namespace Sukut;

internal enum StartupState { Off, On, BlockedByUser, BlockedByPolicy }

/// <summary>
/// "Start with Windows". Windows owns the setting, so it is read back each time
/// and never kept in Sukut's preferences. Sukut opens in the tray only; it does
/// not turn filtering on.
/// </summary>
internal static class WindowsStartup
{
    internal const string TaskId = "SukutStartup", ValueName = "Sukut";
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    // Task Manager and Windows Settings record "off" here and leave the Run entry.
    private const string ApprovedKey = @"Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved\Run";

    internal static string Command(string host) => "\"" + Path.GetFullPath(host) + "\" --tray";

    // Decides from the registry values alone, so tests never touch the real key.
    internal static StartupState Read(string? command, byte[]? approved, string expected)
    {
        if (!string.Equals(command, expected, StringComparison.OrdinalIgnoreCase)) return StartupState.Off;
        return approved is { Length: > 0 } && (approved[0] & 1) != 0 ? StartupState.Off : StartupState.On;
    }

    // The entry belongs to a Sukut folder that was moved or deleted.
    internal static bool Stale(string? command, string expected, Func<string, bool> exists)
    {
        if (string.IsNullOrEmpty(command) || string.Equals(command, expected, StringComparison.OrdinalIgnoreCase) || command[0] != '"') return false;
        int end = command.IndexOf('"', 1);
        return end > 1 && !exists(command[1..end]);
    }

    internal static async Task<StartupState> Get(string host)
    {
        if (AppLocations.IsPackaged) return Map((await Windows.ApplicationModel.StartupTask.GetAsync(TaskId)).State);
        return await Task.Run(() =>
        {
            string expected = Command(host);
            using var run = Registry.CurrentUser.OpenSubKey(RunKey);
            string? command = run?.GetValue(ValueName) as string;
            using var approved = Registry.CurrentUser.OpenSubKey(ApprovedKey);
            var approval = approved?.GetValue(ValueName) as byte[];
            if (Stale(command, expected, File.Exists))
            {
                // Follow the moved folder. A choice made in Task Manager stays.
                using var write = Registry.CurrentUser.CreateSubKey(RunKey);
                write.SetValue(ValueName, command = expected);
            }
            return Read(command, approval, expected);
        });
    }

    internal static async Task<StartupState> Set(string host, bool enabled)
    {
        if (AppLocations.IsPackaged)
        {
            var task = await Windows.ApplicationModel.StartupTask.GetAsync(TaskId);
            if (enabled) return Map(await task.RequestEnableAsync());
            task.Disable();
            return Map(task.State);
        }
        await Task.Run(() =>
        {
            using var run = Registry.CurrentUser.CreateSubKey(RunKey);
            if (enabled) run.SetValue(ValueName, Command(host));
            else run.DeleteValue(ValueName, false);
            // The user just chose in Sukut; an older choice no longer applies.
            using var approved = Registry.CurrentUser.OpenSubKey(ApprovedKey, true);
            approved?.DeleteValue(ValueName, false);
        });
        return await Get(host);
    }

    private static StartupState Map(Windows.ApplicationModel.StartupTaskState state) => state switch
    {
        Windows.ApplicationModel.StartupTaskState.Enabled or Windows.ApplicationModel.StartupTaskState.EnabledByPolicy => StartupState.On,
        Windows.ApplicationModel.StartupTaskState.DisabledByUser => StartupState.BlockedByUser,
        Windows.ApplicationModel.StartupTaskState.DisabledByPolicy => StartupState.BlockedByPolicy,
        _ => StartupState.Off
    };
}
