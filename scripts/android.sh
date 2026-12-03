#!/bin/sh
# Builds the Android app of a recompiled game: scripts/android.sh <game> [Android NDK folder]
#
#   needs: the generated C++ of the game (generated/<game>, scripts/ci/recompile.sh or port.sh makes it), the Android NDK
#   (ANDROID_NDK_HOME, or the second argument), JDK 17 and Gradle 8 on the PATH (GRADLE=... to name another Gradle)
#   output: build/android-<game>/ps2-<game>.apk, a debug-signed arm64 app; android/README.md says how to install it and where
#   the disc goes.
#
# The SDL2 source (SDL2 2.32.10, its Java activity and resources) is downloaded and checked against a pinned SHA-256 into
# third_party/sdl2-src, the same way scripts/fetch_sdl2.sh checks the Windows package. The app is built with SDL's own
# activity: libmain.so holds the runner, libSDL2.so SDL itself.
set -e
here=$(cd "$(dirname "$0")/.." && pwd)
game=${1:?usage: scripts/android.sh <game> [Android NDK folder]}
case "$game" in ''|.*|*[!A-Za-z0-9._-]*) echo "game name '$game': use letters, digits, . _ and - only" >&2; exit 2 ;; esac
ndk=${2:-${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}}
[ -n "$ndk" ] && [ -f "$ndk/build/cmake/android.toolchain.cmake" ] || { echo "no Android NDK: set ANDROID_NDK_HOME or pass its folder" >&2; exit 1; }
[ -d "$here/generated/$game" ] || { echo "no generated code in generated/$game: translate the game first" >&2; exit 1; }

sdl_version=2.32.10
sdl_sha256=03f9d7c191a837525c9cda6406af2f2e48be02b5e7eb03d949cc9f1e9ca41c8b
sdl_dir="$here/third_party/sdl2-src/SDL-release-$sdl_version"
if [ ! -d "$sdl_dir" ]; then
    mkdir -p "$here/third_party/sdl2-src"
    archive="$here/third_party/sdl2-src/SDL-$sdl_version.tar.gz"
    curl -fsSL --retry 3 -o "$archive" "https://codeload.github.com/libsdl-org/SDL/tar.gz/refs/tags/release-$sdl_version"
    got=$(sha256sum "$archive" | cut -d' ' -f1)
    [ "$got" = "$sdl_sha256" ] || { rm -f "$archive"; echo "SDL2: wrong SHA-256 $got (expected $sdl_sha256)" >&2; exit 1; }
    tar -xzf "$archive" -C "$here/third_party/sdl2-src"
fi

# SDL's onNativeSurfaceChanged (src/core/android/SDL_android.c) creates an EGL surface on the window whenever the phone's surface
# changes, even for a window without SDL_WINDOW_OPENGL. That keeps the ANativeWindow in use, so the Vulkan surface of the GS GPU path
# (wgpu-native) fails with ERROR_NATIVE_WINDOW_IN_USE_KHR and aborts the app (phone log of build 47190712938, run 1 and 2). SDL's own
# window code creates the EGL surface only for OpenGL windows (video/android/SDL_androidwindow.c); this makes the surface change do the same.
python3 - "$sdl_dir/src/core/android/SDL_android.c" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8', newline='').read()
old = ("        /* If the surface has been previously destroyed by onNativeSurfaceDestroyed, recreate it here */\n"
       "        if (data->egl_surface == EGL_NO_SURFACE) {\n")
new = ("        /* If the surface has been previously destroyed by onNativeSurfaceDestroyed, recreate it here. Only for an OpenGL window: an EGL\n"
       "           surface on any other window keeps its ANativeWindow in use, and the Vulkan surface of the GS GPU path then fails. */\n"
       "        if (data->egl_surface == EGL_NO_SURFACE && (Android_Window->flags & SDL_WINDOW_OPENGL)) {\n")
if new in s:
    print('SDL_android.c: already patched')
elif s.count(old) == 1:
    open(p, 'w', encoding='utf-8', newline='').write(s.replace(old, new))
    print('SDL_android.c: patched')
else:
    sys.exit('SDL_android.c: the patch anchor was not found (SDL %s changed?)' % 'release')
PY

# The runner's headers (the host build's wgpu-native): the WebGPU header names are in runtime/src/system.cpp.
if [ ! -f "$here/third_party/wgpu-native/include/webgpu/webgpu.h" ]; then
    sh "$here/scripts/fetch_wgpu.sh"
fi
# PS2_ANDROID_GPU=ON: the GS's GPU path needs the phone's own wgpu-native library. Off by default (the app draws in software).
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
    -DPS2_GENERATED="$here/generated/$game" -DPS2_SDL_SOURCE="$sdl_dir"
# -k 0: every file is built, so all the compile errors of a run come out together
ninja -k 0 -C "$build" ${PS2_JOBS:+-j$PS2_JOBS} main

app="$here/android/app"
mkdir -p "$app/src/main/jniLibs/arm64-v8a" "$app/src/main/java/org/libsdl/app" "$app/src/main/res"
# The NDK compiles with -g: the debug information made libmain.so 345 MB. The APK gets stripped copies; the symbols that
# SDL calls (SDL_main, the SDL functions) are dynamic symbols and stay.
strip_tool="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
"$strip_tool" --strip-unneeded -o "$app/src/main/jniLibs/arm64-v8a/libmain.so" "$build/libmain.so"
"$strip_tool" --strip-unneeded -o "$app/src/main/jniLibs/arm64-v8a/libSDL2.so" "$build/sdl2/libSDL2.so"
cp "$sdl_dir"/android-project/app/src/main/java/org/libsdl/app/*.java "$app/src/main/java/org/libsdl/app/"
cp -R "$sdl_dir/android-project/app/src/main/res/." "$app/src/main/res/"

# The game folder that port.sh made (entries.txt, misses.txt, overlays, programs, vu0, vu1) goes into the APK. The app copies it to the
# phone itself at the first start (android/app/src/main/java/org/ps2recomp/up/MenuActivity.java). Reports and logs stay out.
assets="$app/src/main/assets/game"
rm -rf "$assets"
mkdir -p "$assets"
src="$here/games/$game"
if [ -f "$src/entries.txt" ]; then
    for item in entries.txt misses.txt overlays programs vu0 vu1; do
        if [ -e "$src/$item" ]; then cp -R "$src/$item" "$assets/"; fi
    done
    echo "game folder in the APK: $(du -sh "$assets" | cut -f1) from $src"
else
    echo "warning: no $src/entries.txt, so the APK has no game folder (run port.sh first)" >&2
fi
# A new build is a new bundle: the app copies the folder again when this id changes.
printf '%s\n' "$game-$(git -C "$here" rev-parse --short HEAD 2>/dev/null || echo local)-$(date -u +%Y%m%d%H%M%S)" > "$assets/bundle_id.txt"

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
