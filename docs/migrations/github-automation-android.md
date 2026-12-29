# Migration review: github-automation-android

Source: https://github.com/landeverett77-art/github-automation-android  
Reviewed branch: `main`  
Reviewed source commit: `55dc00613ac288699f85e3813b61ad1291ea6236`  
Destination: `landeverett77-art/Comet-Alert`  
Destination branch: `integration/github-automation-android`

## Decision

Treat this repository as a temporary legacy Comet Alert prototype. The canonical
application remains `Comet-Alert`; do not replace its newer Android app,
Google Maps dashboard, SDR work, or CI configuration with this older project.

## Material introduced

- Ported the prototype's distance-sensitive BLE audio cue into
  `app/src/main/java/com/example/cometalert/ProximityAudio.kt`.
- The audio engine reads the nearest fresh BLE RSSI-derived range, changes its
  tone frequency and pulse interval with estimated distance, and stops with
  BLE scan shutdown or failure.
- It is isolated from the UI and receiver implementation. It does not claim
  to determine target bearing or target GPS position.

## Reviewed and intentionally not copied

| Source material | Destination decision |
|---|---|
| Older OSMDroid map and markers | Not copied. Canonical app already uses Google Maps and its map pin correctly represents the phone location, not a BLE beacon's GPS position. |
| Older BLE scan loop and Axon-only matching | Not copied. Canonical app has broader BLE discovery, better lifecycle handling, target hold, dashboard controls, notifications, and clearer RSSI limitations. |
| `CameraMonitor.kt` | Not copied. Canonical app already contains a stronger implementation with a supervised coroutine scope, cancellation handling, state-transition notifications, and bounded polling interval. |
| Old `ProximityAudio` inner class | Its unique distance-sensitive audio behavior was extracted and ported as the standalone class above; the old Activity and its coupled thread lifecycle were not copied. |
| Android Gradle workflow | Not copied. Canonical CI already builds the app through Docker Compose, uses concurrency control and read-only contents permissions, and uploads the APK artifact. |
| Dockerfile and Compose build | Not copied. Canonical repository already has its own Docker-based Android build and supports its Maps API key configuration. |
| README/build instructions | Reviewed; canonical README now records this migration and the source retirement checklist. |

## Compatibility and scope

- Preserve the canonical Android SDK, Gradle, Kotlin, and JDK configuration.
- Preserve the wireless, receive-only SDR architecture. This migration adds no
  USB dongle driver, Shizuku dependency, privileged service, or transmit path.
- Keep the established radio categories FM, RF, HF, VHF, and UHF unchanged.
- BLE RSSI range remains an estimate; it is not a radio-frequency receiver,
  beacon GPS coordinate, or direction-finding measurement.
- The audio cue is optional feedback layered alongside the existing new-target
  beep, vibration, and notification behavior. If device testing finds it too
  intrusive, expose a user preference or disable the cue without removing the
  existing alert paths.

## Source retirement checklist

Do not delete the source repository until all of the following are verified:

1. This migration branch is merged into canonical `main`.
2. The Android CI workflow succeeds on the merged commit and publishes the APK.
3. The audio lifecycle is tested on a physical Android device: BLE scan start,
   pause/stop, scan failure, background/foreground, and repeated resume.
4. The source repository has no remaining unique files, assets, credentials,
   uploads, or unreviewed branches needed by Comet Alert.
5. The canonical repository contains the complete useful material and this
   provenance record.

A static code review or successful compilation alone is not proof of physical
device audio behavior. Keep the source repository until the checklist is met.
