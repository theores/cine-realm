#!/usr/bin/env bash
set -euo pipefail
root="$(cygpath -u "$WATCHTV_ROOT")"
work="$root/.tools/audio-decoder-build"
source="$work/ffmpeg-6.0.1"
ndk="$root/.tools/android-sdk/ndk/26.1.10909125"
tool="$ndk/toolchains/llvm/prebuilt/windows-x86_64/bin"
export PATH="$work/make/usr/bin:$PATH"
export TMPDIR="$work/tmp"
mkdir -p "$TMPDIR"
build_abi() {
    local abi="$1"
    case "$abi" in
        armeabi-v7a) arch=arm; target=armv7a-linux-androideabi21; extra=(--cpu=armv7-a --disable-neon '--extra-cflags=-march=armv7-a -mfloat-abi=softfp -mfpu=vfpv3-d16') ;;
        arm64-v8a) arch=aarch64; target=aarch64-linux-android21; extra=(--cpu=armv8-a) ;;
        x86) arch=x86; target=i686-linux-android21; extra=(--cpu=i686) ;;
        x86_64) arch=x86_64; target=x86_64-linux-android21; extra=(--cpu=x86-64) ;;
    esac
    build="$work/build-api21-$abi"
    output="$work/aar/jni/$abi"
    mkdir -p "$build" "$output"
    cd "$build"
    if [[ ! -f config.h ]]; then
        echo "$abi: configuring API 21"
        "$source/configure" --target-os=android --arch="$arch" --enable-cross-compile \
            --cc="$tool/clang.exe --target=$target" --cxx="$tool/clang++.exe --target=$target" \
            --ar="$tool/llvm-ar.exe" --nm="$tool/llvm-nm.exe" --ranlib="$tool/llvm-ranlib.exe" --strip="$tool/llvm-strip.exe" \
            --enable-static --disable-shared --enable-pic --disable-asm --disable-autodetect --disable-debug --enable-small \
            --disable-doc --disable-programs --disable-everything --disable-avdevice --disable-avformat --disable-swscale \
            --disable-postproc --disable-avfilter --disable-symver --disable-network --enable-swresample \
            --enable-decoder=mp3,ac3,eac3,aac,flac,vorbis,opus "${extra[@]}" > configure.log 2>&1
    fi
    echo "$abi: compiling API 21"
    make -j2 > make.log 2>&1
    "$tool/clang++.exe" --target="$target" -std=c++11 -shared -fPIC -O2 -fvisibility=hidden -static-libstdc++ \
        -Wl,-z,max-page-size=16384 -Wl,-Bsymbolic -Wl,--no-undefined -Wl,--gc-sections,--icf=safe,--exclude-libs,ALL \
        -I"$build" -idirafter "$source" "$work/upstream/ffmpeg_jni.cc" \
        -Wl,--start-group libavcodec/libavcodec.a libswresample/libswresample.a libavutil/libavutil.a -Wl,--end-group \
        -llog -landroid -lm -lz -o "$output/libffmpegJNI.so" > link.log 2>&1
    "$tool/llvm-strip.exe" --strip-unneeded "$output/libffmpegJNI.so"
    echo "$abi: $(wc -c < "$output/libffmpegJNI.so") bytes"
}
builds=()
for abi in armeabi-v7a arm64-v8a x86 x86_64; do
    build_abi "$abi" &
    builds+=("$!")
done
failed=0
for build_pid in "${builds[@]}"; do
    if ! wait "$build_pid"; then failed=1; fi
done
exit "$failed"
