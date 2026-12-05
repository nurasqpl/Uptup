#!/usr/bin/env bash
# Runs in the Android emulator started by .github/workflows/android-emulator.yml (after it has booted).
# 1. installs the APK, 2. puts the Up disc and its cache into the app's folder as root (adb root, google_apis image):
# the app then finds the cache and opens the disc itself on PLAY (openDiscForGame), as it does on a phone,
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
status=1

# the report as annotations: GitHub keeps only some of them, so the most important lines are first. On every exit (also when
# the install or the start fails), so the reason is in the run's annotations.
escape() { sed -e 's/%/%25/g' -e 's/\r/%0D/g' | sed -e ':a' -e 'N' -e '$!ba' -e 's/\n/%0A/g'; }
finish() {
  head -c 27000 "$report" > "$out/report.cut"
  split -C 2800 "$out/report.cut" "$out/part."
  for part in "$out"/part.*; do echo "::notice title=emulator report::$(escape < "$part")"; done
  cat "$report" >> "$summary"
}
trap finish EXIT

apk=$(find "$apk_dir" -name '*.apk' | head -n 1)
[ -n "$apk" ] || { say "no APK in $apk_dir"; exit 1; }
say "APK: $(basename "$apk") ($(stat -c %s "$apk") bytes)"
# the signing key: a phone updates an installed app only with an APK signed by the same key (android/signing/upandroid.p12)
# (apksigner from the SDK: the APK is signed with the v2 scheme, which only apksigner reads)
apksigner=$(find "${ANDROID_HOME:-/usr/local/lib/android/sdk}/build-tools" -name apksigner 2>/dev/null | sort | tail -n 1)
cert=""
[ -n "$apksigner" ] && cert=$("$apksigner" verify --print-certs "$apk" 2>/dev/null | grep -m1 'SHA-256')
say "signed with: ${cert:-unknown (no apksigner, or the signature did not verify)}"

adb wait-for-device
until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 2; done
say "emulator: $(adb shell getprop ro.product.cpu.abilist | tr -d '\r'), android $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"

install_out=$(adb install -r -t "$apk" 2>&1)
say "install: $(echo "$install_out" | tail -n 1)"
case "$install_out" in *Success*) ;; *)
  say "install output: $(echo "$install_out" | tr -d '\r' | head -c 600)"
  adb logcat -d -v time > "$out/logcat.txt"
  exit 1 ;;
esac

# What the APK's native library holds. The AOT translation of the game has register_generated_code (strong); the live
# translation (runtime/src/ee_live) exports ps2_ee_live_init instead; the weak default of up_android.cpp is the one that
# says "no generated code". Read from the dynamic symbols, which the stripped library keeps.
lib_dir="$out/apk-lib"
mkdir -p "$lib_dir"
unzip -q -o "$apk" 'lib/arm64-v8a/libup_android.so' -d "$lib_dir" 2> /dev/null || true
so="$lib_dir/lib/arm64-v8a/libup_android.so"
if [ -f "$so" ]; then
  syms=$(readelf --dyn-syms -W "$so" 2> /dev/null)
  # the load alignment (16 KB pages need 0x4000) and the libraries the phone must provide
  say "  LOAD alignment: $(readelf -lW "$so" 2> /dev/null | awk '/LOAD/ {print $NF}' | sort -u | tr '\n' ' ')"
  say "  needed libraries: $(readelf -dW "$so" 2> /dev/null | awk '/NEEDED/ {gsub(/[][]/, "", $NF); printf "%s ", $NF}')"
  say "libup_android.so in the APK: $(stat -c %s "$so") bytes, $(echo "$syms" | wc -l) dynamic symbols"
  # the game's code: EE units (unit_XXXX, namespace gen), VU programs (vu1_), the runtime's (ps2::); the mangled names keep these words
  say "  EE unit names: $(echo "$syms" | grep -c -E 'unit_[0-9A-F]{4}')  VU program names: $(echo "$syms" | grep -c -E 'vu1_')  namespace gen: $(echo "$syms" | grep -c '3gen')  runtime ps2: $(echo "$syms" | grep -c '_ZN3ps2')"
  # both spellings: the C name (the weak default of up_android.cpp) and the C++ one (_Z23register_generated_codev, the generated table)
  for name in register_generated_code _Z23register_generated_codev register_generated_vu _Z21register_generated_vuv ps2_ee_live_init; do
    line=$(echo "$syms" | grep -E " $name\$" | awk '{print $3, $4, $5}' | head -n 1)
    say "  $name: ${line:-absent}"
  done
else
  say "no libup_android.so in the APK"
fi

