#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "cargo-ndk is required: cargo install cargo-ndk" >&2
  exit 1
fi

if [[ -z "${ANDROID_NDK_HOME:-}${ANDROID_NDK_ROOT:-}" ]]; then
  echo "Set ANDROID_NDK_HOME or ANDROID_NDK_ROOT to the installed Android NDK." >&2
  exit 1
fi

# ARM64 first; Android API 26 matches app minSdk. The crate disables
# FutureSDR's optional hardware-driver features and does not link libusb.
cargo ndk \
  -t arm64-v8a \
  -p 26 \
  -o app/src/main/jniLibs \
  build \
  --manifest-path native/futuresdr/Cargo.toml \
  --release

echo "Built app/src/main/jniLibs/arm64-v8a/libcomet_futuresdr.so"
