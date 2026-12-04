# Up (Urban Reign) на Android: что оставляем, что удаляем

Источник оболочки: `godhand-android-port` (138daa01). Нативный код God Hand не берём.
Всего нативных функций в `NativeBridge.kt`: 47. Каждая попадает ровно в одну группу ниже.

## 1. Оставляем (по вашему списку)

| Что | Функции (NativeBridge) | Где в Kotlin |
|---|---|---|
| Загрузка диска | `extractAndCacheIsoFromFd`, `setGameCacheDirectory`, `buildAfsFastIndex`*, `unpackImsArchive`* | `MainActivity.kt`, `IsoCacheProcessor.kt` |
| Пад | `updatePadState`, `getPadVibrationState` | `GameActivity.kt`, `HapticController.kt` |
| Сенсорные кнопки | без нативных вызовов; только `updatePadState` | `ui/TouchControllerOverlay.kt` (без меню, катсцен, рулетки) |
| Аудио | `setAudioMuted`, `setAudioVolume`, `setAudioConfig`, `setAudioChannelVolumes` | `SettingsRepository.kt` |
| Сохранения | `saveState`, `loadState`, `getStateInfo` | `SaveManager.kt` |
| FPS | `setFpsMode`, `setFrameskipMode` | `SettingsRepository.kt`, `ui/SettingsDialog.kt` |
| Соотношение сторон | `setAspectRatio` | `SettingsRepository.kt`, `ui/SettingsDialog.kt` |
| HUD статистики | `getPerformanceStats`, `getPerformanceThreadIds`, `getLastFrameWorkDurationNanos` | `GameActivity.kt`, `ui/TouchControllerOverlay.kt` |

\* `buildAfsFastIndex` и `unpackImsArchive` — форматы архивов God Hand (AFS/IMS). Для Up нужно проверить, есть ли такие архивы. Пока оставлены в списке, но не подтверждены.

## 2. Инфраструктура (без них не запустится)

| Функции | Зачем |
|---|---|
| `onSurfaceCreated`, `onSurfaceDestroyed` | поверхность для рисования (pcsx2gs) |
| `pollFrameState` | состояние кадра; биты меню и катсцен убираем |
| `getDeviceTier` | стартовые значения настроек по устройству |

## 3. Удаляем (только God Hand)

| Что | Функции / файлы |
|---|---|
| Читы | `setCheatBool`, `setCheatInt` |
| Рулетка | `cycleRouletteTarget`, `setRouletteTimerDouble`, `isRouletteUp` |
| Uncensor (USA) | `setUncensorPatchData`; ассет `patches/uncensor_usa.xdelta` (его в оболочку не брали) |
| Хитбоксы меню | `setHitboxOverride`, `clearHitboxOverrides` |
| Пропуск катсцен | `triggerCutsceneSkip` |
| Сенсорное меню God Hand | `setMenuTouchEnabled`, `onMenuTouchEvent`, `onMenuBackPressed`, `getMenuDebugInfo`, `getActiveMenuState`; константы `MENU_*`, `FLAG_*`; файл `ui/MenuTouchHandler.kt` |
| Ultra Potato | `setUltraPotatoMode` |

## 4. Решение (принято по вашему ответу «сам решай»)

Оставляем: масштаб разрешения, раскладку HUD, журнал пиков кадров. Они нужны для замеров FPS, а без них
нельзя проверить цель 30–60 fps. Удаляем: дамп GS-кадра и HD-текстуры из папки (не нужны для цели).

| Что | Функции | Решение |
|---|---|---|
| Масштаб разрешения | `setResolutionScale` | оставляем |
| Раскладка HUD | `setHudLayout` | оставляем |
| Журнал пиков кадров (диагностика FPS) | `setSpikeLoggingEnabled`, `isSpikeLoggingEnabled`, `getLastSpikeReport`, `getSessionSpikeLog`, `clearSessionSpikeLog` | оставляем |
| HD-текстуры из папки | `setCustomTextureDirectory` | удаляем |
| Дамп GS-кадра | `captureGsDump` | удаляем |

Итог: оставляем 30 функций (19 из раздела 1, 4 из раздела 2, 7 из раздела 4), удаляем 17 (15 из раздела 3, 2 из раздела 4). 30 + 17 = 47.
Это решение можно поменять, если вы скажете иначе.

## Проверка полноты

1 (19 функций) + 2 (4) + 3 (15) + 4 (9) = 47.

## Статус (2026-12-04, после чистки Kotlin)

Сделано (без коммита, не собрано):
- `NativeBridge.kt`: 30 `external fun` (19 из раздела 1, 4 из раздела 2, 7 из раздела 4). Удалены 17.
- `ui/MenuTouchHandler.kt`: удалён.
- `SettingsRepository.kt`: читы, хитбоксы, рулетка, меню God Hand, `ultraPotatoMode`, HD-текстуры удалены.
  Ошибочно вырезанные при первом проходе свойства восстановлены: `activeSaveStateSlot` (сохранения) и раздел управления
  (`controllerMode`, `autoHideTouchOnGamepad`, `leftStickSticky`, `rightStickSticky`, `dodgeMode`).
  `resolutionIdx` теперь 1..5 (индекс 0 = 0.5x существовал только для Potato).
- `GameActivity.kt`: меню, катсцены, HD-текстуры, uncensor, читы, рулетка, potato удалены.
  Дополнительно удалён `RootAffinityOptimizer` (вызов `su`, governor, отключение PPM, привязка потоков): его не было
  ни в списке оставляемого, ни в списке удаляемого, но по правилу «остальное удаляется» он уходит.
  `canRumble = allowRumble` (ворота меню убраны, т.к. меню в нативном слое больше нет). ADPF, вибрация, сохранения, аудио, HUD оставлены.
