#!/usr/bin/env bash
# Synthetic isolated Android 11 TV emulator only. No APIs, real media, or user accounts.
set -euo pipefail
ROOT="$(mktemp -d)"
SRC="$ROOT/src/com/luncher/testmedia"
mkdir -p "$SRC" "$ROOT/classes" "$ROOT/dex"
TOOLS="$(dirname "$(find "$ANDROID_HOME/build-tools" -name aapt | sort -V | tail -1)")"
JAR="$ANDROID_HOME/platforms/android-$(ls "$ANDROID_HOME/platforms" | sed -n 's/^android-\([0-9]*\)$/\1/p' | sort -n | tail -1)/android.jar"
cat > "$SRC/Fixture.java" <<'JAVA'
package com.luncher.testmedia;
import android.app.Activity;
import android.os.Bundle;
import android.content.*;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadata;
import android.media.session.*;
public class Fixture extends Activity {
  MediaSession session;
  void state(int state) {
    session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE).setState(state, 0, 1).build());
  }
  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    session=new MediaSession(this,"Synthetic test");
    session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS|MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
    session.setCallback(new MediaSession.Callback(){
      @Override public void onPause(){android.util.Log.i("TEST_MEDIA","PAUSED");state(PlaybackState.STATE_PAUSED);}
      @Override public void onPlay(){android.util.Log.i("TEST_MEDIA","PLAYED");state(PlaybackState.STATE_PLAYING);}
    });
    Bitmap art=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888);
    art.eraseColor(Color.CYAN);
    session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,"Synthetic track v54").putString(MediaMetadata.METADATA_KEY_ARTIST,"Synthetic artist").putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,art).build());
    state(PlaybackState.STATE_PLAYING);
    session.setActive(true);
    registerReceiver(new BroadcastReceiver(){public void onReceive(Context c,Intent i){session.setActive(false);session.release();}}, new IntentFilter("com.luncher.testmedia.STOP"));
  }
}
JAVA
cat > "$ROOT/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.luncher.testmedia">
<uses-sdk android:minSdkVersion="23" android:targetSdkVersion="30" />
<application android:label="Synthetic test media"><activity android:name=".Fixture" android:exported="true" /></application>
</manifest>
XML
javac -source 8 -target 8 -bootclasspath "$JAR" -d "$ROOT/classes" "$SRC/Fixture.java"
"$TOOLS/d8" --lib "$JAR" --output "$ROOT/dex" $(find "$ROOT/classes" -name '*.class')
"$TOOLS/aapt" package -f -M "$ROOT/AndroidManifest.xml" -I "$JAR" -F "$ROOT/fixture.apk"
(cd "$ROOT/dex" && zip -q "$ROOT/fixture.apk" classes.dex)
keytool -genkeypair -keystore "$ROOT/test.p12" -storepass test123 -alias fixture -keyalg RSA -dname "CN=Temporary emulator fixture" -validity 1 >/dev/null 2>&1
"$TOOLS/apksigner" sign --ks "$ROOT/test.p12" --ks-pass pass:test123 --out "$ROOT/fixture-signed.apk" "$ROOT/fixture.apk"
adb install "$ROOT/fixture-signed.apk" | grep -F Success
PKG=com.luncher.launcher.shield
adb shell cmd notification allow_listener "$PKG/com.luncher.launcher.home.HomeNotificationListener"
adb shell am start -W -n com.luncher.testmedia/.Fixture | grep -F 'Status: ok'
adb shell am start -W -n "$PKG/com.luncher.launcher.home.HomeActivity" | grep -F 'Status: ok'
dump_ui(){ adb shell uiautomator dump /sdcard/np-test.xml >/dev/null; adb shell cat /sdcard/np-test.xml; }
for n in $(seq 1 12); do
    ui="$(dump_ui)"
    if grep -F 'Synthetic track v54' <<< "$ui"; then break; fi
    sleep 1
done
grep -F 'Synthetic track v54' <<< "$(dump_ui)"
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v54.png"
focused(){ python3 -c 'import xml.etree.ElementTree as E,sys; root=E.fromstring(sys.stdin.read()); sys.exit(not any("Synthetic track v54" in n.get("content-desc","") and n.get("focused")=="true" for n in root.iter("node")))'; }
adb shell input keyevent KEYCODE_DPAD_UP
for direction in KEYCODE_DPAD_LEFT KEYCODE_DPAD_RIGHT; do
    for n in $(seq 1 8); do
        if focused <<< "$(dump_ui)"; then break 2; fi
        adb shell input keyevent "$direction"
    done
done
focused <<< "$(dump_ui)"
adb shell input keyevent KEYCODE_DPAD_CENTER
sleep 1
adb logcat -d -s TEST_MEDIA:I | grep -F PAUSED
adb shell input keyevent KEYCODE_DPAD_CENTER
sleep 1
adb logcat -d -s TEST_MEDIA:I | grep -F PLAYED
adb shell am broadcast -a com.luncher.testmedia.STOP -p com.luncher.testmedia
sleep 2
if grep -F 'Synthetic track v54' <<< "$(dump_ui)"; then echo 'ERROR media card still visible after session released'; exit 1; fi
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v54-hidden.png"
echo NOW_PLAYING_REAL_SESSION_DPAD_OK
