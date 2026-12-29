# Comet Alert

Comet Alert is an Android monitoring dashboard combining BLE proximity alerts,
GPS location, a Google Maps dashboard, and remote camera/status-page monitoring.
The repository also preserves the existing SDR receiver and remote-control
prototypes as integration sources.

## Android app

- Native Kotlin Android application (`app/`).
- BLE scanning and proximity estimates with alert, audio, vibration, and
  notification feedback.
- GPS location tracking and map markers.
- Google Maps with Street, Satellite/Earth, and Terrain map modes.
- Camera/status endpoint monitoring with state-change alerts.
- Android SDK 34, Gradle 8.7, JDK 17.

### Build

```bash
./gradlew clean assembleDebug
```

The APK is generated at `app/build/outputs/apk/debug/app-debug.apk`.

Google Maps requires a Maps SDK API key. Supply it through a Gradle property
or environment variable:

```bash
./gradlew assembleDebug -PMAPS_API_KEY=YOUR_MAPS_API_KEY
```

or set the `MAPS_API_KEY` environment variable. Do not commit real API keys.

### Docker build

```bash
mkdir -p dist
MAPS_API_KEY=YOUR_MAPS_API_KEY docker compose run --build --rm android-apk
```

The exported APK is written to `dist/comet-alert-debug.apk`.

## SDR and radio integration

Existing receiver/control sources include:

- `RX_Hack_sanw_v5.py` — HackRF receiver flowgraph.
- `RX_SdrPlay_sanw_v5.py` and `RX_SdrPlay_sanw_v5.grc` — SDRplay receiver.
- `GpredictOmnirig.py` — Gpredict/OmniRig frequency-control prototype.
- `remote_SDR.js`, `remote_RX.js`, `remote_TX.js`, and related audio/control
  files — remote SDR interface prototype.

The planned radio categories are **FM, RF, HF, VHF, and UHF**. RTL-SDR is being
added as another receiver backend; it must not replace or break existing
receiver paths.

RTL-SDR integration references and the shared C API contract are consolidated
under [docs/rtl-sdr](docs/rtl-sdr/README.md). The native Android RTL-SDR adapter
is not yet implemented or build-verified. The archived Windows BDA `.sys`
driver files are not Android drivers and must never be packaged in the APK.

## Repository layout and provenance

- `app/` — Android application source and resources.
- `docs/rtl-sdr/` — consolidated RTL-SDR platform/API integration references.
- Root SDR scripts and web assets — retained receiver/control prototypes.
- Legacy Windows driver and Android SDK/tooling files — retained as archive
  material; excluded from the Android Docker build context where appropriate.

The earlier `github-automation-android` repository contains an older Comet
Alert prototype using OSMDroid. Its distance-sensitive BLE audio cue has been
ported into the canonical app as an independent, lifecycle-managed audio
component. The current app already has the stronger Google Maps dashboard,
BLE lifecycle handling, notifications, camera/status monitoring, and Docker-
based CI, so those older implementations were not copied over. The OSMDroid
map and its phone-location marker behavior were intentionally not ported; BLE
RSSI does not provide a beacon's GPS position or bearing. See
[`docs/migrations/github-automation-android.md`](docs/migrations/github-automation-android.md)
for the migration inventory and source-repository retirement checklist.

## CI

GitHub Actions builds the Android APK using Docker Compose and uploads the
artifact. A successful workflow run is required before treating a commit as
build-verified.