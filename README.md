<p align="center"><strong>English</strong> · <a href="README.ar.md">Arabic</a></p>

<p align="center"><img src="docs/artwork/sukut-060.png" width="80" height="80" alt="Sukut icon"></p>

<h1 align="center">Sukut</h1>
<p align="center"><strong>Enjoy the internet. Without the music.</strong></p>

![Sound waves flowing through the Sukut mark](docs/artwork/sukut-wave.png)

Sukut mutes music from app audio while keeping speech. It works in real time, on your device.

**Sukut for Windows** is available in the [Microsoft Store](https://apps.microsoft.com/detail/9NL67C3CS7QR) and as a portable ZIP below. Let Smart mode tune performance or choose your own settings.

## Download

| Windows | Android | Linux |
| :---: | :---: | :---: |
| [<img src="docs/artwork/stores/microsoft-en.svg" height="44" width="161" alt="Download from Microsoft Store">](https://apps.microsoft.com/detail/9NL67C3CS7QR) | [<img src="docs/artwork/stores/google-play-en.png" height="64" width="165" alt="Get it on Google Play">](https://play.google.com/store/apps/details?id=com.altarafiyah.sukut) | [<img src="docs/artwork/stores/snap-en.svg" height="44" width="143" alt="Get it from the Snap Store">](https://snapcraft.io/sukut) |
| Available now | **Available now** | **Stable** |

**Direct downloads**

| Platform | Download | Needs |
| --- | --- | --- |
| Windows | [ZIP 0.6.2](https://github.com/altarafiyah/Sukut/releases/download/release-2026-12-30/Sukut-0.6.2-Windows-x64.zip) | Windows 10/11, x64, [VB-CABLE](https://vb-audio.com/Cable/) |
| Windows on ARM, **beta** | [ARM64 ZIP 0.6.2](https://github.com/altarafiyah/Sukut/releases/download/release-2026-12-30/Sukut-0.6.2-Windows-ARM64-beta.zip) | Windows 11 on ARM, [VB-CABLE](https://vb-audio.com/Cable/). Not tested on a real ARM device yet. [Report a problem](https://github.com/altarafiyah/Sukut/issues/new/choose) |
| Android | [APK 0.6.2](https://github.com/altarafiyah/Sukut/releases/download/release-2026-12-30/Sukut-0.6.2-code106-Android-arm64.apk) | Android 10+, ARM64 |
| Linux | [Flatpak 0.6.1](https://github.com/altarafiyah/Sukut/releases/download/release-2026-12-30/Sukut-0.6.1-x86_64.flatpak) · [.deb 0.6.1](https://github.com/altarafiyah/Sukut/releases/download/release-2026-12-30/sukut_0.6.1-1_amd64.deb) | x64, PipeWire. See [package requirements](Linux/README.md#packages) |

[Android speaker test and playback settings](docs/Android-playback.md) · [Android PC activation and Windows USB troubleshooting](docs/Android-activation.md) · [Android release build guide](docs/Android-release-builds.md)

For Linux 0.6.1, use the [Snap Store](https://snapcraft.io/sukut), or the Flatpak or Ubuntu 26.04+ DEB above.

[Sukut Toggle 2.2.3 · KDE Plasma 6](https://github.com/altarafiyah/Sukut/releases/download/release-2026-12-30/SukutToggle-2.2.3.plasmoid)
[Latest release and checksums](https://github.com/altarafiyah/Sukut/releases/latest) · [Release history](https://github.com/altarafiyah/Sukut/releases).


## Explore Sukut

| Windows | Android | Linux |
| :---: | :---: | :---: |
| [<img src="docs/screenshots/windows-061.png" width="380" alt="Windows">](docs/screenshots/windows-061.png) | [<img src="docs/screenshots/android-061.png" width="132" alt="Android">](docs/screenshots/android-061.png) | [<img src="docs/screenshots/linux-061.png" width="380" alt="Linux">](docs/screenshots/linux-061.png) |

## Audio modes

| Mode | What you hear |
| --- | --- |
| Off | Original audio. |
| Music Filter | Speech and other sounds, with music muted. |
| Custom Mix | Music muted, with adjustable background sound. |
| Strict | Speech, with music and background muted. |

Results vary when sounds overlap. Strict may also remove sound effects.

Choose English or Arabic, light or dark themes, and your app icon. Windows and Linux also let you choose the source app and audio output.

## Setup

- **Windows:** Install from Microsoft Store, or extract the ZIP and open `Sukut.exe`. Install [VB-CABLE](https://vb-audio.com/Cable/), then follow the welcome guide. The ZIP is unsigned.
- **Android:** Install from [Google Play](https://play.google.com/store/apps/details?id=com.altarafiyah.sukut), or install the APK. Follow the guide to activate through Wireless debugging (Android 11+) or USB from Sukut on Windows or Linux (Android 10+).
- **Other Linux:** Download the Flatpak above, then run `flatpak install --user ./Sukut-0.6.1-x86_64.flatpak`. Open Sukut from your apps.
- **Ubuntu:** Run `sudo snap install sukut`, then open Sukut. Follow any audio permission steps shown in the app. For other packages, see the [Linux guide](Linux/README.md#packages).

The GitHub APK and Google Play app have different signatures. Uninstall one before switching to the other.

## Contributors

- [@abdulwahed-s](https://github.com/abdulwahed-s): the [iPhone](iPhone/README.md) and [Mac](Mac/README.md) apps.
- [Abdurrahman, @QuantumPixelNomad](https://github.com/QuantumPixelNomad): found the cause of the [Android 12 and 13 problem](https://github.com/altarafiyah/Sukut/issues/1), suggested the fix and tested it, and reported an [Ubuntu package problem](https://github.com/altarafiyah/Sukut/issues/2).

## Support

[What's new](CHANGELOG.md) · [Report a problem](https://github.com/altarafiyah/Sukut/issues/new/choose) · [Privacy](https://altarafiyah.github.io/Sukut/privacy.html)

Developed by Altarafiyah. [Build guide](AGENTS.md) · [Third-party notices](THIRD_PARTY_NOTICES.md).
