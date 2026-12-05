#!/usr/bin/env bash
# Captures the docs media: runs the MediaTourTest on the connected device/emulator while
# recording the screen, then pulls PNGs and tour.mp4 into docs/media/ (and tour.gif if ffmpeg exists).
# Usage: scripts/capture-media.sh   (override ADB=/path/to/adb if adb is not at the default)
set -u

# Git Bash would rewrite /sdcard paths into Windows paths for adb unless this is set.
export MSYS_NO_PATHCONV=1
# The project builds with JDK 21; override with HOMEDECK_JAVA_HOME if it moves.
export JAVA_HOME="${HOMEDECK_JAVA_HOME:-C:/Program Files/Microsoft/jdk-21.0.12.8-hotspot}"

ADB="${ADB:-/c/Android/Sdk/platform-tools/adb.exe}"
PKG=com.homedeck
TEST_PKG=com.homedeck.test
DEVICE_MEDIA=files/media   # relative to the app data dir; read with run-as (debug build)
DEVICE_VIDEO=/sdcard/tour.mp4

cd "$(dirname "$0")/.." || exit 1

echo "==> Building and installing debug + androidTest APKs"
./gradlew installDebug installDebugAndroidTest || { echo "Install failed"; exit 1; }

echo "==> Clearing previous device output"
"$ADB" shell "run-as $PKG rm -rf $DEVICE_MEDIA; rm -f $DEVICE_VIDEO"

echo "==> Starting screenrecord"
"$ADB" shell screenrecord --bit-rate 4000000 --time-limit 170 "$DEVICE_VIDEO" >/dev/null 2>&1 &
REC_PID=$!
sleep 2

echo "==> Running MediaTourTest"
RESULT=$("$ADB" shell am instrument -w -e mediaTour true -e class com.homedeck.MediaTourTest \
    "$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" 2>&1)
echo "$RESULT" | tail -n 25
if echo "$RESULT" | grep -q "^OK (1 test)"; then
    echo "==> Tour completed"
else
    echo "==> Tour did NOT complete cleanly (see output above); pulling whatever was captured"
fi

echo "==> Stopping screenrecord"
"$ADB" shell "pkill -INT screenrecord 2>/dev/null || killall -INT screenrecord 2>/dev/null"
wait "$REC_PID" 2>/dev/null

echo "==> Clearing docs/media"
rm -f docs/media/*.png docs/media/*.mp4 docs/media/*.gif
mkdir -p docs/media

echo "==> Pulling screenshots and video"
STAGE=$(mktemp -d)
"$ADB" exec-out run-as "$PKG" tar -cf - "$DEVICE_MEDIA" | tar -xf - -C "$STAGE"     || echo "No screenshots pulled"
cp "$STAGE/$DEVICE_MEDIA/"*.png docs/media/ 2>/dev/null || echo "No PNGs found"
rm -rf "$STAGE"
"$ADB" pull "$DEVICE_VIDEO" docs/media/tour.mp4 || echo "No video pulled"
"$ADB" shell "rm -f $DEVICE_VIDEO" >/dev/null 2>&1

if command -v ffmpeg >/dev/null 2>&1 && [ -f docs/media/tour.mp4 ]; then
    echo "==> Making docs/media/tour.gif (480 wide, 10 fps)"
    ffmpeg -y -loglevel error -i docs/media/tour.mp4 \
        -vf "fps=10,scale=480:-1:flags=lanczos,split[a][b];[a]palettegen[p];[b][p]paletteuse" \
        docs/media/tour.gif
else
    echo "==> ffmpeg not found or no video; skipping tour.gif"
fi

# The tour leaves the LAN dashboard running with a fixed test code: screenshot it from this PC.
BROWSER=""
for b in "/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe" "/c/Program Files/Google/Chrome/Application/chrome.exe"; do
    [ -x "$b" ] && { BROWSER="$b"; break; }
done
if [ -n "$BROWSER" ]; then
    echo "==> Web dashboard screenshots"
    # Instrumentation kills the app when it ends: relaunch it (its saved settings start the server) and re-enable demo data.
    "$ADB" shell am start -n "$PKG/.MainActivity" >/dev/null
    sleep 4
    "$ADB" shell am broadcast -a com.homedeck.DEMO -n "$PKG/com.homedeck.glucose.demo.DemoReceiver" --es scenario NORMAL >/dev/null
    sleep 3
    "$ADB" forward tcp:18080 tcp:8080 >/dev/null  # 18080 locally: 8080 is often taken on dev PCs
    for tab in glucose deck settings; do
        "$BROWSER" --headless=new --disable-gpu --hide-scrollbars --window-size=1280,820 --virtual-time-budget=6000             --user-data-dir="$(mktemp -d)" --screenshot="$(cygpath -w "$PWD/docs/media/web-$tab.png")"             "http://localhost:18080/#code=HDTOURTEST&tab=$tab" >/dev/null 2>&1 || echo "web-$tab screenshot failed"
    done
    "$ADB" forward --remove tcp:18080 >/dev/null 2>&1
else
    echo "==> No Edge/Chrome found; skipping web dashboard screenshots"
fi

echo "==> Done:"
ls -1 docs/media
