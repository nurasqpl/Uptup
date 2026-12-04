#!/usr/bin/env bash
# Runs in the Android emulator started by .github/workflows/android-emulator.yml (after it has booted).
# 1. installs the APK, 2. puts the Up disc into the app's own folder (the debug APK allows run-as), so the app starts with a
# ready cache and the disc is opened by the app itself on PLAY (the path of the fix in NativeBridge.openDiscFromFd),
# 3. starts the app, taps PLAY, waits, and writes the report: the process, the screen text, the app's and the GS's log lines.
# The report goes to the annotations of the run (the artifact cannot be fetched from outside GitHub).
set -uo pipefail

pkg=org.ps2recomp.upandroid
apk_dir=${APK_DIR:?APK_DIR must hold the downloaded artifact}
out=${OUT_DIR:-emulator-out}
disc_dir=${DISC_DIR:-}
disc_iso=${DISC_ISO:-}
wait_seconds=${WAIT_SECONDS:-150}
mkdir -p "$out"
report="$out/report.txt"
summary="${GITHUB_STEP_SUMMARY:-/dev/null}"
: > "$report"
say() { echo "$*" | tee -a "$report"; }

apk=$(find "$apk_dir" -name '*.apk' | head -n 1)
[ -n "$apk" ] || { say "no APK in $apk_dir"; exit 1; }
say "APK: $(basename "$apk") ($(stat -c %s "$apk") bytes)"

adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 2; done
say "emulator: $(adb shell getprop ro.product.cpu.abilist | tr -d '\r'), android $(adb shell getprop ro.build.version.release | tr -d '\r')"

install_out=$(adb install -r -t "$apk" 2>&1)
say "install: $(echo "$install_out" | tail -n 1)"
case "$install_out" in *Success*) ;; *) adb logcat -d -v time > "$out/logcat.txt"; exit 1 ;; esac

if [ -n "$disc_dir" ] && [ -f "$disc_dir/SLUS_218.64" ] && [ -f "$disc_iso" ]; then
  # the app's folders exist after a first start
  adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1
  sleep 10
  adb shell am force-stop "$pkg"
  adb push "$disc_dir/SLUS_218.64" "$disc_dir/SYSTEM.CNF" /data/local/tmp/ > /dev/null
  adb push "$disc_iso" /data/local/tmp/disc.iso > /dev/null
  cat > "$out/setup.sh" <<SETUP
set -e
cd /data/data/$pkg/files
mkdir -p godhand_cache
cp /data/local/tmp/SLUS_218.64 /data/local/tmp/SYSTEM.CNF godhand_cache/
cp /data/local/tmp/disc.iso disc.iso
printf 'SLUS_218.64\ncdrom0:\\SLUS_218.64;1\n' > godhand_cache/boot.txt
echo 'verified:SLUS_218.64' > godhand_cache/.cache_verified_v2
printf 'file:///data/data/$pkg/files/disc.iso' > godhand_cache/disc_uri.txt
SETUP
  adb push "$out/setup.sh" /data/local/tmp/ > /dev/null
  setup_out=$(adb shell run-as "$pkg" sh /data/local/tmp/setup.sh 2>&1)
  say "disc in the app folder: ${setup_out:-ok}"
  adb shell rm -f /data/local/tmp/disc.iso /data/local/tmp/SLUS_218.64 /data/local/tmp/SYSTEM.CNF
else
  say "no disc given: the app shows the disc dialog"
fi

adb logcat -c
adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1
sleep 20

# PLAY: found in the view tree by its text, tapped at its centre
tap_play() {
  adb shell uiautomator dump /sdcard/window.xml > /dev/null 2>&1
  adb pull /sdcard/window.xml "$out/window.xml" > /dev/null 2>&1
  python3 - "$out/window.xml" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for node in re.findall(r"<node [^>]*>", xml):
    if 'text="P L A Y"' in node:
        m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            break
PY
}
if [ -n "$disc_dir" ]; then
  xy=$(tap_play)
  if [ -n "$xy" ]; then adb shell input tap $xy; say "tapped PLAY at $xy"; else say "PLAY not found on the screen"; fi
fi
sleep "$wait_seconds"

pid=$(adb shell pidof "$pkg" 2>/dev/null | tr -d '\r')
adb logcat -d -v time > "$out/logcat.txt"
focus=$(adb shell dumpsys activity activities 2>/dev/null | tr -d '\r' | grep -m1 -E 'mResumedActivity|topResumedActivity' | sed 's/.*ActivityRecord{[^ ]* [^ ]* //' | cut -c1-120)
adb shell uiautomator dump /sdcard/window.xml > /dev/null 2>&1
adb pull /sdcard/window.xml "$out/window_end.xml" > /dev/null 2>&1
texts=$(grep -o 'text="[^"]\+"' "$out/window_end.xml" 2>/dev/null | sed 's/^text="//; s/"$//' | head -n 20 | tr '\n' '|')

if [ -n "$pid" ]; then say "app: running (pid $pid) after ${wait_seconds} s"; status=0; else say "app: NOT running after ${wait_seconds} s"; status=1; fi
say "focus: $focus"
say "screen texts: ${texts:-none (a game screen has no texts)}"
say "log (app, GS, native):"
grep -E ' (up_android|ps2|pcsx2gs|pcsx2-console|AndroidRuntime)[ :]|FATAL|UnsatisfiedLink' "$out/logcat.txt" | tail -n 60 | cut -c1-200 >> "$report"

# the report as annotations: GitHub keeps only some of them, so the most important lines are first
escape() { sed -e 's/%/%25/g' -e 's/\r/%0D/g' | sed -e ':a' -e 'N' -e '$!ba' -e 's/\n/%0A/g'; }
head -c 12000 "$report" > "$out/report.cut"
split -C 2800 "$out/report.cut" "$out/part."
for part in "$out"/part.*; do echo "::notice title=emulator report::$(escape < "$part")"; done
cat "$report" >> "$summary"
exit $status
