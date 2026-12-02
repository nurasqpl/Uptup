#!/usr/bin/env bash
# One recompilation run, the same one a PC does with scripts/port.sh, prepared for a CI runner.
#
#   scripts/ci/recompile.sh <game name> <disc image> [frames] [rounds] [timeout seconds] [extra report.py options...]
#
# It uses the project's own report.py, which runs port.sh (disc -> ELF -> C++ -> native runner),
# explores the game headlessly and writes games/<name>/report.md. Nothing from the disc is
# copied into git: the image, the extracted files, the generated C++ and the runner stay in
# git-ignored folders. On a headless CI runner the graphics chip uses the project's software
# renderer (PS2_GS=cpu), the same switch the project's own disc-free tests use.
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"

if [ $# -lt 2 ]; then
  echo "usage: $0 <game name> <disc image> [frames] [rounds] [timeout seconds] [report.py options...]" >&2
  exit 2
fi
name=$1
image=$2
frames=${3:-3600}
rounds=${4:-4}
timeout_seconds=${5:-10800}
if [ $# -gt 5 ]; then shift 5; else shift $#; fi

case "$name" in
  ''|.*|*[!A-Za-z0-9._-]*) echo "game name '$name': use letters, digits, . _ and - only, not starting with a dot" >&2; exit 2 ;;
esac
[ -f "$image" ] || { echo "disc image not found: $image" >&2; exit 2; }

# A GitHub-hosted runner has no display and no GPU. PS2_GS=cpu is the runtime's software
# rasteriser (tests/disc_boot.py and tests/time_wait_drawing.cpp use it for the same reason).
export PS2_GS="${PS2_GS:-cpu}"
export PS2_AVX2="${PS2_AVX2:-0}"
export PS2_JOBS="${PS2_JOBS:-2}"
export PS2_GPU_LOW_POWER=1

echo "[ci] game=$name image=$(basename "$image") frames=$frames rounds=$rounds timeout=${timeout_seconds}s"
echo "[ci] PS2_GS=$PS2_GS PS2_AVX2=$PS2_AVX2 PS2_JOBS=$PS2_JOBS"

python3 -X utf8 scripts/report.py "$name" "$image" \
  --frames "$frames" --rounds "$rounds" --timeout "$timeout_seconds" --jobs "$PS2_JOBS" \
  --label "GitHub Actions" "$@"
