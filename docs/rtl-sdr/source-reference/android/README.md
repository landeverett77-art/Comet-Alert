# Android RTL-SDR adapter

Use Android's USB Host API for discovery and user-granted device access, then
bridge a compatible native `librtlsdr` build through JNI to the shared API in
`integration/include/rtl_sdr_backend.h`.

## Required flow

1. Declare `android.hardware.usb.host` as an optional or required feature
   according to the app's device support policy.
2. Enumerate candidate USB devices with `UsbManager`; match supported RTL2832U
   tuner USB IDs rather than assuming every RTL2832U-labelled dongle has the
   same tuner or crystal.
3. Request permission with `UsbManager.requestPermission()`. Do not attempt
   to open a device before the user grants access.
4. Pass the granted USB connection/file descriptor into the native USB layer
   using a maintained Android-compatible libusb/librtlsdr integration.
5. Map native operations to the shared backend API. Deliver IQ data off the
   main/UI thread and provide cancellation and close handling.
6. Close native handles and the Android USB connection on disconnect, service
   stop, or app shutdown.

## Android-specific requirements

- USB Host support and an OTG-capable host connection are required.
- Keep USB permission and connection lifecycle in Android/Kotlin code.
- Keep blocking reads and DSP off the main thread.
- Handle detach broadcasts and reacquire permission after reconnect.
- Do not include the repository's Windows `.sys`, `.inf`, or `.cat` files
  in an Android APK; Android cannot load Windows kernel drivers.

No Android Gradle module or native adapter is present in this legacy-driver
repository yet. This document defines the integration boundary; it is not a
claim of a tested Android build.
