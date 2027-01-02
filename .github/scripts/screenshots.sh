#!/usr/bin/env bash
# Emulator screenshot sequence for Isle (see screenshots.yml for the
# geometry/gesture rationale). This lives in a real script file because
# reactivecircus/android-emulator-runner executes its inline `script:`
# line-by-line in separate shells: multi-line constructs are syntax
# errors there, and a single transient adb failure (device offline,
# screencap/pull hiccup, blank first frame) killed the whole job with
# no diagnostics. Here every adb step retries, each shot is verified
# (and recaptured) at capture time, and a failure dumps logcat into
# the uploaded artifact instead of just "exit code 1".
set -u
PKG=com.gentastic.isle
APK=app/build/outputs/apk/debug/app-debug.apk
mkdir -p screenshots

diag() {
  echo "--- diagnostics (logcat tail -> screenshots/logcat.txt) ---"
  timeout 20 adb logcat -d -t 800 > screenshots/logcat.txt 2>&1 || true
  timeout 20 adb shell dumpsys activity processes "$PKG" >> screenshots/logcat.txt 2>&1 || true
  ls -lh screenshots/ || true
}
trap 'rc=$?; [ "$rc" -ne 0 ] && diag; exit "$rc"' EXIT

# retry <attempts> <cmd...>: re-run a flaky adb command, waiting for
# the device to come back between attempts.
retry() {
  local attempts=$1; shift
  local i
  for i in $(seq 1 "$attempts"); do
    timeout 90 "$@" && return 0
    echo "retry $i/$attempts failed: $*"
    timeout 10 adb wait-for-device 2>/dev/null || true
    sleep 2
  done
  echo "FAILED after $attempts attempts: $*"
  return 1
}

