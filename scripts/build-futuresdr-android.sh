#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CRATE="$ROOT/native/futuresdr"
cd "$CRATE"

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "cargo-ndk is required: cargo install cargo-ndk --locked" >&2
  exit 1
fi

if [[ -z "${ANDROID_NDK_HOME:-}${ANDROID_NDK_ROOT:-}" ]]; then
  echo "Set ANDROID_NDK_HOME or ANDROID_NDK_ROOT to the installed Android NDK." >&2
  exit 1
fi

# ARM64 first; Android API 26 matches app minSdk. FutureSDR's optional
# seify/Soapy/RTL-SDR/HackRF/HydraSDR hardware features remain disabled.
cargo ndk \
  -t arm64-v8a \
  -p 26 \
  -o "$ROOT/app/src/main/jniLibs" \
  build \
  --manifest-path "$CRATE/Cargo.toml" \
  --release

test -s "$ROOT/app/src/main/jniLibs/arm64-v8a/libcomet_futuresdr.so"
echo "Built app/src/main/jniLibs/arm64-v8a/libcomet_futuresdr.so"
