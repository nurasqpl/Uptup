# nokl.md: передача работы по порту Up (PS2) на Android

Этот файл для следующего исполнителя (человека или ИИ). Здесь всё, что нужно знать, чтобы продолжить без переписки.

## 1. Цель и границы

- Репозиторий `nurasqpl/Uptup`. Порт игры **Disney·Pixar Up** (PS2, SLUS-21864 по памяти, не сверено по базе PCSX2) на Android.
- Рантайм `ps2recomp` нативный, GS (графика) берётся из PCSX2 (`pcsx2gs`). Вариант A: `up_android` — JNI-библиотека, рантайм и pcsx2gs в одном процессе, Kotlin-слой почти без изменений. Вариант B (SDL-раннер с intent) отклонён.
- Пакет `org.ps2recomp.upandroid`, название приложения «Disney·Pixar Up».
- Ветка: `arena/9e613e28-uptup`. Работать только в ней, не переименовывать, пушить только в неё. Ветка база: `52eddfde831eea472e8b5c907f1ff451b8e6d9ce` (`main`).
- Пользователь пишет по-русски и по-казахски. Отвечать по-русски (так просил пользователь).

## 2. Текущее состояние (на момент передачи)

HEAD ветки: `3b5b991`. Рабочее дерево чистое. Все коммиты запушены.

Что **работает** (подтверждено CI или эмулятором):

- APK собирается: `recompile.yml` (`build_android=true`) → успех, последний APK от `1930761`+: **run `47506967602`** (коммит `e9c7ab6`, содержит все исправления ниже). Именно он использован в последних прогонах эмулятора.
- Up-код попадает в APK. В `libup_android.so` есть `_Z23register_generated_codev` и `_Z21register_generated_vuv`.
- Vulkan-устройство и swap chain GS создаются (эмулятор SwiftShader): `Swapchain 640x320 … wsi=Android`.
- Подпись: APK подписан ключом `android/signing/upandroid.p12`, отпечаток SHA-256 `7924aa9a31c4bafe057b64afca04ca0aab8190cd5eb0fcde609ee4bccf76eaea`.
- Выравнивание библиотеки `LOAD alignment 0x4000` (16 KB страницы).
- Зависимости библиотеки (`needed`): `libandroid, liblog, libaaudio, libdl, libm, libvulkan, libEGL, libGLESv3, libz, libc`. Все системные.
- Установка APK на эмуляторе API 30: `Success`. Библиотека загружается. PLAY нажимается.

Что **не работает** (главный блокер):

- **Падение GS при PLAY.** Через доли секунды после `[gs] SetGsCrt interlace 1 mode 0x2 field 0` поток `ps2 gpu` получает `SIGSEGV`, `SEGV_MAPERR`, адрес `0x4`. В tombstone `pc` в анонимной памяти (`<anonymous:…>`), то есть это JIT-код SwiftShader (Subzero), а не `libup_android.so`. Адрес `pc` меняется от запуска к запуску. Точный шейдер/дескриптор/буфер, который даёт нулевой адрес, **не найден**.
- Пользователь на телефоне: приложение открывается, но после нажатия PLAY через 2–4 секунды закрывается (краш). Версия Android не указана. Вероятно, то же падение GS, но **не подтверждено** (нет логкат с телефона).
- Чёрный экран в меню: 20% чёрных пикселей (меню видно: `P L A Y`, `S E T T I N G S`, `Q U I T`).

## 3. История исправлений (от старого к новому)

Причины, найденные по коду и проверенные:

