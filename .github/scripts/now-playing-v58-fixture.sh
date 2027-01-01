#!/usr/bin/env bash
# Synthetic isolated Android 11 TV emulator only. No APIs, real media, or user accounts.
set -euxo pipefail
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
  Bitmap art;
  android.media.AudioTrack audio;
  void state(int state) {
    session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_SKIP_TO_NEXT).setState(state, 84000, state==PlaybackState.STATE_PLAYING ? 1 : 0).build());
  }
  @Override public void onCreate(Bundle b) {
    super.onCreate(b);
    session=new MediaSession(this,"Synthetic test");
    session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS|MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
    session.setCallback(new MediaSession.Callback(){
      @Override public void onPause(){android.util.Log.i("TEST_MEDIA","PAUSED");state(PlaybackState.STATE_PAUSED);}
      @Override public void onPlay(){android.util.Log.i("TEST_MEDIA","PLAYED");state(PlaybackState.STATE_PLAYING);}
      @Override public void onSkipToPrevious(){android.util.Log.i("TEST_MEDIA","PREVIOUS");}
      @Override public void onSkipToNext(){android.util.Log.i("TEST_MEDIA","NEXT");}
    });
    art=Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888);
    android.graphics.Canvas cv=new android.graphics.Canvas(art); android.graphics.Paint paint=new android.graphics.Paint(3); paint.setShader(new android.graphics.LinearGradient(0,0,256,256,0xff11161d,0xffadb6c2,android.graphics.Shader.TileMode.CLAMP)); cv.drawPaint(paint); paint.setShader(null); paint.setColor(0xffdde2e7); cv.drawCircle(130,110,54,paint); paint.setColor(0xff1a1e25); cv.drawRect(0,180,256,256,paint);
    session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,"Synthetic track v58").putString(MediaMetadata.METADATA_KEY_ARTIST,"Synthetic artist").putString(MediaMetadata.METADATA_KEY_ALBUM,"Synthetic album").putLong(MediaMetadata.METADATA_KEY_DURATION,268000).putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,art).build());
    state(PlaybackState.STATE_PLAYING);
    try {
      final int n=8000;
      short[] samples=new short[n];
      for(int i=0;i<n;i++) samples[i]=(short)(2000*Math.sin(2*Math.PI*440*i/8000));
      audio=new android.media.AudioTrack(android.media.AudioManager.STREAM_MUSIC,8000,android.media.AudioFormat.CHANNEL_OUT_MONO,android.media.AudioFormat.ENCODING_PCM_16BIT,n*2,android.media.AudioTrack.MODE_STATIC);
      audio.write(samples,0,n);
      audio.setLoopPoints(0,n,-1);
      audio.play();
    }catch(RuntimeException ignored){}
    session.setActive(true);
    registerReceiver(new BroadcastReceiver(){public void onReceive(Context c,Intent i){session.setActive(false);session.release();if(audio!=null){audio.release();audio=null;}}}, new IntentFilter("com.luncher.testmedia.STOP"));
    registerReceiver(new BroadcastReceiver(){public void onReceive(Context c,Intent i){
      session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,"Synthetic track v58 unusually long title that must genuinely ellipsize and not collide").putString(MediaMetadata.METADATA_KEY_ARTIST,"Artist with a long descriptive name for narrow cards").putString(MediaMetadata.METADATA_KEY_ALBUM,"Not displayed").putLong(MediaMetadata.METADATA_KEY_DURATION, 7325000).putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,art).build());
      session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_SKIP_TO_NEXT).setState(PlaybackState.STATE_PLAYING, 3661000, 1).build());
    }},new IntentFilter("com.luncher.testmedia.LONG"));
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
    if grep -F 'Synthetic track v58' <<< "$ui"; then break; fi
    sleep 1