disc_status=$(cat "$disc_dir/status.txt" 2>/dev/null || echo "disc: no folder")
say "$disc_status"
# an archive holds the ISO: the app gets the ISO (extract_boot.py wrote it as inner.iso)
[ -f "$disc_dir/inner.iso" ] && disc_iso="$disc_dir/inner.iso"
if [ -f "$disc_dir/SLUS_218.64" ] && [ -f "$disc_iso" ]; then
  # The release APK is not debuggable, so run-as is closed: the image runs as root (the google_apis image allows adb root).
  # The app's files go in as the file-owner uid of the app folder. The app then finds the cache and the disc as on a real phone.
  adb root > /dev/null 2>&1
  adb wait-for-device
  until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do sleep 2; done
  # the app's folder exists after the first start
  adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1
  sleep 10
  adb shell am force-stop "$pkg"
  dir="/data/data/$pkg/files"
  adb push "$disc_iso" "$dir/disc.iso" > "$out/push.log" 2>&1
  adb push "$disc_dir/SLUS_218.64" "$disc_dir/SYSTEM.CNF" /data/local/tmp/ >> "$out/push.log" 2>&1
  # the device script: the cache files, boot.txt (the first line is the boot file name), the disc URI, the owner of the folder
  cat > "$out/setup-cache.sh" <<SETUP
set -e
dir=/data/data/$pkg/files
uid=\$(stat -c %u /data/data/$pkg)
mkdir -p \$dir/godhand_cache
cp /data/local/tmp/SLUS_218.64 /data/local/tmp/SYSTEM.CNF \$dir/godhand_cache/
echo SLUS_218.64 > \$dir/godhand_cache/boot.txt
echo verified:SLUS_218.64 > \$dir/godhand_cache/.cache_verified_v2
printf 'file://%s' \$dir/disc.iso > \$dir/godhand_cache/disc_uri.txt
chown -R \$uid:\$uid \$dir
rm -f /data/local/tmp/SLUS_218.64 /data/local/tmp/SYSTEM.CNF
echo cache-ok uid=\$uid
SETUP
  adb push "$out/setup-cache.sh" /data/local/tmp/ > /dev/null 2>&1
  setup_out=$(adb shell sh /data/local/tmp/setup-cache.sh 2>&1 | tr -d '\r' | tail -n 3)
  say "cache in the app folder: ${setup_out:-no output}"
else
  say "no disc: the app shows the disc dialog"
fi

# Android 12+ shows a one-time "Viewing full screen" panel over a full-screen app, and its "Got it" button covers the
# app's own controls: the emulator image asks again on every boot unless the device says otherwise.
adb shell settings put secure immersive_mode_confirmations confirmed > /dev/null 2>&1

# The GS renderer the app asks for (SettingsRepository.rendererIdx: 0 Vulkan, 1 OpenGL ES, 2 Auto), RENDERER=vulkan|opengl.
# Written with a small Android program (the preferences file's XML cannot be written from the shell as the app's uid), and
# written after the first start, which creates the app's data folder.
case "${RENDERER:-vulkan}" in
  opengl|gles) renderer_idx=1 ;;
  auto) renderer_idx=2 ;;
  *) renderer_idx=0 ;;
esac
say "renderer the app is asked for: ${RENDERER:-vulkan} (renderer_idx_v4=$renderer_idx)"

# The preference file, written for the app: godhand_settings.xml holds renderer_idx_v4 (0 Vulkan, 1 OpenGL ES, 2 Auto).
# The file is written whole (the app's other settings then take their defaults, which makes the run repeatable) and given
# back to the app's uid, or the app cannot read it.
# The test is on the device, not on the runner: /data/data/<pkg> exists there, never here.
if adb shell "[ -d /data/data/$pkg ]" 2>/dev/null; then
  adb shell am force-stop "$pkg" > /dev/null 2>&1
  cat > "$out/set-pref.sh" <<PREF
set -e
dir=/data/data/$pkg/shared_prefs
mkdir -p \$dir
cat > \$dir/godhand_settings.xml <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <int name="renderer_idx_v4" value="$renderer_idx" />
</map>
XML
uid=\$(stat -c %u /data/data/$pkg)
chown -R \$uid:\$uid \$dir
echo "renderer_idx_v4=$renderer_idx, owner \$uid"
PREF
  adb push "$out/set-pref.sh" /data/local/tmp/ > /dev/null 2>&1
  pref_out=$(adb shell sh /data/local/tmp/set-pref.sh 2>&1 | tr -d '\r' | tail -n 2)
  say "renderer preference: ${pref_out:-not written}"
else
  say "renderer preference: not written (/data/data/$pkg is missing: the app never started)"
