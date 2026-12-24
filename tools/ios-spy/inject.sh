#!/bin/bash
# Builds spy3.m and restarts SpringBoard of a running iPhone simulator with it:
#   ./inject.sh <device id from "xcrun simctl list"> [folder for the log]
# Then write a command into <folder>/cmd, for example "rec 10 name": the live layers for ten seconds.
# The next restart of the simulator removes the library again.
cd "$(dirname "$0")" || exit 1
D=$1; O=${2:-/tmp/ios-spy}; [ -n "$D" ] || { sed -n 2,5p "$0"; exit 1; }
mkdir -p "$O"
xcrun -sdk iphonesimulator clang -arch arm64 -mios-simulator-version-min=16.0 -fobjc-arc -dynamiclib -DDIR="@\"$O\"" \
    -Wno-deprecated-declarations -Wno-unused -framework Foundation -framework UIKit -framework QuartzCore \
    -framework CoreGraphics -o "$O/spy3.dylib" spy3.m || exit 1
[ "$3" = build ] && exit 0
rm -f "$O/anim.log" "$O/cmd"
board() { xcrun simctl spawn "$D" launchctl list | awk '/com.apple.SpringBoard$/{print $1}'; }
xcrun simctl spawn "$D" launchctl setenv DYLD_INSERT_LIBRARIES "$O/spy3.dylib"
OLD=$(board); ps -o comm= -p "$OLD" | grep -q SpringBoard && kill -9 "$OLD"
for i in $(seq 1 40); do [ -s "$O/anim.log" ] && break; sleep 0.5; done
xcrun simctl spawn "$D" launchctl unsetenv DYLD_INSERT_LIBRARIES
echo "SpringBoard $OLD -> $(board), log in $O/anim.log"
