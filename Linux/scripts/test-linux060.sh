#!/bin/bash
# Use a pre-built native Release host, compiled with Ninja and the same sources.
# Usage: bash Linux/scripts/test-linux060.sh /absolute/path/to/native
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
BUILD=$(realpath "${1:?Supply the Ninja build directory}")
WORK=$(mktemp -d)
echo "Test files in $WORK"
SUKUT_ADVANCED_TEST_DIR="$WORK" sh "$ROOT/Linux/scripts/test-advanced-mix.sh"
cd "$BUILD"
c++ -std=c++20 -O2 -I"$ROOT/Windows/src" -I"$ROOT/Linux/src" -c "$ROOT/Linux/tests/linux060.cpp" -o "$WORK/linux060.o"
# Reuse the host link libraries, excluding its main and D-Bus code.
line=$(ninja -t commands sukut-host | tail -1)
[[ "$line" == *" -o bin/sukut-host "* ]] || { echo "Unexpected host link layout" >&2;exit 1; }
libs=${line#* -o bin/sukut-host }
libs=${libs%% && *}
read -ra args <<< "$libs"
c++ "$WORK/linux060.o" CMakeFiles/sukut-host.dir/src/host/HostSettings.cpp.o -o "$WORK/linux060" "${args[@]}"
XDG_CONFIG_HOME="$WORK/config" "$WORK/linux060" "$BUILD/share/sukut/engine"
