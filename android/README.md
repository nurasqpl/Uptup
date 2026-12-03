# Android app for a recompiled game

The app runs the game's recompiled code (`generated/<game>`, made by the recompile workflow or `scripts/port.sh`) on an arm64
Android phone or tablet. The library `libmain.so` holds the code and the SDL-based runner (`host/main.cpp`, `host/window.cpp`);
`libSDL2.so` is SDL 2.32.10; `org.libsdl.app.SDLActivity` is SDL's own Java activity.

Build it in GitHub Actions (`Recompile PS2 game` with `build_android` set to true; the APK is the artifact
`ps2-android-<game>-…`), or locally with an Android NDK, JDK 17 and Gradle 8.10:

    ANDROID_NDK_HOME=/path/to/ndk GRADLE=gradle sh scripts/android.sh up

`scripts/android.sh` downloads SDL 2.32.10 and checks its SHA-256, copies SDL's Java activity into `android/app`, builds
`libmain.so` and `libSDL2.so` for arm64-v8a with the NDK, and writes `build/android-<game>/ps2-<game>.apk`. The APK is signed
with the debug key: install it with `adb install`, or sideload it.

## First start on the phone

The app does not contain the game's disc. Install the APK and open **PS2 Up**: the first screen asks for the game's disc image.

1. Press **Выбрать ISO-файл игры** and pick your own copy of the game (an `.iso` file). The app copies it into its folder on the
   phone (`Android/data/org.ps2recomp.up/files/`, the folder that `SDL_AndroidGetExternalStoragePath` returns) and checks that it is
   an ISO image. A file that is not one is refused and the old disc stays.
2. Press **Запустить**. The game folder (`game/`: entries, overlays, programs, vu0, vu1) is copied from the APK at the first
   start, so nothing else has to be copied by hand. A new APK build copies it again.
3. `memcard.ps2` is made on the first start when it is missing; saves are kept there.

The game folder is the `games/<game>` folder that the recompile made. `scripts/android.sh` puts it into the APK's assets, when
`games/<game>/entries.txt` exists (the recompile workflow runs `port.sh` before it builds the APK).

## What is different from the PC build

- Pictures come from the software renderer (`PS2_GS=cpu`): the WebGPU code is not built for Android, so the GPU path is off.
  The SDL window draws the software picture with an SDL texture.
- Only arm64-v8a is built, and only the runner and the game (no profiler, no Windows parts).
- Touch controls are not part of this build. Use a game controller (Bluetooth or USB).

## Not yet verified

The app has not been run on a device. The first CI build proves that the code compiles and links against the NDK; a run on a phone
is the next check (`adb logcat` shows the runner's `[game]`, `[gs]` and `[mc]` lines).
