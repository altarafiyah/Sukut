# Video support in the Snap

gnome-core26 (revision 40) has most of GStreamer, but nothing for AAC, H.264, H.265, AV1 or MPEG-TS. There is no FFmpeg content snap for core26, so Sukut's Snap brings these parts itself.

- `Linux/scripts/build-snap-video.sh` builds a small FFmpeg 8.0.1 and collects five GStreamer plugins from Ubuntu 26.04. `pack-core26-snap.sh` adds them.
- Ubuntu's own FFmpeg is a GPL build and must not go into this Snap. The script stops if the build is not LGPL or needs a newer glibc than core26 has.
- Every release with the Snap also carries `ffmpeg-8.0.1.tar.xz`, the unchanged source. The Snap holds the licences and the build options.
- `Linux/snap/local/sukut-launch` tells GStreamer where both sets of plugins are.
- `snapcraft.yaml` does not include these parts yet. Use the two scripts.

## Tested on December 25, 2026

In the core26 base with gnome-core26, on a virtual screen: Sukut and its engine start. `sukut_file_verify` passes for MP4, MKV, MOV, WebM, TS, H.265, AV1, MP3, FLAC, OGG, M4A and WAV, for difficult cases and for playback. Two notes:

- Opus in WebM is read 7 ms early. The saved copy is exactly in sync.
- An H.265 video with open keyframes (x265's default) can keep one frame out of place where it is trimmed. Closed keyframes are exact.

## Installed from the Snap Store on December 25, 2026

Revision 13 in Ubuntu 26.04 inside WSL, with mesa-2604, gnome-core26 and gtk-common-themes, on a virtual screen with virtual speakers.

- It starts, the setup shows the one-time permission command, and that command works. The audio and file pages look right.
- `SUKUT_TEST_TARGET=snap python3 -I Linux/tests/flatpak_smoke_test.py DIR` passes 16 of 16. The message bus must be at `/run/user/UID/bus`, because a Snap cannot see one in `/tmp`.
- The setup example played through Music Filter and Strict comes out as the engine's own result.
- `sukut_file_verify` through `snap run --shell sukut` passes 50 of 50 (MP4, H.265, TS, edges, preview).
- The seccomp filter refuses `sched_setaffinity` (graphics and GStreamer) and `setpriority` (the host). Both only return an error. Processing goes on at normal priority.

Not tested: AppArmor (WSL has none, so snapd reports partial confinement), the file chooser (it needs a desktop portal), a real sound device and a tray.

Released to the Snap Store stable channel as revision 13 on December 25, 2026. To go back: `snapcraft release sukut 12 stable`.
