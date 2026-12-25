#!/bin/sh
# Prepares the Ubuntu 26.04 WSL system (D:\Sukut-VM\wsl-ubuntu26) to build all
# three Linux packages: .deb, Snap and Flatpak. Installs tools only; builds nothing.
# Run as root from Windows, one part at a time or all:
#   wsl -d Ubuntu-26.04 -u root -- sh /mnt/d/Sukut/Linux/scripts/setup-wsl-build.sh all
# Parts: deb | snap | flatpak | deps | check
set -eu
ROOT=/mnt/d/Sukut
export DEBIAN_FRONTEND=noninteractive

deb() {  # debian/control Build-Depends plus what build-deb.sh and the tests use
    apt-get update -q
    apt-get install -y -q --no-install-recommends \
        build-essential debhelper dpkg-dev fakeroot lintian cmake ninja-build meson g++ pkgconf \
        libgtk4-layer-shell-dev libpipewire-0.3-dev libspa-0.2-dev libgtk-4-dev libadwaita-1-dev \
        libgstreamer1.0-dev libgstreamer-plugins-base1.0-dev \
        libglib2.0-dev libgdk-pixbuf-2.0-dev libfontconfig-dev libwayland-dev wayland-protocols \
        python3 rsync unzip curl ca-certificates file xz-utils git \
        flatpak flatpak-builder
}

snap() {  # snapcraft packs core26 snaps with --destructive-mode (see Linux/snap/build-in-vm.sh)
    command snap wait system seed.loaded
    command snap list snapcraft >/dev/null 2>&1 || command snap install snapcraft --classic
    command snap list core26 >/dev/null 2>&1 || command snap install core26
}

flatpak() {  # the GNOME runtime named in Linux/flatpak/io.github.altarafiya.Sukut.yaml
    rt=$(sed -n "s/^runtime-version: '\(.*\)'/\1/p" "$ROOT/Linux/flatpak/io.github.altarafiya.Sukut.yaml")
    command flatpak remote-add --if-not-exists flathub https://dl.flathub.org/repo/flathub.flatpakrepo
    command flatpak install -y --noninteractive flathub "org.gnome.Sdk//$rt" "org.gnome.Platform//$rt"
}

deps() {  # pinned engine sources from D:\Sukut-Dev into /root/sukut-deps (checked by SHA-256)
    sh "$ROOT/Linux/scripts/seed-deps.sh"
}

check() {
    . /etc/os-release; echo "system:      $PRETTY_NAME"
    echo "dpkg-build:  $(dpkg-buildpackage --version | head -n1)"
    echo "cmake:       $(cmake --version | head -n1)"
    echo "g++:         $(g++ --version | head -n1)"
    echo "gtk4:        $(pkg-config --modversion gtk4)  libadwaita $(pkg-config --modversion libadwaita-1)  pipewire $(pkg-config --modversion libpipewire-0.3)"
    echo "lintian:     $(lintian --version)"
    echo "snapcraft:   $(snapcraft --version 2>/dev/null || echo missing)"
    echo "core26:      $(command snap list core26 2>/dev/null | awk 'NR==2{print $2}')"
    echo "flatpak:     $(command flatpak --version)  $(command flatpak list --runtime --columns=application,branch | grep -E '^org\.gnome\.(Sdk|Platform)\s' | tr '\t\n' '/ ')"
    echo "gnome sdk:   $(command flatpak run --command=sh "org.gnome.Sdk//$(sed -n "s/^runtime-version: '\(.*\)'/\1/p" "$ROOT/Linux/flatpak/io.github.altarafiya.Sukut.yaml")" -c 'echo meson $(meson --version), $(cmake --version | head -n1)' 2>/dev/null || echo 'does not start')"
    for d in src/tensorflow-2.16.1 src/kissfft-131.1.0 prefetch/neon2sse prefetch/abseil-cpp; do
        [ -d "/root/sukut-deps/$d" ] && echo "deps:        $d ok" || echo "deps:        $d MISSING"; done
}

case "${1:-all}" in
    all) deb; snap; flatpak; deps; check ;;
    deb|snap|flatpak|deps|check) "$1" ;;
    *) echo "usage: $0 [all|deb|snap|flatpak|deps|check]" >&2; exit 2 ;;
esac
