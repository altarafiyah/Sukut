using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Animation;
namespace Sukut;

public sealed partial class ShellView
{
    private void AnimatePageContent(FrameworkElement element)
    {
        if (!_uiSettings.AnimationsEnabled || _accessibility.HighContrast) return;
        var offset=new TranslateTransform();
        element.RenderTransform=offset;
        var story=new Storyboard();
        Motion(story,offset,"Y",6,0,.16);
        Motion(story,element,"Opacity",.88,1,.14);
        story.Begin();
    }
}