done
grep -F 'Synthetic track v58' <<< "$(dump_ui)"
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58.png"
focused(){
    python3 -c 'import xml.etree.ElementTree as E,sys; root=E.fromstring(sys.stdin.read()); sys.exit(not any(sys.argv[1] in n.get("content-desc","") and n.get("focused")=="true" for n in root.iter("node")))' "$1"
}
focus_media() {
    if focused 'Synthetic track v58' <<< "$(dump_ui)"; then return 0;fi
    adb shell am start -W -n "$PKG/com.luncher.launcher.home.HomeActivity" >/dev/null
    adb shell input keyevent KEYCODE_DPAD_UP
    for dir in KEYCODE_DPAD_LEFT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_UP; do
        for n in $(seq 1 6); do
            if focused 'Synthetic track v58' <<< "$(dump_ui)"; then return 0; fi
            adb shell input keyevent "$dir"
        done
    done
    focused 'Synthetic track v58' <<< "$(dump_ui)"
}
focus_media
media_bounds(){
    python3 -c 'import xml.etree.ElementTree as E,sys; root=E.fromstring(sys.stdin.read()); print(next(n.get("bounds") for n in root.iter("node") if "Synthetic track v58" in n.get("content-desc","")))'
}
normal_bounds="$(dump_ui | media_bounds)"
focused_top(){ python3 -c 'import xml.etree.ElementTree as E,sys; root=E.fromstring(sys.stdin.read()); sys.exit(not any(n.get("resource-id","").endswith("/"+sys.argv[1]) and n.get("focused")=="true" for n in root.iter("node")))' "$1"; }
adb shell input keyevent KEYCODE_DPAD_RIGHT
if focused_top home_notifications <<< "$(dump_ui)"; then
 adb shell input keyevent KEYCODE_DPAD_RIGHT
 focused_top home_settings <<< "$(dump_ui)"
 adb shell input keyevent KEYCODE_DPAD_LEFT
 focused_top home_notifications <<< "$(dump_ui)"
else
 focused_top home_settings <<< "$(dump_ui)"
fi
adb shell input keyevent KEYCODE_DPAD_LEFT
focused "Synthetic track v58" <<< "$(dump_ui)"
echo TOP_ICON_WIDGET_ROUND_TRIP_OK
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-focus.png"
adb shell input keyevent KEYCODE_DPAD_CENTER
sleep 1
adb logcat -d -s TEST_MEDIA:I | grep -F PAUSED
adb shell input keyevent KEYCODE_DPAD_CENTER
sleep 1
adb logcat -d -s TEST_MEDIA:I | grep -F PLAYED
# Normal right must leave the single media focus, not skip a song.
adb shell input keyevent KEYCODE_DPAD_RIGHT
if focused 'Synthetic track v58' <<< "$(dump_ui)"; then echo 'normal right trapped focus';exit 1;fi
if adb logcat -d -s TEST_MEDIA:I | grep -F NEXT; then echo 'normal navigation skipped song';exit 1;fi
adb shell input keyevent KEYCODE_DPAD_LEFT
if ! focused 'Synthetic track v58' <<< "$(dump_ui)"; then focus_media;fi
before=$(adb logcat -d -s TEST_MEDIA:I | grep -c PAUSED)
adb shell input keyevent --longpress KEYCODE_DPAD_CENTER
sleep 1
grep -F 'Music controls' <<< "$(dump_ui)"
after=$(adb logcat -d -s TEST_MEDIA:I | grep -c PAUSED)
test "$before" = "$after"
test "$(dump_ui | media_bounds)" = "$normal_bounds"
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-mode.png"
adb shell input keyevent KEYCODE_DPAD_LEFT
sleep 1
adb logcat -d -s TEST_MEDIA:I | grep -F PREVIOUS
adb shell input keyevent KEYCODE_DPAD_RIGHT
sleep 1
adb logcat -d -s TEST_MEDIA:I | grep -F NEXT
adb shell input keyevent KEYCODE_BACK
sleep 1
if grep -F 'Music controls' <<< "$(dump_ui)"; then echo 'music mode did not exit';exit 1;fi
sleep 0.3
test "$(dump_ui | media_bounds)" = "$normal_bounds"
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-retracted.png"
if ! focused 'Synthetic track v58' <<< "$(dump_ui)"; then focus_media;fi
adb shell input keyevent --longpress KEYCODE_DPAD_CENTER
grep -F 'Music controls' <<< "$(dump_ui)"
adb shell input keyevent KEYCODE_DPAD_DOWN
if grep -F 'Music controls' <<< "$(dump_ui)"; then echo 'down did not exit music mode';exit 1;fi
adb shell am start -W -n "$PKG/com.luncher.launcher.home.HomeActivity" --ez edit_now_playing true
for n in $(seq 1 8); do
  ui="$(dump_ui)"
  if grep -F 'Position X' <<< "$ui"; then break; fi
  sleep 1
