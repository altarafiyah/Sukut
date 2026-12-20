using Sukut;
using Xunit;

public sealed class DesktopAppearanceTests
{
    [Fact]
    public void TrayRewriteCannotResetTheSelectedBackground()
    {
        var folder=Directory.CreateTempSubdirectory("Sukut-theme-");
        try
        {
            var initial=DesktopAppearance.Load(folder.FullName);
            Assert.False(initial.TintLight);
            Assert.False(initial.TintDark);
            initial.TintDark=true;
            initial.TintColor=0x0022A1;
            initial.Save(folder.FullName);
            File.WriteAllText(Path.Combine(folder.FullName,"sukut-ui.json"),"{}");
            var saved=DesktopAppearance.Load(folder.FullName);
            Assert.True(saved.TintDark);
            Assert.False(saved.TintLight);
            Assert.Equal(0x0022A1u,saved.TintColor);
            saved.TintLight=true;
            saved.Save(folder.FullName);
            Assert.True(DesktopAppearance.Load(folder.FullName).TintLight);
            File.WriteAllText(Path.Combine(folder.FullName,"appearance.txt"),"True True invalid");
            Assert.Equal(0x2379B5u,DesktopAppearance.Load(folder.FullName).TintColor);
        }
        finally
        {
            foreach(string name in new[]{"sukut-ui.json","appearance.txt","appearance.txt.tmp"})
                File.Delete(Path.Combine(folder.FullName,name));
            folder.Delete();
        }
    }
}
