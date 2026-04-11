#!/bin/zsh

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
ADB_BIN="${ADB_BIN:-$HOME/Library/Android/sdk/platform-tools/adb}"
JAVA_HOME_DEFAULT="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
JAVA_HOME_VALUE="${JAVA_HOME:-$JAVA_HOME_DEFAULT}"
DEVICE_SERIAL="${DEVICE_SERIAL:-}"
SCREENSHOT_PATH="${SCREENSHOT_PATH:-/tmp/syncplay-smoke-test.png}"

if [[ ! -x "$ADB_BIN" ]]; then
  echo "adb not found at: $ADB_BIN"
  exit 1
fi

ADB_CMD=("$ADB_BIN")
if [[ -n "$DEVICE_SERIAL" ]]; then
  ADB_CMD+=("-s" "$DEVICE_SERIAL")
fi

echo "Using project: $ROOT_DIR"
echo "Using JAVA_HOME: $JAVA_HOME_VALUE"

cd "$ROOT_DIR"

JAVA_HOME="$JAVA_HOME_VALUE" ./gradlew assembleDebug

"${ADB_CMD[@]}" wait-for-device
"${ADB_CMD[@]}" install -r app/build/outputs/apk/debug/app-debug.apk

# Grant runtime permissions so the smoke test can move into the player screen.
"${ADB_CMD[@]}" shell pm grant com.syncplay android.permission.RECORD_AUDIO || true
"${ADB_CMD[@]}" shell pm grant com.syncplay android.permission.READ_MEDIA_VIDEO || true

"${ADB_CMD[@]}" shell am force-stop com.syncplay || true
"${ADB_CMD[@]}" logcat -c || true

"${ADB_CMD[@]}" shell monkey -p com.syncplay -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 2

# Tap the center of the "Create Room" button as rendered on the default test device.
"${ADB_CMD[@]}" shell input tap 540 648
sleep 3

TOP_ACTIVITY="$("${ADB_CMD[@]}" shell dumpsys activity activities | grep -m 1 'topResumedActivity=')"
echo "Top activity: $TOP_ACTIVITY"

if [[ "$TOP_ACTIVITY" != *"com.syncplay/.ui.player.PlayerActivity"* ]]; then
  echo "Smoke test failed: PlayerActivity did not become the top activity."
  exit 1
fi

"${ADB_CMD[@]}" exec-out screencap -p > "$SCREENSHOT_PATH"
echo "Smoke test passed."
echo "Screenshot saved to: $SCREENSHOT_PATH"