done
grep -F 'Position X' <<< "$(dump_ui)"
grep -F 'Outer opacity' <<< "$(dump_ui)"
grep -F 'Inner opacity' <<< "$(dump_ui)"
grep -F 'Focus opacity' <<< "$(dump_ui)"
grep -iF 'Focus color' <<< "$(dump_ui)"
grep -F 'Corner radius' <<< "$(dump_ui)"
grep -F 'Width' <<< "$(dump_ui)"
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-editor.png"
for n in $(seq 1 8); do
 if focused "Position X" <<< "$(dump_ui)"; then break; fi
 adb shell input keyevent KEYCODE_DPAD_DOWN
done
focused "Position X" <<< "$(dump_ui)"
adb shell input keyevent KEYCODE_DPAD_RIGHT
 grep -F "6.75%" <<< "$(dump_ui)"
for n in $(seq 1 8); do
    if focused 'Width' <<< "$(dump_ui)"; then break; fi
    adb shell input keyevent KEYCODE_DPAD_DOWN
done
focused 'Width' <<< "$(dump_ui)"
adb shell 'for i in $(seq 1 20); do input keyevent KEYCODE_DPAD_RIGHT; done'
grep -F "200%" <<< "$(dump_ui)"
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-editor-wide.png"
adb shell input keyevent KEYCODE_BACK
focus_media
wide_bounds="$(dump_ui | media_bounds)"
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-width200-normal.png"
adb shell input keyevent --longpress KEYCODE_DPAD_CENTER
sleep 0.5
grep -F "Music controls" <<< "$(dump_ui)"
test "$(dump_ui | media_bounds)" = "$wide_bounds"
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-width200-mode.png"
adb shell input keyevent KEYCODE_BACK
adb shell am start -W -n "$PKG/com.luncher.launcher.home.HomeActivity" --ez edit_now_playing true
for label in "Outer opacity" "Inner opacity"; do
 for n in $(seq 1 8); do
  if focused "$label" <<< "$(dump_ui)"; then break; fi
  adb shell input keyevent KEYCODE_DPAD_DOWN
 done
 focused "$label" <<< "$(dump_ui)"
 adb shell input keyevent KEYCODE_DPAD_LEFT
 grep -F "95%" <<< "$(dump_ui)"
 adb shell 'for i in $(seq 1 19); do input keyevent KEYCODE_DPAD_LEFT; done'
 grep -F "0%" <<< "$(dump_ui)"
done
# Radius and focus opacity at minima, with both background layers already at zero.
for label in "Corner radius" "Focus opacity"; do
 for n in $(seq 1 8); do
  if focused "$label" <<< "$(dump_ui)"; then break;fi
  adb shell input keyevent KEYCODE_DPAD_DOWN
 done
 focused "$label" <<< "$(dump_ui)"
 adb shell 'for i in $(seq 1 30); do input keyevent KEYCODE_DPAD_LEFT; done'
