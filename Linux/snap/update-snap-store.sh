#!/usr/bin/env bash
set -euo pipefail

usage() {
    echo "Usage: bash update-snap-store.sh FILE.snap [--upload | --publish edge|beta|candidate|stable]"
    echo "With just FILE.snap, verify it and exit. --upload creates a revision without releasing it."
    echo 'Snapcraft can reuse $HOME/Sukut/.publishing/snapcraft.credentials or SNAPCRAFT_STORE_CREDENTIALS.'
}
[[ $# -gt 0 ]] || { usage; exit 2; }
if [[ $1 == --help ]]; then usage; exit 0; fi
snap_file=$(realpath -- "$1")
shift
mode=${1:---check}
channel=
case "$mode" in
    --check) [[ $# -eq 0 ]] || { usage; exit 2; } ;;
    --upload) [[ $# -eq 1 ]] || { usage; exit 2; } ;;
    --publish)
        [[ $# -eq 2 ]] || { usage; exit 2; }
        channel=$2
        case "$channel" in edge|beta|candidate|stable) ;; *) usage; exit 2 ;; esac
        ;;
    *) usage; exit 2 ;;
esac
[[ "$snap_file" == *.snap && -f "$snap_file" ]] || { echo "Snap file missing." >&2; exit 2; }
command -v unsquashfs >/dev/null || { echo "Install squashfs-tools to verify the snap." >&2; exit 2; }
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
unsquashfs -q -n -d "$scratch/root" "$snap_file" meta/snap.yaml
metadata=$(cat "$scratch/root/meta/snap.yaml")
printf '%s\n' "$metadata" | grep -qx 'name: sukut' || { echo "This package is not Sukut." >&2; exit 2; }
version=$(printf '%s\n' "$metadata" | sed -n 's/^version: //p')
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "Expected a Sukut release version in the package." >&2; exit 2; }
dir=$(dirname -- "$snap_file")
name=$(basename -- "$snap_file")
manifest="$dir/SHA256SUMS-$version.txt"
if [[ ! -f "$manifest" ]]; then manifest="$dir/SHA256SUMS.txt"; fi
[[ -f "$manifest" ]] || { echo "Put the release SHA-256 manifest next to the snap." >&2; exit 2; }
expected=$(awk -v file="$name" '$2 == file || $2 == "*" file {print $1; exit}' "$manifest")
[[ "$expected" =~ ^[0-9a-fA-F]{64}$ ]] || { echo "No checksum for $name." >&2; exit 2; }
(cd "$dir" && printf '%s  %s\n' "$expected" "$name" | sha256sum -c --strict -)
printf 'Sukut %s\n' "$version"
sha256sum -- "$snap_file"
[[ "$mode" == --check ]] && exit 0

command -v snapcraft >/dev/null || { echo "Install Snapcraft and sign in with snapcraft login." >&2; exit 2; }
credentials_file=${SUKUT_SNAP_CREDENTIALS_FILE:-"$HOME/Sukut/.publishing/snapcraft.credentials"}
if [[ ! -v SNAPCRAFT_STORE_CREDENTIALS && ( -e "$credentials_file" || -L "$credentials_file" ) ]]; then
    if [[ ! -f "$credentials_file" || -L "$credentials_file" || ! -O "$credentials_file" ||
          ! -s "$credentials_file" || ! $(stat -c '%a' -- "$credentials_file") =~ ^[46]00$ ]]; then
        echo "Use an owner-only Snapcraft credential file with mode 600 or 400." >&2
        exit 2
    fi
    set +x
    SNAPCRAFT_STORE_CREDENTIALS=$(<"$credentials_file")
    export SNAPCRAFT_STORE_CREDENTIALS
fi
if [[ "$mode" == --publish ]]; then
    snapcraft upload --release="$channel" "$snap_file"
else
    snapcraft upload "$snap_file"
fi
snapcraft status sukut || echo "Upload finished. Check the revision in the Snap Store dashboard." >&2
