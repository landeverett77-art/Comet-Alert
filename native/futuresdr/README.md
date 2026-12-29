# FutureSDR Android native component

This crate is the first native integration milestone for Comet Alert.

- Upstream: https://github.com/FutureSDR/FutureSDR
- Pinned upstream revision: `42832f5473ec19ce641c58a4792befdc57945ff5`
- Rust channel: nightly (required by the pinned FutureSDR source)
- Android target: `aarch64-linux-android`
- Android ABI: `arm64-v8a`
- Android API level: 26
- Cargo features: FutureSDR default features disabled; no `seify`, SoapySDR,
  RTL-SDR, HackRF, HydraSDR, libusb, or TX hardware features enabled.

## Build

Install the Android NDK, Rust nightly with the Android target, and cargo-ndk:

```sh
rustup target add aarch64-linux-android
cargo install cargo-ndk --locked
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/28.2.13676358"
bash scripts/build-futuresdr-android.sh
```

The output is placed in
`app/src/main/jniLibs/arm64-v8a/libcomet_futuresdr.so` and is packaged by the
normal Android Gradle build.

## Current capability

The JNI probe initializes FutureSDR and reports the pinned runtime identity.
It deliberately does not enumerate local hardware, open USB devices, create a
transmit path, or claim that IQ frames are being processed natively yet.

The authenticated remote gateway, its receive-only IQ frames, and the existing
Kotlin scanner/DSP remain the working data path. The Kotlin wrapper treats the
native library as optional, so an ordinary Gradle build still works when Rust
is not installed.

## Next native milestones

1. Implement a bounded network-IQ ingress block using FutureSDR's custom block
   API, fed only by the already-authenticated Kotlin gateway adapter.
2. Preserve sequence/timestamp/frequency/sample-rate metadata and report
   backpressure or dropped frames.
3. Add native AM/NBFM/WFM processing and compare output against the existing
   Kotlin DSP with identical recorded IQ fixtures.
4. Enable native processing only after parity, lifecycle, latency, thermal,
   and target-device tests pass.