fi
# What the app will actually read, as the app's uid would see it (empty when the file is not there).
say "the app's preferences on the device: $(adb shell cat /data/data/$pkg/shared_prefs/godhand_settings.xml 2>/dev/null | tr -d '\r' | tr '\n' ' ' | cut -c1-160)"

adb logcat -c
adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1
sleep 20

# A view (a button) found in the view tree by its exact text, printed as the centre of its bounds.
find_text() {
  adb shell uiautomator dump /sdcard/window.xml > /dev/null 2>&1
  adb pull /sdcard/window.xml "$out/window.xml" > /dev/null 2>&1
  python3 - "$out/window.xml" "$1" <<'PY'
import re, sys
xml = open(sys.argv[1], encoding="utf-8", errors="replace").read()
for node in re.findall(r"<node [^>]*>", xml):
    if f'text="{sys.argv[2]}"' in node:
        m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            break
PY
}
if [ -n "$disc_dir" ]; then
  xy=""
  for attempt in 1 2 3 4; do
    # the full-screen notice, if the setting above did not stop it
    got=$(find_text "Got it")
    if [ -n "$got" ]; then adb shell input tap $got; say "dismissed the full-screen notice at $got"; sleep 3; fi
    xy=$(find_text "P L A Y")
    [ -n "$xy" ] && break
    sleep 5
  done
  if [ -n "$xy" ]; then
    adb shell input tap $xy
    say "tapped PLAY at $xy"
  else
    # no tap means nothing about the game is checked: the run must not pass on the app being listed
    say "PLAY not found on the screen (attempt $attempt)"
    status=1
  fi
fi
sleep "$wait_seconds"

pid=$(adb shell pidof "$pkg" 2>/dev/null | tr -d '\r')
adb logcat -d -v time > "$out/logcat.txt"
focus=$(adb shell dumpsys activity activities 2>/dev/null | tr -d '\r' | grep -m1 -E 'mResumedActivity|topResumedActivity' | sed 's/.*ActivityRecord{[^ ]* [^ ]* //' | cut -c1-120)
adb shell uiautomator dump /sdcard/window.xml > /dev/null 2>&1
adb pull /sdcard/window.xml "$out/window_end.xml" > /dev/null 2>&1
texts=$(grep -o 'text="[^"]\+"' "$out/window_end.xml" 2>/dev/null | sed 's/^text="//; s/"$//' | head -n 20 | tr '\n' '|')

# say() writes the report (which the annotations cut) and the summary step's file, which is complete: the line that
# decides a run belongs in both, so it must be said once and read from the summary.
if [ -n "$pid" ]; then say "app: running (pid $pid) after ${wait_seconds} s"; status=0; else say "app: NOT running after ${wait_seconds} s"; status=1; fi
say "checked APK: $(basename "$apk") ($(stat -c %s "$apk") bytes)"
say "renderer asked for / opened: ${RENDERER:-vulkan} / $(grep -h -o 'the GS draws with [A-Za-z]*' "$out/logcat.txt" | tail -n 1)"
say "the game: $(grep -h -o '\[fps\].*' "$out/logcat.txt" | tail -n 1)"
say "the sound: $(grep -h -o '\[spu2\].*' "$out/logcat.txt" | tail -n 1)"
say "the cores: $(grep -h -o '\[tune\].*' "$out/logcat.txt" | tail -n 1)"
# A native crash (the game runs in the app's process, so a crash kills it even when the app is listed again later): the
# fatal-signal line, and the tombstone's backtrace (the device's copy of the stripped library keeps the dynamic symbols).
crash=$(grep -m1 -E 'Fatal signal|F/DEBUG.*signal [0-9]+' "$out/logcat.txt" | cut -c1-240)
if [ -n "$crash" ]; then
  status=1
  say "GAME CRASHED: $crash"
  tomb=$(adb shell 'ls -t /data/tombstones 2>/dev/null | head -n 1' | tr -d '\r')
  if [ -n "$tomb" ]; then
    adb shell cat "/data/tombstones/$tomb" 2>/dev/null | tr -d '\r' > "$out/tombstone.txt"
    say "tombstone $tomb: the crashed thread and its backtrace:"
    grep -E 'name: |signal [0-9]+|#[0-9][0-9] pc |Abort message' "$out/tombstone.txt" | head -n 30 | cut -c1-240 >> "$report"
    # the crashed thread's registers and the memory mapping of its pc (anonymous code is a JIT, e.g. the SwiftShader shaders)
    awk '/name: ps2 gpu/ { f = 1; next } f && /^pid: / { exit } f' "$out/tombstone.txt" | grep -E '^ +x[0-9]+ |^ +sp |^ +pc |fault|#0' | head -n 20 | cut -c1-200 >> "$report"
    pcmap=$(grep -m1 -o 'anonymous:[0-9a-f]*' "$out/tombstone.txt" | cut -d: -f2)
    [ -n "$pcmap" ] && grep -E "^ *$pcmap-" "$out/tombstone.txt" | head -n 2 | cut -c1-200 >> "$report"
  else
    say "no tombstone in /data/tombstones"
  fi
