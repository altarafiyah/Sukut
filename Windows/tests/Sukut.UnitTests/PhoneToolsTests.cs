using Xunit;

namespace Sukut;
public sealed class PhoneToolsTests
{
    [Theory]
    [InlineData("AdbWinApi.dll")]
    [InlineData("AdbWinUsbApi.dll")]
    [InlineData("adb.exe")]
    [InlineData(null)]
    public void UsbToolsMustBeCompleteBeforeLaunch(string? missing)
    {
        string folder = Directory.CreateTempSubdirectory("sukut-usb-").FullName;
        try
        {
            using var stream = new MemoryStream();
            using (var zip = new System.IO.Compression.ZipArchive(stream, System.IO.Compression.ZipArchiveMode.Create, true))
                foreach (string name in new[] { "AdbWinApi.dll", "AdbWinUsbApi.dll", "adb.exe" })
                {
                    if (name == missing) continue;
                    using var file = zip.CreateEntry("platform-tools/" + name).Open();
                    file.WriteByte(42);
                }
            stream.Position = 0;
            using var input = new System.IO.Compression.ZipArchive(stream);
            if (missing == null) PhoneTools.ExtractTools(input, folder);
            else Assert.Throws<IOException>(() => PhoneTools.ExtractTools(input, folder));
            Assert.Equal(missing == null, PhoneTools.Complete(folder));
        }
        finally
        {
            foreach (var path in Directory.EnumerateFiles(folder)) File.Delete(path);
            Directory.Delete(folder);
        }
    }

    [Fact]
    public async Task TransientOfflineStateIsRefreshedWithoutResettingAdb()
    {
        int calls = 0;
        var devices = await PhoneTools.DiscoverDevices(() => Task.FromResult(
            ++calls == 1 ? "USB1 offline\n" : "USB1 device model:Phone\n"), _ => Task.CompletedTask);
        Assert.Equal(2, calls);
        Assert.Equal("device", Assert.Single(devices).State);
    }
    [Fact]
    public async Task UnauthorizedPhoneIsNotRetriedOrTreatedAsOnline()
    {
        int calls = 0;
        var devices = await PhoneTools.DiscoverDevices(() => { calls++; return Task.FromResult("USB1 unauthorized\n"); });
        Assert.Equal(1, calls);
        Assert.Equal("unauthorized", Assert.Single(devices).State);
    }
    [Theory]
    [InlineData("Xiaomi 14T Pro\n\n\n\n\n\nMy phone\n", "Xiaomi 14T Pro")]
    [InlineData("\n\n\nOnePlus 12\n\n\nOnePlus\n", "OnePlus 12")]
    [InlineData("\r\n\r\n\r\n\r\n\r\n\r\nGalaxy S24\r\n", "Galaxy S24")]
    [InlineData("\n\n\n\n\n\nnull\n", "")]
    [InlineData("/system/bin/sh: settings: not found\n", "")]
    public void AModelNumberIsReplacedByTheNameOfThePhone(string answer, string name) => Assert.Equal(name, PhoneTools.FirstName(answer));
    [Fact]
    public void TwoPhonesOfTheSameKindCanBeToldApart()
    {
        PhoneDevice one = new("AAAA1111", "device", "M1") { Name = "Phone" }, two = new("BBBB2222", "device", "M1") { Name = "Phone" }, other = new("CCCC3333", "unauthorized", "M2");
        PhoneDevice[] all = [one, two, other];
        Assert.Equal("Phone · 1111", one.LabelAmong(all)); Assert.Equal("Phone · 2222", two.LabelAmong(all)); Assert.Equal("M2", other.LabelAmong(all)); Assert.Equal("Phone", one.LabelAmong([one, other]));
    }
    [Fact]
    public void AStaleOfflineWirelessEntryDoesNotHideTheSingleConnectedUsbPhone()
    {
        var devices = PhoneTools.ParseDevices("192.168.1.2:5555 offline\nUSB1 device model:Phone\n");
        Assert.Equal("USB1", PhoneTools.SelectDevice(devices, "192.168.1.2:5555")?.Serial);
        var changed = PhoneTools.ParseDevices("USB1 device model:Phone\nUSB2 device model:Tablet\n");
        Assert.Equal("USB1", PhoneTools.SelectDevice(changed, "USB1")?.Serial);
        Assert.Null(PhoneTools.SelectDevice(changed, null));
    }
    [Fact]
    public void BetaVersionMetadataCanBeBundledWithoutChangingUpdateCodeSemantics()
    {
        var version = PhoneTools.ParseSukutBundleVersion("0.4.0-beta.1\n38\n");
        Assert.Equal("0.4.0-beta.1", version.Version);
        Assert.Equal(38, version.Code);
        Assert.True(new SukutInstallation(37, version.Code, version.Version).CanUpdate);
    }
    [Fact]
    public void BundleVersionAndUpdateDecisionsKeepNewerInstalls()
    {
        var version = PhoneTools.ParseSukutBundleVersion("0.3.30\n36\n");
        Assert.Equal("0.3.30", version.Version); Assert.Equal(36, version.Code);
        Assert.True(new SukutInstallation(35, 36, version.Version).CanUpdate);
        Assert.False(new SukutInstallation(null, 36, version.Version).CanUpdate);
        Assert.False(new SukutInstallation(36, 36, version.Version).CanUpdate);
        Assert.True(new SukutInstallation(37, 36, version.Version).IsCurrent);
    }
    [Theory]
    [InlineData("0.3.30\n")]
    [InlineData("0.3.30\n-1")]
    [InlineData("0.3.30\n36\nunexpected")]
    public void InvalidBundleMetadataCannotTriggerAnUpdate(string text)
        => Assert.Throws<System.IO.IOException>(() => PhoneTools.ParseSukutBundleVersion(text));
    [Fact]
    public void ParsesAuthorizationAndMultipleDevicesWithoutChoosingOne()
    {
        var devices = PhoneTools.ParseDevices("List of devices attached\r\nABC123 device product:phone model:Pixel_9 transport_id:1\r\nDEF456 unauthorized usb:1-2\n192.168.1.2:5555 offline\n");
        Assert.Equal(3, devices.Count);
        Assert.Equal("Pixel 9", devices[0].Model);
        Assert.Equal("unauthorized", devices[1].State);
        Assert.Equal("192.168.1.2:5555", devices[2].Serial);
        Assert.Equal("offline", devices[2].State);
    }
    [Fact]
    public void IgnoresDaemonMessagesAndMalformedSerials()
    {
        Assert.Empty(PhoneTools.ParseDevices("* daemon started successfully\nList of devices attached\nfoo;bar device model:Phone\n"));
    }
    [Theory]
    [InlineData("versionCode=1049 minSdk=23", 1049)]
    [InlineData("Packages:\n  versionCode=27 targetSdk=36", 27)]
    public void ReadsInstalledVersionWithoutMatchingOtherNumbers(string output, long expected)
        => Assert.Equal(expected, PhoneTools.ParseVersionCode(output));

    [Theory]
    [InlineData("Unable to find package: com.osama.sukut")]
    [InlineData("versionName=0.3.21")]
    [InlineData("versionCode=999999999999999999999999999")]
    public void MissingOrInvalidVersionIsNotTreatedAsInstalled(string output)
        => Assert.Null(PhoneTools.ParseVersionCode(output));
}
