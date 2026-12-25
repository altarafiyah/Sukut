using Xunit;

namespace Sukut.Tests;

public class FileFilterTests
{
    [Fact]
    public void ModesUseTheLiveLevels()
    {
        Assert.Equal(new FileMix(0, -100, 0), FileMix.For(1, -10, null));
        Assert.Equal(new FileMix(0, -100, -10), FileMix.For(2, -10, null));
        Assert.Equal(new FileMix(0, -100, -100), FileMix.For(3, -10, [1, 2, 3]));
        Assert.Equal(new FileMix(3, -100, -20), FileMix.For(2, 0, [3, -21, -20]));
    }

    [Theory]
    [InlineData(@"C:\a\Lecture.mkv", "Lecture – Sukut")]
    [InlineData(@"C:\a\درس 1.2.mp3", "درس 1.2 – Sukut")]
    [InlineData(@"C:\a\Lecture – Sukut.mp4", "Lecture – Sukut")]
    [InlineData(@"C:\a\.mp4", "Sukut – Sukut")]
    public void TheCopyGetsItsOwnName(string original, string name) => Assert.Equal(name, FileNames.Suggestion(original));

    [Fact]
    public void TheEndingMatchesTheContent()
    {
        Assert.Equal(@"C:\a\one.mp4", FileNames.WithEnding(@"C:\a\one.mp4", ".mp4"));
        Assert.Equal(@"C:\a\one.MP4", FileNames.WithEnding(@"C:\a\one.MP4", ".mp4"));
        Assert.Equal(@"C:\a\one.mkv.mp4", FileNames.WithEnding(@"C:\a\one.mkv", ".mp4"));
    }

    [Fact]
    public void TimesAreShort()
    {
        Assert.Equal("0:05", FileNames.Time(TimeSpan.FromSeconds(5.9)));
        Assert.Equal("1:02:03", FileNames.Time(TimeSpan.FromSeconds(3723)));
        Assert.Equal("26:00:00", FileNames.Time(TimeSpan.FromHours(26)));
        Assert.Equal("0:00", FileNames.Time(TimeSpan.FromSeconds(-1)));
    }

    [Fact]
    public void TheListKeepsItsOrderAndHasNoDoubles()
    {
        var list = new List<FileItem>();
        Assert.Equal(2, FileQueue.Add(list, [@"C:\a\one.mp4", @"C:\a\two.mp3", ""], Plain).Count);
        Assert.Equal(["three.mkv"], FileQueue.Add(list, [@"c:\A\ONE.MP4", @"C:\a\three.mkv"], Plain).Select(x => x.Name));
        Assert.Equal(["one.mp4", "two.mp3", "three.mkv"], list.Select(x => x.Name));
    }

    [Fact]
    public void CopiesInOneFolderNeverReplaceAnything()
    {
        var used = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        string Next(string original) { string x = FileQueue.Target(@"C:\out", original, ".mp4", used.Contains); Assert.True(used.Add(x)); return x; }
        Assert.Equal(@"C:\out\Lecture – Sukut.mp4", Next(@"C:\a\Lecture.mp4"));
        Assert.Equal(@"C:\out\Lecture – Sukut (2).mp4", Next(@"C:\b\Lecture.mkv"));
        Assert.Equal(@"C:\out\lecture – Sukut (3).mp4", Next(@"C:\c\lecture.mov"));
    }

    private static readonly FileChoices Plain = new(1, 0, null, false);

    [Fact]
    public void AFileKeepsItsTrimWhenItIsOpenedAgain()
    {
        var item = new FileItem(@"C:\a\one.mp4", Plain);
        item.Learn(TimeSpan.FromSeconds(60), true, true); Assert.True(item.Whole);
        item.Cut(TimeSpan.FromSeconds(5), item.End); item.Learn(TimeSpan.FromSeconds(60), true, true);
        Assert.False(item.Whole); Assert.Equal(5, item.Start.TotalSeconds);
    }

