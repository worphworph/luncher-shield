#!/usr/bin/env bash
# This runs only on a disposable GitHub Actions Android TV emulator.
set -euo pipefail
PKG=com.luncher.launcher.shield
HOME_ACTIVITY="$PKG/com.luncher.launcher.home.HomeActivity"
CONTROL_ACTIVITY="$PKG/com.luncher.launcher.settings.SettingsActivity"
STATUS_ACTIVITY="$PKG/com.luncher.launcher.settings.DeviceStatusActivity"
OLD="$1"
NEW="$2"
BASELINE="$3"

test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 30
adb shell pm list features | grep -F 'android.software.leanback'
adb install "$OLD" | grep -F Success
# Seed a real configuration supported by the existing Control Center regression test while the old
# version is debuggable. This is synthetic emulator data, not the user's Shield.
printf '%s' '{"enabled":false,"quickActions":["DEVICE_STATUS"],"appearance":{"widthPercent":20}}' |
    adb shell "run-as $PKG sh -c 'mkdir -p no_backup; cat > no_backup/smart-home.json'"
adb shell run-as "$PKG" cat no_backup/smart-home.json | grep -F '"quickActions":["DEVICE_STATUS"]'
# Seed only synthetic preferences using the existing debug APK, then upgrade through actual signed v53.
printf '%s' '<?xml version="1.0" encoding="utf-8" standalone="yes" ?><map><string name="now_playing_enabled">true</string><string name="now_playing_x_quarters">26</string><string name="now_playing_y_quarters">30</string><string name="now_playing_scale">80</string></map>' |
    adb shell "run-as $PKG sh -c 'mkdir -p shared_prefs; cat > shared_prefs/appearance.xml'"
