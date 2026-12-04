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
- Touch-control layout: the overlay still uses the God Hand layout and labels. The approved ARMSX2-based layout
  lives in `host/touch_pad.cpp` (SDL path) and is not wired into this shell yet.

Open questions are listed at the end of `PORT_SCOPE.md`.
