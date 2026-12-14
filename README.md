# Comet Alert

Comet Alert is an Android app that scans for nearby Bluetooth beacons and warns the user when one is close.

Features include GPS location tracking, Bluetooth LE scanning, an OSMDroid map, proximity-based audio and vibration alerts, map markers, and stale-target cleanup.

## Requirements

- Android Studio
- JDK 17
- Android SDK 34
- A device or emulator

## Build

Open the project in Android Studio and let Gradle sync, or run:

```bash
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

The Gradle wrapper pins Gradle 8.7. GitHub Actions builds this APK with JDK 17 and uploads it as an artifact.
