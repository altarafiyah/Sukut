# Sukut for Windows 0.6.2

[Download the unsigned x64 portable ZIP](https://github.com/altarafiyah/Sukut/releases/download/release-2026-12-30/Sukut-0.6.2-Windows-x64.zip) · [ARM64 beta](https://github.com/altarafiyah/Sukut/releases/download/release-2026-12-30/Sukut-0.6.2-Windows-ARM64-beta.zip) · [Release history](CHANGELOG.md)

The ARM64 version is a beta for Windows 11 on ARM. It has not been tested on a real ARM device yet. If you have any issue, [report it](https://github.com/altarafiyah/Sukut/issues/new/choose) or write to altarafiyah@gmail.com.

Exit the old copy from the notification area. Extract the entire ZIP into a new folder and open Sukut.exe at its root. Keep the app and assets folders together. Install [VB-CABLE](https://vb-audio.com/Cable/) separately. No test driver or Windows Test Mode is needed.

On Audio, choose a source and physical output. Start Music Filter to keep speech and reduce music. Custom Mix adjusts background sounds. Strict also suppresses background. Turn filtering off to restore normal playback. For audio gaps, try Smart mode first. For manual control, turn Smart mode off, raise buffering, then try Light CPU saving only if audio still cuts out at Maximum.

For phone setup, open Phone, connect the unlocked phone by USB and accept Android’s debugging prompt. Use the Play Store for an existing Play installation. If activation succeeds, start playback on the phone. PC activation and desktop filtering are independent.

أغلق النسخة القديمة من منطقة الإعلام، ثم فك ضغط الملف بالكامل وافتح Sukut.exe. ثبّت VB-CABLE بشكل منفصل. من صفحة الصوت اختر المصدر وجهاز الإخراج، ثم شغّل المرشّح. عند تقطّع الصوت جرّب الوضع الذكي أولًا.

## Playback

Smart mode is separate from the four manual buffering profiles. It defaults on for new installs. Existing choices survive upgrades. To adjust manually, select the performance control on Audio and turn off Smart mode. The panel smoothly expands to show manual settings and collapses when Smart mode is enabled. Apply saves the selection. Cancel leaves the previous settings unchanged. On Audio, the question mark beside the performance button opens the detailed guide. With Smart mode on, the dialog explains that Sukut adjusts buffering and CPU saving to match the speed and workload of the PC. Manual buffering selections and the amplification switch have short transitions.

| Profile | Saved ID | Capture / render capacity (ms) | Prefill (ms) | Burst allowance (ms) |
| --- | ---: | --- | ---: | ---: |
| Lowest | 0 | 100 / 80 | 60 | 40 |
| Balanced | 1 | 160 / 140 | 100 | 80 |
| High | 4 | 200 / 180 | 140 | 120 |
| Maximum | 2 | 240 / 220 | 180 | 160 |

Smart retains ID 3. The timing values describe internal buffers. Actual end-to-end delay depends on routing and hardware. After four warm-up hops the engine times 40 model runs. The 36th sorted duration selects Balanced below 15 ms, High below 20 ms and Maximum otherwise. Smart starts with half the selected burst allowance. Repeated pressure increases the recovery margin within that session. Continued pressure after cooldown can increase CPU saving. Sustained healthy processing restores filtering quality first. These automatic adjustments leave the route open. Manually changing buffer profiles reopens playback.

Manual CPU saving defaults to Off. If audio still cuts out at Maximum, start with Light. Light, Moderate and Maximum reuse an estimate of the previous stereo separation mask once every 16, 10 or 6 eligible hops respectively. Each uses new audio samples. Stronger saving can weaken isolation. Digital silence, bypass, first packets and recovery probes use no mask reuse. Identical stereo channels share one forward transform.

Advanced Custom Mix opens the access-code dialog on five quick clicks of Custom Mix. A gap longer than 850 ms resets the count. Five clicks when enabled return to standard mixing. The existing password and lockout policy remain in effect. Each advanced channel has a Mute detent below −20 dB. The saved value −21 maps to −100 dB at the engine boundary, which converts to zero Q12. Ordinary background adjustment still stops at −20 dB.

## Windows integration

The USB guide uses a fixed 228 × 354 device illustration with a selectable device name and status. Use the phone itself to switch or rescan. Google Play handles normal installs. If the Play request cannot open, USB installation of the bundled Android 0.6.1 build 103 requires explicit confirmation. PC activation still needs USB authorization on the phone. The desktop audio route still uses the separate VB-CABLE dependency. No driver is packaged.

The five power-button bars move during startup with the same speed, phase and smoothing used on Android. During playback they settle into the selected mode. The trace stays anchored at both ends. Strict blends into shorter, lower waves. Custom Mix uses the individual mix levels to shape the three components. This is a visualization of the settings, not a live audio meter. The off-state line ends at the button. Windows reduced motion and high contrast disable animation.

The native tray uses a larger س in each icon variant. The compact popup draws a static wave and mode controls using the existing native host. There is no separate WinUI window or animation loop for this popup. The sidebar no longer repeats the version number.

For development prerequisites and excluded inputs see [the repository guide](../AGENTS.md). The public source alone cannot produce a working audio package.
