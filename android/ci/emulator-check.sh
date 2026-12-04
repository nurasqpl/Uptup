#!/usr/bin/env bash
# Runs inside the Android emulator started by .github/workflows/android-emulator.yml (after the emulator booted).
# Installs the APK of the newest recompile run, starts the app, waits, and writes the logcat of the app to a file.
# A pass is: the APK installs, the app starts and is still alive after the wait. The log decides the rest.
set -uo pipefail

pkg=org.ps2recomp.upandroid
apk_dir=${APK_DIR:?APK_DIR must hold the downloaded artifact}
out=${OUT_DIR:-emulator-out}
wait_seconds=${WAIT_SECONDS:-90}
mkdir -p "$out"
summary="${GITHUB_STEP_SUMMARY:-/dev/null}"

apk=$(find "$apk_dir" -name '*.apk' | head -n 1)
if [ -z "$apk" ]; then
  echo "no APK in $apk_dir" | tee -a "$summary"
  exit 1
fi
echo "APK: $apk ($(stat -c %s "$apk") bytes)" | tee -a "$summary"

adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 2; done
echo "emulator: $(adb shell getprop ro.product.cpu.abilist | tr -d '\r') android $(adb shell getprop ro.build.version.release | tr -d '\r')" | tee -a "$summary"

install_out=$(adb install -r -t "$apk" 2>&1)
echo "install: $install_out" | tee -a "$summary"
case "$install_out" in *Success*) ;; *) echo "install failed" | tee -a "$summary"; adb logcat -d -v time > "$out/logcat.txt"; exit 1 ;; esac

adb logcat -c
adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1
sleep "$wait_seconds"

pid=$(adb shell pidof "$pkg" 2>/dev/null | tr -d '\r')
adb logcat -d -v time > "$out/logcat.txt"
focus=$(adb shell dumpsys activity activities 2>/dev/null | tr -d '\r' | grep -m1 -E 'mResumedActivity|topResumedActivity' | cut -c1-200)
# The screen as text (the view tree): a black game screen shows no texts, a dialog shows its texts.
adb shell uiautomator dump /sdcard/window.xml > /dev/null 2>&1
adb pull /sdcard/window.xml "$out/window.xml" > /dev/null 2>&1
texts=$(grep -o 'text="[^"]\+"' "$out/window.xml" 2>/dev/null | sed 's/^text="//; s/"$//' | head -n 25 | tr '\n' '|')

if [ -n "$pid" ]; then
  line="app: running (pid $pid) after ${wait_seconds} s"
  status=0
else
  line="app: not running after ${wait_seconds} s"
  status=1
fi
lines=$(grep -E ' (up_android|ps2|pcsx2gs|pcsx2-console|AndroidRuntime)[ :]|FATAL|UnsatisfiedLink' "$out/logcat.txt" | tail -n 40 | cut -c1-220)

report="$out/report.txt"
{
  echo "$line"
  echo "focus: $focus"
  echo "screen texts: $texts"
  echo "$lines"
} > "$report"
cat "$report"

# The annotations of the run hold the report (the logs cannot be fetched from outside GitHub; the annotations can).
# Each message is cut to about 3000 characters: GitHub keeps only some of them, so the important lines come first.
escape() { sed -e 's/%/%25/g' -e 's/\r/%0D/g' | sed -e ':a' -e 'N' -e '$!ba' -e 's/\n/%0A/g'; }
head -c 9000 "$report" | split -C 2800 - "$out/part."
for part in "$out"/part.*; do echo "::notice title=emulator report::$(escape < "$part")"; done
exit $status
