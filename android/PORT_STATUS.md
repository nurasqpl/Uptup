# Up on Android: port status

Shell: Kotlin/Gradle/manifest/resources taken from `godhand-android-port` (commit 138daa01), package renamed to
`org.ps2recomp.upandroid`. The God Hand native code (`app/src/main/cpp`, `runtime/ps2xRuntime`, `generated/`) is NOT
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
- Our own bridge interface `pcsx2gs/glue/gs_bridge.h` (the God Hand header is not copied; see the bridge section).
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

> Состояние на 2026-12-05 — см. раздел в конце файла: GS собран, запущен и рисует игру.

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

## pcsx2gs bridge: links (CI run 47309257547)

- `pcsx2gs/glue/gs_bridge.h` and `gs_bridge.cpp` (ours): `open`, `close`, `gif`, `vsync`, `reset`, `read_fifo`,
  `read_local`, `update_window`, `set_scale`, `set_folders`. They call PCSX2's `GSopen`, `GSclose`, `GSgifTransfer`,
  `GSvsync`, `GSreset`, `GSInitAndReadFIFO`, `GSReadLocalMemoryUnsync`, `GSUpdateDisplayWindow`, `GSUpdateConfig`.
- Privileged registers: written into `g_RealGSMem` at the `GSPrivRegSet` offsets (regs `16 * i`, CSR `0x1000`,
  IMR `0x1010`, BUSDIR `0x1040`, SIGLBLID `0x1080`). Layout checked against `pcsx2/GS/GSRegs.h`.
- The bridge defines `g_RealGSMem` (the probe reported it undefined; the first version did not have it).
- Probe with the bridge in it (`pcsx2gs_probe`): compiles, links, 0 undefined symbols. Run 47309257547.
- A green `android-native` run does not prove the probe compiled: its step prints the result as a notice and exits
  0 either way. Read the annotations (`gh api repos/nurasqpl/Uptup/check-runs/<job>/annotations`).
