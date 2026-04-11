#!/bin/bash
# SyncPlay Deployment Script

# Use Android Studio's bundled JDK for compatibility
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"

echo "🚀 Building APK..."
./gradlew assembleDebug

if [ $? -eq 0 ]; then
    APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
    echo "📦 Build successful. Locating devices..."
    
    # Get list of connected devices
    DEVICES=$(/Users/arun/Library/Android/sdk/platform-tools/adb devices | grep -v "List" | grep "device" | awk '{print $1}')
    
    if [ -z "$DEVICES" ]; then
        echo "❌ No devices found!"
        exit 1
    fi

    for device in $DEVICES; do
        echo "📲 Installing on $device..."
        /Users/arun/Library/Android/sdk/platform-tools/adb -s $device install -r -g $APK_PATH &
    done
    
    wait
    echo "✅ Successfully deployed to all devices!"
else
    echo "❌ Build failed!"
    exit 1
fi
