using System.Globalization;

namespace Sukut;

// The native tray host rewrites sukut-ui.json. Keep window-only preferences separate.
internal sealed class DesktopAppearance
{
    internal bool TintLight { get; set; }
    internal bool TintDark { get; set; }
    internal uint TintColor { get; set; } = 0x2379B5;
    private const string FileName="appearance.txt";

    internal static DesktopAppearance Load(string folder)
    {
        try
        {
            string[] values=File.ReadAllText(Path.Combine(folder,FileName)).Trim().Split(' ');
            if (values.Length==3 && bool.TryParse(values[0],out var light) && bool.TryParse(values[1],out var dark)
                && values[2].Length==6 && uint.TryParse(values[2],NumberStyles.HexNumber,CultureInfo.InvariantCulture,out var rgb))
                return new DesktopAppearance { TintLight=light,TintDark=dark,TintColor=rgb };
        }
        catch(IOException) { }
        catch(UnauthorizedAccessException) { }
        return new DesktopAppearance();
    }

    internal void Save(string folder)
    {
        Directory.CreateDirectory(folder);
        string path=Path.Combine(folder,FileName);
        File.WriteAllText(path+".tmp",$"{TintLight} {TintDark} {TintColor & 0xFFFFFF:X6}\n");
        File.Move(path+".tmp",path,true);
    }
}
