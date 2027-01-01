using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;

namespace Sukut;

public sealed partial class ShellView
{
    private static string WelcomeMarker => Path.Combine(AppLocations.RuntimeDirectory,"welcome-062");
    private static void MarkUpdateSeen()
    {
        try
        {
            Directory.CreateDirectory(AppLocations.RuntimeDirectory);
            File.WriteAllText(WelcomeMarker,"0.6.3");
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException) { }
    }
    private async Task WelcomeToUpdate()
    {
        if (_quitting || _pickerOpen || Root.XamlRoot==null || File.Exists(WelcomeMarker)) return;
        var body=new StackPanel { Spacing=16,Width=Math.Clamp(Viewport.ActualWidth-116,230,454) };
        var banner=new Border { Height=118,CornerRadius=new CornerRadius(16) };
        AddIllustration(banner);
        body.Children.Add(banner);
        body.Children.Add(new TextBlock { Text=L("Sound that sorts itself out.",
            "صوت يضبط نفسه بنفسه."), FontSize=18, FontWeight=Microsoft.UI.Text.FontWeights.SemiBold,TextWrapping=TextWrapping.Wrap });
        body.Children.Add(new TextBlock { Text=L("Sukut finds a working cable, and when your source app closes it switches off and waits. Your settings are saved.",
            "يجد سُكوت الكيبل الصالح وحده، وعندما تُغلق تطبيق الصوت يتوقف وينتظرك. احتفظنا بإعداداتك."),TextWrapping=TextWrapping.Wrap });
        var dialog=NewPicker(L("Welcome to Sukut 0.6.3","أهلًا بك في سُكوت ‎0.6.3"),body);
        dialog.PrimaryButtonText=L("Continue","متابعة");
        dialog.SecondaryButtonText=L("Rate on Microsoft Store","قيّمنا في متجر مايكروسوفت");
        dialog.SecondaryButtonStyle=dialog.CloseButtonStyle;
        dialog.CloseButtonText="";
        _pickerOpen=true;
        try
        {
            var result=await dialog.ShowAsync();
            MarkUpdateSeen();
            if(result==ContentDialogResult.Secondary) await Windows.System.Launcher.LaunchUriAsync(new Uri("ms-windows-store://review/?ProductId=9NL67C3CS7QR"));
        }
        finally { _pickerOpen=false; }
    }
    private void RenderChangelog()
    {
        // The version is its own LTR, English run: inside Arabic text it would
        // otherwise be reordered and shaped with Arabic-Indic digits.
        ChangelogHeader.Children.Clear();
        ChangelogHeader.Children.Add(new TextBlock { Text=L("What’s new ·","الجديد ·"), FontSize=19, FontWeight=Microsoft.UI.Text.FontWeights.SemiBold });
        ChangelogHeader.Children.Add(new TextBlock { Text=ReleaseVersion, Language="en-US", FlowDirection=FlowDirection.LeftToRight,
            FontSize=19, FontWeight=Microsoft.UI.Text.FontWeights.SemiBold, Foreground=PhoneBrush("AccentText") });
        string[] changes = [
            L("Sukut opens normally when VB-CABLE is missing or switched off.",
              "يفتح سُكوت بشكل طبيعي عندما يكون كيبل VB-CABLE غير موجود أو معطّلًا."),
            L("When the chosen source app closes, Sukut switches off. The next time you turn it on, it filters all system audio.",
              "عندما تُغلق التطبيق المختار يتوقف سُكوت، وعند تشغيله من جديد يرشّح كل أصوات الجهاز."),
            L("Sukut finds a working VB-CABLE by itself. If something is wrong, the main card says what to do.",
              "يجد سُكوت كيبل VB-CABLE الصالح تلقائيًا، وإن حدثت مشكلة تخبرك البطاقة الرئيسية بما تفعله."),
            L("Closing the window shows where Sukut keeps running, near the clock.",
              "عند إغلاق النافذة يريك سُكوت مكانه قرب الساعة حيث يواصل العمل."),
            L("Filter your own videos and recordings, several at once. Each has its own mode and amplification.",
              "رشّح مقاطعك وتسجيلاتك، عدة ملفات معًا. لكل ملف وضعه وتضخيمه."),
            L("Smoother waves that rest when nothing changes, pages that open at once, and a clearer tray icon.",
              "موجات أكثر سلاسة تهدأ عندما لا يتغيّر شيء، وصفحات تُفتح فورًا، وأيقونة أوضح قرب الساعة."),
            L("Smart mode measures engine speed, adapts to slowdowns and restores quality when load drops.",
              "يقيس الوضع الذكي سرعة المحرّك ويتكيّف مع الضغط ويستعيد الجودة عند انخفاضه."),
            L("Choose Lowest, Balanced, High or Maximum buffering. CPU saving is available for persistent dropouts.",
              "اختر التخزين المؤقت الأقل أو المتوازن أو المرتفع أو الأقصى. يتوفر توفير المعالج عند استمرار التقطّع."),
            L("The engine rests during digital silence, avoids duplicate work on mono audio and limits high-frequency music bleed.",
              "يستريح المحرّك أثناء الصمت الرقمي، ويتجنّب تكرار معالجة الصوت الأحادي ويحدّ من تسرّب الموسيقى في الترددات العالية."),
            L("Choose Compact mode in Settings to fit more on screen.",
              "اختر الوضع المضغوط في الإعدادات لعرض المزيد على الشاشة."),
            L("Boost quiet audio by up to 20 dB with automatic peak protection.",
              "ارفع الصوت الهادئ حتى 20 ديسيبل مع حماية تلقائية من القمم العالية."),
            L("Advanced Custom Mix groups three wider sliders. Move any channel below −20 dB to mute it.",
              "يجمع المزج المخصّص المتقدّم ثلاثة مؤشرات أعرض. اخفض أي قناة دون ‎−20 dB لكتمها."),
            L("Five bars move while Sukut starts, then settle into the selected mode. The waves behind them follow your mix.",
              "تتحرّك خمسة أعمدة أثناء بدء التشغيل ثم تستقرّ حسب الوضع المختار، وتتغيّر الموجات خلفها حسب المزج."),
            L("Follow illustrated phone setup steps, open Google Play on your phone and check the audio worker from one device card.",
              "اتّبع خطوات الإعداد المصوّرة وافتح متجر Google Play على هاتفك وتحقّق من عامل الصوت من بطاقة الهاتف."),
            L("Switch between connected phones and check activation from the Phone page.",
              "بدّل بين الهواتف المتصلة وتحقّق من حالة التفعيل في صفحة الهاتف."),
            L("Switch modes with one click. A colored outline shows the selected mode.",
              "بدّل الوضع بنقرة واحدة. يحدّد الإطار الملوّن الوضع المختار."),
            L("Search for an audio source or output in a dedicated window.",
              "ابحث عن مصدر الصوت أو جهاز الإخراج في نافذة مخصّصة."),
            L("Optimized is now Custom Mix. Your saved levels stay the same.",
              "أصبح اسم الوضع المحسّن «مزج مخصّص». تبقى مستويات الصوت المحفوظة كما هي."),
            L("Choose from six window icons, eight icon backgrounds and custom theme colors.",
              "اختر من ستّ أيقونات للنافذة وثماني خلفيات للأيقونة وخصّص لون الواجهة."),
            L("Phone setup, appearance and help each have their own page.",
              "صفحات مستقلة لإعداد الهاتف والمظهر والمساعدة.")
        ];
        ChangelogCurrent.Children.Clear();
        foreach(string change in changes) {
            var row=new Grid {ColumnSpacing=10};row.ColumnDefinitions.Add(new(){Width=GridLength.Auto});row.ColumnDefinitions.Add(new(){Width=new GridLength(1,GridUnitType.Star)});
            var bullet=new TextBlock {Text="•",Foreground=PhoneBrush("ModeHalalText")};
            var text=new TextBlock {Text=change,TextWrapping=TextWrapping.Wrap};Grid.SetColumn(text,1);
            row.Children.Add(bullet);row.Children.Add(text);ChangelogCurrent.Children.Add(row);
        }
    }
}
