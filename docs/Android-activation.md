# Activate Sukut on Android from a computer

The PC route is available on Windows and Linux. Open the Android activation guide, choose the computer method, and enable Developer options and USB debugging when the guide asks.

1. Connect the unlocked phone with a USB data cable and approve USB debugging on the phone.
2. Open Sukut on the computer.
3. Choose **Phone** from the sidebar.
4. Select **Activate Sukut** and wait for **Audio worker ready**. On the phone, choose a mode and press **Start**.

Android 0.5.11, code 81, numbers these four instruction cards. The **Connection** section and PC activation **Ready** screen show status and guidance without a shutdown button. Turning off Developer options can stop the worker. To activate again over USB, restore Developer options and USB debugging first.

[Android APK 0.5.11](https://github.com/altarafiyah/Sukut/releases/download/release-2026-12-11/Sukut-0.5.11-code81-Android-arm64.apk)

## Windows USB activation and AdbWinApi.dll

Sukut downloads Google Platform Tools into its own data folder and starts that copy of ADB. It works without a separate ADB installation or a PATH entry.

On a PC running Store build 0.5.11.0, both ADB DLLs were present and ADB 37.0.1 started successfully from the physical package cache. The error appeared when the old Store app launched ADB through redirected app data. Windows 0.5.12 stages ADB and both DLLs together in the Store app's LocalState folder.

Check the installed Windows version if the error returns. The [0.5.12 portable ZIP](https://github.com/altarafiyah/Sukut/releases/download/release-2026-12-11/Sukut-0.5.12-Windows-x64.zip) can be used while testing the Store update. Close the Store copy before opening the portable app. A physical phone test from the installed 0.5.12 Store build is still pending.

## التفعيل بالكمبيوتر

اختر طريقة التفعيل بالكمبيوتر في سُكوت، ثم شغّل خيارات المطوّر وتصحيح أخطاء USB عند طلبهما.

1. وصّل الهاتف بالكمبيوتر بكابل USB يدعم نقل البيانات ووافق على تصحيح أخطاء USB.
2. افتح سُكوت على الكمبيوتر.
3. اختر **الهاتف** من القائمة الجانبية.
4. اضغط **تفعيل سُكوت** وانتظر أن يصبح عامل الصوت جاهزًا. ثم اختر الوضع واضغط **ابدأ** على الهاتف.

يحمل إصدار أندرويد 0.5.11 الخطوات المرقّمة ويزيل زر إيقاف خيارات المطوّر من قسم الاتصال وشاشة الجاهزية. قد يتوقف عامل الصوت عند إيقاف خيارات المطوّر.
