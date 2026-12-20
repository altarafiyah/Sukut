using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;

namespace Sukut;

// The app icon the user picks: one of six marks on a rounded square of one of eight
// colours. Same ids and order as tools/export-branding.py (which writes
// Assets/AppIcons/<mark>-<color>.ico), Android's AppIcon.kt and Linux's AppIcon.h.
// The choice applies to the window. Windows supplies the packaged shortcut icon,
// and the tray owns its separate س status icon.
internal static class AppIcons
{
    internal record Mark(string Id, string English, string Arabic);
    internal record Swatch(string Id, string Hex, string English, string Arabic);
    internal static readonly Mark[] Marks =
    [
        new("blue","Seen · Wave","سين · موجة"), new("pulse","Resonance","رنين"),
        new("soft","Silk","حرير"), new("wave","Ripple","تموّج"),
        new("wordmark","Orbit","مدار"), new("gold","Starlight","ضوء النجوم")
    ];
    internal static readonly Swatch[] Colors =
    [
        new("black", "#000000", "Black", "أسود"), new("graphite", "#2B2E33", "Graphite", "رمادي داكن"), new("navy", "#0E2238", "Navy", "كحلي"),
        new("forest","#0F3B2E","Forest green","أخضر داكن"), new("teal","#063C48","Lagoon","بحيري"),
        new("plum","#2E1A47","Plum","برقوقي"), new("burgundy","#4A1420","Burgundy","عنّابي"), new("raspberry","#431D3B","Mulberry","توتي"),
    ];
    internal const string DefaultMark = "blue", DefaultColor = "black";

    private static string ChoiceFile => Path.Combine(AppLocations.DataRoot, "app-icon.txt");

    internal static (string Mark, string Color) Load()
    {
        try
        {
            string[] parts = File.ReadAllText(ChoiceFile).Split(' ', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
            if (parts.Length == 2 && parts[1] == "orange") parts[1] = DefaultColor;
            if (parts.Length == 2 && Marks.Any(m => m.Id == parts[0]) && Colors.Any(c => c.Id == parts[1])) return (parts[0], parts[1]);
        }
        catch (IOException) { }
        catch (UnauthorizedAccessException) { }
        return (DefaultMark, DefaultColor);
    }

    internal static void Save(string mark, string color)
    {
        Directory.CreateDirectory(AppLocations.DataRoot);
        File.WriteAllText(ChoiceFile, mark + " " + color + "\n");
    }

    internal static string IconPath(string mark, string color)
    {
        string path = Path.Combine(AppContext.BaseDirectory, "Assets", "AppIcons", mark + "-" + color + ".ico");
        return File.Exists(path) ? path : Path.Combine(AppContext.BaseDirectory, "Assets", "Sukut.ico");
    }

    internal static string CurrentIconPath() { var (mark, color) = Load(); return IconPath(mark, color); }

    internal static void Render(StackPanel marks, StackPanel colors, bool arabic, string current, string color, Brush accent, Action<string, string> changed)
    {

        marks.Children.Clear(); colors.Children.Clear();
        void AddOption(StackPanel target,int index,int columns,FrameworkElement icon,string name,bool selected,Action choose)
        {
            int column=index%columns;
            if(column==0)
            {
                var grid=new Grid { ColumnSpacing=8 };
                for(int c=0;c<columns;c++) grid.ColumnDefinitions.Add(new ColumnDefinition());
                target.Children.Add(grid);
            }
            var row=(Grid)target.Children[target.Children.Count-1];
            var content=new StackPanel { Spacing=6, HorizontalAlignment=HorizontalAlignment.Center };
            content.Children.Add(icon);
            content.Children.Add(new TextBlock { Text=name,FontSize=13,TextAlignment=TextAlignment.Center,
                TextWrapping=TextWrapping.Wrap, HorizontalAlignment=HorizontalAlignment.Center });
            var button=new RadioButton { IsChecked=selected,GroupName=target==marks?"Mark":"Swatch",
                Style=(Style)Application.Current.Resources["ModeCard"],MinWidth=0,MinHeight=0,
                BorderBrush=accent,Content=content,HorizontalAlignment=HorizontalAlignment.Stretch,
                VerticalAlignment=VerticalAlignment.Stretch, Padding=new Thickness(3,9,3,9), CornerRadius=new CornerRadius(12) };
            AutomationProperties.SetName(button,name);
            button.Checked+=(_,_)=>choose();
            Grid.SetColumn(button,column);
            row.Children.Add(button);
        }
        int index=0;
        var previews=new Dictionary<string,Border>();
        var shades=new Dictionary<string,Border>();
        foreach(var mark in Marks)
        {
            var holder=new Border { Child=Preview(mark.Id,color,44) };
            previews[mark.Id]=holder;
            AddOption(marks,index++,3,holder,arabic?mark.Arabic:mark.English,
                mark.Id==current,()=>{ current=mark.Id; foreach(var (shade,box) in shades) box.Child=Preview(current,shade,36); changed(current,color); });
        }
        index=0;
        foreach(var swatch in Colors)
        {
            var disc=new Border { Child=Preview(current,swatch.Id,36) };
            shades[swatch.Id]=disc;
            AddOption(colors,index++,4,disc,arabic?swatch.Arabic:swatch.English,
                swatch.Id==color,()=>{
                    color=swatch.Id;
                    foreach(var (id,holder) in previews)holder.Child=Preview(id,color,44);
                    changed(current,color);
                });
        }
    }

    // The picker uses the same transparent cropped mark and background as the ICO.
    // Loading the .ico into an Image showed its 16 px frame stretched, which looked blurred.
    internal static FrameworkElement Preview(string mark, string color, double side=52)
    {
        string png = Path.Combine(AppContext.BaseDirectory, "Assets", "AppIcons", "mark-" + mark + ".png");
        if (!File.Exists(png))
            return new Image { Width = side, Height = side, Source = new BitmapImage(new Uri(IconPath(mark, color))) { DecodePixelWidth = 256 } };
        string hex = Colors.FirstOrDefault(c => c.Id == color)?.Hex ?? "#000000";
        return new Border
        {
            HorizontalAlignment=HorizontalAlignment.Center, VerticalAlignment=VerticalAlignment.Center, Width = side, Height = side, CornerRadius = new CornerRadius(side * .225), Background = new SolidColorBrush(Parse(hex)),
            Child = new Image
            {
                Width = side, Height = side, Stretch = Stretch.Uniform,
                HorizontalAlignment = HorizontalAlignment.Center, VerticalAlignment = VerticalAlignment.Center,
                Source = new BitmapImage(new Uri(png)) { DecodePixelWidth=128 },
            },
        };
    }

    private static Windows.UI.Color Parse(string hex) => Windows.UI.Color.FromArgb(255,
        Convert.ToByte(hex.Substring(1, 2), 16), Convert.ToByte(hex.Substring(3, 2), 16), Convert.ToByte(hex.Substring(5, 2), 16));
}
