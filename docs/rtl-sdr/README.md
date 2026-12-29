# RTL-SDR integration in Comet Alert

This directory consolidates the cross-platform RTL2832U reference material from
`landeverett77-art/other-rtl2832u-driver` into the Comet Alert application
repository. The original driver archive remains separate until the native
backend is implemented and verified.

## Application integration target

Comet Alert's Android app currently uses a native Kotlin dashboard, BLE
proximity monitoring, camera/status monitoring, GPS, and Google Maps. The
existing HackRF and SDRplay receiver scripts and remote SDR control assets
remain in the repository root pending a safe source-layout migration.

RTL-SDR is an additional receiver backend, not a replacement for the existing
receiver paths. The intended radio categories remain FM, RF, HF, VHF, and UHF.

## Important driver distinction

The legacy `.sys`, `.inf`, and `.cat` files are Windows BDA/kernel-driver
assets. They cannot be loaded by Android. Modern Android RTL-SDR capture needs
USB Host permission and a compatible native userspace stack such as
`librtlsdr` with Android-compatible USB transport, exposed to Kotlin through
JNI.

## Consolidated reference files

- `android/README.md` — Android USB Host, permission, detach/reconnect, JNI,
  and background-read requirements.
- `integration/README.md` — shared backend architecture and status.
- `include/rtl_sdr_backend.h` — platform-neutral C API contract.
- `linux/README.md` — Linux userspace/udev requirements.
- `windows/README.md` — WinUSB and legacy BDA distinction.

## Implementation status

This is reference material and an API contract only. No native RTL-SDR
adapter is included in this migration commit, and no Android RTL-SDR build is
claimed. Next implementation work is a dedicated Android library/native
module, pinned native dependencies, USB permission handling, JNI bridge,
CMake/ABI configuration, and receiver lifecycle tests.

## Source repositories

- Application: https://github.com/landeverett77-art/Comet-Alert
- Driver reference: https://github.com/landeverett77-art/other-rtl2832u-driver/tree/feature/rtl2832u-sdr-integration
- Earlier receiver prototype: https://github.com/landeverett77-art/github-automation-android
- Remote-SDR fork: https://github.com/landeverett77-art/Remote-SDR
