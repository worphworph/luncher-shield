#!/usr/bin/env bash
# Disposable Android 11 emulator only. Actual production UI, no test hooks.
set -euo pipefail
KEY=KEYCODE_DPAD
dump_ui(){
 adb shell uiautomator dump /sdcard/v59-banner.xml >/dev/null
 adb shell cat /sdcard/v59-banner.xml
}
focused_text(){
 python3 -c 'import xml.etree.ElementTree as E,sys; r=E.fromstring(sys.stdin.read()); ns=[n for n in r.iter("node") if n.get("focused")=="true"]; sys.exit(not any(any(sys.argv[1] in c.get("text","") or sys.argv[1] in c.get("content-desc","") for c in n.iter("node")) for n in ns))' "$1"
}
# Focus a seeded installed app and open its genuine long-OK context menu.
for n in $(seq 1 4); do
 ui="$(dump_ui)"
 if focused_text "Google Play Store" <<< "$ui" || focused_text "Settings" <<< "$ui"; then break; fi
 adb shell input keyevent KEYCODE_DPAD_DOWN
done
adb shell input keyevent --longpress KEYCODE_DPAD_CENTER
for n in $(seq 1 14); do
 ui="$(dump_ui)"
 if focused_text "Tile banner" <<< "$ui"; then break; fi
 adb shell input keyevent KEYCODE_DPAD_DOWN
done
focused_text "Tile banner" <<< "$(dump_ui)"
adb shell input keyevent KEYCODE_DPAD_CENTER
for n in $(seq 1 12); do
 ui="$(dump_ui)"
 if grep -F 'V59 sharp test.png' <<< "$ui" && grep -F 'Optimized:' <<< "$ui"; then break; fi
 sleep 1
done
grep -F 'V59 sharp test.png' <<< "$ui"
grep -F 'Optimized:' <<< "$ui"
python3 -c 'import xml.etree.ElementTree as E,sys,re; r=E.fromstring(sys.stdin.read()); texts=[n.get("text","") for n in r.iter("node")]; res=next(t for t in texts if "Optimized:" in t); print("V59_REAL_TILE_BANNER",res); m=re.search(r"Optimized: (\d+) × (\d+)",res); assert m and int(m[1])>0 and int(m[2])>0' <<< "$ui"
adb exec-out screencap -p > "$RUNNER_TEMP/v59-banner-editor.png"
adb shell input keyevent KEYCODE_BACK
# Settings uses the same production coordinator during an explicit Rebuild all tile banners.
echo V59_TILE_BANNER_ENTRY_OK
