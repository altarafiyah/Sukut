using System.Runtime.InteropServices;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Sukut;

/// The ARM version is a beta: it has not been tried on a real ARM laptop. Nothing here shows in the x64 version.
public sealed partial class ShellView
{
    private const string SupportAddress = "altarafiyah@gmail.com";
    private static bool ArmVersion => RuntimeInformation.ProcessArchitecture == Architecture.Arm64;
    private static string ArmNoteMarker => Path.Combine(AppLocations.RuntimeDirectory, "arm-beta");

    private async Task ShowArmNote()
    {
        if (!ArmVersion || _quitting || _pickerOpen || Root.XamlRoot == null || File.Exists(ArmNoteMarker)) return;
        var body = new StackPanel { Spacing = 12, Width = Math.Clamp(Viewport.ActualWidth - 116, 230, 420) };
        body.Children.Add(new TextBlock { TextWrapping = TextWrapping.Wrap, Text = L("This version has not been tested on a real ARM device yet.",
            "لم تُجرَّب هذه النسخة على جهاز ARM حقيقي بعد.") });
        body.Children.Add(new TextBlock { TextWrapping = TextWrapping.Wrap, Text = L("If you have any issue, contact the developer:",
            "إن واجهت أي مشكلة فتواصل مع المطوّر:") });
        body.Children.Add(new TextBlock { Text = SupportAddress, IsTextSelectionEnabled = true, Language = "en-US", FlowDirection = FlowDirection.LeftToRight,
            FontWeight = Microsoft.UI.Text.FontWeights.SemiBold, HorizontalAlignment = HorizontalAlignment.Left });
        var dialog = NewPicker(L("Sukut for ARM is a beta", "سُكوت لأجهزة ARM نسخة تجريبية"), body);
        dialog.PrimaryButtonText = L("Continue", "متابعة");
        dialog.SecondaryButtonText = L("Contact the developer", "تواصل مع المطوّر");
        dialog.SecondaryButtonStyle = dialog.CloseButtonStyle;
        dialog.CloseButtonText = "";
        _pickerOpen = true;
        try
        {
            var result = await dialog.ShowAsync();
            Directory.CreateDirectory(AppLocations.RuntimeDirectory);
            File.WriteAllText(ArmNoteMarker, "");
            if (result == ContentDialogResult.Secondary) await ContactDeveloper();
        }
        catch (Exception) { /* The note must never stop Sukut from starting. */ }
        finally { _pickerOpen = false; }
    }

    private async Task ContactDeveloper()
    {
        bool opened = false;
        try { opened = await Windows.System.Launcher.LaunchUriAsync(new Uri($"mailto:{SupportAddress}?subject=Sukut%20{ReleaseVersion}%20ARM%20beta")); }
        catch (Exception) { }
        if (!opened) Note(L($"Write to {SupportAddress}", $"راسلنا على {SupportAddress}"));
    }

    private HyperlinkButton? _armContact;
    private void RenderArmContact()
    {
        if (!ArmVersion || AboutVersion?.Parent is not StackPanel about) return;
        if (_armContact == null)
        {
            _armContact = new HyperlinkButton { HorizontalAlignment = HorizontalAlignment.Center };
            _armContact.Click += async (_, _) => await ContactDeveloper();
        }
        if (!about.Children.Contains(_armContact))
        {
            (_armContact.Parent as Panel)?.Children.Remove(_armContact);
            about.Children.Insert(about.Children.IndexOf(AboutVersion) + 1, _armContact);
        }
        _armContact.Content = L("ARM beta · Contact the developer", "نسخة ARM التجريبية · تواصل مع المطوّر");
    }
}
