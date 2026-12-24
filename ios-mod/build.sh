#!/usr/bin/env bash
# Builds the iOS-motion POCO Launcher and its Magisk module.
#   ./build.sh [path/to/original.apk]
# Output: out/POCOLauncher-iOS.apk and out/POCOLauncher-iOS-magisk.zip
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
IN_APK="${1:-}"
if [ -z "$IN_APK" ]; then
  IN_APK="$(ls "$HERE"/../*.apk | head -n1)"
fi
[ -f "$IN_APK" ] || { echo "original APK not found"; exit 1; }

SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -n1)"
AJ="$(ls "$SDK"/platforms/*/android.jar | sort -V | tail -n1)"
if [ -z "${JAVA_HOME:-}" ] && [ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]; then
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
fi
export PATH="$JAVA_HOME/bin:$PATH"
command -v apktool >/dev/null || { echo "apktool missing (brew install apktool)"; exit 1; }

B="$HERE/build"
OUT="$HERE/out"
rm -rf "$B"
mkdir -p "$B" "$OUT"

echo "==> 1/7 decode smali (resources stay untouched)"
apktool d -r -f -o "$B/decoded" "$IN_APK" >/dev/null

echo "==> 2/7 patch smali"
python3 "$HERE/tools/patch_smali.py" "$B/decoded"

echo "==> 3/7 assemble patched dex"
apktool b -o "$B/rebuilt.apk" "$B/decoded" >/dev/null

echo "==> 4/7 compile ios.anim helper"
mkdir -p "$B/stubs" "$B/classes" "$B/dex"
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$AJ" -d "$B/stubs" $(find "$HERE/stubs" -name '*.java')
javac -nowarn -Xlint:-options -source 8 -target 8 -bootclasspath "$AJ" -classpath "$B/stubs" -d "$B/classes" $(find "$HERE/src" -name '*.java')
(cd "$B/stubs" && jar cf ../stubs.jar .)
"$BT/d8" --release --min-api 33 --lib "$AJ" --classpath "$B/stubs.jar" --output "$B/dex" $(find "$B/classes" -name '*.class')

echo "==> 5/7 merge into the original APK"
python3 "$HERE/tools/merge_apk.py" "$IN_APK" "$B/rebuilt.apk" "$B/dex/classes.dex" "$B/unsigned.apk"
"$BT/zipalign" -p -f 4 "$B/unsigned.apk" "$B/aligned.apk"

echo "==> 6/7 sign"
KS="$HERE/keystore/ios-mod.jks"
PW_FILE="$HERE/keystore/password.txt"
if [ ! -f "$KS" ]; then
  mkdir -p "$HERE/keystore"
  python3 -c 'import secrets; print(secrets.token_hex(12), end="")' > "$PW_FILE"
  keytool -genkeypair -keystore "$KS" -alias iosmod -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$(cat "$PW_FILE")" -keypass "$(cat "$PW_FILE")" \
    -dname "CN=iOS Motion Mod, O=Personal" >/dev/null 2>&1
fi
IOSMOD_PW="$(cat "$PW_FILE")" "$BT/apksigner" sign --ks "$KS" --ks-key-alias iosmod --ks-pass env:IOSMOD_PW --key-pass env:IOSMOD_PW \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
  --out "$OUT/POCOLauncher-iOS.apk" "$B/aligned.apk"
"$BT/apksigner" verify "$OUT/POCOLauncher-iOS.apk" 2>&1 | grep -v "^WARNING" || true
"$BT/apksigner" verify "$OUT/POCOLauncher-iOS.apk" >/dev/null 2>&1

echo "==> 7/7 Magisk module"
M="$B/module"
rm -rf "$M"
cp -R "$HERE/magisk" "$M"
mkdir -p "$M/payload"
cp "$OUT/POCOLauncher-iOS.apk" "$M/payload/POCOLauncher-iOS.apk"
MOD_VC="$("$BT/aapt2" dump badging "$OUT/POCOLauncher-iOS.apk" | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" | head -n1)"
sed -i '' "s/^MOD_VC=.*/MOD_VC=$MOD_VC/" "$M/customize.sh"
grep -q "^MOD_VC=$MOD_VC\$" "$M/customize.sh" || { echo "could not set MOD_VC"; exit 1; }
rm -f "$OUT/POCOLauncher-iOS-magisk.zip"
(cd "$M" && zip -qr -X "$OUT/POCOLauncher-iOS-magisk.zip" .)

ls -la "$OUT"
echo "done"