- `ui/SettingsDialog.kt`: вкладка «Cheats» удалена; вкладки теперь 0–4 (Graphics, Controls, Sound, Saves, Logs).
  HD-текстуры и диалог пути, Ultra Potato, переключатели меню (Direct Menu Touch, Debug Boxes), дамп GS удалены.
- `ui/TouchControllerOverlay.kt`: меню (`MenuTouchHandler`, кнопка «назад» меню), катсцены (удержание для пропуска),
  редактор хитбоксов (`populateMenuDebugBoxes`, `drawMenuDebugOverlay`, `exportAllHitboxes`, `handleHitboxEditTouch`) удалены.
  Оставлены: кнопки, стики, FPS-оверлей, редактор раскладки.
- `MainActivity.kt`: выбор папки HD-текстур и `ultraPotatoMode` удалены.
- `assets/resources/patches.zip` (PCSX2 `.pnach`, эмуляторные патчи и читы): удалён.

Проверка (только статическая):
- tree-sitter-kotlin (PyPI): 0 синтаксических ошибок во всех `.kt` (оригинал God Hand тоже 0).
- Все вызовы `NativeBridge.*` объявлены. Висящих ссылок на удалённые члены не найдено.
- Компиляция Kotlin не проверена: нет Kotlin SDK и `android.jar`.

Не сделано: CMake и JNI, `pcsx2gs`, `scripts/android.sh`. APK не собирается.

Решения и факты:
1. Раскладка сенсорных кнопок: сделано по ответу «Подключит». Позиции и размеры взяты из ARMSX2 (`touch_pad.cpp`, `TouchLayout.default()`):
   кресты, плечи, L3/R3, D-pad, Start, Select, стики 65 dp. ARMSX2 «Меню» → SETTINGS (правый верхний угол); EXIT остался на месте.
   Не сделано: форма кнопок (у ARMSX2 крест и прямоугольники, у оверлея круги), символы PlayStation (не одобрены, подписи X/O/□/△ как были).
   Сохранённые пользователем раскладки (`custom_btn_layout`) перекрывают новые значения по умолчанию; «сброс раскладки» применяет новые.
   Правый стик: радиус хита выровнен с кольцом (был 36 dp при кольце 48 dp).
2. Двойной тап «вперёд» (бег) в оверлее. Включён при `fpsIdx == 1`; раньше за ним стоял чит `cheatAlwaysRun`, который удалён (поведение по умолчанию сохранено).
3. Объявлены, но ещё не вызываются из Kotlin: `getPadVibrationState`, `getLastFrameWorkDurationNanos`, `isSpikeLoggingEnabled`, `setAudioVolume`.
   Нужны нативной стороне по утверждённому списку.
4. PCSX2-данные в `assets/resources`: проверено по исходникам `pcsx2gs` (клон `138daa01`, разреженный, `scripts/pcsx2gs_paths.txt`)
   и по нашему рантайму и JNI (поиск по именам файлов). Читает GS только `EmuFolders::Resources` в `GSDevice::ReadShaderSource`,
   т.е. шейдеры `shaders/common`, `shaders/vulkan`, `shaders/opengl`. Удалены как не читаемые (2026-12-04): `fonts/`, `icons/`,
   `fullscreenui/`, `GameIndex.yaml`, `RedumpDatabase.yaml`, BIOS datfile, `game_controller_db.txt`, `shaders/dx11/`
   (Windows-шейдеры, в Android не читаются). В `resources` осталось 20 файлов, 468 КБ (было ~10 МБ).
   Не проверено: шрифты ImGui (`ImGuiManager.cpp`) не входят в разреженный набор, поэтому если OSD потребует шрифт, его нужно вернуть.
5. Брендинг God Hand в именах (`godhand_settings`, теги логов `GodHand*`, `dialog_god_hand_bg`, `Theme.GodHandFullscreenDialog`): оставлено, переименование отдельным шагом.

## Решение по GS (2026-12-04)

Выбран `pcsx2gs` (рендерер PCSX2 из God Hand), а не наш `runtime/src/gs/gpu` (18 927 строк, на телефоне падал при создании поверхности и не проверен на Android).
Основание: `pcsx2gs` — это полный рендерер PCSX2 (Vulkan и OpenGL/EGL, HW и SW), а не собственная реализация; наш путь не доказал работоспособность на устройстве.
Факты из клона God Hand: `pcsx2gs` собирается из `thirdparty/psx2_android_ref/pcsx2/GS` (~4,4 МБ, 177 файлов) и `common` (~1,3 МБ); весь `psx2_android_ref` — 355 МБ, брать целиком нельзя.
Лицензия: PCSX2 — GPL-3. APK с `pcsx2gs` подпадает под GPL-3 (см. вопрос о лицензии).
Порядок: 1) сделано: `scripts/fetch_pcsx2gs.sh` (закреплённый коммит, 294 пути из `scripts/pcsx2gs_paths.txt`, в git не кладём); 2) не сделано: host-прослойка, переподключение GS-шва нашего рантайма к `pcsx2gs` (GIF, регистры, readback, сохранения, окно), JNI, CMake; см. `PORT_STATUS.md`.
Качество не измерено: выбор основан на чтении кода и на том, что рендерер PCSX2 — референс точности.