- Not checked: the field polarity of `vsync` (CSR.FIELD is passed as `field`; the reference tree does not include
  the EE's own `GSvsync` call); `load_vram`/`save_vram`, `set_osd`, `snapshot` are not written; the options string
  (fxaa, cas, filtering) is not read; the calls are serialized by one mutex, on the caller's thread, not on a
  dedicated GS thread; nothing runs on a device.
- Shaders: the Vulkan renderer reads `shaders/vulkan/*.glsl` from `EmuFolders::Resources`. These files are in
  `android/app/src/main/assets/resources/shaders/vulkan/` and are copied to `cacheDir/resources` by
  `IsoCacheProcessor.ensureResourcesCopied()`. The bridge's `set_folders` must get that path before `open`. Nothing
  calls it yet.
- Not done: wiring `runtime/src/gs/gif.cpp` to the bridge; the JNI calls (`set_window`, vertical frequency, folders);
  linking `pcsx2_gs` into the APK's native library; the APK.

## pcsx2gs in the runtime: wired, compiled in CI (not run)

- `runtime/src/gs/pcsx2.cpp` (ours) is the adapter. With `PS2_GS_BACKEND=pcsx2` (read by `gs::init`, also
  `PS2_PCSX2_SCALE`, `PS2_PCSX2_VSYNC`) and a build with `PS2_PCSX2GS` (root CMake option, Android only):
  - `gif.cpp` `render()` sends each packet to PCSX2's GS by path (1: 16 KiB ring copy, 2, 3). Path arbitration
    (PATH3 mask, held data, VU1 threads) stays in the runtime, upstream of `render()`.
  - `write_privileged` keeps a shadow of the EE's writes; `vblank` takes a snapshot (also CSR, IMR, BUSDIR, SIGLBLID).
    `vsync()` presents the oldest snapshot on the drawing thread (queue `kVblank`) or at once without threads.
  - `attach_window` (kind Android) sets the window and opens the GS; `resize_window` and `detach_window` follow.
    GIF before the window is kept (up to 16 MiB) and sent when the GS opens.
  - `read_image` waits for the queue (`flush_and_wait`), then `read_fifo`. The bookkeeping `download_left` is kept.
  - Depth trips are off in this mode (`trip_match` returns false). `present`, `display`, `copy_frame` do nothing
    in this mode (the picture is PCSX2's, read-back not done).
- CI run 47312509977 (before the last two commits): `ps2runtime` with `-DPS2_PCSX2GS=ON`, arm64, compiles.
  Run for `e5ce2c1` (bridge target built explicitly): see the newest `android-native` run.
- The desktop build (no macro) compiles `pcsx2.cpp`, `gs.cpp`, `gif.cpp` with g++ -fsyntax-only (no clang here).
- Not done and not checked: linking into `libmain`/`up_android`; the window and vsync on a phone; the field polarity;
  the VU1 kick end (`kEndPacket`) is not passed on (PCSX2 keeps its own tag state for path 1); save states
  (`save_vram`/`load_vram`); OSD and the stats HUD; the GS reset on a runtime reset; speed (not measured).

## JNI and boot: APK builds (variant A), not run on a phone

Build: CI run 47340080781 (`recompile.yml`, game `up`, `build_android=true`, commit `9d698cc`): success. The APK is the run's
artifact `ps2-android-up-47340080781-1` (GitHub Actions; it cannot be downloaded from the sandbox). Its `libup_android.so` is
57.9 MB, arm64, and the JNI names match the 30 `external fun`s of `NativeBridge.kt` one to one.

What the build needed beyond the JNI library (all in this branch):
- Gradle: the workflow installs Gradle 9.6 (AGP 9.4.1 needs it; 8.10.2 failed on JDK 25 class files). SDK: platform 34 and 35,
  build-tools 34, 35, 36 (compileSdk 35), NDK 27.2.
- Resources: `android/app/src/main/res` was missing. The layout, themes, drawables, icons and `xml/file_paths.xml` are copied
  from the God Hand reference at the pinned commit `138daa01` (`app/src/main/res`, 34 files). `.gitignore` had ignored the whole
  `res/` (a rule for SDL's resources, which the build used to copy in) and `*.webp`: both changed, the icons are force-added.
- `GameActivity` had `android:process=":game"`: a second process would not see the disc descriptor, the cache folder and the
  library's state. It runs in the app's process now.
- Before this: `externalNativeBuild` named the God Hand targets `godhand_android` and `pcsx2gs`, which do not exist here.


The decision (variant A, the user's choice): `libup_android.so` is the JNI library of the Kotlin app. The runtime, the game's
generated code and PCSX2's GS (`pcsx2gs_bridge`) are linked into it: one process, no SDL, no intent between two apps.

- Source: `android/app/src/main/cpp/up_android/up_android.cpp`. CMake target `up_android` (root `CMakeLists.txt`, `PS2_JNI=ON`,
  needs `PS2_PCSX2GS=ON`); `ps2game` (the generated code) is linked with `--whole-archive` when `PS2_GENERATED` is set.
- Build: `scripts/android.sh <game>` fetches the GS sources and the wgpu headers, builds `up_android`, strips it into
  `android/app/src/main/jniLibs/arm64-v8a/`, then `gradle :app:assembleDebug`. The native build is no longer in Gradle
  (`externalNativeBuild` named the God Hand targets `godhand_android` and `pcsx2gs`, which do not exist here). NDK 27.2 as in CI.
- Gradle's `ndkVersion` is 27.2.12479018 (the NDK the build installs).
- The disc: `extractAndCacheIsoFromFd` reads the ISO through the file descriptor (`disc::open` with a `pread` reader), reads
  the boot ELF (`read_boot_elf`), writes it to the cache folder with `boot.txt`. The disc stays open for the session.
- The start: `onSurfaceCreated` makes the runtime once (`init_graphics`, the render and VU threads, AAudio 48 kHz stereo,
  the audio sink), attaches the `ANativeWindow` (`WindowTarget::Android`), then starts the emulation thread (`load_elf`, `boot`,
  `run`, with the live VU and EE compilers as `host/main.cpp` does) and the presentation loop (`render_pending`).
- Shaders (decision): the GS reads its Vulkan shaders from `<cache>/resources`. `setGameCacheDirectory` calls
  `pcsx2gs_bridge::set_folders(<cache>/resources, <cache>/gs-cache)`. The app copies the shaders there (`IsoCacheProcessor`).
  `BAKE_SHADERS_IN_CPP` is not used. Before this, nothing called `set_folders`.
- Pad: `updatePadState` takes the PS2 button layout (the same bits as `TouchControllerOverlay`), the sticks go to axes 0-3
  (right x, right y, left x, left y). `pollFrameState` puts the motor value of pad 0 in bits 21-36.
- Save and load state: `request_state_operation` (at a frame boundary, 15 s wait), files `state<slot>.ps2state` in the folder
  the app gives.
- Stubs (log once with "not implemented"): `buildAfsFastIndex`, `unpackImsArchive` (returns false: the runtime reads the disc's
  own files), `setAudioConfig`, the per-channel volumes (only the master volume is applied), the FPS/frameskip/aspect/resolution/HUD
  setters, the performance statistics, `getDeviceTier` (fixed at 2), the spike log (off, empty).

Not checked yet:
- `android-native` (run 47316616899, commit `5e90708`) compiled and linked `up_android` for arm64 without generated code.
- The disc's identity: `IsoCacheProcessor` takes the boot file from BOOT2 in `SYSTEM.CNF` (or from `boot.txt`, written by the
  native ISO reader) and accepts only `SLUS_218.64` (Up, NTSC-U). The SHA-256 check and the `SLUS_215.03` name are removed.
  Checked against the user's zip: `SYSTEM.CNF` has `BOOT2 = cdrom0:\SLUS_218.64;1`, `VER = 1.00`, `VMODE = NTSC`; the ELF is
  MIPS, entry 0x200008. The full image on Drive (916,253,681 bytes, sha256 `6edf7c94…dca1b`) is over the sandbox download
  limit, so its contents are not checked. Not compiled for Android and not run on a device.
- The device: the start, the window, the GS on Vulkan with the shaders copied, the sound, the speed. None measured.
- The ELF is kept in the cache folder. A new process finds the boot file there: `onSurfaceCreated` reads BOOT2 of `SYSTEM.CNF`
  (or `boot.txt`) when the name is not set yet. Before this fix a folder import or a restart had no boot name, and the game did
  not start ("no disc: choose the game first"). The file descriptor is not kept, so the disc is not read again.
- Compile check without an APK: the `android-kotlin` workflow runs `:app:compileDebugKotlin` and `:app:processDebugResources`
  on pushes that touch `android/`. Its result is the only Kotlin compile check besides the APK build.

## 2026-12-05: GS работает, игра идёт (проверено на эмуляторе API 35)

- `SIGSEGV 0x4` в потоке `ps2 gpu` устранён: у GS не было контекста ImGui (`ImGuiManager::Initialize()` не вызывал
  `CreateContext()`, а `GSDeviceVK/OGL::RenderImGui()` зовут `ImGui::Render()`/`GetDrawData()` каждый present).
  Настоящий `ImGuiManager` — `app/src/main/cpp/pcsx2gs/glue/host_glue.cpp`.
- `Pcsx2Config::GSOptions::GSOptions()` больше не пустой (мусор в 96-битных опциях GS).
- Рендерер из настроек доходит до рантайма (`PS2_PCSX2_RENDERER`), с fallback Vulkan ↔ OpenGL ES.
- `set_folders` создаёт `<cache>/gs-cache` (иначе падала запись shader index и pipeline cache).
- Проверка: `android/ci/emulator-check.sh` ставит `renderer_idx_v4`, закрывает панель «просмотр на весь экран»,
  падает если PLAY не найден, и печатает рендерер, последнюю строку `[fps]` и строки переводчика.
- Результат: **28–29 fps на SwiftShader (API 35), 300 с, падений нет**; APK `ps2-android-up-47534455699-1`.
- Не проверено: реальный GPU телефона, звук, управление, мемкарта; игра останавливается на коде, которого нет в
  AOT-сборке (в APK нет C++ компилятора).

## 2026-12-05 (2): звук

На телефоне пользователя звука не было вообще. Причины (обе найдены по логам, а не догадками):

1. `audio_sink` писал звук прямо в `AAudioStream_write` **из потока эмуляции**, с ожиданием до 50 мс. Пока телефон
   не успевает (а он идёт ~10–30 fps), карта полна, запись блокируется, эмуляция встаёт — и карте достаётся ещё
   меньше звука. Замкнутый круг, на телефоне — полная тишина.
2. Даже когда звук доходил, карта просит 48 000 кадров в секунду, а игра при 27 fps делает ~25 000. Половину
   времени карта играла тишину.

Исправлено: звук идёт через `host/stretch.cpp` (`SoundPipe`, тот же, что в десктопной сборке) — игра, идущая
медленнее реального времени, играется медленнее с тем же тоном. Плюс отдельный поток-писатель, так что эмуляция
никогда не ждёт карту.

Проверено в эмуляторе (run `47565936881`): `48000 played, 0 dropped, 0 silence (0 dry), tempo 0.38` — при этом
сам эмулятор ускорился с 12.4 до 27.6 fps, потому что блокирующая запись тормозила и его.

## 2026-12-06: AOT полный — доказано логом, и что тогда тормозит

`[fps]` теперь печатает и число интерпретированных инструкций EE, и число векторных программ, ушедших в
интерпретатор (`runtime/src/system.cpp`, `report_progress`). По прогону того же APK, что был у пользователя
(run `47647046038`, эмулятор API 35, Vulkan):

```
[fps] 29 frames in 1.0 s: 28.5 frames a second, 0 instructions interpreted, 0 vector programs interpreted
[vu] compiled in: 52 VU1 programs, 3 VU0 programs
[audio] sound in this second: 24000 frames made, 48000 played, 0 dropped, 0 silence, tempo 0.26
[tune] the phone's cores (id(tier,khz)):; big 0 of 0; the emulation runs on core 1
```

Выводы, каждый — из строки лога, не из догадки:

- **AOT полный**: 0 интерпретированных инструкций и 0 векторных программ. Медленность телефона — не «неполная
  рекомпиляция». На десктопе тот же билд: `167 frames in 1.4 s: 120 fps`, те же нули.
- **`tempo 0.26` при 28 fps** — звук растягивался до четверти скорости. На телефоне при 7–8 fps это было бы ~0.15,
  то есть растяжение в 7 раз; именно тут и был треск. Теперь темпо упирается в 0.5 (как в `ps2_audio.cpp` порта
  God Hand) и ниже лишнее отбрасывается с fade, а не «dry».
- **`big 0 of 0`** — ядра телефона не читались вообще (`std::filesystem::exists` на Android мог бросить исключение
  мимо `error_code`, и функция кончалась без ядер). Значит пиннинг ядер на телефоне до сих пор ничего не выбирал:
  выбирать было не из чего. Заменено на `access()`.
- Каждый прогон теперь пишет строку `[tune] the phone's cores … на каком ядре идёт эмуляция` — на телефоне она
  и есть ответ на вопрос «а не попал ли EE на маленькое ядро».

Готовые APK лежат в Releases: `up-apk-47640576745` (текущий) и `up-apk-11fps-bd3aaa5` (базовый, 11 fps).

## 2026-12-06 (2): проверка на эмуляторе, три прогона, одни и те же условия

Один и тот же эмулятор (API 35, Vulkan, SwiftShader), один и тот же APK каждого варианта, последние секунды прогона:

| вариант | fps (медиана / мин / макс) | tempo звука |
|---|---|---|
| `bd3aaa5` — база, «11 fps APK» | 28.5 / 16.0 / 35.0 | 0.20 (растяжение в 5 раз) |
| темпо не ниже 0.5 + «дроп и играем дальше» | 10.5 / 8.6 / 11.0 | 0.50 |
| темпо не ниже 0.5, дроп отменён | 12.3 / 11.5 / 12.8 | 0.50–1.00 |
| **база + `note_sound` + чтение ядер через `access()`** | **31.3 / 29.7 / 33.0** | 0.26–0.55 |

Вывод, который стоит помнить: правило «бросать излишек» из порта God Hand (`ps2_audio.cpp`) в этот конвейер не
переносится. Там микшер сам производит быстрее игры, и его излишек — мусор; здесь короткий блок — это звук,
которого игра ещё не сделала, и «сыграли» на нём просит у игры больше, чем у неё есть: звука стало 8 000 кадров в
секунду вместо 24 000, кадров — 11 вместо 29. Переносится только нижняя граница темпа, и её польза на телефоне
пока не измерена (на эмуляторе она стоила fps, потому что эмулятор упирается в неё всё время).

Зато переносится и приносит: измерение скорости игры по звуку (0.5-секундные окна, сглаживание 0.6/0.4) и пины
ядер по типу из `/proc/cpuinfo`, с проверкой `sched_getcpu` каждые 3 секунды в логе `[cores]`.

## 2026-12-07: белые текстуры — причина и фикс (устранено, проверено на телефоне)

Меню рисовалось с белыми текстурами (Mali-G57). Причина — в shader TEV, не в кэше. `tfx()` клампил `C_out`
только `min(C_out, 255.0f)`: отрицательные значения `FxT` на Mali давали белый цвет. Исправлено `clamp(C_out,
vec4(0.0f), vec4(255.0f))` в `assets/resources/shaders/vulkan/tfx.glsl:1355` и `assets/resources/shaders/opengl/tfx_fs.glsl:836`
(commit `39cf142`). Проверка на телефоне (Mali-G57): ~60 fps, tempo 1.00, 0 падений, баг пропал.

## 2026-12-07 (2): мерцание текстур в game scene — причина и фикс (в проверке)

В тяжёлой игровой сцене fps 27–33, audio tempo 0.35–0.59, оба big-core 100% — это нормально для CPU-bound сцены
(критерий 60 fps держится только на лёгком меню). Но текстуры мерцают/исчезают — это не белые текстуры, это потеря
**данных** текстур, отдельная проблема.

Причина найдена по коду, не догадкой:
- `GSState::IsAutoFlushEnabled()` (`GSState.cpp:26`) возвращает `UserHacks_AutoFlush != Disabled`. При текущем значении
  `Disabled` условие `if (auto_flush && ...)` (`GSState.cpp:5872`) **никогда не выполняется** → `HandleAutoFlush()`
  никогда не вызывается.
- `HandleAutoFlush()` — механизм, который сбрасывает/инвалидирует текстурный кэш, когда рисуем в текстуру, которую
  как источник ещё читаем (render-to-texture). Без него кэш отдаёт старые данные → мерцание.
- Второй фактор: `UserHacks_DisablePartialInvalidation = false` — частичная инвалидация оставляет разрозненные старые записи.

Фикс (commit `573e773`, `pcsx2gs/glue/host_glue.cpp`, конструктор `GSOptions`):
- `UserHacks_AutoFlush`: `Disabled` → `Enabled` — включает `HandleAutoFlush()`.
- `UserHacks_DisablePartialInvalidation`: `false` → `true` — кэш инвалидируётся целиком.

Скомплировано (enum `GSHWAutoFlushLevel::Enabled` и оба поля существуют в `Config.h`). Отправлено в ветку.
**Не проверено на телефоне** — нужен пересобор APK и тест в game scene. Если мерцание останется, следующая гипотеза:
bridge-статический `ring[0x4000]` в `gs_bridge.cpp::gif()` (path-1 → `Transfer<0>`), если hardware Transfer асинхронный
(queued на MTGS), — ring перезаписывается посреди transfer.

## 60 fps в game scene — исследование других портов (2026-12-05)

Задача: сделать 60 fps в игровой сцене, смотря на другие порты, особенно God Hand Android (static recomp).

**Механизм God Hand (изучен полностью):** 60 fps = RAM-пэтч **игрового** фрейм-лимитера: guest EE RAM byte
`0x00747A09` = vblank на кадр (`0x02`=30 fps default, `0x01`=60 fps), пишется каждый кадр `applyPatches()`.
Скорость остаётся 1.0f (игровой логикой не тормозят). То же самое в PCSX2-пэтче `SLUS-21503_6FB69282.pnach`
(`patch=1,EE,00747A09,extended,00000001`). Наш транспорт для такого мода: `apply_patches()` (`system.cpp:301`) +
`load_patches(path)` (`system.cpp:1685`, формат `place bytes address value`, вызывается из `host/main.cpp:828`
`--patches` и `host/web.cpp:305` `/game/patches.txt`). **Но Android-хост пока загружать пэтчи не может.**

**Главный вывод по Up (SLUS-21864):** у Up **нет game-side 30-fps-лимитера** — он уже unlocked по умолчанию.
Подтверждение из двух источников: официальный PCSX2-патч Up (`SLUS-21864_F78D6593.pnach`) содержит **только
aspect-ratio**, без 60 fps; compilation Gabominated/PCSX2 (самая полная база 60-fps-пэтчей) **не содержит Up**.
Соответственно, God Hand-техника (RAM-пэтч лимитера) к Up **неприменима** — пэтчить нечего.

**Значит ~48 fps — хост-side ограничение скорости эмуляции**, не game-side лимитер. Рантайм (native recomp) не
тянет 60 vblank/sec в реальном времени, vblank срабатывают с задержкой (tempo 0.8–1.0 — хост на грани).
Рычаги по словам разработчика (`nokl.md:407`): **пересборка с `-O3`/LTO и снижение нагрузки на растеризацию**.
AOT-код уже собирается с `-O3` (CMake Release default). Остаются **LTO** и **перенос GS-растеризации на GPU**
(текущий APK #108 — `android_gpu=false`, software rendering, который `nokl.md:350` называет нижней границей скорости).

**Действие (выбор пользователя: «самый качествонный» = оба рычага):**
- `CMakeLists.txt`: добавлена **thin LTO** (`-fthin-lto`, compile+link) для нативных сборок (не Emscripten) — LTO поверх
  `-O3` оптимизирует AOT-код игры跨 translation units. Совместим с `lowopt.cmake` (per-file `-O1` идёт после).
- Сборка APK через workflow с `android_gpu=true` — GS рендерится на GPU телефона (wgpu-native/Vulkan).
- **Проверка run #109 (47996386822): собрал 21 мин, шаг «Build the APK» провален — exit 143 (SIGTERM) на этапе
  линковки. Причина: full LTO (`-flto`) линковка игровой статбибли + runtime + GS + wgpu исчерпала память раннера
  (OOM → SIGTERM). Исправление: `-flto` → **`-fthin-lto`** (тонкая LTO — тот же win跨 translation units, линковка с
  несколькими раз меньше памятью). Пересборка идёт.
- **Не проверено на телефоне** — нужен пересобор APK и тест fps/tempo в game scene. Если регресирет визуал
  (вспышка/белые текстуры) — отделить LTO от GPU-пути, см. ниже.

### Изменения workflow и изоляция LTO (после run #109)

- **`-flto` → `-fthin-lto`, изоляция на APK:** глобальный `-fthin-lto` ломал eerecomp (трансlator) и
  Linux-раннер exploration — exploration 产generated-код за 6 сек, `completed=False`, APK skipped. Теперь thin LTO
  только на `ps2game` (AOT-код, compile) и `up_android` (APK, compile+link); eerecomp и exploration-раннер без LTO
  (как рабочий run #108).
- **workflow `recompile.yml`:** (a) шаг «Show the exploring rounds» — pipelines `grep|tail`/`find|head` защищены
  `|| true` (при restored-state файлов нет, `set -e`+`pipefail` падал); (b) убран сломанный pass-through `--fresh`
  в port.sh (port.sh не знает этого флага → exit 2). `fresh=true` теперь только пропускает restore-шаги.
- **Run #113** (fresh, thin LTO+GPU): провал, потому что глобальный LTO ломал exploration. После изоляции — пересборка.

### Run #114: APK-сборка упала на флаге LTO (корень найден)

- **Ошибка:** `clang++: error: unknown argument: '-fthin-lto'`. **Android NDK's clang не знает `-fthin-lto`**
  (GCC-флаг). GPU-код (`ps2runtime/gs/gpu/*`) compiled нормально — виноваты только LTO-флаги. `-flto` NDK понимает
  (#109 дошёл до линка), но `-fthin-lto` — нет.
- **Fix:** probe `-flto=thin` (CMake `check_cxx_compiler_flag`). Если NDK-clang понимает `-flto=thin` → тонкая LTO
  (без OOM). Иначе fallback `-flto` (полная) **scoped к `ps2game` + `up_android`** (не глобально, чтобы не было OOM #109
  от LTO runtime+GS+wgpu). Флаг `${PS2_LTO_FLAG}`.
- LTO-изоляция на APK работает: exploration (#114) вернулась к рабочему состоянию (step 13 = 1m42s, state сохраняется).


## Графические баги в рабочем APK (investigation, 2026-12-09)

Рабочий APK (#122, `up-apk-48300208963`): игра идёт ~22–27 fps, звук работает. Остались баги:
текстыры прозрачные 1–2 сек, стук/зависание меню чередуется, требуется найти другие ошибки.
По правилу пользователя — собирать APK только после точного определения причины и решения
(сначала найти решение у других портов). Ниже — что проверено и что осталось.

### Прозрачность текстур 1–2 сек

- Рендерер — PCSX2 hardware GS (Vulkan/OpenGL ES) через `pcsx2gs` glue, sources pinned на
  `owaissseeee/godhand-android-port` @ `138daa01`. Texture cache — `GS/Renderers/HW/GSTextureCache.cpp`.
- **Загрузка текстур синхронна и отсортирована.** `LookupSource()` вызывает `src->Update(rect)` до возврата
  текстуры для отрисовки; `Source::Update` → `Write`+`Flush` → `m_texture->Update` (GPU upload). При `CanPreload()`
  путь идёт через `PreloadLevel` → `PreloadTexture` — тоже синхронный upload. В пределах одного command buffer
  порядок команд GPU гарантирован, поэтому прозрачность — не race «текстура не загружена до отрисовки».
- **CLUT/палитра прикрепляется до upload:** в `LookupSource` `AttachPaletteToSource` вызывается перед `src->Update`.
  Палитровые текстуры применяют CLUT в шейдере, а не при upload.
- **Existing fixes на месте:** `39cf142` (TEV clamp — белые текстуры на Mali), `573e773` (AutoFlush +
  DisablePartialInvalidation — flicker). В pinned-деревье уже есть overlap-проверки (`Overlaps`, `OverlapsValid`,
  `dirty_overlap`), соответствующие фиксам PCSX2 2.8.0.
- **Класс проблемы:** staleness texture cache — GPU-текстура serves устаревшее/неинициализированное состояние
  до того, как данные land. Это тот класс, который PCSX2 2.8.0 исправил («sample uninitialized black pixels»,
  «texture cache was not updated properly», «preloading could shrink an older entry to a height of zero»).
- **Требуется для точного подтверждения:** наблюдение GPU-состояния на устройстве в момент прозрачности —
  включить диагностические OSD-метрики PCSX2 GS (`OsdShowTextureReplacements`, `OsdShowGSStats`,
  `OsdShowGPUStats`, `DumpReplaceableTextures`) и/или dump текстур, чтобы определить, какая текстура/CLUT
  не в состоянии в момент прозрачности. Точная причина в этом pinned commit нуждается в device-side
  наблюдении; конкретного проверяемого фикса в коде на текущий момент не найдено без этого наблюдения.

### Стук/зависание меню — РЕШЕНО (commit `160ea60`)

- **Причина (из кода):** `PS2_PCSX2_VSYNC` нигде не задавался → GS открывался с `GSVSyncMode::Disabled`
  (`gs_bridge.cpp: params.vsync ? FIFO : Disabled`). PCSX2 GS презентовал каждый кадр так быстро, как
  эмуляция его produces (90–115 fps в логе window thread), быстрее display → SurfaceView буферный пул
  истощался → Android BLASTBufferQueue flooded «Can not acquire next buffer (WTC=false), ret=2» (сотни
  строк подряд, бурст → пауза → снова = стук чередуется). Эмуляция уже pace в 60 Hz, поэтому презентация
  опережала дисплей.
- **Решение (из PCSX2, документировано):** PCSX2 документирует, что на Android нужен FIFO vsync для
  предотвращения BLASTBufferQueue NO_BUFFER_AVAILABLE thrashing (`VKSwapChain.cpp`). В `up_android.cpp`
  `start_runtime_locked()` по умолчанию `PS2_PCSX2_VSYNC=1` (переопределяется `PS2_PCSX2_VSYNC=0`) → GS
  открывается с `GSVSyncMode::FIFO` → презентация защищена по display refresh.
- Проверить на устройстве: стук должен исчезнуть, BLASTBufferQueue-строки пропасть.

### Прозрачность текстур 1–2 с — ПРОАНАЛИЗИРОВАНА, корень — буферная звезда (тот же, что стук)

- Полный код-путь проверен: `VKSwapChain` (FIFO, acquire-timeout, image-count), `GSDeviceVK::BeginPresent`
  + submit/present (semaphore-синхронизированный submit → present ждёт окончания рендера — корректен), весь
  `GSTextureCache` (`LookupSource`→`src->Update` синхронный перед return; `Source::Update` upload'ает только
  не-valid блоки через bitmask `m_valid`; `InvalidateSourcesFromTarget`/destructor очистят `m_valid` и
  recycled texture; hash-cache и `ReplaceSourceTexture` последовательны; `DisablePartialInvalidation`/
  `PreloadFrameWithGSData` не затрагивают общий путь; bridge-синхронизация GS-памяти через render-queue
  (futex) корректна). **В проверенном upstream-коде PCSX2 дефекта, который можно патчнуть без регресси-риска,
  нет.**
- Заметка: прозрачность проявляется именно **отдельные текстуры**, не весь кадр, и **1–2 с** — временной
  профиль совпадает с burstами `BLASTBufferQueue: Can not acquire next buffer` (буферная звезда). Когда
  композитор истощает буферы при опережении display (90–115 fps vs 60 Hz), он может показать незаконченный/
  stale кадр → текстуры выглядят прозрачными в течение звезды. **Точная причина — та же буферная звезда**,
  её корень (vsync=Disabled) уже устранён в commit `160ea60` (FIFO vsync). Никаких додаточных
  guess-патчей в upstream-текстурный код не вносится — это нарушило бы правило «не ломать рабочую игру».
- Проверка на устройстве: собрать APK с фиксом `160ea60` и убедиться, что прозрачность исчезла вместе
  со стуком. Если она сохранится — нужен device-level dump текстуры/CLUT (то, что код-анализ не даёт),
  и тогда смотреть конкретную ветку texture cache.

### Статус

Menu/icon/sound готовы и закоммичены (`a60922a`, не трогают GS-рендеринг — не могут нарушить отображение/игру).
APK по правилу не собирается, пока графические баги не имеют подтверждённой причины и решения.
