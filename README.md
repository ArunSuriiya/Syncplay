# SyncPlay

## 🚀 Quick Download
**Ready to test?** Download the latest release here:
[**Download SyncPlay-v1.0-release.apk**](https://github.com/ArunSuriiya/Syncplay/raw/main/dist/SyncPlay-v1.0-release.apk)

---

SyncPlay is a beginner-friendly Android app built in Kotlin with:

- Media3 ExoPlayer for local video playback
- Firebase Realtime Database for room sync and chat
- WebRTC for 1-to-1 voice chat
- MVVM + ViewBinding

## Features

- Create or join a room with a short room ID
- Play the same local MP4 or MKV file on two devices
- Sync play, pause, and seek events through Firebase
- Talk using in-room voice chat
- Send short text chat messages
- View connection, buffering, and sync status

## Project Structure

```text
SyncPlay/
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/syncplay/
│       │   ├── data/model/
│       │   ├── data/repository/
│       │   ├── ui/chat/
│       │   ├── ui/home/
│       │   ├── ui/player/
│       │   └── util/
│       └── res/
├── build.gradle.kts
├── gradle.properties
└── settings.gradle.kts
```

## Firebase Setup

1. Create a Firebase project at [Firebase Console](https://console.firebase.google.com/).
2. Add an Android app with package name `com.syncplay`.
3. Download `google-services.json`.
4. Place `google-services.json` inside `/Users/arun/Documents/code/syncplay/app/google-services.json`.
5. In Firebase Realtime Database, create a database in test mode for development.

Important:

- The current repository contains a local placeholder `google-services.json` only so the sample can compile during local smoke tests.
- Replace it with your real Firebase file before testing room creation, join, sync playback, chat, or voice chat.

Suggested Realtime Database rules for initial testing:

```json
{
  "rules": {
    ".read": true,
    ".write": true
  }
}
```

For production, you should tighten the rules and add authentication.

## Android Studio Setup

1. Open Android Studio.
2. Choose `Open` and select `/Users/arun/Documents/code/syncplay`.
3. Let Gradle sync finish.
4. If Android Studio asks to install SDK components, accept them.
5. Add your `google-services.json` file before running the app.

## How the Sync Works

1. Host creates a room.
2. Guest joins using the same room ID.
3. Both users choose the same local video from their own device.
4. When one user plays, pauses, or seeks, the app writes a playback event to Firebase.
5. The other device listens for that event and applies it with a small sync tolerance.

## How Voice Chat Works

1. Once both users are in the room, the host creates a WebRTC offer.
2. Firebase is used as the signaling layer for offer, answer, and ICE candidate exchange.
3. Audio streams then flow directly between the two devices.

Note: this example uses a free STUN server. On some mobile networks, a TURN server may be needed for more reliable connectivity.

## How to Run on a Real Android Device

1. Enable Developer Options on the phone.
2. Turn on USB debugging.
3. Connect the phone with a USB cable.
4. In Android Studio, choose the connected device from the device list.
5. Press `Run`.
6. Allow microphone and storage/video permissions when prompted.
7. Install the app on two devices to test sync playback and voice chat.

## APK Build

To build a debug APK in Android Studio:

1. Open the project.
2. Click `Build > Build Bundle(s) / APK(s) > Build APK(s)`.
3. Android Studio will show the output path after the build finishes.

## Emulator Smoke Test

You can rerun the same basic emulator test I used with:

```bash
chmod +x scripts/emulator_smoke_test.sh
scripts/emulator_smoke_test.sh
```

What it does:

1. Builds the debug APK.
2. Installs it on the connected emulator.
3. Grants microphone and video permissions.
4. Launches the app.
5. Taps `Create Room`.
6. Verifies that `PlayerActivity` becomes the top screen.
7. Saves a screenshot to `/tmp/syncplay-smoke-test.png`.

## Two Emulator Setup

Once you have a real Firebase config in place, you can prepare two already-running emulators with:

```bash
chmod +x scripts/dual_emulator_setup.sh
scripts/dual_emulator_setup.sh
```

By default it targets:

- `emulator-5554`
- `emulator-5556`

You can override them if needed:

```bash
EMULATOR_ONE=emulator-5554 EMULATOR_TWO=emulator-5556 scripts/dual_emulator_setup.sh
```

## Notes

- Both users must manually pick the same video file on their own device.
- WebRTC is audio-only in this sample.
- The current implementation is designed for 1 host + 1 guest.
- This is a strong beginner starting point, and you can expand it with authentication, better database rules, and a TURN server later.
