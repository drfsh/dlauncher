# runs inside the emulator: what the trial top bar has to do; part 1 = Control Center, 2 = notifications, 3 = everything around it
PK=com.therafsh.dlauncher; N="am broadcast -n t.probe/.Note"
vis() { dumpsys window windows | grep -E 'Window #|isVisible=true' | grep -B1 isVisible | grep -oE "$1" | sort -u | tr '\n' ' '; }
ok() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: '$2' and not '$3'"; fi; }
no() { if [ "$2" != "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: still '$2'"; fi; }
cc() { input swipe 950 5 950 700 200; sleep 1; }
nc() { input swipe 200 5 200 1500 250; sleep 1.2; }
top() { dumpsys activity activities 2>/dev/null | grep topResumedActivity | head -1 | grep -oE '[a-z.]+/[A-Za-z.]+'; }
if [ "$1" = 1 ]; then
  am start -n t.probe/.Main >/dev/null; sleep 1.2
  cc; ok "a pull on the right brings Control Center" "$(vis 'dLauncher curtain|NotificationShade')" "dLauncher curtain "
  settings put system screen_brightness 90; sleep 0.4; a=$(settings get system screen_brightness); input swipe 655 1200 655 950 200; sleep 0.3; no "the brightness follows the slider" "$(settings get system screen_brightness)" "$a"
  a=$(cmd media_session volume --stream 3 --get | grep -oE 'volume is [0-9]+'); input swipe 884 1200 884 900 200; sleep 0.3; no "the volume follows the slider" "$(cmd media_session volume --stream 3 --get | grep -oE 'volume is [0-9]+')" "$a"
  input swipe 884 900 884 1200 200
  a=$(settings get system accelerometer_rotation); input tap 196 968; sleep 0.4; no "the rotation lock" "$(settings get system accelerometer_rotation)" "$a"; input tap 196 968; sleep 0.3; ok "... and back" "$(settings get system accelerometer_rotation)" "$a"
  input tap 425 968; sleep 1.2; ok "silent" "$(settings get global mode_ringer)" 1; input tap 425 968; sleep 1.2; ok "... and loud again" "$(settings get global mode_ringer)" 2
  input tap 310 1197; sleep 0.5; no "do not disturb" "$(settings get global zen_mode)" 0; input tap 310 1197; sleep 0.5; ok "... and off" "$(settings get global zen_mode)" 0
  screencap -p /data/local/tmp/case_cc.png
  input swipe 540 1900 540 1200 200; sleep 0.9; ok "a swipe up closes it" "$(vis 'dLauncher (curtain|focus)')" ""
  cc; input keyevent BACK; sleep 0.8; ok "the back key closes it" "$(vis 'dLauncher (curtain|focus)')" ""; ok "... and not the app" "$(top)" "t.probe/.Main"
  cc; input tap 884 1426; sleep 2; no "the camera opens" "$(top)" "t.probe/.Main"; ok "... and the page is gone" "$(vis 'dLauncher (curtain|focus)')" ""
  input keyevent HOME; sleep 1; cc; input tap 120 100; sleep 1.5; ok "+ brings the phone's own panel" "$(vis 'NotificationShade')" "NotificationShade "; cmd statusbar collapse; sleep 0.5
fi
if [ "$1" = 2 ]; then
  $N --es do clear >/dev/null; am start -n t.probe/.Main >/dev/null; sleep 1
  for i in 1 2 3; do $N --es do post --ei id $i --es title "Title $i" --es text "Text $i" >/dev/null; done; sleep 1
  ok "a banner and no pop-up of the phone" "$(vis 'dLauncher banner|NotificationShade')" "dLauncher banner "
  nc; ok "a pull on the left brings the notifications" "$(vis 'dLauncher (curtain|banner)|NotificationShade')" "dLauncher curtain "
  screencap -p /data/local/tmp/case_nc.png
  a=$(cmd notification list | grep -cE '.t.probe.[0-9]+.null'); y=$2; input swipe 900 $y 100 $y 250; sleep 0.8; ok "a swipe to the left throws one away" "$(cmd notification list | grep -cE '.t.probe.[0-9]+.null')" "$((a-1))"
  screencap -p /data/local/tmp/case_nc2.png
  input tap 500 $((y+182)); sleep 1.5; ok "a tap opens the next one" "$(top)" "t.probe/.Second"; ok "... it is gone then" "$(cmd notification list | grep -cE '.t.probe.[0-9]+.null')" "$((a-2))"; ok "... and the page, too" "$(vis 'dLauncher (curtain|focus)')" ""
  nc; input swipe 540 2380 540 1000 200; sleep 0.9; ok "a swipe from the bottom closes it" "$(vis 'dLauncher (curtain|focus)')" ""; ok "... and not the app" "$(top)" "t.probe/.Second"
  $N --es do post --ei id 8 --es title "Tap me" --es text "Now" >/dev/null; sleep 1; input tap 500 220; sleep 1.2; ok "a tap on the banner opens it" "$(vis 'dLauncher banner')$(cmd notification list | grep -cE '.t.probe.[0-9]+.null')" "1"
  $N --es do post --ei id 9 --ez high false --es title "Quiet" --es text "Now" >/dev/null; sleep 1; ok "a quiet one has no banner" "$(vis 'dLauncher banner')" ""
  $N --es do post --ei id 10 --es title "Away" --es text "Now" >/dev/null; sleep 1; input swipe 500 240 500 40 120; sleep 0.8; ok "a banner can be pushed away" "$(vis 'dLauncher banner')$(cmd notification list | grep -c 't.probe|10|')" "1"
  $N --es do clear >/dev/null
fi
if [ "$1" = 3 ]; then
  input keyevent HOME; sleep 0.8; ok "the pop-ups of the phone are off" "$(settings get global heads_up_notifications_enabled)" 0
  input tap 700 60; sleep 0.8; ok "a tap leaves nothing behind" "$(vis 'dLauncher (curtain|focus)')" ""
  input swipe 950 5 950 60 300; sleep 1; ok "a short pull is taken back" "$(vis 'dLauncher (curtain|focus)')" ""
  input swipe 200 5 900 40 200; sleep 0.8; ok "a swipe along the edge is none" "$(vis 'dLauncher (curtain|focus)')" ""
  locksettings set-disabled false >/dev/null; cc; input keyevent SLEEP; sleep 1.2; input keyevent WAKEUP; sleep 1.2; L=""; dumpsys statusbar | grep -m1 mDisabled1 | grep -q "0x0" || L="dLauncher island "; ok "locked: no page, and our signs only if the phone has none" "$(vis 'dLauncher (island|curtain|focus)')" "$L"; ok "... and the phone's own pop-ups" "$(settings get global heads_up_notifications_enabled)" 1
  wm dismiss-keyguard; sleep 1.5; locksettings set-disabled true >/dev/null; ok "unlocked: the island is back" "$(vis 'dLauncher island')" "dLauncher island "
  settings put secure enabled_accessibility_services ""; sleep 1; ok "without the service the pop-ups are back" "$(settings get global heads_up_notifications_enabled)" 1; ok "... and no window is left" "$(vis 'dLauncher [a-z]*')" ""
  settings put secure enabled_accessibility_services $PK/$PK.EdgeService; sleep 2.5; ok "with it again" "$(vis 'dLauncher island')$(settings get global heads_up_notifications_enabled)" "dLauncher island 0"
fi
logcat -d -s AndroidRuntime | grep -E 'FATAL|Process: com.therafsh' | tail -4
