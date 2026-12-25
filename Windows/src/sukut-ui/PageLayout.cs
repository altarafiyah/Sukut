using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Controls;

namespace Sukut;

public sealed partial class ShellView
{
    private static string ReleaseVersion => typeof(ShellView).Assembly
        .GetCustomAttributes(typeof(System.Reflection.AssemblyInformationalVersionAttribute), false)
        .OfType<System.Reflection.AssemblyInformationalVersionAttribute>().FirstOrDefault()?.InformationalVersion.Split('+')[0]
        ?? "0.4";

    private Density.Level Spacing => Density.For(_preferences.InterfaceScale);
    // The interface size changes the space between things. Text and icons keep their size.
    private void ApplyDensity(FrameworkElement? only)
    {
        if (only != null) Density.Apply(only, Spacing);
    }
    private void ApplyDensity()
    {
        if (PageHost == null) return;
        Density.Own(PageHost);
        if (HomeLayout != null) Density.Own(HomeLayout, PowerCard, HalalCard, OptimizedCard, StrictCard, HalalContent, OptimizedContent, StrictContent);
        Density.Apply(PageHost, Spacing);
        if (SetupPanel != null) Density.Apply(SetupPanel, Spacing);
    }

    private void RenderSizeChoice()
    {
        SizeCard.Header = L("Interface size", "حجم الواجهة");
        SizeCard.Description = L("Smaller sizes bring things closer together. The text stays the same size.", "تقرّب الأحجام الأصغر العناصر بعضها من بعض، ويبقى حجم النص كما هو.");
        SizeChoice.ItemsSource = new[] { L("Standard", "عادي"), L("Smaller", "أصغر"), L("Compact", "مضغوط"), L("Smallest", "الأصغر") };
        SizeChoice.SelectedIndex = Array.IndexOf(UiPreferences.InterfaceScales, _preferences.InterfaceScale);
        AutomationProperties.SetName(SizeChoice, (string)SizeCard.Header);
    }
    private void Size_Changed(object sender, SelectionChangedEventArgs args)
    {
        if (_applying || SizeChoice == null || SizeChoice.SelectedIndex < 0) return;
        int scale = UiPreferences.InterfaceScales[SizeChoice.SelectedIndex];
        if (scale == _preferences.InterfaceScale) return;
        _preferences.InterfaceScale = scale;
        _preferences.Compact = scale < 100;
        ApplyDensity(); UpdateDesktopChrome(); FitPageViewport();
        Save();
    }

    private void PageViewport_SizeChanged(object sender, SizeChangedEventArgs args) { UpdateDesktopChrome(); FitPageViewport(); if (_page == 2) UpdateBrandInView(); }

    private void UpdateDesktopChrome()
    {
        if (PageHost == null || DesktopNavigation == null || Root.ActualWidth < 1) return;
        double w=Root.ActualWidth, h=Root.ActualHeight;
        bool compact=w<960;
        RailColumn.Width=new GridLength(compact ? 68 : Math.Clamp(Math.Round(w*.185),190,240));
        RailTop.Spacing=RailBottom.Spacing=Math.Round(5*Spacing.Gap);
        foreach(var link in NavigationLinks) link.Height=Math.Round(46*Spacing.Height);
        Rail.Margin=compact ? new Thickness(6,12,6,0) : new Thickness(12,h<700?12:24,12,0);
        foreach(var link in NavigationLinks)
        {
            ((Grid)link.Content).Children[1].Visibility=compact ? Visibility.Collapsed : Visibility.Visible;
            link.Padding=new Thickness(compact ? 18 : 16,8,compact ? 0 : 8,8);
        }
        SizeDashboard();
        double top=Math.Round(Math.Max(8,Math.Clamp((h-600)*.16,12,44)*Spacing.Gap));
        double gap=Math.Round(Math.Max(14,Math.Clamp(w*.043,16,56)*Spacing.Side));
        _gap = gap;
        if (PageHost.Margin.Top != top) PageHost.Margin = new Thickness(0, top, 0, 0);
    }

    // The dashboard uses the window width. Settings and Phone keep a comfortable reading width, centred.
    // "Filter a file" has two columns, so it uses all of a large window.
    private const double HomeMaxWidth = 1040, PageMaxWidth = 856, FileMaxWidth = 1760;
    private double _gap = 24, _pageWidth;
    double IFilePageHost.PageWidth => _pageWidth;

    /// <summary>Pages scroll over the whole width, so their scroll bar is at the window's edge. Only what is inside has a width.</summary>
    private void FitPageViewport()
    {
        if (Root == null || PageHost == null || Root.ActualWidth <= 0) return;
        double available = Math.Max(0, DesktopContent.ActualWidth - 2 * _gap);
        double width = Math.Min(_page switch { 0 => HomeMaxWidth, 6 => FileMaxWidth, _ => PageMaxWidth }, available);
        _pageWidth = width;
        foreach (var part in new FrameworkElement?[] { SubPageHeader, HomeLayout, SettingsLayout, PhonePanel })
            if (part != null && (double.IsNaN(part.Width) || Math.Abs(part.Width - width) > .5)) part.Width = width;
        _filePage?.Fit();
    }
}
