# every gesture once, with the expected end state
top() { dumpsys activity activities 2>/dev/null | grep -m1 topResumedActivity | sed 's/.*u0 //;s/ t[0-9]*}//;s/\/.*//'; }
stage() { logcat -d -s dl.gesture | grep -oE "stage [A-Z]+ -> [A-Z]+" | sed 's/stage //;s/ -> />/' | tr '\n' ' '; }
check() { t=$(top); s=$(stage); if [ "$t" = "$2" ]; then r=PASS; else r="FAIL (top $t)"; fi; echo "$r  $1   [$s]"; logcat -c; }
H=com.therafsh.dlauncher; C=com.google.android.deskclock; T=com.android.settings; K=com.google.android.contacts
hold() { input motionevent DOWN 540 2392; for y in 2340 2280 2200 2110 2010 1910 1820 1750 1700 1670 1655; do input motionevent MOVE 542 $y; done
for i in 1 2 3; do input motionevent MOVE 543 1651; input motionevent MOVE 542 1650; done; input motionevent UP 542 1650; }
input keyevent HOME; sleep 1; logcat -c
input tap 912 888; sleep 2; check "tap opens Settings" $T
hold; sleep 1.2; input tap 540 2200; sleep 1.3; check "hold, then a tap beside the cards goes home" $H
hold; sleep 1.2; check "hold on the home screen opens the switcher" $H
input swipe 540 2392 540 1500 150; sleep 1.4; check "swipe up in the switcher goes home" $H
input tap 912 888; sleep 2; check "tap opens Settings" $T
input swipe 2 1200 300 1200 120; sleep 1.5; check "back from the left side leaves Settings" $H
input tap 912 888; sleep 0.12; input swipe 540 2392 540 1100 120; sleep 1.8; check "swipe up while the app is still opening" $H
input tap 912 888; sleep 2; check "tap opens Settings" $T
input swipe 540 2392 540 1200 60; sleep 1.6; check "very fast flick (60 ms)" $H
input tap 912 888; sleep 2; logcat -c; input tap 540 2380; sleep 0.8; check "tap on the edge strip is handed on" $T
input swipe 540 2392 540 1100 160; sleep 0.35; input tap 480 290; sleep 2; check "tap on another icon while the card still lands" $C
