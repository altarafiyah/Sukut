## Realme speaker test

1. Activate Sukut and open **Help → Speaker test**. Use the phone speaker at a comfortable volume.
2. Listen with filtering off and then on. For each sample, choose whether the voice is audible, cuts out or is silent. The first answer appears after 3.5 seconds and the second after 8 seconds. Listen longer for intermittent gaps. Replay starts a fresh measurement for that step.
3. Tap **Share test report** to send the text. A gap indicator means the player stopped advancing, the output ran dry, the model paused, a recovery probe failed or the route restarted. A clean result cannot rule out acoustic silence. No microphone is used. The report contains only the two answers, version, build, aggregate test counters, playback settings and any failed step.

فعّل سُكوت وافتح **المساعدة ← اختبار مكبّر الصوت**. استمع أولًا بدون التصفية ثم معها. اختر «الصوت يتقطّع» إذا سمعت انقطاعًا، ثم شارك التقرير. لا يستخدم الاختبار الميكروفون ولا يسجّل صوتك.

## Engine performance

Keep Balanced for normal playback. For short gaps try High and then Maximum. At 48 kHz the four requested reserves are 32, 72, 112 and 152 ms before device minimums and hardware limits. Existing Maximum selections migrate to the new Maximum. Lower the buffer if voices lag behind video.

CPU savings is independent of buffering. Choose Off, Light, Moderate or Maximum. When you turn on CPU savings, Sukut turns off phone effects. You can re-enable Dolby and phone effects in Engine Performance. The **?** explains buffering, picture sync, CPU usage and audio delay.

ابدأ بالتخزين المتوازن، ثم جرّب المرتفع أو الأكبر عند التقطّع. خفّض التخزين إذا تأخّر الصوت عن الصورة. ابدأ بالتخفيف البسيط لحمل المعالج وارفعه عند الحاجة. يمكن إعادة تفعيل مؤثرات الهاتف في أي مستوى.

## Audio alerts

With notifications allowed, an alert suggests the next buffering level after repeated interruptions. At Maximum it offers Light CPU savings. If CPU savings is already on, Sukut suggests closing heavy apps. Tapping the notification opens Sukut. To silence these messages, mute the **Audio alerts** channel in Android. Playback controls have their own channel.

إذا تكرّر التقطّع، يقترح الإشعار رفع مستوى التخزين المؤقت أولًا. عند اختيار أكبر تخزين مؤقت، يقترح تخفيف حمل المعالج. يمكنك كتم **تنبيهات الصوت** من إعدادات إشعارات سُكوت.

Sukut watches the active output and also listens for removal of that exact Bluetooth device. It waits 800 ms for routing to settle. New routes get faster health checks. Two dry checks during active playback in 12 seconds trigger a repair, limited to once per minute. The remote-submix route retains its own recovery. After a device switch or repair, advice stays quiet for at least 45 seconds. Filtering failures have a separate message. The speaker test uses its own results.

## Why this can help

The Realme report describes recurring gaps even at maximum buffering. A temporary processing spike can consume the buffer. Sustained processing above 20 ms per hop can repeatedly trigger the existing recovery fade to silence when music is muted. The phone’s exact cause remains unconfirmed.

During steady playback, Light, Moderate and Maximum skip one model run per 16, 10 and 6 blocks respectively. On a skipped block, the previous separation mask applies to the current stereo spectrum. Paired blocks share a 40 ms budget. These are model call ratios, not measured total CPU savings. Rapid transitions can leak music. The default remains full processing.

If updating from an earlier test build with the same code, install the new APK directly and reactivate the audio worker. The desktop installer normally skips an equal version code.

[Download the current Android APK, 0.5.10 code 80](https://github.com/altarafiyah/Sukut/releases/download/v0.5.7/Sukut-0.5.10-code80-Android-arm64.apk).

## Charging and sudden gaps

Play the same minute on the phone speaker at the same volume. Keep the same buffer, effects, CPU setting and filtering mode. Run the speaker test once unplugged, then again with a known-good charger. Mark the two reports yourself when sharing. Sukut does not record charging status. Note whether the gaps start immediately or after the phone warms up. Repeat once with Bluetooth headphones disconnected. If the same problem occurs with Sukut off, test a different cable and charger and check the phone’s audio output. Stop charging if the phone gives a temperature or USB safety warning.

جرّب المقطع نفسه أولًا دون الشاحن ثم أثناء الشحن. أبقِ الإعدادات ومستوى الصوت كما هي. شارك التقريرين وحدّد أيهما أثناء الشحن. لاحظ هل يبدأ التقطّع فورًا أم بعد سخونة الهاتف، وهل يحدث مع إيقاف سُكوت أيضًا.

