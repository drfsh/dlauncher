# the rest: change of mind, sideways, back from the right, App Library, folder, throwing a card away
top() { dumpsys activity activities 2>/dev/null | grep -m1 topResumedActivity | sed 's/.*u0 //;s/ t[0-9]*}//;s/\/.*//'; }
stage() { logcat -d -s dl.gesture | grep -oE "stage [A-Z]+ -> [A-Z]+" | sed 's/stage //;s/ -> />/' | tr '\n' ' '; }
check() { t=$(top); s=$(stage); if [ "$t" = "$2" ]; then r=PASS; else r="FAIL (top $t)"; fi; echo "$r  $1   [$s]"; logcat -c; }
H=com.therafsh.dlauncher; C=com.google.android.deskclock; T=com.android.settings
m() { input motionevent $1 $2 $3; }
input keyevent HOME; sleep 1; logcat -c
input tap 415 293; sleep 2; check "open Clock" $C
input swipe 540 2392 540 1100 160; sleep 1.6; check "swipe up goes home" $H
input tap 912 888; sleep 2; check "open Settings" $T
m DOWN 540 2392; for y in 2330 2250 2150 2050 1980 1950 1980 2060 2160 2250 2320 2360 2380; do m MOVE 541 $y; done; m UP 541 2384; sleep 1.3; check "up and down again: Settings stays" $T
input swipe 200 2392 900 2388 140; sleep 1.6; check "along the edge to the right: Clock" $C
input swipe 900 2392 200 2388 140; sleep 1.6; check "and back to the left: Settings" $T
input swipe 1078 1200 760 1200 120; sleep 1.5; check "back from the right side leaves Settings" $H
input swipe 900 1400 150 1400 120; sleep 1.4; screencap -p /sdcard/lib.png; check "App Library" $H
