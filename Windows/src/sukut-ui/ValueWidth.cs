using Microsoft.UI.Text;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Documents;

namespace Sukut;

/// <summary>Reserves the widest value beside a slider so dragging never moves it.</summary>
internal static class ValueWidth
{
    internal static void Reserve(TextBlock value, bool arabic, params string[] widest)
    {
        Typography.SetNumeralAlignment(value, FontNumeralAlignment.Tabular);
        // These labels always read left to right; keep them at the row's end.
        value.TextAlignment = arabic ? TextAlignment.Left : TextAlignment.Right;
        value.TextWrapping = TextWrapping.NoWrap;
        var probe = new TextBlock { FontFamily = value.FontFamily, FontSize = value.FontSize, FontWeight = value.FontWeight,
            FontStretch = value.FontStretch, CharacterSpacing = value.CharacterSpacing, Padding = value.Padding };
        Typography.SetNumeralAlignment(probe, FontNumeralAlignment.Tabular);
        double width = 0;
        foreach (string text in widest)
        {
            probe.Text = text;
            probe.Measure(new Windows.Foundation.Size(double.PositiveInfinity, double.PositiveInfinity));
            width = Math.Max(width, probe.DesiredSize.Width);
        }
        width = Math.Ceiling(width) + 1;
        if (width > 1 && value.MinWidth != width) value.MinWidth = width;
    }
}