# Seed a lossless synthetic PNG and matching library metadata before upgrading out of debug.
adb shell cmd package query-activities --brief --components -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER > "$RUNNER_TEMP/v59-tv-apps.txt"
cat "$RUNNER_TEMP/v59-tv-apps.txt"
python3 - <<'PY'
import pathlib,os,re,hashlib,json,xml.etree.ElementTree as E,struct,zlib
d=pathlib.Path(os.environ['RUNNER_TEMP'])
w,h=1000,562
def chunk(t,b): return struct.pack('>I',len(b))+t+b+struct.pack('>I',zlib.crc32(t+b)&0xffffffff)
raw=b''.join(b'\0'+b''.join(bytes((255,45,35)) if (x//3+y//3)%2==0 else bytes((15,170,240)) for x in range(w)) for y in range(h))
png=b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',w,h,8,2,0,0,0))+chunk(b'IDAT',zlib.compress(raw,9))+chunk(b'IEND',b'')
pid=hashlib.sha256(png).hexdigest()
(d/'v59-original.png').write_bytes(png)
(d/'v59-id').write_text(pid)
(d/'v59-index.json').write_text(json.dumps({'format':1,'pictures':[{'id':pid,'name':'V59 sharp test.png','width':w,'height':h,'bytes':len(png),'added':1,'seeThrough':False}]}))
root=E.Element('map')
for pkg,activity in re.findall(r'([\w.]+)/([\w.$]+)',(d/'v59-tv-apps.txt').read_text()):
    if pkg=='com.luncher.launcher.shield': continue
    if activity.startswith('.'): activity=pkg+activity
    E.SubElement(root,'string',name=pkg+'/'+activity).text=json.dumps({'image':{'picture':pid,'fit':'FILL','position':'CENTER','backdrop':'LIGHT_GLASS','focus':'TILE'}})
assert len(root)>0, 'No TV apps to seed'
E.ElementTree(root).write(d/'v59-customizations.xml',encoding='utf-8',xml_declaration=True)
PY
PID="$(cat "$RUNNER_TEMP/v59-id")"
adb shell run-as "$PKG" mkdir -p files/pictures
adb shell "run-as $PKG sh -c 'cat > files/pictures/$PID'" < "$RUNNER_TEMP/v59-original.png"
adb shell "run-as $PKG sh -c 'cat > files/pictures/index.json'" < "$RUNNER_TEMP/v59-index.json"
adb shell "run-as $PKG sh -c 'cat > shared_prefs/app_customizations.xml'" < "$RUNNER_TEMP/v59-customizations.xml"

pkg_identity() {
    adb shell dumpsys package "$PKG" | tr -d '\r' |
        grep -E '^[ ]*(userId|firstInstallTime|dataDir)=' | sort -u
}
before="$(pkg_identity)"
test -n "$before"
adb shell dumpsys package "$PKG" | grep -F DEBUGGABLE
adb install -r "$BASELINE" | grep -F Success
test "$before" = "$(pkg_identity)"
# Let the real preceding release prepare the version-3 cache before updating.
adb shell am start -W -n "$HOME_ACTIVITY" | grep -F 'Status: ok'
sleep 8
adb shell am force-stop "$PKG"
adb install -r "$NEW" | grep -F Success
after="$(pkg_identity)"
test "$before" = "$after"
adb shell dumpsys package "$PKG" | grep -F 'versionCode=1000059'
if adb shell dumpsys package "$PKG" | grep -F DEBUGGABLE; then
    echo "ERROR: production APK is debuggable"; exit 1
fi
# Only the installed, signed release is now launched.
adb logcat -c
wait_activity() {
    local component="$1" state=''
    for n in $(seq 1 40); do
        state="$(adb shell dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' || true)"
        if grep -F "$component" <<< "$state"; then return 0; fi
        sleep 1
    done
    echo "Did not resume $component (last state: $state)"; return 1
}
dump_ui() {
    adb shell uiautomator dump /sdcard/luncher-production-smoke.xml >/dev/null
    adb shell cat /sdcard/luncher-production-smoke.xml
}
adb shell am start -W -n "$HOME_ACTIVITY" | grep -F 'Status: ok'
wait_activity "$HOME_ACTIVITY"
adb shell input keyevent KEYCODE_MENU
wait_activity "$CONTROL_ACTIVITY"
sleep 2
ui="$(dump_ui)"
grep -F 'text="Control Center"' <<< "$ui"
grep -F 'text="Device Status"' <<< "$ui"
grep -F 'text="Launcher setup"' <<< "$ui"
if grep -F 'text="System Settings"' <<< "$ui"; then
    echo "Unexpected default action: saved quick-action selection did not survive upgrade"; exit 1
fi
# The single saved quick action must be reachable with D-pad; never click a different action.
focused_status() {
    python3 -c 'import xml.etree.ElementTree as E,sys; root=E.fromstring(sys.stdin.read()); sys.exit(not any(n.get("text")=="Device Status" and n.get("focused")=="true" for n in root.iter("node")))'
}
for n in $(seq 1 8); do
    ui="$(dump_ui)"
    if focused_status <<< "$ui"; then break; fi
    adb shell input keyevent KEYCODE_DPAD_DOWN
done
focused_status <<< "$(dump_ui)"
adb shell input keyevent KEYCODE_DPAD_CENTER
wait_activity "$STATUS_ACTIVITY"
# The Device Status screen loads asynchronously.
for n in $(seq 1 8); do
    ui="$(dump_ui)"
    if grep -F 'text="Refresh"' <<< "$ui"; then break; fi
    sleep 1
done
grep -F 'text="Refresh"' <<< "$ui"
adb shell input keyevent KEYCODE_BACK
wait_activity "$HOME_ACTIVITY"
if adb logcat -d -b crash | grep -F "Process: $PKG,"; then
    echo "Launcher crashed after the upgrade"; exit 1
fi
echo "ANDROID11_TV_PRODUCTION_SMOKE_OK: signed 1.0.52 -> 1.0.58 -> 1.0.59 update; same package UID/data/install time; non-debug; saved Control Center config, Home and Device Status reached by D-pad."
