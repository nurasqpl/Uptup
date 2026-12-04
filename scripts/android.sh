#!/bin/sh
# Builds the Android app of a recompiled game: scripts/android.sh <game> [Android NDK folder]
#
#   needs: the generated C++ of the game (generated/<game>, scripts/ci/recompile.sh or port.sh makes it), the Android NDK
#   (ANDROID_NDK_HOME, or the second argument), JDK 17 and Gradle 8 on the PATH (GRADLE=... to name another Gradle)
#   output: build/android-<game>/ps2-<game>.apk, a debug-signed arm64 app; android/README.md says how to install it and where
#   the disc goes.
#
# The app is the Kotlin app of android/ (org.ps2recomp.upandroid). Its native part is libup_android.so (CMake target up_android,
# PS2_JNI=ON): the runtime, the game's generated code and PCSX2's GS (pcsx2gs, PS2_PCSX2GS=ON) in one process. The PCSX2 GS
# sources come from scripts/fetch_pcsx2gs.sh (pinned), the wgpu-native headers from scripts/fetch_wgpu.sh.
set -e
here=$(cd "$(dirname "$0")/.." && pwd)
game=${1:?usage: scripts/android.sh <game> [Android NDK folder]}
case "$game" in ''|.*|*[!A-Za-z0-9._-]*) echo "game name '$game': use letters, digits, . _ and - only" >&2; exit 2 ;; esac
ndk=${2:-${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}}
[ -n "$ndk" ] && [ -f "$ndk/build/cmake/android.toolchain.cmake" ] || { echo "no Android NDK: set ANDROID_NDK_HOME or pass its folder" >&2; exit 1; }
[ -d "$here/generated/$game" ] || { echo "no generated code in generated/$game: translate the game first" >&2; exit 1; }

# the PCSX2 GS sources (the pinned commit, scripts/pcsx2gs_paths.txt) and the wgpu-native headers (the runtime names WebGPU types)
sh "$here/scripts/fetch_pcsx2gs.sh"
if [ ! -f "$here/third_party/wgpu-native/include/webgpu/webgpu.h" ]; then
    sh "$here/scripts/fetch_wgpu.sh"
fi
# PS2_ANDROID_GPU=ON: the GS's GPU path needs the phone's own wgpu-native library. Off by default (the GS of PCSX2 draws).
gpu="${PS2_ANDROID_GPU:-OFF}"
if [ "$gpu" = ON ]; then
    if [ ! -f "$here/third_party/wgpu-native-android/lib/libwgpu_native.a" ]; then
        sh "$here/scripts/fetch_wgpu.sh" android || exit 1
    fi
    [ -f "$here/third_party/wgpu-native-android/lib/libwgpu_native.a" ] && [ -f "$here/third_party/wgpu-native-android/include/webgpu/webgpu.h" ] || {
        echo "wgpu-native android: lib/libwgpu_native.a or include/webgpu/webgpu.h missing in third_party/wgpu-native-android (the archive layout differs)" >&2
        exit 1
    }
fi

build="$here/build/android-$game"
cmake -S "$here" -B "$build" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Release -DPS2_ANDROID_GPU="$gpu" \
    -DPS2_GENERATED="$here/generated/$game" -DPS2_PCSX2GS=ON -DPS2_JNI=ON
# -k 0: every file is built, so all the compile errors of a run come out together
ninja -k 0 -C "$build" ${PS2_JOBS:+-j$PS2_JOBS} up_android

# The library goes into the app's jniLibs, stripped: the debug information of the NDK build is large, and the app loads the
# library by name (NativeBridge), so only the dynamic symbols (the Java_ functions) have to stay.
app="$here/android/app"
mkdir -p "$app/src/main/jniLibs/arm64-v8a"
rm -f "$app/src/main/jniLibs/arm64-v8a/libmain.so" "$app/src/main/jniLibs/arm64-v8a/libSDL2.so"
strip_tool="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
"$strip_tool" --strip-unneeded -o "$app/src/main/jniLibs/arm64-v8a/libup_android.so" "$build/libup_android.so"

# The game folder of the SDL build (entries.txt, overlays, ...) is not in this app: the disc is read on the device.
cd "$here/android"
# Maven Central answers 429 (Too Many Requests) to shared runners now and then: Gradle is run again after a pause.
attempt=1
until ${GRADLE:-gradle} --no-daemon :app:assembleDebug; do
    attempt=$((attempt + 1))
    if [ "$attempt" -gt 4 ]; then echo "Gradle failed $((attempt - 1)) times" >&2; exit 1; fi
    echo "Gradle failed: trying again in $((60 * (attempt - 1))) s (attempt $attempt)" >&2
    sleep $((60 * (attempt - 1)))
done
cp "$app/build/outputs/apk/debug/app-debug.apk" "$build/ps2-$game.apk"
echo "APK: $build/ps2-$game.apk"
