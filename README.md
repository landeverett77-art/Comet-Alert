# Comet Alert

Comet Alert is an Android read-only proximity dashboard. It uses the phone's location for the map and Bluetooth Low Energy (BLE) RSSI to estimate the range of nearby advertising devices.

## Current capabilities
- Live map centered on the phone's GPS/network location.
- BLE discovery for nearby advertising devices; device names are shown when broadcast.
- Approximate range estimate from received signal strength (RSSI), not a measured distance.
- Proximity states: signal detected, near, and close alert.
- Vibration and Android notification when a new BLE device is first detected.
- Station on/off, pause/resume scanning, and hold/release the currently selected target.
- Website availability monitor for `https://fset.inc` (`fset_page`), checked every 60 seconds with transition-only `HTTP_ERROR`, `DOWN`, and `RESTORED` alerts.
- Radio category labels: HF, VHF, UHF, FM, and RF.

## Map providers
- OpenStreetMap remains embedded in Comet Alert as the live dashboard map and works without a key.
- The Earth / Satellite button opens the installed Google Maps app at the phone's current location in satellite imagery mode. Google Maps supplies its own aerial imagery, terrain context, roads, and landmarks.
- No Google Maps SDK dependency, API key, or billing setup is required by Comet Alert for this handoff. Satellite imagery availability depends on the installed Maps app and network coverage.

## Hardware and location limits
- BLE RSSI does not reveal beacon GPS coordinates. The map pin marks this phone, not the beacon.
- HF, VHF, UHF, FM, and RF are category labels in this build. Selecting one does not tune a receiver or scan radio spectrum. Actual RF monitoring requires a supported external receiver and a defined device/protocol integration.
- Cellular, Wi-Fi, and Bluetooth interface selection is not performed by this read-only monitor.
- Scanning runs while the app is in the foreground. Android may stop activity-based scanning when the app is backgrounded or the screen is off.
- BLE device identities remain in local app memory and are not uploaded. The FSET page monitor makes an HTTP GET request to its configured endpoint.

## Permissions
- Fine/coarse location: show this phone's position on the map.
- Bluetooth scan/connect: discover BLE advertisements on Android 12 and later.
- Internet/network state: load OpenStreetMap tiles and check the FSET page.
- Notifications and vibration: local proximity and website-status alerts.

Grant precise location and Bluetooth permissions for full functionality. Enable Location and Bluetooth in Android Settings.

## Build
Requirements: JDK 17, Android SDK 34, Gradle wrapper 8.7.
Run `./gradlew assembleDebug` for a local Gradle build, or `mkdir -p dist && docker compose run --build --rm android-apk` to build and export through Docker Compose.
Gradle APK output: `app/build/outputs/apk/debug/app-debug.apk`. Docker Compose export: `dist/comet-alert-debug.apk`.
GitHub Actions builds with Docker Compose and uploads `dist/comet-alert-debug.apk` as the `comet-alert-debug-apk-compose` artifact.
