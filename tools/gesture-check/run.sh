#!/bin/sh
# Compiles IosMotion.kt with Check.kt and compares them with the iPhone recordings.
cd "$(dirname "$0")" || exit 1
STUDIO="${STUDIO:-/Applications/Android Studio.app/Contents}"
export JAVA_HOME="${JAVA_HOME:-$STUDIO/jbr/Contents/Home}"
OUT="${TMPDIR:-/tmp}/gesture-check"; mkdir -p "$OUT"
sh "$STUDIO/plugins/Kotlin/kotlinc/bin/kotlinc" ../../app/src/main/java/com/therafsh/dlauncher/IosMotion.kt Check.kt Inner.kt -d "$OUT/classes" 2>&1 | grep -v "^warning\|^info" || true
CP="$OUT/classes:$STUDIO/plugins/Kotlin/kotlinc/lib/kotlin-stdlib.jar"
"$JAVA_HOME/bin/java" -cp "$CP" CheckKt data
