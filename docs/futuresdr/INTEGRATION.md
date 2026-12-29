# FutureSDR integration boundary

## Decision

Use **FutureSDR as an optional native DSP runtime**, not the Android SDR
Toolchain's USB hardware-driver bundle.

The supplied `FutureSDR/android-sdr-toolchain` repository builds Android
shared libraries for libusb, RTL-SDR, HackRF, HydraSDR and SoapySDR. Those
drivers are designed around locally attached SDR hardware. They are not the
wireless IQ transport and must not be copied into Comet Alert's Android app.

FutureSDR itself is a separate Rust asynchronous DSP runtime. Its flowgraph
and scheduler model is the relevant part of the reference. The FutureSDR
project currently describes itself as experimental and recommends developing
larger applications in a clone/sub-crate rather than assuming a stable
standalone dependency API. Pin a reviewed upstream revision before enabling
it in a release build.

## Comet Alert data path

The existing remote receiver path remains authoritative:

`authenticated gateway session -> RemoteIqSource -> bounded IQ frames ->
DSP runtime -> demodulated PCM / spectrum -> Android UI`

The current scanner work in PR #19 supplies the Kotlin-side IQ source and
receive-only demodulation path. FutureSDR must be introduced behind a narrow
adapter at the IQ-processing boundary; it must not replace the authenticated
gateway session or create a second transport.

### Required adapter contract

- Input is already-authenticated, leased, receive-only gateway IQ.
- Preserve SDRI frame metadata: sequence, timestamp, center frequency,
  sample rate, sample format and payload length.
- Accept only the formats explicitly negotiated by the gateway (currently
  CS16 and CF32 in the Kotlin source adapter).
- Bound queue depth and memory; count dropped/out-of-order frames.
- Apply tune requests through the existing gateway control/session layer.
- Emit timestamped PCM and/or spectrum results to the existing app-facing
  interface.
- Run all DSP off the Android main thread and stop the runtime when the
  gateway lease/session ends.
- Keep the existing Kotlin DSP path available as the fallback until the
  native path passes parity and device-performance tests.

## Android build direction

The Android SDR Toolchain's ARM64 NDK configuration is useful as a reference
for ABI, NDK sysroot and Android API targeting, but its driver build stages
are out of scope. Do not run its `build_aarch64.sh` unchanged in this app:
it builds libusb and physical-device backends, and its submodule build steps
run `git clean -xdf`.

A FutureSDR native target should be added as a separate Rust/Cargo component:

- Android ABI: `arm64-v8a` first, matching the supported phone target.
- Android API: use the app's supported minimum API (26) unless an upstream
  dependency proves a higher requirement; do not silently raise minSdk.
- Rust target: `aarch64-linux-android`, linked with the NDK LLVM toolchain.
- JNI boundary: a small, versioned interface; do not expose Rust internals to
  the Android UI.
- Hardware features: disable `seify`, `soapy`, `rtlsdr`, `hackrf`,
  `hydrasdr`, libusb and any transmit-capable feature in the mobile build.
- Runtime input: a custom network-IQ source fed by the authenticated Kotlin
  gateway adapter, not a local USB source.
- Runtime output: bounded PCM/spectrum callbacks or buffers; never block the
  UI thread.

FutureSDR currently documents nightly Rust and feature-gated integrations.
Before enabling the native target, pin the upstream commit and toolchain,
confirm its Android target support, and build a minimal no-hardware flowgraph
for `arm64-v8a`. Do not add an unpinned `main` dependency to production.

## Staged implementation and acceptance

1. Keep PR #19's authenticated wireless IQ source and Kotlin DSP as the
   working implementation.
2. Add a separately buildable Rust crate with a custom IQ input block and a
   deterministic recorded-IQ test source.
3. Build the crate for `aarch64-linux-android` with hardware-driver features
   disabled; package only the runtime library needed by the app.
4. Add JNI lifecycle operations (create, start, submit frame, tune metadata,
   stop, destroy) with explicit error/status returns and bounded backpressure.
5. Compare native and Kotlin DSP outputs against the same recorded CS16/CF32
   fixtures for AM, NBFM and WFM; document tolerances and latency.
6. Benchmark CPU, memory, thermal behaviour and audio continuity on the
   target Android device before selecting the native engine by default.

Acceptance requires successful Android Gradle and Rust builds, unit tests for
frame validation/backpressure/lifecycle, recorded-IQ parity tests, and an
on-device wireless gateway test. No physical USB SDR, local dongle driver,
transmit, PTT, Shizuku, privileged service or hardware access is required or
permitted by this integration.

## Source references

- FutureSDR Android toolchain:
  https://github.com/FutureSDR/android-sdr-toolchain
- FutureSDR runtime:
  https://github.com/FutureSDR/FutureSDR
- FutureSDR project creation and feature guidance:
  https://www.futuresdr.org/learn/project.html