done
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-min-editor.png"
adb shell input keyevent KEYCODE_BACK
sleep 1
grep -F 'Synthetic track v58' <<< "$(dump_ui)"
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-wide.png"
focus_media
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-focus-zero.png"
echo WIDGET_FOCUS_ZERO_RENDERED
adb shell input keyevent KEYCODE_DPAD_RIGHT
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-unfocus-zero.png"
adb shell dumpsys package "$PKG" | grep -F 'android.permission.RECORD_AUDIO: granted=false'
# Grant only inside this disposable emulator, then explicitly enable the optional effect.
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell am start -W -n "$PKG/com.luncher.launcher.home.HomeActivity" --ez edit_now_playing true
focused_text(){
    python3 -c 'import xml.etree.ElementTree as E,sys; root=E.fromstring(sys.stdin.read()); sys.exit(not any(sys.argv[1].lower() in n.get("text","").lower() and n.get("focused")=="true" for n in root.iter("node")))' "$1"
}
# First prove focus 100% works while both backgrounds are still transparent.
for label in "Corner radius" "Focus opacity"; do
 for n in $(seq 1 14); do
  if focused "$label" <<< "$(dump_ui)"; then break;fi
  adb shell input keyevent KEYCODE_DPAD_DOWN
 done
 focused "$label" <<< "$(dump_ui)"
 if test "$label" = "Corner radius"; then
   adb shell 'for i in $(seq 1 30); do input keyevent KEYCODE_DPAD_RIGHT; done'
 else
   adb shell 'for i in $(seq 1 100); do input keyevent KEYCODE_DPAD_RIGHT; done'
 fi
done
# Real HSV picker entry and change via the remote, with focus preview still active.
adb shell input keyevent KEYCODE_DPAD_DOWN
focused_text 'Focus color' <<< "$(dump_ui)"
adb shell input keyevent KEYCODE_DPAD_CENTER
grep -F 'Saturation' <<< "$(dump_ui)"
for n in $(seq 1 8); do
 if focused 'Saturation' <<< "$(dump_ui)"; then break;fi
 adb shell input keyevent KEYCODE_DPAD_DOWN
done
focused 'Saturation' <<< "$(dump_ui)"
adb shell 'for i in $(seq 1 20); do input keyevent KEYCODE_DPAD_RIGHT; done'
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-color-picker.png"
adb shell input keyevent KEYCODE_BACK
grep -iF 'Focus color #' <<< "$(dump_ui)"
if grep -iF 'Focus color #B0B0B0' <<< "$(dump_ui)"; then echo 'focus color did not update';exit 1;fi
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-max-transparent-editor.png"
adb shell input keyevent KEYCODE_BACK
focus_media
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-focus-max-transparent.png"
adb shell am start -W -n "$PKG/com.luncher.launcher.home.HomeActivity" --ez edit_now_playing true
for label in "Outer opacity" "Inner opacity"; do
    for n in $(seq 1 10); do
        if focused "$label" <<< "$(dump_ui)"; then break;fi
        adb shell input keyevent KEYCODE_DPAD_DOWN
    done
    focused "$label" <<< "$(dump_ui)"
    adb shell 'for i in $(seq 1 20); do input keyevent KEYCODE_DPAD_RIGHT; done'
    grep -F "100%" <<< "$(dump_ui)"
done
for n in $(seq 1 18); do
    if focused_text 'Audio visualizer' <<< "$(dump_ui)"; then break; fi
    adb shell input keyevent KEYCODE_DPAD_DOWN
done
focused_text 'Audio visualizer' <<< "$(dump_ui)"
adb shell input keyevent KEYCODE_DPAD_CENTER
adb shell input keyevent KEYCODE_BACK
sleep 3
focus_media
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-focus-max-opaque.png"
if adb logcat -d -b crash | grep -F "Process: $PKG,"; then exit 1;fi
if grep -F 'Audio visualizer active' <<< "$(dump_ui)"; then
    adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-fft.png"
    echo FFT_CALLBACK_OBSERVED
else
    echo FFT_VIEW_UNAVAILABLE_ON_EMULATOR_GRACEFUL
fi
adb shell am broadcast -a com.luncher.testmedia.LONG -p com.luncher.testmedia
sleep 2
grep -F "unusually long title" <<< "$(dump_ui)"
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-long-times.png"
adb shell am broadcast -a com.luncher.testmedia.STOP -p com.luncher.testmedia
sleep 2
if grep -F 'Synthetic track v58' <<< "$(dump_ui)"; then echo 'ERROR media card still visible after session released'; exit 1; fi
adb exec-out screencap -p > "$RUNNER_TEMP/now-playing-v58-hidden.png"
echo NOW_PLAYING_REAL_SESSION_DPAD_EDITOR_OK
