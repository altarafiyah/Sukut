#!/bin/sh
# Video support for the Snap: a small LGPL FFmpeg with only what Sukut needs, and
# a few GStreamer plugins from Ubuntu 26.04. Why: Linux/snap/VIDEO-SUPPORT.md
#   sh build-snap-video.sh DOWNLOADS WORK_DIR      result: WORK_DIR/stage
# DOWNLOADS holds ffmpeg-8.0.1.tar.xz from ffmpeg.org and Ubuntu's packages gstreamer1.0-libav,
# gstreamer1.0-plugins-bad and libgstreamer-plugins-bad1.0-0 (apt-get download).
set -eu
DOWNLOADS=$(realpath "${1:?missing downloads folder}")
mkdir -p "${2:?missing work folder}"
WORK=$(realpath "$2")
ARCH=x86_64-linux-gnu
LIB=usr/lib/$ARCH
SOURCE=ffmpeg-8.0.1.tar.xz
SUM=05ee0b03119b45c0bdb4df654b96802e909e0a752f72e4fe3794f487229e5a41
echo "$SUM  $DOWNLOADS/$SOURCE" | sha256sum -c -

PLUGINS="libgstlibav libgstvideoparsersbad libgstmpegtsdemux libgstmpegpsdemux libgstaom"
OPTIONS="--prefix=/usr --libdir=/$LIB --shlibdir=/$LIB --enable-shared --disable-static --disable-autodetect
--disable-everything --disable-programs --disable-doc --disable-network --disable-avdevice --disable-debug
--enable-decoder=aac,aac_latm,ac3,eac3,alac,amrnb,amrwb,mp2,mp3,dca,wmav1,wmav2,wmapro,h263,h264,hevc,mpeg1video,mpeg2video,mpeg4,mjpeg,vp8,vp9,wmv1,wmv2,wmv3,vc1
--enable-encoder=aac --enable-filter=yadif,buffer,buffersink"

if [ ! -d "$WORK/prefix/$LIB" ]; then
    rm -rf "$WORK/src" "$WORK/build"
    mkdir -p "$WORK/src" "$WORK/build"
    tar -xJf "$DOWNLOADS/$SOURCE" -C "$WORK/src" --strip-components=1
    # Built with Ubuntu 26.04's own compiler: the GNOME SDK's needs a newer glibc than
    # core26 has. Only the assembler is borrowed from the SDK; it leaves no trace in the result.
    SDK=$(flatpak info --show-location org.gnome.Sdk//51)/files
    printf '#!/bin/sh\nexec "%s" --library-path "%s" "%s" "$@"\n' \
        "$(find "$SDK/lib" -name 'ld-linux-x86-64.so.2' | head -n 1)" "$SDK/lib/$ARCH" "$SDK/bin/nasm" > "$WORK/nasm"
    chmod +x "$WORK/nasm"
    (cd "$WORK/build"
        ../src/configure $OPTIONS --x86asmexe="$WORK/nasm" > configure.log
        nice make -j"${SUKUT_JOBS:-4}" > make.log 2>&1
        make install DESTDIR="$WORK/prefix" > /dev/null)
fi
# Never ship a GPL build with Sukut.
grep -q "^License: LGPL" "$WORK/build/configure.log"

rm -rf "$WORK/stage" "$WORK/plugins"
GST="$WORK/stage/$LIB/sukut-gstreamer"
DOCS="$WORK/stage/usr/share/doc/sukut/licenses"
mkdir -p "$GST" "$DOCS/FFmpeg" "$WORK/plugins"
for file in "$WORK/prefix/$LIB"/lib*.so.*; do
    # Only the names that programs load (libavcodec.so.62), as plain files.
    case "$file" in *.so.*.*) ;; *) install -m644 "$(realpath "$file")" "$WORK/stage/$LIB/$(basename "$file")" ;; esac
done
for name in libav plugins-bad; do
    dpkg-deb -x "$(ls "$DOWNLOADS"/gstreamer1.0-"$name"_*.deb)" "$WORK/plugins"
    mkdir -p "$DOCS/GStreamer-$name"
    cp -L "$WORK/plugins/usr/share/doc/gstreamer1.0-$name/copyright" "$DOCS/GStreamer-$name/copyright"
done
dpkg-deb -x "$(ls "$DOWNLOADS"/libgstreamer-plugins-bad1.0-0_*.deb)" "$WORK/plugins"
install -m644 "$(realpath "$WORK/plugins/$LIB/libgstmpegts-1.0.so.0")" "$WORK/stage/$LIB/libgstmpegts-1.0.so.0"
for plugin in $PLUGINS; do
    install -m644 "$WORK/plugins/$LIB/gstreamer-1.0/$plugin.so" "$GST/"
done
newest=$(objdump -T "$WORK/stage/$LIB"/lib*.so.* "$GST"/*.so | grep -oE 'GLIBC_2\.[0-9]+' | sort -uV | tail -n 1)
echo "newest glibc needed: $newest"
[ "${newest#GLIBC_2.}" -le 43 ]
strip --strip-unneeded "$WORK/stage/$LIB"/lib*.so.*

cp "$WORK/src/LICENSE.md" "$WORK/src/COPYING.LGPLv2.1" "$DOCS/FFmpeg/"
cat > "$DOCS/FFmpeg/SOURCE.txt" <<EOF
This package contains FFmpeg 8.0.1 as shared libraries under the LGPL, version 2.1 or later.
They are unmodified and can be replaced with your own build of the same version.

Source: https://ffmpeg.org/releases/$SOURCE
SHA-256: $SUM
Also attached to the Sukut release: https://github.com/altarafiyah/Sukut/releases
Built with:
$OPTIONS
EOF
find "$WORK/stage" -type f | sort
du -sh "$WORK/stage" | cut -f1
