# Android embedded Remote-SDR runtime

This change adds Android USB permission/descriptor ownership, a connected-device
foreground service host, and a zero-copy SDRI v1 decoder.

## SDRI v1 frame layout

The decoder mirrors `:sdr-native-adapter` `IqFrameEncoder`. All fields are big-endian.

| Offset | Field | Bytes |
|---:|---|---:|
| 0 | Magic `SDRI` | 4 |
| 4 | Version (1) | 1 |
| 5 | Format (CS16=1, CF32=2, CU8=3) | 1 |
| 6 | Flags (overflow bit 0, retune-settled bit 1) | 2 |
| 8 | Sequence | 8 |
| 16 | Timestamp ns | 8 |
| 24 | Center frequency Hz | 8 |
| 32 | Sample rate Hz | 8 |
| 40 | Payload bytes | 4 |
| 44 | IQ payload | variable |

The fixed header is **44 bytes**, not 24. The decoder returns a read-only ByteBuffer
slice over the original frame and does not copy IQ bytes.

## USB and native lifecycle

The Android USB connection must remain open until the native stream and device are
stopped. VID matching is only a discovery default; production should configure exact
VID/PID and driver compatibility.

The service expects `libcomet_sdr_android.so` to export JNI methods
`NativeSdrRuntime.start(fd, port, token)` and `stop(handle)`. The start implementation
must use `libusb_wrap_sys_device` with the Android-provided descriptor and connect
that wrapped libusb handle to a driver-specific SoapySDR device factory.

Stock SoapySDR device factories do not universally accept externally opened libusb
handles. Packaging libusb and SoapySDR core alone does not make arbitrary drivers
work with Android USB descriptors. A driver-specific adapter/patch is required.
The native service must bind IPC to loopback, enforce the per-session token, expose
RX operations only, and close streams before the USB connection is closed.

## Build inputs

Run `scripts/setup_android_sdr.sh` with Android NDK and CMake installed. It builds
libusb and SoapySDR core for arm64-v8a. A selected Soapy driver source tree and the
fd-aware JNI runtime source are explicit inputs; the script intentionally does not
guess RTL-SDR, HackRF, Airspy, or another hardware driver.
