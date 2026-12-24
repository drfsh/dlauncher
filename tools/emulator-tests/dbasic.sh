# runs inside the emulator: the gestures in short, as they are after a restart
PK=com.therafsh.dlauncher
front() { dumpsys activity activities 2>/dev/null | grep topResumed | head -1 | grep -oE "u0 [^ ]+" | cut -c4-; }
is() { [ "$2" = "$3" ] && echo "ok    $1" || echo "FAIL  $1: $2"; }
pm disable-user --user 0 com.google.android.apps.nexuslauncher >/dev/null 2>&1; input keyevent HOME; sleep 1.5
H=$PK/.MainActivity; A=com.android.settings/.Settings
for i in 1 2 3; do
  am start -n $A >/dev/null 2>&1; sleep 1.8; is "an app opens" "$(front)" "$A"
  input swipe 540 2392 540 1100 180; sleep 1.4; is "a swipe up goes home" "$(front)" "$H"
done
am start -n $A >/dev/null 2>&1; sleep 1.8; input swipe 540 2392 540 2200 250; sleep 1.2; is "a short swipe is taken back" "$(front)" "$A"
input motionevent DOWN 540 2392; for y in 2200 2000 1800 1650 1600 1600 1600 1600 1600 1600; do input motionevent MOVE 540 $y; done; sleep 0.4; input motionevent MOVE 540 1600; input motionevent UP 540 1600; sleep 1.5
is "swipe and hold: the app switcher" "$(dumpsys window windows | grep -c 'Window #.*dLauncher stage')" 1; screencap -p /data/local/tmp/sw.png
input keyevent HOME; sleep 1.2; is "home again" "$(front)" "$H"
is "buttons hidden" "$(settings get global force_fsg_nav_bar)$(settings get secure navigation_mode)" 12
echo "crashes $(logcat -d -s AndroidRuntime | grep -c "Process: $PK")"