    [Fact]
    public void EveryFileHasItsOwnSettings()
    {
        var list = new List<FileItem>();
        FileQueue.Add(list, [@"C:\a\one.mp4", @"C:\a\two.mp4"], Plain);
        list[0].Learn(TimeSpan.FromSeconds(9), true, true);
        list[0].Choose(Plain with { Mode = 3, AudioOnly = true });
        Assert.False(list[0].SavesVideo); Assert.Equal(new FileMix(0, -100, -100), list[0].Choices.Mix);
        Assert.Equal(Plain, list[1].Choices);
    }

    [Fact]
    public void AChangeAfterACopyAllowsAnotherOne()
    {
        var item = new FileItem(@"C:\a\one.mp4", Plain) { State = FileState.Saved };
        item.Choose(Plain); Assert.Equal(FileState.Saved, item.State);
        item.Choose(Plain with { Mode = 2 }); Assert.Equal(FileState.Ready, item.State);
        item.State = FileState.Saving; item.Cut(TimeSpan.FromSeconds(1), TimeSpan.FromSeconds(2)); Assert.Equal(FileState.Saving, item.State);
        item.Fail("unsupported", unreadable: true); item.State = FileState.Failed; item.Choose(Plain); Assert.Equal(FileState.Failed, item.State);
    }

    [Fact]
    public void AmplificationIsASwitchWithALevel()
    {
        Assert.Equal(0, Plain.Mix.Boost);
        Assert.Equal(6, (Plain with { Louder = true }).Mix.Boost);
        Assert.Equal(20, (Plain with { Louder = true, Boost = 99 }).Mix.Boost);
        Assert.Equal(0, (Plain with { Louder = false, Boost = 12 }).Mix.Boost);
        Assert.Equal(new FileMix(0, -100, -100, 9), (Plain with { Mode = 3, Louder = true, Boost = 9 }).Mix);
    }

    [Fact]
    public void TheListIsRememberedWithEverySetting()
    {
        var item = new FileItem(@"C:\a\one.mp4", Plain with { Mode = 2, Advanced = [1, -21, 3], Louder = true, Boost = 14, AudioOnly = true });
        item.Learn(TimeSpan.FromSeconds(60), true, true); item.Cut(TimeSpan.FromSeconds(5), TimeSpan.FromSeconds(20));
        var text = System.Text.Json.JsonSerializer.Serialize(new KeptFiles(@"C:\copies", [item.Keep(true)]), SukutJsonContext.Default.KeptFiles);
        var kept = System.Text.Json.JsonSerializer.Deserialize(text, SukutJsonContext.Default.KeptFiles)!;
        Assert.Equal(@"C:\copies", kept.Folder); Assert.True(kept.Files[0].Current);
        var back = FileItem.From(kept.Files[0]);
        Assert.Equal(item.Path, back.Path); Assert.False(back.Known);
        Assert.Equal((2, 14, true, true), (back.Choices.Mode, back.Choices.Boost, back.Choices.Louder, back.Choices.AudioOnly)); Assert.Equal([1, -21, 3], back.Choices.Advanced!);
        // Written down again before the file was opened, the trimmed part is not lost.
        Assert.Equal(TimeSpan.FromSeconds(5).Ticks, back.Keep(false).Start);
        back.Learn(TimeSpan.FromSeconds(60), true, true); Assert.Equal((5d, 20d), (back.Start.TotalSeconds, back.End.TotalSeconds));
    }

    [Fact]
    public void ADamagedOrOldListDoesNoHarm()
    {
        var item = FileItem.From(new KeptFile(@"C:\a\one.mp4", 9, -300, [1], false, true, 500, -4, 90_000_000_000, @"C:\nothing\here.mp4", false));
        Assert.Equal((3, -20, 20), (item.Choices.Mode, item.Choices.Background, item.Choices.Boost)); Assert.Null(item.Choices.Advanced); Assert.Equal(FileState.Ready, item.State);
        item.Learn(TimeSpan.FromSeconds(10), true, true); Assert.True(item.Whole);
    }
}
