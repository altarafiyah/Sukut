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

Not tested: a real installation with confinement, the file chooser, live sound and the graphics snap mesa-2604.
