#!/bin/sh
# Turn the GNOME SDK tarball into a distributable Flatpak bundle.
set -eu
VERSION=${1:?usage: export-flatpak.sh VERSION [WORK_DIR]}
case "$VERSION" in *[!0-9.]*) exit 2 ;; esac
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
WORK=${2:-$ROOT/Linux/build/flatpak-export-$VERSION}
APP=io.github.altarafiya.Sukut
MANIFEST="$ROOT/Linux/flatpak/$APP.yaml"
RUNTIME=$(sed -n "s/^runtime-version: '\(.*\)'/\1/p" "$MANIFEST")
ARCHIVE="$ROOT/Linux/dist/Sukut-$VERSION-Flatpak-x86_64.tar.xz"
BUNDLE="$ROOT/Linux/dist/Sukut-$VERSION-x86_64.flatpak"
mkdir -p "$WORK"
STAGE=$(mktemp -d "$WORK/stage.XXXXXX")
flatpak build-init --arch=x86_64 "$STAGE" "$APP" org.gnome.Sdk org.gnome.Platform "$RUNTIME"
tar -xJf "$ARCHIVE" -C "$STAGE/files"
install -Dm755 "$ROOT/Linux/flatpak/sukut-adb" "$STAGE/files/bin/sukut-adb"
options=$(sed -n '/^finish-args:/,/^modules:/s/^  - \(--[^ ]*\)$/\1/p' "$MANIFEST")
set --
while IFS= read -r option; do
    [ -z "$option" ] || set -- "$@" "$option"
done <<EOF
$options
EOF
test "$#" -gt 0
flatpak build-finish --command=sukut "$@" "$STAGE"
flatpak build-export --arch=x86_64 "$WORK/repo" "$STAGE" stable
flatpak build-bundle --arch=x86_64 --runtime-repo=https://dl.flathub.org/repo/flathub.flatpakrepo \
    "$WORK/repo" "$BUNDLE" "$APP" stable
sha256sum "$BUNDLE"

