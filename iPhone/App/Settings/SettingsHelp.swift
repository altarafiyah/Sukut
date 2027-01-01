import SwiftUI

struct SettingsHelp: View {
    var body: some View {
        ScrollView {
            VStack(spacing: Theme.gap) {
                answer(L("Turning Sukut off and on", "إيقاف سُكوت وتشغيله"),
                       L("Tap س in an app and choose a mode or Off. Holding س does the same. The choice counts for every app and every video.",
                         "اضغط على س داخل أي تطبيق واختر وضعًا أو «إيقاف». الضغط المطوّل على س يوقف سُكوت ويشغّله أيضًا. يسري اختيارك على كل التطبيقات والمقاطع."))
                answer(L("No sound", "لا أسمع صوتًا"),
                       L("Check the volume and the video’s mute button. Sukut stays silent while it prepares the sound. If it can’t filter the sound, turn Sukut off to hear the original.",
                         "تحقّق من مستوى الصوت وزرّ الكتم في الفيديو. يكتم سُكوت الصوت أثناء تجهيزه. إذا تعذّر ترشيحه، أوقف سُكوت لسماع الصوت الأصلي."))
                answer(L("Full screen shows a muted speaker", "يظهر مكبّر الصوت مكتومًا في ملء الشاشة"),
                       L("That button belongs to the website’s original sound, which stays muted while Sukut is on. Use the volume buttons on your iPhone for the filtered sound.",
                         "يخصّ هذا الزرّ الصوت الأصلي للموقع، وهو يبقى مكتومًا ما دام سُكوت يعمل. اضبط الصوت المُرشَّح بزرّي الصوت في الـ iPhone."))
                answer(L("Copies of your files", "نسخ من ملفاتك"),
                       L("Open Files and add videos or recordings. Each can have its own mode, amplification and length. Sukut makes new copies, and you choose where to save them. If you open another app meanwhile, the copies continue as long as iOS allows it, or when you return.",
                         "افتح «الملفات» وأضف مقاطع أو تسجيلات. لكل ملف وضعه وتضخيمه وطوله. يُعدّ سُكوت نسخًا جديدة، وأنت تختار أين تحفظها. إذا فتحت تطبيقًا آخر أثناء ذلك، يستمر إعداد النسخ ما دام iOS يسمح به، أو يُستأنف عند عودتك."))
                answer(L("Copy-protected sound", "صوت محمي من النسخ"),
                       L("Some sites protect their audio. Sukut can’t filter it, so it stays muted while Sukut is on.",
                         "تحمي بعض المواقع الصوت من النسخ. لا يستطيع سُكوت ترشيحه، فيبقى مكتومًا ما دام سُكوت يعمل."))
                answer(L("Why can’t I use Sukut in other apps?", "لماذا لا يعمل سُكوت في التطبيقات الأخرى؟"),
                       L("iPhone doesn’t let Sukut filter another app’s sound. Open the website in Sukut or play your own video here.",
                         "لا يسمح iPhone لسُكوت بترشيح صوت تطبيق آخر. افتح الموقع في سُكوت أو شغّل أحد مقاطعك هنا."))
                answer(L("Why do I still see ads?", "لماذا ما زلت أرى إعلانات؟"),
                       L("Check that “Block ads” is on in Settings. Some ads look like regular videos to the website and may get through.",
                         "تأكّد من تشغيل «حجب الإعلانات» في الإعدادات. قد تظهر بعض الإعلانات لأنها لا تختلف عن مقاطع الفيديو العادية."))
                answer(L("Signing in with Google", "تسجيل الدخول باستخدام Google"),
                       L("Google may refuse sign-in inside an app’s browser. You can watch many YouTube videos here without signing in.",
                         "قد ترفض Google تسجيل الدخول من متصفّح داخل تطبيق. يمكنك مشاهدة كثير من مقاطع يوتيوب هنا دون تسجيل الدخول."))
                answer(L("Your privacy", "خصوصيتك"),
                       L("Sukut filters sound on this iPhone. It has no accounts and doesn’t track you. It remembers where you left each app, only on this iPhone and outside its backup. Websites may keep their own data, such as a sign-in. “Sign out of all apps” in Settings deletes both.",
                         "يُرشّح سُكوت الصوت على هذا الـ iPhone. لا حسابات فيه ولا تتبّع. يتذكّر أين توقّفت في كل تطبيق، على هذا الـ iPhone فقط وخارج نسخته الاحتياطية. قد تحتفظ المواقع ببياناتها، مثل تسجيل الدخول. يحذف «تسجيل الخروج من كل التطبيقات» في الإعدادات الاثنين معًا."))
                answer(L("Battery and heat", "البطارية والحرارة"),
                       L("Filtering sound uses extra power and can warm up your iPhone. Pause playback to give it a break.",
                         "يستهلك ترشيح الصوت طاقة إضافية وقد يسخن الهاتف. أوقف التشغيل مؤقتًا ليتسنّى له أن يبرد."))
            }
            .padding(Theme.margin).frame(maxWidth: 620).frame(maxWidth: .infinity)
        }
        .background(Color.page)
        .navigationTitle(L("Questions and answers", "أسئلة وأجوبة"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private func answer(_ title: String, _ text: String) -> some View {
        Card {
            VStack(alignment: .leading, spacing: 8) {
                Text(title).font(.headline).accessibilityAddTraits(.isHeader)
                Text(text).foregroundStyle(Color.detail)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
