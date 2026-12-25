using System.Runtime.CompilerServices;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;

namespace Sukut;

/// <summary>
/// The interface size. A smaller size brings things closer together and lowers cards and buttons.
/// Text and icons keep their size, so they stay sharp.
/// </summary>
internal static class Density
{
    /// <param name="Gap">Space between things, above and below.</param>
    /// <param name="Side">Space at the sides; it shrinks less, so lines stay easy to read.</param>
    /// <param name="Height">The least height of cards and buttons.</param>
    internal readonly record struct Level(double Gap, double Side, double Height);
    internal static Level For(int scale) => scale switch
    {
        90 => new(.78, .9, .92),
        82 => new(.58, .8, .84),
        74 => new(.4, .7, .76),
        _ => new(1, 1, 1)
    };

    // The designed value and the value put in its place. A different value found later is a new design value.
    private sealed class Kept { internal readonly Dictionary<string, (Thickness Designed, Thickness Used)> Values = new(); }
    private static readonly ConditionalWeakTable<FrameworkElement, Kept> Elements = new();
    private static readonly ConditionalWeakTable<FrameworkElement, object> Owned = new();

    /// <summary>These are measured by the window's own code; only what is inside them is adjusted.</summary>
    internal static void Own(params FrameworkElement[] elements) { foreach (var element in elements) Owned.AddOrUpdate(element, element); }

    internal static void Apply(object? item, Level level)
    {
        if (item is not FrameworkElement element || element is IconElement or Image or Viewbox or Canvas or Microsoft.UI.Xaml.Shapes.Shape) return;
        if (!Owned.TryGetValue(element, out _)) Adjust(element, level);
        // Follows the page's own content and never the inside of a control template.
        switch (element)
        {
            case RadioButtons group: foreach (var part in group.Items) Apply(part, level); break;
            case Panel panel: foreach (var part in panel.Children) Apply(part, level); break;
            case Border border: Apply(border.Child, level); break;
            case Expander expander: Apply(expander.Header, level); Apply(expander.Content, level); break;
            case ScrollViewer scroll: Apply(scroll.Content, level); break;
            case UserControl control: Apply(control.Content, level); break;
            case ContentControl control: Apply(control.Content, level); break;
        }
    }

    private static void Adjust(FrameworkElement element, Level level)
    {
        var margin = element.Margin;
        if (margin is { Left: >= 0, Top: >= 0, Right: >= 0, Bottom: >= 0 } && margin != default || Known(element, "margin"))
            element.Margin = Use(element, "margin", margin, x => Space(x, level));
        switch (element)
        {
            case StackPanel stack:
                stack.Padding = Use(stack, "padding", stack.Padding, x => Space(x, level));
                stack.Spacing = Use(stack, "spacing", stack.Spacing, x => x * (stack.Orientation == Orientation.Vertical ? level.Gap : level.Side));
                break;
            case Grid grid:
                grid.Padding = Use(grid, "padding", grid.Padding, x => Space(x, level));
                grid.RowSpacing = Use(grid, "rows", grid.RowSpacing, x => x * level.Gap);
                grid.ColumnSpacing = Use(grid, "columns", grid.ColumnSpacing, x => x * level.Side);
                break;
            case Border border:
                border.Padding = Use(border, "padding", border.Padding, x => Space(x, level));
                break;
            case RangeBase or TextBox or ToggleSwitch or InfoBar: break;
            case Control control:
                control.Padding = Use(control, "padding", control.Padding, x => Space(x, level));
                if (control.MinHeight > 34 || Known(control, "least")) control.MinHeight = Use(control, "least", control.MinHeight, x => Math.Max(34, x * level.Height));
                break;
        }
    }

    // Space only on the right belongs to the scroll bar.
    private static Thickness Space(Thickness x, Level level) => new(
        Math.Round(x.Left * level.Side), Math.Round(x.Top * level.Gap), x.Left == 0 ? x.Right : Math.Round(x.Right * level.Side), Math.Round(x.Bottom * level.Gap));
    private static bool Known(FrameworkElement element, string name) => Elements.TryGetValue(element, out var kept) && kept.Values.ContainsKey(name);
    private static double Use(FrameworkElement element, string name, double now, Func<double, double> change) =>
        Use(element, name, new Thickness(now), x => new Thickness(Math.Round(change(x.Left)))).Left;
    private static Thickness Use(FrameworkElement element, string name, Thickness now, Func<Thickness, Thickness> change)
    {
        var values = Elements.GetOrCreateValue(element).Values;
        var designed = values.TryGetValue(name, out var before) && before.Used == now ? before.Designed : now;
        var used = change(designed);
        values[name] = (designed, used);
        return used;
    }
}
