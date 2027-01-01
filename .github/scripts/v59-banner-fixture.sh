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
 if focused_text "Play Store" <<< "$ui"; then break; fi
 adb shell input keyevent KEYCODE_DPAD_DOWN
done
focused_text 'Play Store' <<< "$(dump_ui)"
# The shell's --longpress synthesizes a repeat with no real wall-clock hold. AppTileView's
# OkHold uses a real delayed runnable. Inject a 650ms down/up through emulator-only UiAutomation.
HOLD="$RUNNER_TEMP/v59-hold"
mkdir -p "$HOLD/classes" "$HOLD/dex"
cat > "$HOLD/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.luncher.testhold">
  <uses-sdk android:minSdkVersion="30" android:targetSdkVersion="30"/>
  <application android:label="V59 fixture"/>
  <instrumentation android:name=".Hold" android:targetPackage="com.luncher.testhold"/>
</manifest>
XML
cat > "$HOLD/Hold.java" <<'JAVA'
package com.luncher.testhold;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.InputDevice;
public class Hold extends Instrumentation {
  @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
  @Override public void onStart() {
    UiAutomation ui = getUiAutomation();
    long down = SystemClock.uptimeMillis();
    int key = KeyEvent.KEYCODE_DPAD_CENTER;
    KeyEvent press = new KeyEvent(down, down, KeyEvent.ACTION_DOWN, key, 0, 0, -1, 0, 0, InputDevice.SOURCE_DPAD);
    boolean a = ui.injectInputEvent(press, true);
    SystemClock.sleep(700);
    KeyEvent release = new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, key, 0, 0, -1, 0, 0, InputDevice.SOURCE_DPAD);
    boolean b = ui.injectInputEvent(release, true);
    Bundle result = new Bundle(); result.putString("stream", "V59_REAL_LONG_OK " + a + " " + b + "\\n");
    finish(a && b ? -1 : 0, result);
  }
}
JAVA
TOOLS="$(dirname "$(find "$ANDROID_HOME/build-tools" -type f -name apksigner | sort -V | tail -1)")"
JAR="$(find "$ANDROID_HOME/platforms" -name android.jar | sort -V | tail -1)"
javac -source 8 -target 8 -cp "$JAR" -d "$HOLD/classes" "$HOLD/Hold.java"
"$TOOLS/d8" --lib "$JAR" --min-api 30 --output "$HOLD/dex" "$HOLD/classes/com/luncher/testhold/Hold.class"
"$TOOLS/aapt" package -f -M "$HOLD/AndroidManifest.xml" -I "$JAR" -F "$HOLD/unsigned.apk"
(cd "$HOLD/dex" && zip -q "$HOLD/unsigned.apk" classes.dex)
keytool -genkeypair -keystore "$HOLD/debug.p12" -storepass android -keypass android -alias fixture -keyalg RSA -keysize 2048 -validity 30 -dname "CN=Emulator fixture" >/dev/null 2>&1
"$TOOLS/apksigner" sign --ks "$HOLD/debug.p12" --ks-pass pass:android --out "$HOLD/hold.apk" "$HOLD/unsigned.apk"
adb install "$HOLD/hold.apk" | grep -F Success
adb shell am instrument -w com.luncher.testhold/.Hold | tee "$RUNNER_TEMP/v59-hold.log"
grep -F 'V59_REAL_LONG_OK true true' "$RUNNER_TEMP/v59-hold.log"
sleep 1
ui="$(dump_ui)"
grep -F 'Tile banner' <<< "$ui"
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
echo V59_TILE_BANNER_ENTRY_OK
# On the disposable emulator, choose the exact visible row. A focused Android ListView
# contains every row in accessibility XML, so checking its descendants is not selection.
click_exact(){
 local target="$1" coords
 coords="$(dump_ui | python3 -c 'import xml.etree.ElementTree as E,sys,re; root=E.fromstring(sys.stdin.read()); t=sys.argv[1]; n=next(n for n in root.iter("node") if n.get("text")==t or n.get("content-desc")==t); x,y,r,b=map(int,re.findall(r"[0-9]+",n.get("bounds"))); print((x+r)//2,(y+b)//2)' "$target")"
 adb shell input tap $coords
 sleep 1
 # Focusable TV controls may consume the first pointer press just to focus. Complete the
 # actual remote action with OK only when the exact same target remains focused/selected.
 if dump_ui | python3 -c 'import xml.etree.ElementTree as E,sys; root=E.fromstring(sys.stdin.read()); t=sys.argv[1]; sys.exit(not any((n.get("text")==t or n.get("content-desc")==t) and (n.get("focused")=="true" or n.get("selected")=="true") for n in root.iter("node")))' "$target"; then
   adb shell input keyevent KEYCODE_DPAD_CENTER
   sleep 1
 fi
 echo "V59_ACTIVATED $target"
}
click_exact 'Quality: Default (global)'
click_exact '50%'
grep -F 'text="Quality: 50%"' <<< "$(dump_ui)"
click_exact 'Save'
for n in $(seq 1 15); do
 ui="$(dump_ui)"
 if grep -F '/home_apps' <<< "$ui"; then break;fi
 sleep 1
done
grep -F '/home_apps' <<< "$ui"
echo V59_REAL_PER_BANNER_QUALITY_SAVED
advance_to(){
 local label="$1" count="${2:-12}"
 for n in $(seq 1 "$count"); do
  if focused_text "$label" <<< "$(dump_ui)"; then return 0;fi
  adb shell input keyevent KEYCODE_DPAD_DOWN
 done
 focused_text "$label" <<< "$(dump_ui)"
}
# Real remote path to Graphics optimization > Tile banners > Rebuild all tile banners.
adb shell input keyevent KEYCODE_MENU
sleep 1
if ! focused_text 'Launcher setup' <<< "$(dump_ui)"; then adb shell input keyevent KEYCODE_DPAD_RIGHT;fi
advance_to 'Launcher setup' 8
adb shell input keyevent KEYCODE_DPAD_CENTER
advance_to 'Graphics optimization' 10
adb shell input keyevent KEYCODE_DPAD_CENTER
click_exact 'Tile banners'
grep -F 'text="Tile banners"' <<< "$(dump_ui)"
click_exact 'Rebuild all tile banners'
for n in $(seq 1 18); do
 ui="$(dump_ui)"
 if grep -F 'text="Graphics optimization"' <<< "$ui" && grep -F 'text="Tile banners"' <<< "$ui"; then break;fi
 sleep 1
done
grep -F 'text="Tile banners"' <<< "$ui"
click_exact 'Tile banners'
click_exact 'Tile banner details'
ui="$(dump_ui)"
grep -F 'Play Store · 154 × 86 px' <<< "$ui"
grep -F '361 × 202 px' <<< "$ui"
echo V59_REAL_REBUILD_ALL_OK: individual 50-percent quality and other default-quality tiles retained
adb exec-out screencap -p > "$RUNNER_TEMP/v59-banner-rebuild.png"
