#!/bin/zsh

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
ADB_BIN="${ADB_BIN:-$HOME/Library/Android/sdk/platform-tools/adb}"
EMULATOR_ONE="${EMULATOR_ONE:-emulator-5554}"
EMULATOR_TWO="${EMULATOR_TWO:-emulator-5556}"
JAVA_HOME_DEFAULT="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
JAVA_HOME_VALUE="${JAVA_HOME:-$JAVA_HOME_DEFAULT}"

cd "$ROOT_DIR"

JAVA_HOME="$JAVA_HOME_VALUE" ./gradlew assembleDebug

for SERIAL in "$EMULATOR_ONE" "$EMULATOR_TWO"; do
  "$ADB_BIN" -s "$SERIAL" wait-for-device
  "$ADB_BIN" -s "$SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk
  "$ADB_BIN" -s "$SERIAL" shell pm grant com.syncplay android.permission.RECORD_AUDIO || true
  "$ADB_BIN" -s "$SERIAL" shell pm grant com.syncplay android.permission.READ_MEDIA_VIDEO || true
  "$ADB_BIN" -s "$SERIAL" shell am force-stop com.syncplay || true
  "$ADB_BIN" -s "$SERIAL" shell monkey -p com.syncplay -c android.intent.category.LAUNCHER 1 >/dev/null
done

echo "SyncPlay is installed and launched on:"
echo "  $EMULATOR_ONE"
echo "  $EMULATOR_TWO"
echo
echo "Next manual steps after adding a real Firebase config:"
echo "1. On emulator 1, tap Create Room."
echo "2. On emulator 2, enter the shown room ID and tap Join Room."
echo "3. Pick the same video file on both devices."
echo "4. Test play, pause, and seek from each side."
