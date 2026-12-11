#!/bin/sh
set -eu
here=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
work=$1
mkdir -p "$work"
work=$(CDPATH= cd -- "$work" && pwd)
mkdir -p "$work/download" "$work/upstream" "$work/deps/include/wels" "$work/deps/linux-x86_64" "$work/deps/windows-x86_64"
cd "$work/download"
get() {
    if [ ! -f "$2" ]; then
        curl -fLS --retry 2 "$1" -o "$2.tmp"
        mv "$2.tmp" "$2"
    fi
}
if [ -f "$here/ffmpeg-8.1.4.tar.xz" ]; then
    cp "$here/ffmpeg-8.1.4.tar.xz" .
else
    get 'https://ffmpeg.org/releases/ffmpeg-8.1.4.tar.xz' 'ffmpeg-8.1.4.tar.xz'
fi
get 'https://codeload.github.com/cisco/openh264/tar.gz/refs/tags/v2.6.0' 'openh264-2.6.0.tar.gz'
sha256sum -c "$here/SHA256SUMS"
tar -xJf ffmpeg-8.1.4.tar.xz -C "$work/upstream"
tar -xzf openh264-2.6.0.tar.gz -C "$work/upstream"
cp "$work/upstream/openh264-2.6.0/codec/api/wels/"*.h "$work/deps/include/wels/"
