using System.Text.Json;
using Xunit;

namespace Sukut.Tests;

public class WindowsUpdateTests
{
    private static readonly Dictionary<uint, ProcessLink> Tree = new()
    {
        [1] = new(0, "explorer.exe"), [10] = new(1, "msedge.exe"), [11] = new(10, "msedge.exe"),
        [20] = new(1, "Discord.exe"), [21] = new(20, "discord.exe"), [30] = new(1, "vlc.exe"), [31] = new(1, "vlc.exe"),
        [40] = new(41, "loop.exe"), [41] = new(40, "loop.exe")
    };

    [Fact]
    public void AppsWithSeveralProcessesAppearOnce()
    {
        var apps = SourceAppDiscovery.Merge([new() { Pid = 11, Name = "msedge" }, new() { Pid = 21, Name = "Discord" }],
            [new() { Pid = 10, Name = "Microsoft Edge" }, new() { Pid = 20, Name = "Discord" }, new() { Pid = 30, Name = "vlc" }, new() { Pid = 31, Name = "vlc" }], Tree);
        Assert.Equal(["Discord", "Microsoft Edge", "vlc", "vlc"], apps.Select(app => app.Name));
        // The audio process: Windows refuses to route Discord through its main one.
        Assert.Equal(new uint[] { 21, 11 }, apps.Take(2).Select(app => app.Pid));
    }

    [Theory]
    [InlineData(10u, 10u)]
    [InlineData(11u, 11u)]
    [InlineData(99u, 11u)]
    public void ASavedChoiceStaysSelected(uint saved, uint expected) => Assert.Equal(expected,
        Assert.Single(SourceAppDiscovery.Merge([new() { Pid = 11, Name = "msedge" }], [new() { Pid = 10, Name = "Microsoft Edge" }], Tree, saved)).Pid);

    [Fact]
    public void ProcessLoopsEndAndTheLiveListContainsThisProcess()
    {
        Assert.True(SourceAppDiscovery.Root(40, Tree) is 40 or 41);
        Assert.True(SourceAppDiscovery.Processes().ContainsKey((uint)Environment.ProcessId));
        Assert.True(File.Exists(SourceAppDiscovery.ProcessPath((uint)Environment.ProcessId)));
    }

    [Theory]
    [InlineData("{\"Compact\":true}", 82, true)]
    [InlineData("{\"Compact\":false}", 100, false)]
    [InlineData("{}", 100, false)]
    [InlineData("{\"Compact\":true,\"InterfaceScale\":74}", 74, true)]
    [InlineData("{\"Compact\":true,\"InterfaceScale\":90}", 90, true)]
    [InlineData("{\"Compact\":true,\"InterfaceScale\":3}", 82, true)]
    public void CompactUsersKeepTheirSize(string saved, int scale, bool compact)
    {
        var preferences = JsonSerializer.Deserialize(saved, SukutJsonContext.Default.UiPreferences)!.Copy();
        Assert.Equal((scale, compact), (preferences.InterfaceScale, preferences.Compact));
    }

    private const string Host = @"C:\Apps\Sukut\app\Sukut.exe";

    [Fact]
    public void StartupStateFollowsWindows()
    {
        string command = WindowsStartup.Command(Host);
        Assert.Equal("\"" + Host + "\" --tray", command);
        Assert.Equal(StartupState.Off, WindowsStartup.Read(null, null, command));
        Assert.Equal(StartupState.On, WindowsStartup.Read(command, null, command));
        Assert.Equal(StartupState.On, WindowsStartup.Read(command, [2, 0, 0], command));
        // Turned off in Task Manager.
        Assert.Equal(StartupState.Off, WindowsStartup.Read(command, [3, 0, 0], command));
        Assert.Equal(StartupState.Off, WindowsStartup.Read("\"D:\\Other\\Sukut.exe\" --tray", null, command));
    }

    [Fact]
    public void OnlyAnEntryForAMissingFolderIsRepaired()
    {
        string command = WindowsStartup.Command(Host), other = "\"D:\\Old\\Sukut.exe\" --tray";
        Assert.True(WindowsStartup.Stale(other, command, _ => false));
        Assert.False(WindowsStartup.Stale(other, command, _ => true));
        Assert.False(WindowsStartup.Stale(command, command, _ => false));
        Assert.False(WindowsStartup.Stale(null, command, _ => false));
        Assert.False(WindowsStartup.Stale("D:\\unquoted.exe", command, _ => false));
    }
}
