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



## LAN gateway discovery and pinned TLS

Android uses `NsdManager` to discover `_comet-sdr._tcp.` and resolves the
advertised host and port. `GatewayAutoConnector` then calls the authenticated
capabilities endpoint through OkHttp. The resolved DNS hostname is retained for
TLS hostname verification; do not replace it with an IP literal.

A self-signed certificate needs **both** a trust anchor and a pin.
OkHttp `CertificatePinner` alone does not bypass normal certificate-chain
validation. Provision the gateway's public certificate to the app through the
approved pairing/managed-provisioning path, load it with
`GatewayHttpClient.readCertificate(inputStream)`, and pass that certificate
plus its SPKI pin to `GatewayAutoConnector`. The client builds a dedicated
trust store containing that certificate, retains the default hostname
verifier, and enforces the SPKI pin. No trust-all manager or hostname bypass
is used.

Calculate the SPKI pin on the gateway:

```bash
openssl x509 -in /etc/comet-alert/gateway.crt -pubkey -noout \
  | openssl pkey -pubin -outform DER \
  | openssl dgst -sha256 -binary \
  | openssl base64 -A
```

Prefix the result with `sha256/` for OkHttp's pin format. Provision the
certificate, hostname/SAN, and pin as one authenticated pairing operation.
On certificate/key rotation, update the trusted certificate and pin together
before switching the gateway; support current and next pins during a planned
rotation. Never commit the private key or embed a pin derived from an
unverified network connection.

## Direct USB Ethernet link (RNDIS / NCM)

For a Linux embedded board acting as USB gadget, use CDC-NCM where supported
or RNDIS as a compatibility fallback. Configure only one gadget function.
The supplied `deploy/network/usb0.network` assigns the board's gadget NIC
`192.168.77.1/24`; configure Android's USB Ethernet interface as
`192.168.77.2/24`, with no gateway or DNS for this isolated point-to-point
link. If the handset firmware does not expose static USB-network settings,
use a board-side DHCP service or an approved device-management mechanism;
an ordinary unprivileged Android app cannot assign a system interface IP.

Set `COMET_SDR_ADVERTISE_IP=192.168.77.1` and
`COMET_SDR_ADVERTISE_HOST=<certificate-SAN-hostname>` in the gateway
environment file so mDNS advertises the USB-reachable address and TLS name.
The gateway listens on TCP 8443; mDNS uses UDP 5353. The sidecar remains
loopback-only on TCP 18765. See `deploy/network/README.md` and
`deploy/systemd/README.md` for board configuration, firewall, and service
ordering. The gateway systemd unit requires the sidecar unit; the sidecar's
startup readiness check must succeed on 127.0.0.1:18765 before systemd starts
the gateway.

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


## Android RTL-SDR native backend (no Shizuku)

The Android app builds its own Bionic-compatible native RTL-SDR stack with the
Android NDK and CMake for `arm64-v8a` and `x86_64`. It does not package or
load a Linux/glibc desktop `librtlsdr.so`.

The build pins the Android-capable RFAnalyzer librtlsdr/libusb source revision
`d19c715823591dee1bbea0d7f375c9f6d383b826`. Its `rtlsdr_open_fd()` entry
point wraps the descriptor with `libusb_wrap_sys_device()`, then shares the
normal RTL2832U initialization path. The CMake target compiles the libusb
USBFS backend and librtlsdr tuner sources with the NDK toolchain and links
Android system libraries; Gradle packages the resulting JNI and libusb shared
objects per ABI.

At runtime, `UsbSdrBridge` requests the normal Android USB permission and
opens the selected `UsbDevice` with `UsbManager.openDevice()`. The
`AndroidRtlSdrNativeBridge` passes that connection's file descriptor to JNI.
It keeps the `UsbDeviceConnection` alive until `nativeClose()` has completed
librtlsdr/libusb teardown. The JNI surface contains only RX configuration,
synchronous CU8 reads, and close; it has no transmit, PTT, PA, or bias-tee
entry points.

Build configuration is in `app/build.gradle.kts` and
`app/src/main/cpp/CMakeLists.txt`. The source fork is GPL-2.0-or-later;
retain its license and notices and review distribution obligations before
shipping the APK. No Shizuku dependency, user service, or privileged service
is required or included in this path.

The first implementation deliberately exposes CU8 from JNI. Conversion into
the app's existing SDRI/CS16 stream contract should occur in the Android
adapter layer, with partial reads and cancellation represented explicitly.
The synchronous librtlsdr read can block; production streaming must execute
it on the dedicated SDR worker and stop/close it from the lifecycle owner.

CI can validate the two ABI builds and JNI linkage, but cannot prove that a
particular handset USB host controller, OTG adapter, or RTL-SDR dongle works.
Physical sign-off must verify permission grant, tuner initialization, tuning,
sample continuity, disconnect recovery, and descriptor teardown on hardware.
