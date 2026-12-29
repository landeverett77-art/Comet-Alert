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


## Bench verification

### Uniden SDS identity and status verification

The read-only verifier checks the scanner's response envelopes for `MDL`, `VER`, `GSI`, and `PSI`. It validates the XML body returned by GSI/PSI and reports the `V_Screen` attribute when present. It does not send Waterfall entry, tuning, memory-write, or transmit commands.

Serial connection:

```bash
python -m pip install pyserial
python scripts/verify_uniden_serial.py --serial /dev/ttyACM0
```

SDS200 UDP connection:

```bash
python scripts/verify_uniden_serial.py --udp-host 192.0.2.10 --udp-port 50536
```

Use the actual scanner IP and assigned serial device. On Windows, use the assigned `COMx` port; on macOS, use the `/dev/cu.usbmodem*` device. Defaults are 115200 baud, 0.25-second serial settle time, and a 1-second UDP timeout. A valid transport response must include the expected command envelope; GSI and PSI must contain well-formed XML. No response or malformed response is reported as a verification failure.

### Start the local native adapter

Build the JVM distribution, provide a fresh local-only token, and start the adapter:

```bash
./gradlew :sdr-native-adapter:installDist
export SDR_ADAPTER_TOKEN="$(python -c 'import secrets; print(secrets.token_urlsafe(32))')"
./sdr-native-adapter/build/install/sdr-native-adapter/bin/sdr-native-adapter
```

The example token must remain local; do not commit it, paste it into logs, or reuse it outside this verification session. The adapter listens on loopback by default (127.0.0.1:18765). A successful process start is not proof that the SDR hardware opened successfully: confirm the detected driver, hardware, serial, formats, and RX-only capability log lines.

### Required physical sign-off

Record the scanner model/firmware, USB/serial device, raw MDL/VER/GSI/PSI responses, adapter capability output, and results of the Waterfall enter/exit lifecycle test. Confirm the standard PSI/GSI polling loops are suspended during Waterfall ownership and resumed only after confirmed exit. Test disconnect/reconnect recovery and ensure no competing serial command loop runs while the waterfall stream owns the bus. No physical test result is implied by CI.
