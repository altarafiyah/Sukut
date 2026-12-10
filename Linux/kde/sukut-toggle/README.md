# Sukut Toggle for KDE Plasma 6

Add **Sukut Toggle** to your desktop or panel from Plasma's widget chooser. Right-click the desktop widget and open **Configure Sukut Toggle → Appearance** to pick a layout.

| Setting | Controls |
| --- | --- |
| **Automatic** | Shows layouts that fit as you resize the widget in Plasma's edit mode. |
| **Button only** | One button to start or stop filtering. |
| **Status pill** | Tap the icon on the left to start or stop filtering. The text shows the current status. |
| **Full controls** | Start and stop, a mode selector, and a background slider in Optimized. |

The Plasma panel uses the one-button layout. You can add multiple desktop copies and choose a different layout for each one.

Choose a mode while filtering is off to set the next start. While filtering is on, the mode buttons switch modes immediately. In Optimized, **Background level** adjusts the saved background mix from −20 to +10 dB. With Advanced Optimized enabled, the widget adjusts its background channel. Voice and music sliders are in the app. Editing background from the widget requires Sukut 0.5.11 or later. Finish Sukut's one-time audio setup to enable the controls.

The Debian package makes the widget available in the chooser. In Snap or Flatpak, open **Sukut → Settings → KDE Plasma 6 widget → Save Sukut Toggle widget**. In Plasma, enter edit mode and select **Add Widgets → Get New Widgets → Install From Local File**. Choose the saved archive, then add **Sukut Toggle**. You can also use the standalone release asset. [KDE widget documentation](https://develop.kde.org/docs/plasma/widget/setup/)

On the Plasma host, the terminal equivalent is:

```sh
kpackagetool6 --type Plasma/Applet --install SukutToggle-2.2.3.plasmoid
```

For the original widget or an existing user-level copy, run the same command with `--upgrade`. It keeps the original plugin ID `com.local.sukuttoggle`, including existing widget placements. A user-level copy takes priority over Debian’s system copy.

The helper runs on the desktop with Python 3 and uses Sukut’s same-user socket. It can launch Sukut in tray mode. Start uses your saved filter mode and route. With Sukut 0.5.9 or later, 100% on the Sukut output means the selected device’s current level. The device keeps its own volume and mute. Audio amplification in Sukut Settings remains a separate control.

The widget is an optional, separate GPL-3.0-only package based on the supplied Sukut Toggle contribution. Its [license](package/LICENSE) is included in the widget archive. The existing Sukut engine remains under its own license.

