#!/bin/sh
# The snap can't see the desktop's icon theme (KDE's Breeze, for example), and
# GTK then falls back to hicolor only. Copy the standard symbolic icons the
# window names from Adwaita into the snap's own hicolor theme.
#   bundle-icons.sh SOURCE_DIR INSTALL_DIR [SYSTEM_ICON_DIR]
set -eu
SRC=$1 DEST=$2/usr/share/icons/hicolor ICONS=${3:-/usr/share/icons}
install -Dm644 "$ICONS/hicolor/index.theme" "$DEST/index.theme"
for package in adwaita-icon-theme hicolor-icon-theme; do
    license="$ICONS/../doc/$package/copyright"
    if [ -f "$license" ]; then
        install -Dm644 "$license" "$2/usr/share/doc/sukut/licenses/$package/copyright"
    fi
done
missing=0
for name in $(grep -ohE '"[a-z0-9-]+-symbolic"' "$SRC"/Linux/src/window/*.cpp "$SRC"/Linux/src/window/*.h | tr -d '"' | grep -v '^io\.github' | sort -u); do
    source_name=$name
    [ "$name" != emblem-ok-symbolic ] || source_name=object-select-symbolic
    file=$(find "$ICONS/Adwaita/symbolic" -name "$source_name.svg" -print -quit)
    if [ -z "$file" ]; then echo "bundle-icons: not in Adwaita: $name" >&2; missing=$((missing + 1)); continue; fi
    # Adwaita uses legacy, ui and similar directories outside hicolor's index.
    install -Dm644 "$file" "$DEST/scalable/actions/$name.svg"
done
echo "bundle-icons: done, $missing not found"
[ "$missing" -eq 0 ]
