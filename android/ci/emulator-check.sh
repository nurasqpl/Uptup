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
if [ -n "$pid" ]; then
  echo "app: running (pid $pid) after ${wait_seconds} s" | tee -a "$summary"
  status=0
else
  echo "app: not running after ${wait_seconds} s" | tee -a "$summary"
  status=1
fi

{
  echo "### Lines of the app and of the native libraries"
  echo '```'
  grep -E ' (up_android|ps2|pcsx2gs|pcsx2-console|pcsx2-gs|AndroidRuntime)[ :]|FATAL|UnsatisfiedLink' "$out/logcat.txt" | tail -n 150 || true
  echo '```'
} >> "$summary"
exit $status