# start_demo <tab> [demo-state] [expanded|minimal]
# Expanded/minimal go through the debug intent extra, never a
# gesture: touches starting in the status-bar strip belong to the
# system shade on the emulator, so gesture-driven expanded shots
# stayed compact or caught the shade open.
start_demo() {
  local args=(am start -n "$PKG/.MainActivity"
    --activity-clear-top --activity-single-top --ei tab "$1")
  [ $# -ge 2 ] && args+=(--es demo "$2")
  [ $# -ge 3 ] && args+=(--ez "$3" true)
  retry 3 adb shell "${args[@]}"
}

# shot <name>: capture + pull, verified >20KB (non-blank) at capture
# time; recapture up to 3x so one blank/flaky frame doesn't fail CI.
shot() {
  local name=$1 i sz
  for i in 1 2 3; do
    if timeout 30 adb shell screencap -p "/sdcard/$name.png" \
       && timeout 30 adb pull "/sdcard/$name.png" "screenshots/$name.png"; then
      sz=$(stat -c%s "screenshots/$name.png" 2>/dev/null || echo 0)
      echo "$name.png $sz bytes (attempt $i)"
      [ "$sz" -gt 20000 ] && return 0
    else
      echo "screencap/pull failed for $name (attempt $i)"
    fi
    timeout 10 adb wait-for-device 2>/dev/null || true
    sleep 2
  done
  echo "MISSING/BLANK screenshot: $name.png"
  return 1
}

swipe() { retry 3 adb shell input swipe "$@"; }
key()   { retry 3 adb shell input keyevent "$1"; }

set -e
retry 3 adb wait-for-device
# wait-for-device only means adbd is up; wait for full boot before
# installing/starting anything (install during early boot is a
# classic source of intermittent adb failures).
booted=""
for i in $(seq 1 90); do
  if [ "$(timeout 10 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; then
    booted=1; break
  fi
  sleep 2
done
[ -n "$booted" ] || { echo "emulator never finished booting"; exit 1; }
adb shell wm size || true
adb shell wm density || true
adb shell wm dismiss-keyguard || true
retry 3 adb install -r -g "$APK"
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow || true
adb shell appops get "$PKG" SYSTEM_ALERT_WINDOW || true
adb shell cmd notification allow_listener "$PKG/$PKG.service.IsleNotificationListener" || true
adb shell settings put secure enabled_notification_listeners "$PKG/$PKG.service.IsleNotificationListener" || true
adb shell settings get secure enabled_notification_listeners || true
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
# Accessibility overlay layers the island above the status bar, so
# screenshots show it on top instead of status glyphs drawn over it.
adb shell settings put secure enabled_accessibility_services "$PKG/$PKG.service.IsleAccessibilityService" || true
adb shell settings put secure accessibility_enabled 1 || true
adb shell settings get secure enabled_accessibility_services || true

start_demo 0;            sleep 8; shot 01-tab-island
start_demo 1;            sleep 2; shot 02-tab-app
start_demo 2;            sleep 2; shot 03-tab-updates
start_demo 3;            sleep 2; shot 03b-tab-about
start_demo 0 media;      sleep 5; shot 04-island-media
start_demo 0 media expanded; sleep 4; shot 05-island-media-expanded
start_demo 0 idle;       sleep 3
swipe 540 47 540 47 700; sleep 2; key 111; sleep 1
shot 06-island-idle-wiggle
start_demo 0 peek;       sleep 3; shot 07-island-peek
start_demo 0 peek expanded; sleep 2; shot 08-island-peek-expanded
start_demo 0 timer;      sleep 3; shot 09-island-timer
start_demo 0 privacy;    sleep 3; shot 10-island-privacy
start_demo 0 idle;       sleep 3; key 3;   sleep 2; shot 11-island-idle-home
start_demo 0 call;       sleep 3; shot 12-island-call
start_demo 0 live;       sleep 3; shot 13-island-live
start_demo 0 timer expanded; sleep 3; shot 14-island-timer-expanded
start_demo 0 idle;       sleep 3; key 111; sleep 1
shot 15-island-idle
start_demo 0 onboarding; sleep 3; shot 16-onboarding
start_demo 0 hello;     sleep 2; shot 17-island-hello
# Interaction sequence, captured MID-MORPH (Gen: animation glitches
# when interacting -- static end states hid them): compact ->
# expanded -> compact -> minimal -> compact, shot immediately after
# each state flip so frames land mid-spring; even if a slow
# emulator settles first, the shot still verifies the end state.
start_demo 0 media;      sleep 3
start_demo 0 media expanded; shot 18-island-expand-midmorph
sleep 2
start_demo 0 media;      shot 19-island-collapse-midmorph
sleep 2
start_demo 0 media minimal; sleep 2; shot 20-island-minimal-split
start_demo 0 media;      sleep 2; shot 21-island-minimal-restored
# Gen S24 regression: Samsung timer expanded was empty black
# (generic Live fallback, no countdown/controls). Unknown-end
# timer must show label + status + Open Clock, never empty.
start_demo 0 timer-unknown expanded; sleep 3
shot 22-island-timer-unknown-expanded
# Gen S24 regression: charging was a 371x84 banner. Apple is a
# compact system pill: Charging left, green percent + battery right.
start_demo 0 charging;   sleep 3; shot 23-island-charging
start_demo 0 recording;  sleep 3; shot 24-island-recording
start_demo 0 flashlight expanded; sleep 3; shot 25-island-flashlight
start_demo 0 locked;     sleep 3; shot 26-island-locked
start_demo 0 picker;     sleep 3; shot 27-island-timer-picker
start_demo 0 voice;      sleep 3; shot 28-island-voice-recording
start_demo 0 voice expanded; sleep 3; shot 29-island-voice-expanded
start_demo 0 dnd;        sleep 3; shot 30-island-dnd
start_demo 0 multi;      sleep 3; shot 31-island-multi-compact
start_demo 0 stack;      sleep 3; shot 32-island-stack
start_demo 0 recording expanded; sleep 3; shot 33-island-recording-expanded
start_demo 0 silent;    sleep 3; shot 34-island-silent
start_demo 0 ring;      sleep 3; shot 35-island-ring
start_demo 0 live expanded; sleep 3; shot 36-island-live-expanded
start_demo 0 ringing;    sleep 3; shot 37-island-ringing
start_demo 0 maps;       sleep 3; shot 38-island-maps-compact
start_demo 0 maps expanded; sleep 3; shot 39-island-maps-expanded
start_demo 0 flashlight; sleep 3; shot 40-island-flashlight-compact 41-shade-pull-left \
         42-shade-pull-right 43-shade-pull-compact
start_demo 0 stopwatch; sleep 3; shot 44-island-stopwatch
start_demo 0 stopwatch expanded; sleep 3; shot 45-island-stopwatch-expanded
# Press physics proof: hold the media play button and a tab-bar
# item, capture mid-press (squish + transition blur + haptic).
start_demo 0 media expanded; sleep 3
swipe 540 470 540 470 1400 & sleep 0.55; shot 46-press-media-play; wait; sleep 1
swipe 135 2280 135 2280 1400 & sleep 0.55; shot 47-press-tabbar; wait; sleep 1
start_demo 0 call-ongoing; sleep 3; shot 51-island-call-ongoing
start_demo 0 call-ongoing expanded; sleep 3; shot 52-island-call-expanded
start_demo 0 stopwatch-paused expanded; sleep 3; shot 53-island-stopwatch-paused
start_demo 0 bluetooth; sleep 3; shot 48-island-bluetooth
start_demo 0 bluetooth-off; sleep 3; shot 49-island-bluetooth-off
start_demo 0 wifi; sleep 3; shot 50-island-wifi
start_demo 0 idle;       sleep 2
# Fixed-width window must not eat shade pulls outside shell.
swipe 180 10 180 900 300; sleep 2; shot 41-shade-pull-left; key 4; sleep 1
swipe 900 10 900 900 300; sleep 2; shot 42-shade-pull-right; key 4; sleep 1
start_demo 0 media; sleep 3
swipe 180 10 180 900 300; sleep 2; shot 43-shade-pull-compact; key 4; sleep 1
start_demo 0 idle;       sleep 2
start_demo 0 face; sleep 3; shot 56-island-face-scan
start_demo 0 finger; sleep 3; shot 57-island-finger-scan
start_demo 0 face-ok; sleep 3; shot 58-island-face-ok
start_demo 0 finger-ok; sleep 3; shot 59-island-finger-ok
start_demo 0 locked-open; sleep 3; shot 60-island-locked-open
start_demo 0 timer-privacy; sleep 3; shot 61-island-timer-privacy
start_demo 0 media-long expanded; sleep 3; shot 62-island-media-long
adb shell am start -n "$PKG/.MainActivity" --ei tab 0 --es demo clear --es query appearance >/dev/null; sleep 3; shot 63-settings-cutout
adb shell am start -n "$PKG/.MainActivity" --ei tab 0 --es demo clear --es query calibration >/dev/null; sleep 3; shot 64-settings-placement
adb shell am start -n "$PKG/.MainActivity" --ei tab 0 --es demo clear --es query preset >/dev/null; sleep 3; shot 65-settings-presets
# Landscape: fixed-at-camera default, then top-centre toggle off.
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
start_demo 0 media; sleep 4; shot 54-island-landscape-camera
adb shell am start -n com.gentastic.isle/.MainActivity --es demo media --ez landscapeAtCamera false >/dev/null; sleep 4; shot 55-island-landscape-topcentre
adb shell am start -n com.gentastic.isle/.MainActivity --es demo media --ez landscapeAtCamera true >/dev/null
adb shell settings put system user_rotation 0
adb shell settings put system accelerometer_rotation 1
sleep 2

# Droplet split/merge + expand/collapse morph recording for
# frame-by-frame inspection (workflow extracts frame-*.png).
start_demo 0 media; sleep 3
timeout 30 adb shell screenrecord --time-limit 14 --bit-rate 8000000 /sdcard/morph.mp4 &
sleep 1
start_demo 0 multi; sleep 3
start_demo 0 media; sleep 3
start_demo 0 media expanded; sleep 3
start_demo 0 media; sleep 3
wait || true
timeout 30 adb pull /sdcard/morph.mp4 screenshots/morph.mp4 || true
ls -lh screenshots/morph.mp4 || true

# Real in-app preview animation: record the Island tab preview
# cycling its states (the README "see it move" asset source).
start_demo 0 clear; sleep 3
timeout 40 adb shell screenrecord --time-limit 24 --bit-rate 8000000 /sdcard/preview.mp4 || true
timeout 30 adb pull /sdcard/preview.mp4 screenshots/preview.mp4 || true
ls -lh screenshots/preview.mp4 || true

adb shell dumpsys activity services "$PKG" | grep -i islandservice || true
ls -lh screenshots/
for f in 01-tab-island 02-tab-app 03-tab-updates 03b-tab-about 04-island-media \
         05-island-media-expanded 06-island-idle-wiggle \
         07-island-peek 08-island-peek-expanded 09-island-timer \
         10-island-privacy 11-island-idle-home 12-island-call \
         13-island-live 14-island-timer-expanded \
         15-island-idle 16-onboarding 17-island-hello \
         18-island-expand-midmorph 19-island-collapse-midmorph \
         20-island-minimal-split 21-island-minimal-restored \
         22-island-timer-unknown-expanded 23-island-charging \
         24-island-recording 25-island-flashlight 26-island-locked \
         27-island-timer-picker \
         28-island-voice-recording 29-island-voice-expanded \
         30-island-dnd 31-island-multi-compact 32-island-stack \
         33-island-recording-expanded 34-island-silent \
         35-island-ring 36-island-live-expanded \
         37-island-ringing 38-island-maps-compact \
         39-island-maps-expanded 40-island-flashlight-compact 41-shade-pull-left \
         42-shade-pull-right 43-shade-pull-compact 44-island-stopwatch 45-island-stopwatch-expanded 46-press-media-play 47-press-tabbar 48-island-bluetooth 49-island-bluetooth-off 50-island-wifi 51-island-call-ongoing 52-island-call-expanded 53-island-stopwatch-paused 54-island-landscape-camera 55-island-landscape-topcentre 56-island-face-scan 57-island-finger-scan 58-island-face-ok 59-island-finger-ok 60-island-locked-open 61-island-timer-privacy 62-island-media-long 63-settings-cutout 64-settings-placement 65-settings-presets; do
  sz=$(stat -c%s "screenshots/$f.png" 2>/dev/null || echo 0)
  echo "$f.png $sz bytes"
  [ "$sz" -gt 20000 ] || { echo "MISSING/BLANK screenshot: $f.png"; exit 1; }
done
# Process must still be alive at the end (a crash mid-sequence is a
# real failure, not flake -- diag trap dumps logcat for it).
if ! retry 3 adb shell pidof "$PKG"; then
  echo "Isle process is dead at end of screenshot sequence"
  exit 1
fi
adb shell dumpsys package "$PKG" | grep -E 'versionName|versionCode' | head -2 || true
# Presentations that must differ: identical bytes mean a demo state
# or gesture silently did nothing (07-09 and 12-15 shipped identical
# in v0.13/v0.14 and the visual gate verified nothing).
for pair in "04-island-media 05-island-media-expanded" \
            "07-island-peek 08-island-peek-expanded" \
            "07-island-peek 09-island-timer" \
            "12-island-call 13-island-live" \
            "13-island-live 14-island-timer-expanded" \
            "09-island-timer 14-island-timer-expanded" \
            "19-island-collapse-midmorph 20-island-minimal-split" \
            "20-island-minimal-split 21-island-minimal-restored"; do
  set -- $pair
  a=$(md5sum "screenshots/$1.png" | cut -d' ' -f1)
  b=$(md5sum "screenshots/$2.png" | cut -d' ' -f1)
  if [ "$a" = "$b" ]; then
    echo "DUPLICATE screenshots: $1.png == $2.png (state/gesture did nothing)"
    exit 1
  fi
done
echo "All screenshots captured, verified and distinct where required."
