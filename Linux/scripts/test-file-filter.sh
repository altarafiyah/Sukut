#!/bin/sh
# "Filter a file": builds the media layer and the window inside the GNOME SDK
# and runs the silent checks. Nothing plays and no window opens.
#   sh Linux/scripts/test-file-filter.sh build|formats|edges|preview|window
#   SUKUT_DEPS_DIR (default ~/sukut-deps), SUKUT_JOBS (default 3), SUKUT_SETS (pictures for "window", default files)
set -eu
PART=${1:-build}
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
DEPS=${SUKUT_DEPS_DIR:-$HOME/sukut-deps}
RUNTIME=$(sed -n "s/^runtime-version: '\(.*\)'/\1/p" "$ROOT/Linux/flatpak/io.github.altarafiya.Sukut.yaml")
WORK="${SUKUT_FILES_WORK_DIR:-$HOME/sukut-build/files}"
LAYER="$HOME/sukut-build/flatpak/layer-prefix"  # from build-flatpak-bundle.sh
OUT="$HOME/sukut-build/file-verify/$PART"
rm -rf "$OUT"; mkdir -p "$OUT" "$WORK"
if [ "$PART" = edges ] && [ "$(id -u)" = 0 ]; then mkdir -p /tiny; mountpoint -q /tiny || mount -t tmpfs -o size=1M tmpfs /tiny; fi
exec nice -n 19 flatpak run --filesystem="$ROOT" --filesystem="$DEPS":ro --filesystem="$HOME/sukut-build" --filesystem=/tiny --env=CMAKE_POLICY_VERSION_MINIMUM=3.5 \
    --command=sh "org.gnome.Sdk//$RUNTIME" -eu -c '
ROOT=$1 DEPS=$2 WORK=$3 OUT=$4 JOBS=$5 PART=$6 LAYER=$7 SETS=$8
export PKG_CONFIG_PATH="$LAYER/lib/pkgconfig${PKG_CONFIG_PATH:+:$PKG_CONFIG_PATH}" LD_LIBRARY_PATH="$LAYER/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
case $PART in
  build|build-window)
    cmake -S "$ROOT/Linux" -B "$WORK/build" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_INSTALL_PREFIX=/app -DCMAKE_INSTALL_LIBEXECDIR=libexec \
        -DSUKUT_DEV_TOOLS=ON -DSUKUT_DEPS_DIR="$DEPS" >/dev/null
    TARGETS="sukut_file_verify"; [ "$PART" = build ] || TARGETS="sukut_file_verify sukut sukut-host"
    cmake --build "$WORK/build" --parallel "$JOBS" --target $TARGETS ;;
  window)
    ffmpeg -v error -f lavfi -i "gradients=s=1280x720:r=30:d=12:c0=0x0b3954:c1=0x2a9d8f:c2=0xe9c46a:c3=0x264653:n=4:speed=0.02:seed=7" -f lavfi -i "sine=f=300:d=12" -pix_fmt yuv420p -threads 2 -c:v libx264 -preset ultrafast -c:a aac "$OUT/Lecture 12 درس.mp4"
    ffmpeg -v error -f lavfi -i "gradients=s=1280x720:r=30:d=8:c0=0x5f0f40:c1=0xfb8b24:c2=0xe36414:c3=0x9a031e:n=4:speed=0.02:seed=3" -f lavfi -i "sine=f=300:d=8" -pix_fmt yuv420p -threads 2 -c:v libx264 -preset ultrafast -c:a aac "$OUT/Interview.mp4"
    ffmpeg -v error -f lavfi -i "sine=f=300:d=25" "$OUT/Podcast 7.mp3"; head -c 3000 /dev/urandom > "$OUT/Broken.mp4"
    export SUKUT_CAPTURE_FILE="$OUT/Lecture 12 درس.mp4:$OUT/Interview.mp4:$OUT/Podcast 7.mp3:$OUT/Broken.mp4"
    gtk4-broadwayd :9 >"$OUT/broadway.log" 2>&1 & B=$!
    sleep 1
    status=0
    for SET in $SETS; do
        mkdir -p "$OUT/$SET"
        GDK_BACKEND=broadway BROADWAY_DISPLAY=:9 dbus-run-session -- "$WORK/build/bin/sukut" --capture "$OUT/$SET" --capture-set "$SET" >"$OUT/$SET/log.txt" 2>&1 || status=$?
        echo "-- $SET"; cat "$OUT/$SET/capture-results.txt"
    done
    kill $B; exit $status ;;
  *) "$WORK/build/bin/sukut_file_verify" "$ROOT/Windows/assets/engine" "$OUT" "$PART" ;;
esac
' sh "$ROOT" "$DEPS" "$WORK" "$OUT" "${SUKUT_JOBS:-3}" "$PART" "$LAYER" "${SUKUT_SETS:-files}"
