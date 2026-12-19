#!/usr/bin/env bash
set -euo pipefail

# 与音频扩展共用已校验的 FFmpeg 和 NDK。首次运行前先准备音频扩展工具链。
script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "$script_dir/../.." && pwd)"
work="$root/.tools/audio-decoder-build"
source="$work/ffmpeg-6.0.1"
tool="$root/.tools/android-sdk/ndk/26.1.10909125/toolchains/llvm/prebuilt/windows-x86_64/bin"
target=armv7a-linux-androideabi21
build="${WATCHTV_AVC_BUILD:-$work/build-avc-api21-armeabi-v7a}"
out="$root/app/src/main/jniLibs/armeabi-v7a"
export PATH="$work/make/usr/bin:$PATH"
export TMPDIR="$work/tmp"
mkdir -p "$TMPDIR" "$build" "$out"
cd "$build"

if [[ ! -f config.h ]]; then
    "$source/configure" --target-os=android --arch=arm --cpu=armv7-a --enable-cross-compile \
        --cc="$tool/clang.exe --target=$target" --ar="$tool/llvm-ar.exe" \
        --nm="$tool/llvm-nm.exe" --ranlib="$tool/llvm-ranlib.exe" --strip="$tool/llvm-strip.exe" \
        '--extra-cflags=-march=armv7-a -mfloat-abi=softfp -mfpu=neon -O3' \
        --enable-neon --enable-static --disable-shared --disable-autodetect --disable-debug --disable-doc \
        --disable-programs --enable-ffmpeg --disable-everything --disable-network --disable-avdevice \
        --disable-postproc --enable-decoder=h264 --enable-parser=h264 --enable-demuxer=h264,mpegts \
        --enable-protocol=file,pipe --enable-encoder=wrapped_avframe --enable-muxer=null \
        --enable-filter=buffer,buffersink,format,null > configure.log 2>&1
fi
make -j6 libavcodec/libavcodec.a libavutil/libavutil.a > make-avc.log 2>&1
"$tool/clang.exe" --target="$target" -shared -fPIC -O2 -fvisibility=hidden \
    -Wl,-z,max-page-size=16384 -Wl,--exclude-libs,ALL -Wl,--no-undefined \
    -I"$build" -idirafter "$source" "$script_dir/watchtv_avc.c" \
    -Wl,--start-group libavcodec/libavcodec.a libavutil/libavutil.a -Wl,--end-group \
    -landroid -lm -o "$out/libwatchtvAvc.so"
"$tool/llvm-strip.exe" --strip-unneeded "$out/libwatchtvAvc.so"
