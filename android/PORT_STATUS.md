# Up on Android: port status

Shell: Kotlin/Gradle/manifest/resources taken from `godhand-android-port` (commit 138daa01), package renamed to
`org.ps2recomp.up`. The God Hand native code (`app/src/main/cpp`, `runtime/ps2xRuntime`, `generated/`) is NOT
taken: the native side is ours (`runtime/`, `recomp/`). Feature scope and the kept/removed function list are in
`PORT_SCOPE.md`.

Kotlin cleanup: done for the God Hand-only features (cheats, roulette, uncensor, hitbox editor, menu touch,
cutscene skip, potato mode, HD textures, root CPU affinity). 30 native functions remain in `NativeBridge.kt`.
Static check only: all `.kt` files parse without errors (tree-sitter-kotlin). Kotlin was not compiled.

Not done yet (the APK will not build until these are):
- `app/src/main/cpp/CMakeLists.txt` is referenced by `app/build.gradle.kts` but does not exist yet.
- JNI for the 30 functions in `NativeBridge.kt` has no implementation on our side yet.
- `scripts/android.sh` still expects the old SDL project layout (`android/app/src/main/java/org/libsdl/app`).
- `pcsx2gs` (GS on Android) is not imported yet.
- Touch-control layout: positions and sizes follow the ARMSX2 default layout (see `PORT_SCOPE.md`, item 1).
  Button shapes and PlayStation symbols are not changed (symbols not approved).

Open questions are listed at the end of `PORT_SCOPE.md`.

## pcsx2gs (GS on Android): state on 2026-12-04

Done:
- `scripts/fetch_pcsx2gs.sh` takes the PCSX2 sources from `owaissseeee/godhand-android-port` at the pinned commit
  `138daa01dad4189f4eeb682187ba7e63dceedde2`, only the paths in `scripts/pcsx2gs_paths.txt` (294 entries, 396 files,
  38 MB), into `android/app/src/main/cpp/third_party/` (not in git, listed in `.gitignore`).
- The paths are the include closure of all GS and common sources (computed with `g++ -M` on the pinned tree), plus
  the third-party sources that CMake builds as whole directories (vixl, cpuinfo) and the two prebuilt `.a` files.
- Check on the fetched copy: every header of every source is present except NDK headers (`android/native_window.h`,
  `arm_neon.h`) and `pcsx2gs_imconfig.h`, which we write ourselves.

Not done (each is needed before an APK can build):
- Host glue for PCSX2's GS (`Host::`, settings, window, folders, OSD). The God Hand glue (`compat/HostStubs.cpp`,
  `Pcsx2ConfigGS.cpp`, `Bridge.cpp`, about 1 700 lines) has no license, so it is rewritten, not copied.
- `pcsx2gs_imconfig.h` (ours; the old one only sets `IMGUI_ENABLE_STB_TRUETYPE` and removes `IMGUI_ENABLE_FREETYPE`).
- Our own `pcsx2gs_api.h` (the God Hand header is only a reference for the contract).
- The GS seam in our runtime: GIF packets (`runtime/src/gs/gif.cpp`), privileged registers (`write_privileged`,
  `vblank`, `present`), readback (`trip_*`, `read_image`, `render_read_image`), save states (`save_vram`/`load_vram`),
  window (`attach_window`, `resize_window`). The pcsx2gs API covers them with `gif`, `vsync`, `read_fifo`/`read_local`,
  `save_vram`/`load_vram`, `open`/`update_window`. This is a rewrite of that seam, not a one-file bridge.
- Android CMake for `up_android` (our runtime + pcsx2gs + JNI), and the 30 JNI functions in `NativeBridge.kt`.
  The shell expects a disc picked by the user; our runtime reads a disc image too, so
  `extractAndCacheIsoFromFd` can copy the disc into the cache folder.
- `scripts/android.sh` and `build.gradle.kts` (the CMake path points at `src/main/cpp/CMakeLists.txt`, not written yet).
- Not compiled anywhere: the NDK is not available in the sandbox. The first real compile check is CI.

## pcsx2gs on Android: checked in CI (workflow `android-native`, runs 47300406094 and 47303010083)

Checked:
- `pcsx2_gs` (all 74 GS and common sources, Vulkan and GLES, adrenotools, arm64, NDK 27.2.12479018) compiles. Run 47300406094.
- The link probe (`pcsx2gs_probe`, `--whole-archive` of `pcsx2_gs`, `--no-undefined`) lists the 88 symbols that the GS
  needs from its host: `android/app/src/main/cpp/pcsx2gs/HOST_SYMBOLS.txt`. Run 47303010083.
- Those 88 symbols are the work of the glue (ours): about 14 `Host::` functions, `VMManager`, `ImGuiManager`, `MTGS`,
  `Pcsx2Config::GSOptions`, `EmuFolders`, `PerformanceMetrics`, plus stubs for `GSCapture`, `GSDumpBase`,
  `GSDumpReplayer`, `FullscreenUI`, `CrashHandler`, `GSPng` (no dumps or captures in the port).

Not checked yet: anything that links or runs. The glue, the GS seam of our runtime, the JNI, the Gradle wiring and the
APK are still to do. The APK has not been built.

## pcsx2gs host glue: links (CI run 47306509530)

- `android/app/src/main/cpp/pcsx2gs/glue/host_glue.cpp` defines the 88 host symbols of `HOST_SYMBOLS.txt` (most as empty
  functions on purpose: no captures, dumps, in-game menu, crash reports, VM state).
- Link probe with `--whole-archive` of `pcsx2_gs` and `--no-undefined`: exit 0, no undefined symbols.
- Not done: the C entry point of the GS (`pcsx2gs_get_api`, the table of `open`, `gif`, `vsync`, ... from the
  pcsx2gs API) that connects our runtime's GS seam to PCSX2's GS; the JNI layer and the window/settings setters
  (`pcsx2gs_glue_set_window`, `pcsx2gs_glue_set_vertical_frequency` exist, nothing calls them yet); the APK.
