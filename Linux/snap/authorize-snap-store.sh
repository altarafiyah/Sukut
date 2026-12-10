#!/usr/bin/env bash
set -euo pipefail
umask 077

credential=${SUKUT_SNAP_CREDENTIALS_FILE:-"$HOME/Sukut/.publishing/snapcraft.credentials"}
directory=$(dirname -- "$credential")
install -d -m 700 -- "$directory"
if [[ ! -O "$directory" || -L "$directory" || $(stat -c '%a' -- "$directory") != 700 ]]; then
    echo "Use an owner-only directory for the Snapcraft credential." >&2
    exit 2
fi
if [[ -e "$credential" || -L "$credential" ]]; then
    echo "A credential already exists. Move it aside before exporting a replacement." >&2
    exit 2
fi

temporary=$(mktemp -d "$directory/.export.XXXXXX")
trap 'rm -f -- "$temporary/credentials"; rmdir -- "$temporary"' EXIT
expires=$(date -u -d '+180 days' +%Y-%m-%dT%H:%M:%SZ)
snapcraft export-login --snaps=sukut \
    --acls=package_access,package_push,package_update,package_release \
    --expires="$expires" "$temporary/credentials"
chmod 600 -- "$temporary/credentials"
ln -- "$temporary/credentials" "$credential"
printf 'Sukut Snapcraft credential saved. Expires %s.\n' "$expires"
