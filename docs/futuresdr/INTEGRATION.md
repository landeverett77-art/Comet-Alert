# FutureSDR integration boundary

## Decision

Use **FutureSDR as an optional native DSP runtime**, not the Android SDR
Toolchain's USB hardware-driver bundle.

The supplied `FutureSDR/android-sdr-toolchain` repository builds Android
shared libraries for libusb, RTL-SDR, HackRF, HydraSDR and SoapySDR. Those
drivers target locally attached SDR hardware. They are not the wireless IQ
transport and are deliberately excluded from Comet Alert.

FutureSDR itself is a separate Rust asynchronous DSP runtime. Its flowgraph,
custom-block and scheduler model are the reusable part. The runtime is
experimental, requires nightly Rust, and recommends that larger applications
clone or embed the project rather than assume a stable standalone API.

## Implemented native milestone

The existing PR now adds:

- `native/futuresdr/`: a dedicated Cargo `cdylib` crate.
- An exact upstream pin at
  `42832f5473ec19ce641c58a4792befdc57945ff5`.
- `default-features = false`, excluding FutureSDR's default control-port
  feature and leaving all optional hardware integrations disabled.
- A JNI runtime identity probe and Kotlin optional-library wrapper.
- An ARM64 build script using `cargo-ndk`, Android API 26, and the NDK
  version used by the supplied Android toolchain reference.
- An Android CI step that builds the native library before packaging the APK.

This milestone verifies and packages the native runtime boundary; it does
**not** claim that IQ samples are already processed by FutureSDR. The Kotlin
DSP remains authoritative until the native ingress and processing graph pass
the acceptance tests below.

## Comet Alert data path

The existing remote receiver path remains authoritative:

`authenticated gateway session -> RemoteIqSource -> bounded IQ frames ->
DSP runtime -> demodulated PCM / spectrum -> Android UI`

The multi-band scanner work in PR #19 supplies the Kotlin-side wireless IQ
source and receive-only demodulation path. FutureSDR is being introduced
behind that IQ-processing boundary; it does not replace gateway
authentication, lease handling, or network transport.

### Required native adapter contract

- Input is already-authenticated, leased, receive-only gateway IQ.
- Preserve SDRI frame metadata: sequence, timestamp, center frequency,
  sample rate, sample format and payload length.
- Accept only formats explicitly negotiated by the gateway (currently CS16
  and CF32 in the Kotlin source adapter).
- Bound queue depth and memory; count dropped/out-of-order frames.
- Apply tune requests through the existing gateway control/session layer.
- Emit timestamped PCM and/or spectrum results to the existing app-facing
  interface.
- Run all DSP off the Android main thread and stop the runtime when the
  gateway lease/session ends.
- Keep Kotlin DSP available as fallback until parity and device tests pass.

## Android build

The Android SDR Toolchain's ARM64 NDK configuration is reused as a build
reference, not as a driver bundle.

- Android ABI: `arm64-v8a`.
- Android API: 26, matching the app's current minSdk.
- Rust target: `aarch64-linux-android`.
- Rust channel: nightly, as required by the pinned FutureSDR revision.
- Build driver: `cargo-ndk`.
- JNI output: `app/src/main/jniLibs/arm64-v8a/libcomet_futuresdr.so`.
- Native crate: `native/futuresdr/Cargo.toml`.

Build locally with:

```sh
cargo install cargo-ndk --locked
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
bash scripts/build-futuresdr-android.sh
./gradlew assembleDebug
```

The Android CI workflow installs the same NDK version, Rust nightly and
cargo-ndk, builds the native library, then runs the existing Docker Compose
APK build. Gradle packages the generated library from the standard
`app/src/main/jniLibs` source set.

Do not run the supplied `build_aarch64.sh` unchanged in this app: it builds
libusb and physical-device backends, and its submodule build steps run
`git clean -xdf`.

## Hardware and security boundary

The mobile Cargo build does not enable FutureSDR's optional `seify`,
`soapy`, `rtlsdr`, `hackrf`, or `hydrasdr` features. No libusb, USB host
driver, local dongle source, transmitter, PTT, Shizuku, or privileged service
is added by this integration.

The native runtime receives only samples supplied by the authenticated
wireless gateway. It must not establish its own unauthenticated network
transport or bypass the Kotlin gateway's capability and lease validation.

## Staged implementation and acceptance

1. **Runtime packaging (this milestone):** pin and build the FutureSDR
   Android shared library; expose a safe optional JNI probe; keep Kotlin DSP
   as fallback.
2. Add a bounded network-IQ ingress block fed by the existing gateway source.
3. Preserve metadata and add queue/backpressure/lifecycle tests.
4. Implement native AM, NBFM and WFM processing.
5. Compare native and Kotlin outputs using identical recorded CS16/CF32 IQ
   fixtures; document numerical tolerances and latency.
6. Benchmark CPU, memory, thermal behaviour and audio continuity on the
   target Android device before selecting native processing by default.

Acceptance for native DSP requires successful Android Gradle and Rust builds,
frame-validation/backpressure/lifecycle tests, recorded-IQ parity tests, and
an on-device wireless gateway test. No physical USB SDR or local dongle is
needed or permitted by this integration.

## Source references

- FutureSDR Android toolchain:
  https://github.com/FutureSDR/android-sdr-toolchain
- Pinned FutureSDR runtime:
  https://github.com/FutureSDR/FutureSDR/tree/42832f5473ec19ce641c58a4792befdc57945ff5
- FutureSDR custom blocks:
  https://github.com/FutureSDR/FutureSDR/blob/42832f5473ec19ce641c58a4792befdc57945ff5/book/src/custom_blocks.md