fi
say "focus: $focus"
say "screen texts: ${texts:-none (a game screen has no texts)}"
# the screen: the share of black pixels of a raw screenshot (its header is the width and the height, then RGBA pixels)
adb exec-out screencap > "$out/screen.raw" 2>/dev/null
python3 - "$out/screen.raw" >> "$report" 2>&1 <<'PY' || echo "screen: could not be read"
import struct, sys
data = open(sys.argv[1], "rb").read()
if len(data) < 12:
    print("screen: no data")
    sys.exit()
w, h = struct.unpack("<II", data[:8])
offset = len(data) - w * h * 4  # the header size differs between Android versions
if offset < 0 or offset > 64:
    print(f"screen: {len(data)} bytes, not {w}x{h} RGBA")
    sys.exit()
px = memoryview(data)[offset:]
step = 13
black = total = 0
colors = set()
for i in range(0, w * h, step):
    r, g, b = px[4 * i], px[4 * i + 1], px[4 * i + 2]
    total += 1
    if r < 10 and g < 10 and b < 10:
        black += 1
    if len(colors) < 4000:
        colors.add((r >> 3, g >> 3, b >> 3))
print(f"screen {w}x{h}: {100 * black // total}% black pixels, {len(colors)} colours (sampled)")
PY
# The arm64 -> x86_64 translator of the emulator, when it gives up on an instruction (the app is fine; the image's
# translator is old): "Undefined instruction 0x..", then SIGILL in libndk_translation.so. Worth its own line.
say "translator lines: $(grep -c -E 'ndk_translation|Undefined instruction' "$out/logcat.txt")"
# Which renderer the app asked for, and which one the GS actually opened (a Vulkan device that cannot be made falls back to GLES).
say "renderer: app says '$(grep -h -o 'renderer from the app: [A-Za-z ]*' "$out/logcat.txt" | tail -n 1)', GS opened '$(grep -h -o 'the GS draws with [A-Za-z]*' "$out/logcat.txt" | tail -n 1)'"
say "the app's runtime lines: $(grep -c -E '\[(gs|boot|window|run|ee|vu|fps|spu2|audio)\]' "$out/logcat.txt")"
# the first of them, by name: when the game starts, these say which renderer and which boot file; when it does not,
# they are the last thing the app said before it went quiet. 10 lines: the report is cut at 27000 characters, and a
# longer dump pushed the boot and renderer lines out of it.
say "the app's own lines (up_android/pcsx2gs/ps2, first 10):"
grep -h -E " (I|W|E|D)/(up_android|pcsx2gs|ps2|pcsx2|GodHandGS|NDK_LOG) *\(" "$out/logcat.txt" | head -n 10 | cut -c1-200 >> "$report"
say "the game's progress (the last [fps] lines: frames drawn, and 'stopped: <reason>' when it stopped):"
grep -h -E "\[fps\]|the game stopped|frames drawn" "$out/logcat.txt" | tail -n 8 | cut -c1-220 >> "$report"
say "log (app's process $pid, and the native tags):"
grep -E "up_android|pcsx2|AndroidRuntime|FATAL|UnsatisfiedLink|SIG[A-Z]+|ndk_translation|Undefined instruction|\[(boot|window|gs|fps|run|ee|vu|spu2|audio|tune)|error|fail" "$out/logcat.txt" | grep -v -E 'fileio|iop-tty' | tail -n 60 | cut -c1-200 >> "$report"
# The GS's own messages (PCSX2 Console on Android goes to the NDK_LOG tag, not to a host callback): the lines from the first
# window request on, and the error/Vulkan ones from the whole log.
say "GS messages (NDK_LOG) from the first window request on:"
awk '/AcquireRenderWindow|NDK_LOG/ { if (/AcquireRenderWindow/) f = 1; if (f && /NDK_LOG|pcsx2gs/) { print; n++ } } n >= 70 { exit }' "$out/logcat.txt" | cut -c1-220 >> "$report"
say "GS errors and Vulkan lines (NDK_LOG):"
grep 'NDK_LOG' "$out/logcat.txt" | grep -i -E 'error|fail|vulkan|vk|device|surface|adapter|gpu|driver|swap|extension|warn' | tail -n 60 | cut -c1-220 >> "$report"
say "log, the last lines of any tag:"
tail -n 12 "$out/logcat.txt" | cut -c1-180 >> "$report"

exit $status
