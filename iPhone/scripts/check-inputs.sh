#!/bin/bash
# Stops a build early when files that are not in this repository are missing. Xcode runs it before compiling.
set -euo pipefail
cd "$(dirname "$0")/../.."
missing=()
for file in Windows/assets/engine/separator.tflite Windows/assets/engine/window_576_q15.bin Windows/assets/engine/window_960_q15.bin \
    Windows/src/model/AssetSeal.h; do
    [ -s "$file" ] || missing+=("$file")
done
if [ ${#missing[@]} -gt 0 ]; then
    for file in "${missing[@]}"; do echo "error: $file is missing. The maintainer supplies it, see iPhone/README.md." >&2; done
fi
if [ ! -f iPhone/Libraries/SukutLibraries.xcframework/Info.plist ]; then
    echo "error: iPhone/Libraries/SukutLibraries.xcframework is missing. Build it with: bash iPhone/scripts/build-libraries.sh" >&2
    exit 1
fi
[ ${#missing[@]} -eq 0 ]
