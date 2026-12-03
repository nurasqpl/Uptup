# Uptup: продолжение рекомпиляции PS2-игры

Этот репозиторий продолжает рекомпиляцию игры методом
[exoteric33/ps2-native-recomp](https://github.com/exoteric33/ps2-native-recomp):
код Emotion Engine со диска переводится в C++ (`eerecomp`), собирается нативный
`ps2run`, а недостающие участки кода находятся исследовательскими запусками
(`scripts/port.sh`) и дотранслируются. Используется исходный код этого проекта
(закреплён коммит `ebe934a866c9344eb22a70ab601a5fda29e37cfc`, 1 декабря 2026),
его `scripts/report.py`, который запускает `scripts/port.sh --native-only`,
сохраняет найденные `entries.txt`, `overlays/`, `programs/`, `vu0/`, `vu1/` и
пишет отчёт `games/<игра>/report.md`.

Полное описание исходного проекта: [docs/ps2-native-recomp.md](docs/ps2-native-recomp.md).

## Что уже настроено

- `scripts/ci/recompile.sh` — один запуск рекомпиляции локально или в CI.
- `.github/workflows/recompile.yml` — ручной workflow **Recompile PS2 game**:
  скачивает образ с Google Drive, запускает `report.py`, сохраняет состояние
  продолжения в `actions/cache` и выкладывает `ps2run`, отчёты и состояние как
  артефакты. Диск, извлечённые ELF, сгенерированный C++ и сохранения в git не
  попадают (`.gitignore` исходного проекта).
- `.github/workflows/ci.yml` — проверки исходного проекта без игрового диска.
- При необходимости workflow дополнительно кросс-собирает Windows
  `ps2run.exe` через `scripts/fetch_win_cross.sh` (llvm-mingw) и
  `cmake/win-x86_64-mingw.cmake`.

На headless-раннере графика считается программным растеризатором проекта:
`PS2_GS=cpu` (так же делают `tests/disc_boot.py` и
`tests/time_wait_drawing.cpp`). `PS2_AVX2=0` не даёт собирать код под AVX2
конкретного раннера.

## Как продолжить через GitHub Actions

1. Откройте **Actions → Recompile PS2 game → Run workflow**.
2. Укажите короткое имя игры (например, `up`), ссылку на образ Google Drive
   (по умолчанию уже стоит присланная ссылка), число кадров и раундов.
3. Для продолжения предыдущего запуска оставьте то же имя игры и не включайте
   `fresh`. Workflow найдёт последний артефакт `ps2-state-<игра>-*` (его имя
   можно указать явно в `resume_from_artifact`) и восстановит из него
   `entries.txt`, `overlays`, `programs`, `vu0`, `vu1`; дополнительно состояние
   кладётся в `actions/cache`. Артефакты `ps2-linux-<игра>-*` содержат только
   раннер и отчёты, поэтому для автоматического продолжения не выбираются.
   Если в выбранном артефакте вдруг нет `entries.txt`, состояние дополнительно
   восстанавливается из кэша. Нативный раннер, `report.md`, `explore.log` и
   снимки лежат в Linux-артефакте.
4. Локально то же самое:

   ```sh
   bash scripts/setup.sh --native-only
   bash scripts/ci/recompile.sh up /путь/к/образу.iso 3600 4 10800
   ```

   Чтобы запустить workflow из командной строки без слияния в `main`, можно
   отправить только этот файл и `README.md` в `main` через Git Data API или
   сделать pull request; в этом сеансе работа ограничена текущей веткой.

## Ограничения и честный статус

- Старый репозиторий `base64k/Jsjsnsbsjxsnnsnsjs` на момент подготовки
  возвращает 404 (возможно, он приватный или удалён), поэтому история
  предыдущего запуска отсюда недоступна. Продолжение начнётся с чистого
  `entries.txt`; после первого запуска состояние будет накапливаться.
- Google Drive в этой песочнице недоступен по сети, поэтому скачивание и сам
  прогон игры проверяются уже на раннере GitHub Actions. Ссылка должна быть
  открыта для чтения по ссылке, иначе `gdown` получит HTML-страницу входа.
  Ссылка `1LIzZFzNoXUteK5fnJLT1P6vGoIxg1fDA` проверена 2 декабря 2026: это
  `Disney-Pixar Up (USA) (En,Fr).iso` внутри ZIP (`SLUS_218.64`). Предыдущая
  ссылка вела на Windows-версию TMNT и не годится. Workflow умеет определять
  контейнер по сигнатуре, даже если имя файла на Drive содержит кавычки или
  не имеет расширения.
- Первый полный прогон Up (run `46952698084`) сошёлся за 79 раундов: игра
  прошла 3600 кадров, картинка меняется. Прогон с 4 раундами (run
  `46943289721`) остановился раньше, чем translation сошлась, поэтому для
  Up использовано `rounds=200`: цикл сам останавливается, когда раунд не
  находит новых точек входа, а после первого раунда каждый занимает секунды.
- Сборка на GitHub-hosted runner ограничена временем одного job. При
  `timeout_minutes=300` job останавливается раньше лимита 355 минут, но
  `report.py` пишет отчёт даже при тайм-ауте, а состояние сохраняется.
- Автоматического доступа к старому репозиторию нет: первый запуск создаёт
  состояние заново. Если у вас есть старый `entries.txt`, положите его в
  `games/<имя>/entries.txt` до запуска (или в восстановленный артефакт) — так
  удастся продолжить с уже найденных точек входа.

## Android

`android/` is a Gradle project for an arm64 Android app that runs a recompiled game with its software picture (`PS2_GS=cpu`).
`scripts/android.sh <game>` builds the APK (it needs the Android NDK, JDK 17 and Gradle); the recompile workflow builds it when
`build_android` is set. The disc image and the game folder are copied to the phone, not packed into the APK: see `android/README.md`.
