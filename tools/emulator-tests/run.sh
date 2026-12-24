#!/bin/bash
# The regression tests of dLauncher, for the emulator only: "setup" clears dLauncher's data, the tests inject touches.
#   run.sh setup               build and install dLauncher and the test app, give every permission, fresh layout
#   run.sh none|flags part...  none: the phone's own status bar is there; flags: it is hidden, as on the owner's phone
# parts: basic, g3 and g4 (gestures), top1 (Control Center), top2 (notifications), top3 (around the bar), close
cd "$(dirname "$0")" || exit 1
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
[ -z "$JAVA_HOME" ] && [ -d "/Applications/Android Studio.app" ] && export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
ADB="$ANDROID_HOME/platform-tools/adb"; SERIAL="${SERIAL:-emulator-5554}"; PK=com.therafsh.dlauncher
a() { "$ADB" -s "$SERIAL" "$@" </dev/null; }
[ "$(a shell getprop ro.boot.qemu | tr -d '\r')" = 1 ] || { echo "$SERIAL is not a running emulator"; exit 1; }

if [ "$1" = setup ]; then
  ../../gradlew -p ../.. -q :app:assembleDebug && ../../gradlew -p probe-app -q :app:assembleDebug || exit 1
  a install -r -g ../../app/build/outputs/apk/debug/app-debug.apk | tail -1
  a install -r -g probe-app/app/build/outputs/apk/debug/app-debug.apk | tail -1
  a push dhold.sh dbasic.sh dtest3n.sh dtest4n.sh dtopcases.sh dcases.sh /data/local/tmp/ >/dev/null
  # the service is off first, so that the values it remembers and puts back later are the phone's own
  a shell "settings put secure enabled_accessibility_services '\"\"'; sleep 1
    settings put global heads_up_notifications_enabled 1; settings put global force_fsg_nav_bar 1; pm clear $PK
    pm grant $PK android.permission.WRITE_SECURE_SETTINGS; pm grant $PK android.permission.SET_DEBUG_APP
    cmd appops set $PK WRITE_SETTINGS allow; cmd appops set $PK ACCESS_RESTRICTED_SETTINGS allow
    cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
    cmd package set-home-activity $PK/.MainActivity; pm disable-user --user 0 com.google.android.apps.nexuslauncher
    settings put global window_animation_scale 1; settings put system screen_off_timeout 1800000; svc power stayon true
    run-as $PK sh -c 'mkdir -p shared_prefs; echo \"<map><boolean name=\\\"top\\\" value=\\\"true\\\" /></map>\" > shared_prefs/dlauncher.xml'
    settings put secure enabled_accessibility_services $PK/$PK.EdgeService; settings put secure accessibility_enabled 1
    cmd notification allow_listener $PK/$PK.NoticeService; setprop log.tag.dl.gesture DEBUG; input keyevent HOME" >/dev/null
  sleep 10; echo "service on: $(a shell dumpsys accessibility | grep -c 'Service\[label=dLauncher')"; exit
fi

case $1 in flags) F="clock system-icons notification-icons";; none) F=none;; *) sed -n 2,5p "$0"; exit 1;; esac
M=$1; shift; mkdir -p out
for p in "$@"; do
  # an app that a part before has left open would get a second page on top of the first
  a shell "cmd statusbar send-disable-flag $F; for q in com.android.settings com.google.android.deskclock com.google.android.contacts t.probe; do am force-stop \$q; done; input keyevent HOME; sleep 4; logcat -c"
  case $p in
    basic) a shell sh /data/local/tmp/dbasic.sh;; g3) a shell sh /data/local/tmp/dtest3n.sh;; g4) a shell sh /data/local/tmp/dtest4n.sh;;
    top1) a shell sh /data/local/tmp/dtopcases.sh 1;; top2) a shell sh /data/local/tmp/dtopcases.sh 2 1614;; top3) a shell sh /data/local/tmp/dtopcases.sh 3;;
    # the switcher has to be empty first: with many cards the throw hits another one
    close) a shell "sh /data/local/tmp/dcases.sh clean $(grep -oE '^  [a-z0-9]+\)' dcases.sh | tr -d ' )' | grep -v '^clean$' | tr '\n' ' ')";;
    *) echo "no part $p"; continue;;
  esac > "out/${M}_$p.txt" 2>&1
  echo "$M $p: $(grep -cE '^(ok|PASS)' "out/${M}_$p.txt") good, $(grep -cE '^FAIL' "out/${M}_$p.txt") bad"
  grep -E '^FAIL|FATAL' "out/${M}_$p.txt"
done
exit 0
