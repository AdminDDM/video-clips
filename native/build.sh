#!/bin/sh
set -eu
platform=$1
source_dir=$(CDPATH= cd -- "$2" && pwd)
deps=$(CDPATH= cd -- "$3" && pwd)
out=$(CDPATH= cd -- "$4" && pwd)
java=$(CDPATH= cd -- "$JAVA_HOME" && pwd)
here=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
mkdir -p "$out/generated" "$out/pkgconfig" "$out/build"
libdir="$deps/$platform"
case "$platform" in
 linux-x86_64)
  cc=${CC:-gcc}
  cxx=${CXX:-g++}
  ar=${AR:-ar}
  open_os=linux
  strip=${STRIP:-strip}
  target=linux
  lib=libvideocircles.so
  jni="$java/include/linux"
  flags="-static-libstdc++ -Wl,--exclude-libs,ALL"
  ;;
 windows-x86_64)
  prefix=${CROSS_PREFIX:-x86_64-w64-mingw32-}
  cc=${CC:-${prefix}gcc}
  cxx=${CXX:-${prefix}g++}
  ar=${AR:-${prefix}ar}
  open_os=mingw_nt
  strip=${STRIP:-${prefix}strip}
  target=mingw32
  lib=videocircles.dll
  jni="$out/generated"
  cp "$here/jni_md_win.h" "$jni/jni_md.h"
  flags="-static-libgcc -static-libstdc++ -Wl,-Bstatic -lwinpthread -Wl,-Bdynamic -lbcrypt"
  ;;
 *) exit 2 ;;
esac
mkdir -p "$libdir"
if [ ! -f "$libdir/libopenh264.a" ]; then
 cp -R "$deps/../upstream/openh264-2.6.0" "$out/openh264"
 make -C "$out/openh264" -j "${JOBS:-4}" OS="$open_os" ARCH=x86_64 CC="$cc" CXX="$cxx" AR="$ar" libopenh264.a
 cp "$out/openh264/libopenh264.a" "$libdir/"
fi
cat >"$out/pkgconfig/openh264.pc" <<EOT
prefix=$deps
libdir=$libdir
includedir=$deps/include
Name: OpenH264
Description: OpenH264
Version: 2.6.0
Libs: -L$libdir -lopenh264 -lstdc++
Cflags: -I$deps/include
EOT
export PKG_CONFIG_PATH="$out/pkgconfig"
cd "$out/build"
set -- --cc="$cc" --arch=x86_64 --target-os="$target" --disable-autodetect --disable-network --disable-programs --disable-doc --disable-debug --disable-everything --disable-avdevice --disable-avfilter --enable-static --disable-shared --enable-pic --enable-small --enable-libopenh264 --enable-encoder=libopenh264,aac --enable-muxer=mp4 --enable-demuxer=mov --enable-decoder=h264,aac --enable-parser=h264,aac --enable-swresample --enable-protocol=file
if [ "$target" = mingw32 ]; then
 set -- "$@" --enable-cross-compile --pkg-config=pkg-config --cross-prefix="$prefix"
fi
"$source_dir/configure" "$@"
make -j "${JOBS:-4}"
$cc -fPIC -O2 -c -o "$out/encoder.o" -I"$java/include" -I"$jni" -I"$source_dir" -I. "$here/encoder.c"
$cc -fPIC -O2 -c -o "$out/playback.o" -I"$java/include" -I"$jni" -I"$source_dir" -I. "$here/playback.c"
$cxx -shared -o "$out/$lib" "$out/encoder.o" "$out/playback.o" -Llibavformat -Llibavcodec -Llibavutil -Llibswscale -Llibswresample -lavformat -lavcodec -lswscale -lswresample -lavutil "$libdir/libopenh264.a" -lm $flags
"$strip" "$out/$lib"
