#!/bin/sh
# Pack freshly built Ubuntu 26.04 binaries into a verified core26 staging tree.
# This is for build hosts where Snapcraft's build provider is unavailable.
set -eu
VERSION=${1:?usage: pack-core26-snap.sh VERSION BASE.snap NATIVE_STAGE WORK_DIR VIDEO_STAGE}
BASE=$(realpath "${2:?missing baseline core26 snap}")
NATIVE=$(realpath "${3:?missing freshly built DESTDIR}")
WORK=${4:?missing work directory}
VIDEO=$(realpath "${5:?missing video stage, see build-snap-video.sh}")
case "$VERSION" in *[!0-9.]*) exit 2 ;; esac
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
mkdir -p "$WORK" "$ROOT/Linux/dist"
SCRATCH=$(mktemp -d "$WORK/stage.XXXXXX")
STAGE="$SCRATCH/root"
unsquashfs -q -n -no-xattrs -d "$STAGE" "$BASE"
META="$STAGE/meta/snap.yaml"
grep -qx 'base: core26' "$META"
grep -qx 'name: sukut' "$META"
grep -qx 'confinement: strict' "$META"

# Keep the baseline desktop extension, icon, plug map and staged dependencies.
# Replace Sukut's freshly built executable, host, app metadata, widget and icons.
for f in usr/bin/sukut usr/libexec/sukut/sukut-host; do
    install -Dm755 "$NATIVE/$f" "$STAGE/$f"
done
install -Dm644 "$NATIVE/usr/share/metainfo/io.github.altarafiya.Sukut.metainfo.xml" \
    "$STAGE/usr/share/metainfo/io.github.altarafiya.Sukut.metainfo.xml"
install -Dm644 "$NATIVE/usr/share/sukut/kde/SukutToggle.plasmoid" \
    "$STAGE/usr/share/sukut/kde/SukutToggle.plasmoid"
cp -a "$NATIVE/usr/share/sukut/." "$STAGE/usr/share/sukut/"
cp -a "$NATIVE/usr/share/icons/hicolor/." "$STAGE/usr/share/icons/hicolor/"
install -Dm644 "$NATIVE/usr/share/icons/hicolor/512x512/apps/io.github.altarafiya.Sukut.png" "$STAGE/meta/gui/icon.png"
# Video support with its licences, and the launcher that finds it.
cp -a "$VIDEO/usr/." "$STAGE/usr/"
install -m755 "$ROOT/Linux/snap/local/sukut-launch" "$STAGE/usr/bin/sukut-launch"
sh "$ROOT/Linux/snap/local/bundle-icons.sh" "$ROOT" "$STAGE" "${SUKUT_SYSTEM_ICON_DIR:-/usr/share/icons}"
sed -i "s/^version:.*/version: $VERSION/" "$META"

snap pack --check-skeleton "$STAGE"
snap pack --filename="$SCRATCH/sukut_${VERSION}_amd64.snap" "$STAGE"
mv "$SCRATCH/sukut_${VERSION}_amd64.snap" "$ROOT/Linux/dist/"
sha256sum "$ROOT/Linux/dist/sukut_${VERSION}_amd64.snap"

