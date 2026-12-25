# Combined GitHub releases

The [current combined release](https://github.com/altarafiyah/Sukut/releases/tag/release-2026-12-25) contains Windows **0.6.1**, Android **0.6.1 (code 104)** and Linux **0.6.1**. All three platforms have advanced. This cycle is closed. The next platform update starts a new combined release.

1. When any platform next ships an update, create a new combined release with a fresh tag. Carry forward the latest packages for the other platforms. Use a dated tag such as `release-2026-12-20`. If another release needs a tag that day, append a sequence number.
2. When another platform ships during that cycle, update the same release. Upload and verify the new packages first, update the title, download links and SHA-256 file, then remove the packages they supersede from that release. Keep one current version per platform and the relevant installer formats and companion downloads.
3. Track which platforms have shipped a newer build than the previous combined release. A platform can ship again during the cycle and still counts once. The cycle closes when Windows, Android and Linux have all advanced. The next update starts another release.
4. Keep earlier releases available. Record the source commit for each update in the release notes. Verify that the [Latest link](https://github.com/altarafiyah/Sukut/releases/latest) resolves to the intended release and that all listed packages match its checksum file.

For example, an Android-only update opens a release with the new Android APK and the current Windows and Linux files. A subsequent Windows update replaces only the Windows ZIP in that release. A Linux update completes the cycle. The first platform update after that opens a new release.

## Current snapshot

| Platform | Version in this release |
| --- | --- |
| Windows | 0.6.1 portable x64 |
| Android | 0.6.1, code 104, ARM64 APK |
| Linux | 0.6.1 as Ubuntu 26.04+ DEB and Flatpak. The Snap stays at 0.6.0 |
| KDE Plasma companion | Sukut Toggle 2.2.3 |

Google Play bundles and Microsoft Partner Center uploads are built separately for their stores. Preserve public build inputs referenced by packaging manifests in their original locations.
