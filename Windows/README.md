## Windows 0.5.12

- Fixed a missing AdbWinApi.dll error during PC activation. The Microsoft Store build places the USB tools in the package’s own LocalState folder. Sukut extracts ADB and both DLLs together before launching it. Incomplete downloads are retried.
- The companion APK is Android 0.5.10 (80). This release uses the standard VB-CABLE setup and includes no audio driver.

أُصلح خطأ مكتبة AdbWinApi.dll أثناء تفعيل الهاتف بالكمبيوتر. يحفظ سُكوت أدوات USB معًا قبل تشغيلها. يتضمّن الإصدار تطبيق أندرويد 0.5.10، ويظل تثبيت VB-CABLE منفصلًا.

# Sukut for Windows

WinUI 3 interface, native C++ audio engine and English/Arabic installer.
Read the root README for installation and AGENTS.md for development.