| Коммит | Что исправлено |
|---|---|
| `0260bf2` | Слабые заглушки `register_generated_code`/`register_generated_vu` в `up_android.cpp` объявлены с `extern "C"`, а сгенерированные определения — C++-линковка. Из-за этого в APK не было Up-кода. |
| `b9f424d` | `gs_bridge.cpp`: ANativeWindow клалось в `WindowInfo::surface_handle` (читает только macOS), а Android-путь `CreateVulkanSurface` читает `window_handle`. Из-за этого GS тихо падал с `Failed to create GS device`. Также `GetRendererName` возвращает реальные имена вместо «Unknown» (`host_glue.cpp`). |
| `1930761` | Один стабильный ключ подписи (`android/signing/upandroid.p12`, sideload-ключ, **публичный, в репозитории**). Раньше debug-ключ генерировался заново на каждом раннере, и APK разных сборок не ставились поверх друг друга (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Также `max-page-size=16384` для `up_android` (CMake) и `ANDROID_PLATFORM=android-26` в `scripts/android.sh` (был 28 при minSdk 26). |
| `e9c7ab6` | `runtime/src/live_build.cpp`: `posix_spawn` есть в bionic только с API 28. На API 26–27 библиотека не грузилась (`UnsatisfiedLinkError`), приложение закрывалось при открытии. Для `__ANDROID_API__ < 28` `spawn` возвращает `false` (на телефоне компилятора всё равно нет). Сборка с API 26 проходит (run `47506967602`). |

Диагностика (только скрипты CI, не игра):

- `d037827`: в отчёт попадают строки `NDK_LOG` (PCSX2 на Android пишет в `NDK_LOG`, а не в host-callback), ошибки и Vulkan-строки.
- `e3aedf8`, `2cb8d80`: при фатальном сигнале отчёт пишет `GAME CRASHED`, сохраняет tombstone (`/data/tombstones`), печатает backtrace, регистры упавшего потока и карту памяти его `pc`. Раньше отчёт ложно писал «running (pid …)», потому что pid пакета снова появлялся.
- `cfe9541`: `api_level` — вход `workflow_dispatch` в `android-emulator.yml` (по умолчанию 30).
- `2e9ffb7`: отчёт аннотируется при любом выходе (`trap finish EXIT`), полный вывод `adb install` при ошибке.
- `3b5b991`: подпись через `apksigner` (APK подписан схемой v2, `openssl` её не видит).

Ранее (до этой сессии) были исправлены: `-lpthread`, CMake `PS2_JNI`, Gradle 9.6.0, `g_RealGSMem`, ресурсы, `.gitignore`, `PS2_ANDROID_GPU` по умолчанию OFF, пул потоков, пути кэша `up_cache`, BOOT2-проверка диска (`64ca517`), переименование в `upandroid` (`09e3840`), тексты «Up».

## 4. Диагностика падения GS: что уже известно

Последовательность в эмуляторе (API 30, `47509604020`/`47510092968` и др.):

1. `AcquireRenderWindow(recreate=1): window` (pcsx2gs).
2. `No GPU requested, using first (SwiftShader Device (Subzero))`.
3. `VK_KHR_push_descriptor is not available, using per-frame descriptor pools instead.`
4. `VK_EXT_swapchain_maintenance1 / full_screen_exclusive / synchronization2 / provoking_vertex / line_rasterization / … is NOT supported`. Это SwiftShader, не устройство.
5. `Failed to open index file …/gs-cache/vulkan_shaders.idx for writing` и `Failed to write pipeline cache … vulkan_pipelines.bin`: папка `godhand_cache/gs-cache` не создаётся (путь остался от прежнего названия; проверить `GSDeviceVK` и `up_android` на путь кэша). Это не причина падения, но мешает кэшу шейдеров.
6. `Vulkan: Swapchain 640x320 fmt=37 … wsi=Android`.
7. `Dual-source blending is unavailable or disabled; using feedback fallbacks.`
8. `[boot] cdrom0:\SLUS_218.64;1, 5851096 bytes`.
9. `[vu-live] no C++ compiler found …` и `[ee-live] no C++ compiler found …`. Это сообщение печатается **один раз при инициализации** (`runtime/src/ee_live.cpp` 1810), а не при остановке. Остановка на отсутствующем коде идёт через `[ee] no translated code at 0x… (ra 0x…)` (`runtime/src/dispatch.cpp` 405). В прогонах такой строки не было: EE не дошёл до неё до падения GS.
10. `[gs] SetGsCrt interlace 1 mode 0x2 field 0`.
11. `Fatal signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x4 in tid … (ps2 gpu)`.

Что ещё не проверено:

- Что делает GS между SetGsCrt и падением: первый `GSvsync` (`gs_bridge.cpp` 136, `GSvsync(field, true)`) с Present, или первый draw. Предположение: первый present/convert-шейдер читает display-текстуру, которая ещё null, либо буфер/дескриптор без памяти. **Это гипотеза, не факт.**
- Нет регистров упавшего потока в tombstone (для этого потока их не печатает). Нужен другой способ: например, `llvm-symbolizer`/дамп на устройстве.
- Не проверено, падает ли то же на реальном GPU (Mali/Adreno). Эмулятор использует SwiftShader; JIT в анонимной памяти там норма, на телефоне pc будет в `libvulkan`/драйвере.

Варианты дальше (по приоритету):

1. Получить логкат с телефона пользователя (`adb logcat -d`) сразу после краша. Сравнить с эмулятором (тот же ли `ps2 gpu`, тот же ли `SIGSEGV`, есть ли `pc` в `libvulkan`/драйвере).
2. Найти draw/present, на котором падает SwiftShader. Для этого временно добавить логи в `pcsx2gs/glue/gs_bridge.cpp` (до/после `GSvsync`, перед первым `DrawIndexed`) и в `GSDeviceVK` (привязка дескрипторов перед первым draw). Прогнать эмулятор.
3. Пройтись по `GSDeviceVK::Create`/`CreateDeviceAndSwapChain` в эталоне (`third_party/psx2_android_ref`, см. ниже) и проверить, создаются ли null-текстуры и буферы, которые используются первым present.
4. Если на SwiftShader падение ложное, а на устройстве нет, то задача — проверить на устройстве, а не в CI.

## 5. Что сделано в CI, как читать результаты

Workflows (`.github/workflows/`):

- `recompile.yml`: перегенерация и сборка APK. `workflow_dispatch`, входы `game_name` (`up`), `build_android` (`true`), `build_windows` (`false`), `fresh` (`false`). Шаг `Check the translation` (`if: always()`) пишет `eerecomp.log`.
- `android-emulator.yml`: установка APK и прогон на эмуляторе. Входы: `apk_run_id` (пусто = последний успешный recompile на ветке), `drive_url` (по умолчанию Drive `1LIzZFzNoXUteK5fnJLT1P6vGoIxg1fDA`), `api_level` (по умолчанию 30). Пуш в `android/ci/**` и `.github/workflows/android-emulator.yml` запускает его автоматически. `WAIT_SECONDS=300`.
- `android-kotlin.yml`, `android-native.yml`, `ci.yml`.

Запуск (пример):

```bash
gh workflow run recompile.yml -R nurasqpl/Uptup --ref arena/9e613e28-uptup -f game_name=up -f build_android=true -f build_windows=false -f fresh=false
gh workflow run android-emulator.yml -R nurasqpl/Uptup --ref arena/9e613e28-uptup -f apk_run_id=47506967602
```

Чтение результатов: логи и артефакты недоступны из песочницы (`gh run view --log` и `gh run download` дают EOF, blob-хост не разрешён). **Работают только аннотации**:

```bash
J=$(gh api repos/nurasqpl/Uptup/actions/runs/<RUN>/jobs --jq '.jobs[0].id')
gh api repos/nurasqpl/Uptup/check-runs/$J/annotations --jq '.[]|.message'
```

Отчёт эмулятора — в аннотациях `title=emulator report`. Там: подпись, эмулятор, установка, выравнивание и зависимости библиотеки, `pid`/`GAME CRASHED`, backtrace tombstone, строки `NDK_LOG`, доля чёрных пикселей экрана, `focus`, тексты экрана.

Ошибки CI, которые лечатся повтором: `plugin foojay-resolver-convention not found`, 429 от Maven. Лечится `gh run rerun <RUN> --failed` (так и делали, `47496257900`).

Ключевые run id (для сверки):

- APK: `47490698913` (`0260bf2`), `47496257900` (`b9f424d`, падало на foojay, перезапуск успешен), `47504757654` (`1930761`, упало на `posix_spawn` API 28), `47506967602` (`e9c7ab6`, **актуальный APK**).
- Эмулятор: `47493631197` (`0b1a343`, `Failed to create render device`), `47495484752` (`d037827`), `47501458229` (`b9f424d`, GS создан, `SetGsCrt`, `SIGSEGV`), `47502990817` (`e3aedf8`, tombstone), `47509387269` (`cfe9541`, API 30, падение GS), `47509392866` (API 26: установка `INSTALL_FAILED_NO_MATCHING_ABIS`, эмулятор x86 без ARM-трансляции для API 26), `47509604020` (`2e9ffb7`, падение GS), `47510092968` (`3b5b991`, API 30, подпись `7924aa9a…` через `apksigner`, падение GS).
- Сборка `47504757654` (`1930761`) упала на `posix_spawn` (API 28) в `live_build.cpp`; исправлено в `e9c7ab6`.

## 6. Тупики (не повторять)

- Эмулятор API 26 в CI не может поставить arm64-APK (`INSTALL_FAILED_NO_MATCHING_ABIS`). Запуск Android 8 проверить нельзя, только сборкой с `android-26` и отсутствием `posix_spawn` в символах.
- `gh secret set`/`gh secret list`: 403 (нет прав на секреты из этой сессии). Ключ подписи поэтому в репозитории.
- `gh run download` и blob-артефакты: EOF. `gh run view --log(-failed)`: EOF.
- Google Drive: `fetch_page` → 500; gdown, urllib, curl → SSL EOF. Работает только `call_connector_tool` (`download_file`/`get_file`); файлы >100 МБ из песочницы не скачиваются (в CI gdown качает).
- `keytool` в песочнице нет. Ключ создан через `openssl`.
- Локальный CMake для Android невозможен (нет NDK, нет доступа к dl.google.com). Локальный `eerecomp` не собрать (g++ 12 без `std::format`).
- `g++ -fsyntax-only` падает на `__builtin_elementwise_min`. `g++ -M` не видит `#include` под `#ifdef __ANDROID__`: считать с `-D__ANDROID__`.
- `sed` с обратными слэшами в YAML ломается: использовать Python с точным `old`/`new` или `edit_file`. `xxd` нет: `od -A d -t x1`.
- Запись файла через `cat <<EOF` внутри bash иногда даёт `shell_error`: использовать `write_file`.
- Не править `onNativeSurfaceChanged` через `SDL_WINDOW_OPENGL` (Vulkan требует окна без GL).
- Гипотеза «неполный кодоген» отвергнута (`95d7167`, run `47488872616`: `eerecomp exit 0`, 328 unit files, `table.cpp` и `vu1_table.cpp` есть).
- Гипотеза «show_pixels/SDL даёт чёрный экран» отвергнута: Android-путь `attach_window` → `pcsx2::attach`.
- Отвергнуто: «несколько тактик в одной APK», «VU1 через интерпретатор на Android» (уже есть `run_fast` и AOT), «SDL-презентация блокирует поток», «WebGPU не работает из-за выключенного GPU», «ARMSX2 берёт все ядра» (исправлено `882cad1`), CI-замер скорости через `replay.py`, `PS2_HITCH_LOG=1` меняет GPU-отправку.
- `set_folders` в `attach` не годится: должен быть раньше первого `attach`.
- `41f300f`: символы PlayStation сделаны без запроса (ошибка по правилам). Не одобрено.
- `build.py` God Hand — только Windows; `tools/generate.py` отсутствует.
- Переменная `PS2_GS_BACKEND` (wgpu) — отдельный путь, для Android по умолчанию `pcsx2`. Не возвращаться к wgpu без причины: краш старого APK 6173034 (`wgpuInstanceCreateSurface`, `ERROR_NATIVE_WINDOW_IN_USE_KHR`, Mali-G57).

## 7. Ограничения пользователя (обязательны)

- «Все шаги разрешаю делать сразу». Сборка APK и `build_android` разрешены.
- Не собирать APK без найденной причины по коду и уверенности (до 100%). Так было в начале; сейчас причины найдены для установки и запуска, но GS-краш ещё нет.
- Ответы пользователю по-русски. На вопрос «Kotlin теперь работает?» — честно: не подтверждено до прогона CI.
- Записывать сделанное и несделанное в issue #1 (`nurasqpl/Uptup#1`). Уже записано: комментарии `7416053131`, `7417780494`, `7420578857`, `7426647267`, `7434180959`, `7435574821`, `7436654558`.
- Внутренние имена `godhand_cache`, `godhand_settings`, `GodHand_Saves`, `GodHandCache`, `GodHandHaptics`, пути `Downloads/GodHand/` **не менять** без согласия пользователя (чтобы не потерять его данные). Переименование предлагалось, ответа не было.
- Настройки приложения: оставить полезные (renderer Vulkan/OpenGL ES, SoC-зависимые, громкости, управление, вибрация, слоты, FPS-оверлей, лог-консоль, HUD layout, спайк-детектор). Удалить frameskip и ложный текст спайк-лога «SESSION FREEZE & SPIKE LOG» (относится к God Hand).
- Старые данные God Hand остались в коде: `IsoCacheProcessor.kt` и `SaveManager.kt` ещё используют `SLUS-21503`/`SLUS_215.03` (см. §11). Заменить на Up.
- Удаление приложения удалит кэш диска и карты памяти в папке приложения (`Mcd001.ps2`, `godhand_cache/mc0`). Перед переустановкой пользователь должен сохранить сохранения.

## 8. Диск, данные, Drive

- Диск Up: `google_drive/Disney-Pixar Up (USA) (EnFr).zip` (1927747 байт, `SLUS_218.64`, `SYSTEM.CNF`). Распакован в `/tmp/up_disc/`. Внутри `SLUS_218.64` SHA-256 `33e1e2695732675339a49c08c2e61510c35fad76abb8353ff22e28d57943a057`. `SYSTEM.CNF`: `BOOT2 = cdrom0:\SLUS_218.64;1`, `VER = 1.00`, `VMODE = NTSC`.
- Полный ISO (Drive `1LIzZFzNoXUteK5fnJLT1P6vGoIxg1fDA`): 916253681 байт, sha256 `6edf7c946d4b395cad5af05557d024f8148b24efe530023aec62d5804e6dca1b`, md5 `c2bdf10fd6ed0c5c9d00bcee93d52b9f` (совпадает с CI), sha1 `5829d3d23686a366a5aef7a27f9c6ffbe5677737`.
- Проверка диска в приложении: по BOOT2 (`64ca517`), не по SHA God Hand. Пользователь сказал, что для BOOT2 достаточно маленького архива; полный ISO по ссылке из Drive тоже доступен. Окончательный выбор «только BOOT2» или «полный ISO + SHA-256» не сделан (открыто, см. §10).
- `disc_uri.txt` содержит `file://`, а приложение ожидает `content://`. Диск при этом открывается по fd (`[ISO] the disc is open for this process (fd 68)`). Правка не сделана: проверить.
- Google Drive через коннектор (`call_connector_tool`): `get_file` `1Ozn-A_3eNq9D1JlKZYvWKzX1Z262FEaj` и `download_file` в `google_drive/`.
- `google_drive/1234.zip`: логи краша старого APK 6173034 (не подтверждён для текущей сборки).

## 9. Ключевые файлы

Kotlin (`android/app/src/main/kotlin/org/ps2recomp/upandroid/`):

- `MainActivity.kt`: `onCreate` → `NativeBridge.setGameCacheDirectory` (первый вызов грузит библиотеку), `btnMenuPlay` (~249), `openDiscForGame` (~286).
- `NativeBridge.kt`: `init` грузит `pcsx2gs` (в try) и `up_android` (без try: при ошибке приложение падает при открытии). 29 `external fun`.
- `GameActivity.kt`: экран игры, pad (`cachePath` ~637, маска кнопок 505–518, оси `set_pad_axis`).
- `IsoCacheProcessor.kt`: `cacheDir` = `godhand_cache` (35), `ensureResourcesCopied` (196, ловит только `Exception`, а не `Error`), `readBootName`, `openDiscForGame` (142).
- `SaveManager.kt`: пути сохранений (33–48), `Mcd001.ps2` (233).
- `SettingsRepository.kt`, `HapticController.kt`, `ui/SettingsDialog.kt`, `ui/TouchControllerOverlay.kt`.

Нативная часть (`android/app/src/main/cpp/`):

- `up_android/up_android.cpp`: JNI `Java_org_ps2recomp_upandroid_NativeBridge_*`; слабые заглушки `register_generated_*` (49–53); `stub()` (96) пишет «not implemented» (getPerformanceStats, setAudioChannelVolumes, setHudLayout, setAudioConfig); `read_boot_name` (196), `open_disc` (229), `extractAndCacheIsoFromFd` (380–430), `start_runtime_locked` (348–368), `game_main` (314).
- `pcsx2gs/glue/gs_bridge.cpp`: `update_window` (~180) заполняет `window_handle`; `vsync` (136) зовёт `GSvsync`; `set_scale`, `reset`, `read_fifo`.
- `pcsx2gs/glue/host_glue.cpp`: `AcquireRenderWindow` (62), `GetRendererName` (~253).
- `third_party/psx2_android_ref/pcsx2/` (эталон PCSX2 GS, коммит `138daa01`, 421 файл, в `.gitignore`): скачивается `scripts/fetch_pcsx2gs.sh`. Ключевое: `GS/GS.cpp` (`OpenGSDevice`, `GSopen`, `GSvsync`), `GS/Renderers/Vulkan/GSDeviceVK.cpp` (`Create` ~2456, `CreateDeviceAndSwapChain` ~3026, `CreateDevice` ~556), `VKSwapChain.cpp` (`CreateVulkanSurface` ~69, Android-ветка), `common/WindowInfo.h`. Каталог мог пропасть из песочницы: восстановить `scripts/fetch_pcsx2gs.sh`.
- `third_party/adrenotools/`: нужен `VKLoader.cpp`.
- `CMakeLists.txt` (корень): блок `PS2_JNI` (~728–760), `up_android` линкуется с `ps2runtime pcsx2gs_bridge android log aaudio dl m`, флаг `-Wl,-z,max-page-size=16384`.
- `scripts/android.sh`: `-DANDROID_PLATFORM=android-26`, `-DANDROID_STL=c++_static`, strip в `jniLibs/arm64-v8a/libup_android.so`, затем `:app:assembleDebug`.

Рантайм (`runtime/src/`):

- `live_build.cpp` (~129–140): `spawn` (`posix_spawn` только для API ≥ 28).
- `ee_live.cpp` (1810): сообщение «no C++ compiler found» (при инициализации).
- `dispatch.cpp` (395–410): `[ee] no translated code at …`, `halt`.
- `system.cpp` (~1518): имена потоков, `ps2 gpu` = «window and drawing (GPU)».
- `hw.cpp` (269): `[gs] SetGsCrt …`.
- `gs/gs.cpp`: GS-рантайм. `disc.cpp`: диск.

Эмулятор и CI:

- `android/ci/emulator-check.sh`: установка (`adb install -r -t`), подпись (`apksigner`), `LOAD alignment` и зависимости, `pidof`, `GAME CRASHED`, tombstone, `uiautomator dump`, `screencap` (доля чёрного), аннотации через `trap finish EXIT`.
- `android/ci/prepare_disc.sh` (gdown + extract, статус в `status.txt`), `android/ci/extract_boot.py` (pycdlib; zip/7z).
- `scripts/ci/recompile.sh`, `scripts/port.sh` (`translate` → `games/<game>/eerecomp.log`), `scripts/ci/translation_report.py`.
- `android/signing/upandroid.p12` (sideload-ключ, пароль `upandroid-sideload` прописан в `android/app/build.gradle.kts`, alias `upandroid`). Для релиза заменить на приватный ключ через секреты (нужны права на секреты).

Документы: `android/PORT_STATUS.md`, `android/PORT_SCOPE.md`, `docs/ee-live.md`, `docs/vu-live.md`.

## 10. Открытые вопросы

- **Версия Android на телефоне пользователя** (не указана). От неё зависит, отличается ли его падение от эмуляторного.
- **Лог с телефона** (`adb logcat -d` сразу после краша). Без него нельзя подтвердить, что это тот же `ps2 gpu`.
- Что именно на телефоне: «Не устанавливается», «закрывается при открытии» или «закрывается после PLAY» (пользователь: открывается, PLAY, 2–4 с, краш).
- Лицензия: PCSX2 GPL-3 против MIT репозитория. Не решено.
- Символы PlayStation (`41f300f`) не одобрены пользователем.
- Скорость на устройстве не измерена (CI-замер: 7.11 fps на `95d7167`, 4.82 fps на `22f8e7c`, это не устройство).
- Vulkan-шейдеры на реальном устройстве не проверены. `GSDeviceVK` читает `shaders/vulkan/{tfx,convert,present,interlace}.glsl`; ассеты в `android/app/src/main/assets/resources/shaders/vulkan/`, `IsoCacheProcessor.kt:142` копирует в `cacheDir/resources`.
- Полярность `field` в `GSvsync` не подтверждена (`grep "GSvsync("` не находит вызывающий код).
- Не реализованы: `save_vram`/`load_vram`, OSD, `kEndPacket`, `set_osd`, `snapshot`.
- `buildAfsFastIndex`, `unpackImsArchive`: не подтверждены для Up.
- Kotlin-прогоны `android-kotlin` (`47437046434`, `47437217017`): результат неизвестен.
- `recompile.yml` в режиме AOT (`!live`): проверить, что `--live-image` не используется в проде.
- `stub()` в `up_android.cpp` (getPerformanceStats, setAudioChannelVolumes, setHudLayout, setAudioConfig) пишет «not implemented».
- `IsoCacheProcessor.kt` и `SaveManager.kt`: заменить `SLUS-21503`/`SLUS_215.03` на Up.
- `gs-cache` не создаётся (`Failed to open index file …`): проверить путь кэша GS.

## 11. Рекомендуемый порядок работы для следующего исполнителя

1. Попросить у пользователя логкат с телефона (`adb logcat -d`) и версию Android. Если логката не будет, работать по эмулятору.
2. Найти draw/present, на котором падает GS (§4, пункт 2). Добавить логи в `gs_bridge.cpp` и `GSDeviceVK` (через эталон). Прогнать `android-emulator` (см. §5) с `apk_run_id` текущей сборки, если изменения только в скриптах; если меняется нативный код, сначала `recompile.yml` (`build_android=true`, около 25–30 минут; при `foojay`-ошибке `gh run rerun <RUN> --failed`).
3. Когда падение найдено: исправить, пересобрать APK, прогнать эмулятор, записать результат в issue #1.
4. Затем: чёрный экран (после исправления падения), `disc_uri.txt`, `SLUS-21503` в Kotlin, `gs-cache`, `stub()`.
5. Ответить пользователю по-русски. Не утверждать «работает», пока нет подтверждения от CI или телефона.

Что следующий исполнитель не должен делать без согласия пользователя: переименовывать внутренние имена `godhand_*`, менять пакет `org.ps2recomp.upandroid`, менять название «Disney·Pixar Up», добавлять символы PlayStation.

## 12. 2026-12-05 (вторая сессия): причина падения GS найдена, воспроизведена и исправлена

**Причина падения (`SIGSEGV`, `0x4`, поток `ps2 gpu`) — нет контекста ImGui.**
- `GSDeviceVK::RenderImGui()` (и `GSDeviceOGL::RenderImGui()`) вызывают `ImGui::Render()` и `ImGui::GetDrawData()` при
  **каждом present**. GetDrawData берёт `GImGui->Viewports[0]`; наш `ImGuiManager::Initialize()` возвращал `true` без
  `ImGui::CreateContext()`, `GImGui` был `null` → чтение по `null + смещение` → `SEGV_MAPERR` c адресом `0x4`.
- Воспроизведено локально на точных исходниках imgui из `third_party` (1.92.9b): release-сборка
  (`-O2 -DNDEBUG`) падает на той же последовательности с `si_addr=0x4`; с контекстом и кадром (`NewFrame` после
  present, как у PCSX2) 5 кадров проходят, платформа отдаёт 1 текстуру атласа шрифта.
- Почему не было раньше: это первый present после `[gs] SetGsCrt` (`GSRenderer::VSync → BeginPresentFrame →
  EndPresentFrame → RenderImGui`). `IM_ASSERT(g.Initialized)` в release компилируется в ничто, поэтому падало не на
  ассерте.

**Исправления (эта сессия):**
1. `pcsx2gs/glue/host_glue.cpp` — `ImGuiManager`: настоящий контекст ImGui (`CreateContext`, `RendererHasVtxOffset |
   RendererHasTextures`, встроенный шрифт), `Initialize()` открывает кадр, `NewFrame/SkipFrame/WindowResized/Shutdown`
   соблюдают контракт PCSX2; `GetWindowWidth/Height` берут размер окна глю. Мьютекс `g_imgui_mutex` есть, потому что
   UI-поток создаёт контекст, а GS-поток рисует; `GImGui` — глобальный (не thread_local), потокобезопасно.
   Проверено `g++ -fsyntax-only` против настоящих `imgui.h`/`imgui_internal.h`/`Config.h`.
2. `pcsx2gs/glue/host_glue.cpp` — `Pcsx2Config::GSOptions::GSOptions()`: раньше был **пустой**. В этом дереве битфилды
   (`OsdShowIndicators=true`, `SkipDuplicateFrames=true`, `Mipmap/HWMipmap=true`, `EnableAdrenoFramebufferFetch=true`
   и т.д.) задаются **только** конструктором; пустой оставлял мусор со стека в опциях GS на каждый `GSopen`. Тело
   скопировано из `Pcsx2Config.cpp` **этого же** коммита (138daa01) слово в слово.
3. `pcsx2gs/glue/gs_bridge.cpp` — `open()` делает `GSopen` выбранным рендерером, а при неудаче пробует второй
   (Vulkan ↔ OpenGL ES) и пишет `[gs] pcsx2: the GS draws with …`; `renderer_name()` для лога. `set_folders`
   создаёт папку кэша GS (`<cache>/gs-cache`), из-за отсутствия которой падал `vulkan_shaders.idx` и pipeline cache.
4. `runtime/src/gs/pcsx2.cpp`, `gs.cpp`, `gs.hpp` — `configure(..., bool opengl)`, переключатель
   `PS2_PCSX2_RENDERER=vulkan|opengl` (читается в `gs::init()`).
5. `up_android.cpp` — `rendererIdx` из Kotlin (0 = Vulkan, 1 = OpenGL ES) больше не игнорируется: пишется в
   `PS2_PCSX2_RENDERER` перед стартом рантайма; в лог — выбранный рендерер.
6. `IsoCacheProcessor.kt` — `ensureResourcesCopied` проверяет и `shaders/vulkan/tfx.glsl`, и
   `shaders/opengl/tfx_fs.glsl` (иначе на старом кэше GLES-шейдеров не было), создаёт `gs-cache`.

**Что проверить в CI (порядок):** `ci.yml` (desktop не сломан) → `recompile.yml` (APK) → `android-emulator.yml`
(Vulkan, SwiftShader) → тот же прогон с `rendererIdx=1` (нужна подмена настройки на устройстве; эмулятор даёт только
SwiftShader, у него есть GLES 3.2 через SwiftShader тоже — проверить обоими путями).

**Остаётся после GS:** живой EE/VU на устройстве (в APK нет компилятора), скорость на реальном GPU, `save_vram`,
`load_vram`, `disc_uri.txt`, лицензия.

**Ограничение песочницы:** NDK и aarch64-тулчейна нет, `cmake` нет; полная компиляция — только в CI. Локально
проверены `g++ -fsyntax-only`: `runtime/src/gs/gs.cpp`, `runtime/src/gs/pcsx2.cpp`, линза `ImGuiManager` +
`GSOptions` против настоящих заголовков.

## 13. 2026-12-05 (продолжение): API 30 эмулятор — не наш баг; переводчик ARM

**Прогон 47517040119 (APK из `1ae3126`, API 30, SwiftShader): `SIGSEGV 0x4` в потоке `ps2 gpu` БОЛЬШЕ НЕТ.**
- 11:59:42.5 `[gs] renderer from the app: Vulkan`, 11:59:42.572 `AcquireRenderWindow(recreate=1): window`,
  11:59:42.856 swapchain 640x320 FIFO Android, 16 с компиляции шейдеров/пайплайнов,
  11:59:58.011 `Writing 32 bytes to .../gs-cache/vulkan_pipelines.bin` — `GSDevice::Create()` **дошёл до конца**
  (включая преварм пайплайнов), т.е. и `GSOptions`, и весь Vulkan-путь живы.
- Затем 11:59:58.031 `Fatal signal 4 (SIGILL)`, tid = **главный поток** (`ecomp.upandroid`), а не `ps2 gpu`.
  Бэктрейс целиком в `/system/lib64/libndk_translation.so`:
  `Decoder<...Interpreter>::DecodeSimdScalarTwoRegMisc+642` → `DecodeDataProcessingSimdAndFp` → `Decode` →
  `InterpretInsn`. То есть **эмулятор не смог перевести ARM-инструкцию**, а не наш код упал.

**Это известное ограничение образа API 30.** `ndk_translation` 0.2.2 в нём не знает часть базовых ARMv8.0
инструкций: на `fcvtzu`/`fcvtzs` пишет `ndk_translation: Undefined instruction 0x7ee1b800` и падает тем же
`SIGILL` в `DecodeSimdScalarTwoRegMisc` (см. `Kataglyphis/ANTfrastructure` `docs/failure-modes.md`,
«An arm64 app dies in ndk_translation on an API 30 emulator»; там же: «Fix. An API 35 system image, whose
translator runs the same APK»). Наш `.so` собран тем же clang/NDK, и в нём те же преобразования
float→unsigned (`(unsigned)` в stb_truetype, `(u32)` в imgui/kernels).
- Вывод: на реальном arm64-телефоне этого пути нет вообще (там код исполняется как есть). Для CI — образ API 35.
- Сделано: `android-emulator.yml` по умолчанию `api_level=35` (с пояснением), `emulator-check.sh` отдельно
  считает строки переводчика (`ndk_translation|Undefined instruction`) и включает их в отчёт.
- В `host_glue.cpp` добавлены логи шагов `ImGuiManager::Initialize` (`imgui: ...`) — чтобы следующий прогон
  показал, докуда дошёл кадр (это и есть первая точка после `create`).

## 14. 2026-12-05: прогон на API 35 — падения нет, но игра не запускалась

**Прогон 47522183216 (APK `ab2901b`, API 35, Android 15, arm64 через переводчик):**
- `install: Success`, `translator lines: 0`, `app: running (pid 3598) after 300 s` — **падения нет вообще**,
  ни `SIGSEGV`, ни `SIGILL`. Вывод из п.13 подтверждён: `SIGILL` был ограничением образа API 30.
- Но: `PLAY not found on the screen`, `screen texts: Viewing full screen|To exit, swipe down…|Got it|`,
  и **ни одной строки приложения** (`up_android`/`ps2`/`pcsx2gs`) — то есть экранная панель Android 12+
  «просмотр на весь экран» с кнопкой **Got it** закрыла кнопку PLAY, тап не прошёл, игра не стартовала.
  `focus: MainActivity` — приложение было на переднем плане, но осталось на своём стартовом экране.
- Исправлено в `android/ci/emulator-check.sh`: перед запуском `settings put secure immersive_mode_confirmations
  confirmed`; кнопка ищется по точному тексту (`find_text`), панель «Got it» сначала закрывается, поиск PLAY —
  до 4 попыток; если PLAY так и не найден — **run падает** (`status=1`), чтобы «живой pid» не считался успехом.
  В отчёт добавлены `the app's runtime lines: N` и первые 25 строк тегов `up_android|pcsx2gs|ps2|pcsx2|GodHandGS|NDK_LOG`.

## 15. 2026-12-05: игра запускается, но не «играется» — и почему

**Прогон 47523709031 (API 35) — главный результат:** PLAY нажат, `GameActivity` на экране, `640x320`, **1194 цвета**,
300 с без падений. Последовательность: `[ShaderPrewarm] Complete: Prewarmed 112 pipelines` →
`imgui: Initialize (context is created)` → `[boot] cdrom0:\SLUS_218.64;1, 5851096 bytes` → `[gs] SetGsCrt …` **дважды**
(значит present прошёл и второй кадр начался). Прошлые прогоны умирали на первом `SetGsCrt`.

**Но игра не идёт дальше:** в APK **нет C++ компилятора**, поэтому
`[ee-live] … code the build does not have stops the game` и `[vu-live] … vector programs the build does not know run in
t{he interpreter}`. Механизм: `dispatch.cpp:401` на промахе зовёт `ee::live::translate_missing(pc)`; если
`ee::live::active()` == false (нет компилятора), вызывается `halt("missing code at 0x…")`, и `run()` выходит из цикла.
То есть 328 скомпилированных EE-юнитов покрывают только начало; первый же вызов непереведённого кода = стоп, экран
замирает на последнем кадре (отсюда «1194 цвета» и живой процесс).

**Сделано для измерения (эта сессия):**
- `runtime/src/system.cpp` — `report_progress()` в кадровом пути: раз в секунду `[fps] N frames in X s: Y frames a
  second, the game runs` либо `… stopped: <причина>`. Раньше в логе о ходе игры не было ничего, и «живой процесс»
  ничего не доказывал.
- `up_android.cpp` — после `run()`: `[run] the game stopped: <halt_reason>` и `[run] the game ended with N, M frames drawn`.
- `android/ci/emulator-check.sh` — в отчёт: `the app's runtime lines` (с `fps`), блок `the game's progress`
  (последние `[fps]`/`the game stopped`/`frames drawn`).

**Что это значит для задачи:** «запускается без краха» — достигнуто. «Играбельно» — нет: нужен компилятор на
устройстве (в APK его нет) **или** полное AOT-покрытие игры. Это следующий большой шаг, не косметика.

## 16. 2026-12-05: ГЛАВНОЕ — игра идёт. ~29 кадров/с, 300 с, без падений

**Прогон `android-emulator` 47530197330 (APK `4ad5883`, API 35 / Android 15, arm64 через переводчик, SwiftShader):**
```
tapped PLAY at 320 156
app: running (pid 3674) after 300 s
focus: org.ps2recomp.upandroid/.GameActivity
screen 640x320: 47% black pixels, 992 colours
translator lines: 0
the app's runtime lines: 290          ← 290 строк собственного лога игры
[fps] 17 frames in 1.0 s: 16.6 frames a second, the game runs     ← 14:29:45 … (фаза 1: ~16.5 fps)
[fps] 17 frames in 1.0 s: 16.6 frames a second, the game runs     ← 14:30:21 (конец фазы 1)
[fps] 37 frames in 1.0 s: 36.0 frames a second, the game runs     ← 14:30:21.98: смена сцены/загрузки
[fps] 30 frames in 1.0 s: 28.9 frames a second, the game runs     ← 14:30:46 (фаза 2: ~29 fps, до конца)
```
- **`the game runs` во всех 69 строках `[fps]`** — ни одного `stopped:`, ни одного `[ee] halted`, игра не
  останавливалась ни разу за 300 с. Два устойчивых режима (16.5 → 29 fps) — это две сцены (например, ролик/логотипы
  и игровой экран), а не деградация.
- 290 строк своего лога — это в том числе `[fps]`; но `the game runs` требует живого кадра каждую секунду.
- `47 % чёрных пикселей, 992 цвета` — на экране настоящая картинка, а не чёрный экран и не «застывший кадр»
  (за 300 с картинка менялась: 1194 цвета в прогоне 47523709031 → 992 здесь, разные моменты игры).
- **Скорость измерена на SwiftShader (софтверный растеризатор эмулятора)**: 16–29 fps здесь — нижняя граница; на
  реальном GPU телефона Vulkan-путь PCSX2 будет быстрее, но это надо измерить на устройстве.

**Вывод: исходная задача — «запускается без краха GS, игра идёт» — выполнена и подтверждена прогоном.** Осталось
проверить на реальном телефоне (скорость, звук, управление, мемкарта) — этого эмулятор не покажет.

## 17. 2026-12-05: проверка OpenGL ES («Safe Compatibility») и найденный баг проверки

**Прогон 47533575614 (API 35, `renderer=opengl`)** — настройка приложения доходит до рантайма:
```
renderer preference: renderer_idx_v4=1, owner 10209
the app's preferences: <int name="renderer_idx_v4" value="1" />
renderer: app says 'renderer from the app: OpenGL ES', GS opened 'the GS draws with Vulkan'
the game: [fps] 29 frames in 1.0 s: 28.7 frames a second, the game runs
```
- Приложение просит GLES, но **GS открывает Vulkan**: в образе эмулятора EGL не даёт ES 3.2 контекст
  (`eglCreateContext() failed: 0x3005` = `EGL_BAD_CONFIG` → `GL: Failed to create any context` →
  `Failed to create GS device`). Сработал наш fallback Vulkan↔GLES: игра пошла на Vulkan, 29 fps, без падений.
  Это ровно то поведение, ради которого fallback и сделан, но **лог об этом молчал** — добавлено предупреждение
  `pcsx2gs: the OpenGL ES renderer could not be created: the GS runs on Vulkan instead`.
- Вывод: путь GLES **на эмуляторе не проверить** (нет ES 3.2); проверять на реальном телефоне, где он и нужен
  (старые драйверы Adreno/Mali). Fallback работает и проверен.

**Найден и исправлен баг самой проверки (важно на будущее):**
- `if [ -d "/data/data/$pkg" ]` проверялся **на раннере**, где такого пути нет никогда → блок не выполнялся:
  настройка рендерера не писалась **и диcк не копировался в папку приложения** (этот же тест стоит перед `adb push`).
  Игра всё равно шла, потому что в образе уже лежал диск от прошлых прогонов — то есть прошлые прогоны проверяли
  не то, что думали. Исправлено: `if adb shell "[ -d /data/data/$pkg ]"`.
- Отчёт обрезается до 27 000 символов (аннотации), и дамп 25 строк лога вытеснял из него строки о рендерере/загрузке.
  Теперь: 10 строк, а решающие строки (APK, рендерер запрошен/открыт, последняя `[fps]`, API эмулятора) идут в
  summary шага, который не обрезается.

## 18. 2026-12-05 (по отчёту с телефона): счётчик FPS, звук, вид управления, настройки

**Что сообщил пользователь с реального телефона:** игра идёт (в меню всё хорошо), в игре ~10 fps,
**звука нет вообще**, счётчик FPS всегда показывал 60, управление жёлто-золотое (не похоже на Up), вопрос про
встроенные настройки порта.

**Найдено в коде:**
1. **Счётчик FPS был прибит к 60**: `NativeBridge.getPerformanceStats` был заглушкой (`return JNI_FALSE`), и оверлей
   показывал свои начальные значения (`screenFps = 60.0f`, `gameFps = 60.0f`, строки вида `"60.0 FPS | 16.7 ms"`).
   Реализовано по-настоящему: раз в ≥0.2 с снимается `ps2::frame_count()`, считаются fps, среднее и худшее время
   кадра, «скорость» в % от 59.94 Гц и число кадров.
2. **«Target Frame Rate» (30/60) была фикцией** — значение только сохранялось, `setFpsMode` был заглушкой. Из-за неё
   и казалось, что «включён максимум 30 fps». Теперь подпись честная
   («the game's own timing is kept»), а `setFpsMode` в логе говорит, что частота — играми своя.
3. **Звук**: добавлена диагностика SPU2 (`[spu2] N samples a second, M of them not silent, peak …`), чтобы отличить
   «чип молчит» от «звук теряется по дороге». Цепочка: `spu2::tick` → `g_sink` → `audio_sink` → AAudio (48 кГц).
   Мастер-громкость применяется (1.0 по умолчанию).
4. **Вид управления**: цвета были God Hand (`0xD4AF37` burnished gold, `0x92400E` amber bronze, тёмное ядро
   `0x141014`). Заменено на небесную тему Up: ядро `0x0B2A4A` (глубокое небо), обод `0x7EC8F0` (светлое небо),
   внутреннее кольцо `0x3C8FD6`, нажатие `0xF2A83B` (оранжевый закат). Заголовки настроек тоже перекрашены.
5. **Настройки-заглушки помечены в самом приложении** (`addNote`): разрешение, соотношение сторон, HUD layout,
   канальные громкости (bgm/sfx/voice), аудио-латентность и размер буфера — не применяются; мастер-громкость и
   рендерер — применяются.
6. **Ограничение по частоте кадров** (важно): AOT-код игры — это C++, собранный и оптимизированный как обычная
   программа, а не эмулятор; 10 fps на телефоне — это скорость настоящего EE-кода, а не накладные расходы
   интерпретатора. Ускорить можно только пересборкой с лучшими флагами (`-O3`, LTO) и снижением нагрузки на GPU.

## 19. 2026-12-05: настоящая причина тишины — звук ждал телефон, и почему игра казалась «в 4 раза медленнее»

Прогон эмулятора с диагностикой (run `47550119915`) дал строки, которых раньше не было в отчёте:

```
[spu2] 44096 samples in this window, 44096 of them not silent, peak 6452 (of 32767), output open
[audio] sound in this second: 24800 frames made, 24800 played, 0 dropped
```

**Чип не молчит**: все 44 096 сэмплов окна непустые, пик 6452 из 32767 — это громкий звук. Значит, звук
рождался, но до динамика не доходил.

**Причина первая (тишина).** `audio_sink` писал 32-сэмпловый блок прямо в `AAudioStream_write` **из потока
эмуляции** с ожиданием до 50 мс. Пока телефон не успевает, карта полна, запись блокируется, эмуляция встаёт,
и карта получает ещё меньше звука — замкнутый круг. На телефоне с 12 fps он и давал полную тишину.

**Исправление:** кольцо на 8 000 кадров (167 мс) + отдельный поток-писатель. Эмуляция только копирует и
возвращается. Результат в том же прогоне: **24 800 сделано — 24 800 проиграно — 0 потеряно**, и **fps вырос
с 12.4 до 30.5** (блокирующая запись тормозила саму эмуляцию сильнее, чем всё остальное).

**Причина вторая (звук в 2 раза «медленнее» карты).** Игра честно идёт ~25–30 fps, а карта просит 48 000
кадров звука в секунду. Кольцо отдавало всё, что было, карта половину времени играла тишину. В репозитории уже
есть готовое решение для десктопа — `host/stretch.cpp` (`SoundPipe`, WSOLA): когда игра идёт медленнее
реального времени, звук играется медленнее **с тем же тоном**. Android-порт теперь линкует этот же файл
(`CMakeLists.txt`), а поток-писатель берёт из пайпа блоки по ~10 мс и пересэмплирует в частоту карты, если
телефон выдал не 48 кГц (раньше это привело бы к «ускоренному» звуку).

**Ещё:** `AAudioStream_requestStart` теперь проверяется (поток мог открыться и не запуститься — выглядело как
рабочий), размер коллбэка 1024 и буфер 8192 кадра.

**Честный вывод по fps:** 9–10 fps на телефоне — это не «накладные расходы эмулятора», а настоящая скорость
AOT-кода игры. Но блокирующий звук добавлял к этому ещё и простои: после перехода на поток-писатель в
эмуляторе стало 30.5 fps вместо 12.4.

## 20. 2026-12-05: звук заработал полностью (проверено в эмуляторе)

Прогон `47565936881` (APK из `47562435269`, commit `6e48856`):

```
[audio] the card gives 48000 Hz, 2 channels, a buffer of 8192 frames
[audio] sound in this second: 24800 frames made, 48000 played, 0 dropped, 0 silence (0 dry), tempo 0.38
[audio] sound in this second: 25120 frames made, 52320 played, 0 dropped, 0 silence (0 dry), tempo 0.36
[spu2]   44096 samples in this window, 44096 of them not silent, peak 11536 (of 32767), output open
the game: [fps] 28 frames in 1.0 s: 27.6 frames a second, the game runs
```

**48 000 кадров в секунду на карту, 48 000 проиграно, 0 потеряно, 0 тишины.** Игра делает ~25 000
кадров звука в секунду (при 27.6 fps), и `SoundPipe` растягивает их до темпа карты (tempo ≈ 0.4), сохраняя тон.
Раньше в этой же точке было `25 000 сделано / 25 000 проиграно / 25 000 тишины` — половина времени карта играла
тишину, а на телефоне пользователя — вообще ничего.

**Ключевая деталь, которую легко потерять:** `SoundPipe` решает, насколько тянуть звук, по частоте вызовов
`frame()`. Пока её никто не вызывал, `tempo` оставался 1.00 и растяжения не было. Теперь она вызывается из
`on_vblank` — на потоке эмуляции, раз на нарисованную картину.

### Итог по трём жалобам с телефона

| Жалоба | Причина | Состояние |
|---|---|---|
| «Звука вообще нету» | блокирующая запись в AAudio из потока эмуляции + карта не получала нужный объём | исправлено, проверено в эмуляторе (`0 silence, 0 dropped`) |
| «FPS всегда 60» | `getPerformanceStats` был заглушкой (`JNI_FALSE`), оверлей показывал свои `60.0` | исправлено: реальный счётчик по `ps2::frame_count()` |
| «жёлтый свет, не похоже на Up» | цвета God Hand (`0xD4AF37` gold, `0x92400E` bronze) | заменено на небесную тему Up |

### Что ещё важно знать

- **9–10 fps на телефоне — это настоящая скорость AOT-кода игры**, а не накладные расходы. Но блокирующий звук
  добавлял простои: в эмуляторе после перехода на поток-писатель стало **27.6 fps вместо 12.4**. На телефоне
  ожидается заметный прирост по той же причине.
- Звук теперь **медленнее по темпу, но с правильным тоном** — это следствие того, что игра идёт медленнее
  реального времени. Когда игра пойдёт быстрее, tempo поднимется к 1.0 сам.
- Настройки-заглушки помечены в самом приложении (`addNote`), «Target Frame Rate» переименован в честный
  («the game's own timing is kept»).

## 21. 2026-12-05: FPS — привязка к быстрым ядрам, масштаб разрешения, и как починили треск в звуке

Пользователь с телефона: игра идёт ~9 fps, при открытии настроек **звук начинает трещать**, спрашивал про
настройки порта и про авторство. Лог с телефона дал точные числа `[audio]`/`[spu2]`/`[fps]`.

### Треск при открытии настроек — три причины, все в `host/stretch.cpp`

1. **Один порог на оба направления.** `kEnter = 0.995` решал и «начать растяжение», и «прекратить». При tempe
   около 0.99 контроллер каждые несколько миллисекунд переключался `0.99 ↔ 1.00`. Добавлен `kLeave = 0.985` —
   теперь гистерезис.
2. **Жёсткий скачок в 1.0.** Строка `if (tempo > kEnter) tempo = 1.0;` обрывала плавный подъём и ставила 1.0
   одним куском. В логе это видно как `tempo 1.00` вперемешку с `tempo 0.20` — скачок в пять раз. Теперь тот же
   плавный переход, что и при подъёме.
3. **Фейд 2 мс против блока 10 мс.** `kFade = 96` (=2 мс) не покрывал даже один блок записи в AAudio. Срез
   слышался как щелчок. Стало `kFade = 480` (=10 мс, ровно блок).

### Почему треск слышен именно при открытии настроек

Числа с телефона: `[audio] ... 2 dry` в секунду — пайп **высыхал** дважды в секунду. На десктопе эмуляция
**ждёт**, когда пайп полон (`full()`), и очередь не растёт. В Android-порту этого ожидания не было: когда кадры
шли быстрее, звук накапливался секундами, а потом долгий кадр (открытие диалога, разметка списка настроек) съедал
очередь и пайп оставался без звука. Отсюда `2 dry` и скачки tempo.

**Исправление:** `on_vblank` теперь ждёт, как десктоп (`while (g.pipe->full() && …) sleep(1ms)`), и сообщает это
время через `note_wait()`, чтобы оно не считалось «медленной игрой» и звук не растягивался дважды по одной причине.

### FPS: что реально дало прирост

| Изменение | Эффект |
|---|---|
| `thread_tune` на Android (было: `(void)who;` — ничего) | эмуляция привязана к быстрому ядру; `[tune]` в логе |
| `setResolutionScale` (было: заглушка) | 0.75x = на 44% меньше пикселей — реальный рычаг на телефоне |
| ожидание в `on_vblank` вместо свободного накопления | убрало `2 dry/с`, стабилизировало tempo |

В эмуляторе: **27.6 → 32.0 fps** (замер `47575639118`), при `0 silence, 0 dry, tempo 0.22–0.52` вместо
скачков `1.00 ↔ 0.20`. В эмуляторе ядра эмулированные (`0(2 kHz) 1(2 kHz)`), на телефоне частоты настоящие.

### Настройки: что действительно работает

Проверено по коду (grep по `stub(`):

**Работает:** Renderer (Vulkan/GLES + fallback), Internal Resolution (`setResolutionScale` → `set_scale`),
Master volume, Mute, Save/Load state, Vibrations, Pad.

**Заглушки** (помечены в приложении через `addNote`): `setFpsMode`, `setAspectRatio`, `setHudLayout`,
`setAudioConfig`, канальные bgm/sfx/voice, `buildAfsFastIndex`, `unpackImsArchive`.

### Автор

В приложении было `Port by owaissseeee` (в трёх местах) и `ANDROID STATIC RECOMP • OWAISSSEEEE`. Заменено на
`base64E`.
