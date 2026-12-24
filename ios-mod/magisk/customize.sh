# POCO Launcher iOS Motion: replaces the launcher's system APK systemlessly.
PKG=com.mi.android.globallauncher
MOD_VC=539320407

ui_print " "
ui_print "  POCO Launcher - iOS Motion"
ui_print " "

[ "$BOOTMODE" = "true" ] || abort "! Install from the Magisk / KernelSU / APatch app, not from recovery"
[ "$(getprop ro.build.version.sdk)" -ge 33 ] || abort "! Needs Android 13 or newer"

# The system copy (on /product, /system ...), not a store update in /data.
SYS_DIR=""
for p in $(dumpsys package "$PKG" 2>/dev/null | sed -n 's/.*codePath=\(\/[^ ]*\).*/\1/p'); do
  case "$p" in
    /data/*) continue ;;
  esac
  if [ -d "$p" ]; then SYS_DIR="$p"; break; fi
done
[ -n "$SYS_DIR" ] || abort "! $PKG is not a system app on this phone"

APK_NAME=""
for a in "$SYS_DIR"/*.apk; do
  if [ -f "$a" ]; then APK_NAME="$(basename "$a")"; break; fi
done
[ -n "$APK_NAME" ] || abort "! No APK inside $SYS_DIR"

# Never downgrade: a newer launcher than the modded one would see its database go backwards.
CUR_VC=$(dumpsys package "$PKG" | sed -n 's/.*versionCode=\([0-9]*\).*/\1/p' | sort -n | tail -n1)
ui_print "- Launcher on the phone: $SYS_DIR/$APK_NAME (versionCode $CUR_VC)"
if [ -n "$CUR_VC" ] && [ "$CUR_VC" -ge "$MOD_VC" ]; then
  abort "! The phone has a newer POCO Launcher ($CUR_VC) than this mod ($MOD_VC). Rebuild the mod from the phone's current APK."
fi

case "$SYS_DIR" in
  /system/*) TARGET="$MODPATH$SYS_DIR" ;;
  /product/*|/system_ext/*|/vendor/*|/odm/*) TARGET="$MODPATH/system$SYS_DIR" ;;
  *) abort "! Unsupported location $SYS_DIR" ;;
esac

mkdir -p "$TARGET"
mv -f "$MODPATH/payload/POCOLauncher-iOS.apk" "$TARGET/$APK_NAME"
touch "$TARGET/.replace"   # hide the stock oat/vdex compiled for the original APK
rm -rf "$MODPATH/payload"
set_perm_recursive "$MODPATH" 0 0 0755 0644

ui_print "- Installed to $SYS_DIR (systemless)"
ui_print "- After reboot Android keeps your home screen layout."
ui_print "- Live tuning from a PC:"
ui_print "    adb shell settings put global ios_anim_slowmo 4"
ui_print "    adb shell settings put global ios_anim_enabled 0"
ui_print "- The module's Action button toggles slow motion."
