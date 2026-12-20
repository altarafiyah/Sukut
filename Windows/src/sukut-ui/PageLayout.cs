using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Sukut;

public sealed partial class ShellView
{
    private static string ReleaseVersion => typeof(ShellView).Assembly
        .GetCustomAttributes(typeof(System.Reflection.AssemblyInformationalVersionAttribute), false)
        .OfType<System.Reflection.AssemblyInformationalVersionAttribute>().FirstOrDefault()?.InformationalVersion.Split('+')[0]
        ?? "0.4";

    private void Density_SizeChanged(object sender, SizeChangedEventArgs args) => FitDensity();
    private void FitDensity()
    {
        if (Root == null || Viewport == null || Viewport.ActualWidth < 1 || Viewport.ActualHeight < 1) return;
        double density = _preferences.Compact ? .82 : 1;
        Root.Width = Viewport.ActualWidth / density;
        Root.Height = Viewport.ActualHeight / density;
        Root.RenderTransform = new Microsoft.UI.Xaml.Media.ScaleTransform { ScaleX=density, ScaleY=density };
    }

    private void Compact_Toggled(object sender, RoutedEventArgs args)
    {
        if (_applying || CompactSwitch == null || _preferences.Compact == CompactSwitch.IsOn) return;
        _preferences.Compact = CompactSwitch.IsOn;
        FitDensity();
        Save();
    }

    private void PageViewport_SizeChanged(object sender, SizeChangedEventArgs args) { UpdateDesktopChrome(); FitPageViewport(); if (_page == 2) UpdateBrandInView(); }

    private void UpdateDesktopChrome()
    {
        if (PageHost == null || DesktopNavigation == null || Root.ActualWidth < 1) return;
        double w=Root.ActualWidth, h=Root.ActualHeight;
        bool compact=w<960;
        RailColumn.Width=new GridLength(compact ? 68 : Math.Clamp(Math.Round(w*.185),190,240));
        Rail.Margin=compact ? new Thickness(6,12,6,0) : new Thickness(12,h<700?12:24,12,0);
        foreach(var link in NavigationLinks)
        {
            ((Grid)link.Content).Children[1].Visibility=compact ? Visibility.Collapsed : Visibility.Visible;
            link.Padding=new Thickness(compact ? 18 : 16,8,compact ? 0 : 8,8);
        }
        SizeDashboard();
        double top=Math.Round(Math.Clamp((h-600)*.16,12,44));
        double gap=Math.Round(Math.Clamp(w*.043,16,56));
        if (PageHost.Margin.Top != top || PageHost.Margin.Left!=gap) PageHost.Margin = new Thickness(gap, top, gap, 0);
    }

    // The dashboard uses the window width. Settings and Phone keep a
    // comfortable reading width, centred.
    private const double HomeMaxWidth = 1040, PageMaxWidth = 856;

    private void FitPageViewport()
    {
        if (Root == null || PageHost == null || Root.ActualWidth <= 0) return;
        // Constrain the content before a deferred page can ask its ScrollViewer
        // to measure an oversized, centered child.
        double available = Math.Max(0, DesktopContent.ActualWidth - PageHost.Margin.Left - PageHost.Margin.Right);
        double width = Math.Min(_page == 0 ? HomeMaxWidth : PageMaxWidth, available);
        if (double.IsNaN(PageHost.Width) || Math.Abs(PageHost.Width - width) > .5) PageHost.Width = width;
        foreach (var panel in new FrameworkElement?[] { HomePanel, SettingsPanel, PhonePanel })
            if (panel != null) panel.Width = width + (panel == PhonePanel ? 0 : 18);
    }
}
