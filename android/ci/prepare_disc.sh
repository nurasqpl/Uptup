#!/usr/bin/env bash
# Downloads the Up disc image for the emulator check and takes SYSTEM.CNF and BOOT2 out of it (extract_boot.py).
# Usage: prepare_disc.sh <out folder>. Env: DRIVE_URL. Writes <out>/status.txt: "ready" or the reason it is not.
# A failure does not stop the job: the emulator check then runs without a disc, and the reason goes to its report.
set -uo pipefail
out=${1:?out folder}
mkdir -p "$out"
status="$out/status.txt"
venv="${RUNNER_TEMP:-/tmp}/gdown-venv"
fail() { echo "disc: $*" > "$status"; echo "::notice title=disc::$*"; exit 0; }
# the last line of a log that says something (gdown and pip end with a link line)
reason() { grep -v -E '^[[:space:]]*$|To report issues' "$1" 2>/dev/null | tail -n 1 | cut -c1-200; }

python3 -m venv "$venv" > "$out/venv.log" 2>&1 || fail "venv: $(reason "$out/venv.log")"
"$venv/bin/pip" install --quiet 'gdown==6.5.2' pycdlib > "$out/pip.log" 2>&1 || fail "pip: $(reason "$out/pip.log")"
"$venv/bin/python" -m gdown "$DRIVE_URL" -O "$out/disc.iso" > "$out/gdown.log" 2>&1 || fail "gdown: $(reason "$out/gdown.log")"
[ -s "$out/disc.iso" ] || fail "gdown: empty file"
case "$(head -c 15 "$out/disc.iso" | tr -d '\0')" in *'<!DOCTYPE'*|*'<html'*|*'<HTML'*) fail "Google Drive sent an HTML page: the link must be shared as 'anyone with the link'"; esac
size=$(stat -c %s "$out/disc.iso")
# the md5 of the download: compared with the one Drive lists for the file (a different one means a different file)
fingerprint="$size bytes, md5 $(md5sum "$out/disc.iso" | cut -c1-32)"
echo "downloaded: $fingerprint" >> "$out/venv.log"
"$venv/bin/python" android/ci/extract_boot.py "$out/disc.iso" "$out" > "$out/extract.log" 2>&1 || fail "extract ($fingerprint): $(reason "$out/extract.log")"
[ -s "$out/SLUS_218.64" ] && [ -s "$out/SYSTEM.CNF" ] || fail "extract: no BOOT2 file or SYSTEM.CNF"
echo "ready: disc $fingerprint, $(cat "$out/SYSTEM.CNF" | tr -d '\r' | grep -m1 BOOT2)" > "$status"
echo "::notice title=disc::$(cat "$status")"
