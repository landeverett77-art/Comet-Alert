#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ABI="${ANDROID_ABI:-arm64-v8a}"
API="${ANDROID_API:-26}"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
WORK="${ANDROID_SDR_WORKDIR:-$ROOT/.android-sdr-build}"
PREFIX="$WORK/prefix/$ABI"
JNI="$ROOT/app/src/main/jniLibs/$ABI"
DRIVER_SRC="${SOAPY_DRIVER_SOURCE_DIR:-}"
JNI_SRC="${COMET_SDR_JNI_SOURCE_DIR:-}"

[[ -n "$NDK" && -d "$NDK" ]] || { echo "Set ANDROID_NDK_HOME." >&2; exit 2; }
[[ "$ABI" == "arm64-v8a" ]] || { echo "Only arm64-v8a is configured." >&2; exit 2; }
[[ -f "$DRIVER_SRC/CMakeLists.txt" ]] || { echo "Set SOAPY_DRIVER_SOURCE_DIR to the selected driver source." >&2; exit 2; }
[[ -f "$JNI_SRC/CMakeLists.txt" ]] || { echo "Set COMET_SDR_JNI_SOURCE_DIR to fd-aware JNI runtime source." >&2; exit 2; }
TOOLCHAIN="$NDK/build/cmake/android.toolchain.cmake"
mkdir -p "$WORK/src" "$PREFIX" "$JNI"

build_cmake() {
  local name="$1" source="$2"; shift 2
  cmake -S "$source" -B "$WORK/build/$name" -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$TOOLCHAIN" -DANDROID_ABI="$ABI" \
    -DANDROID_PLATFORM="android-$API" -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_INSTALL_PREFIX="$PREFIX" -DCMAKE_POSITION_INDEPENDENT_CODE=ON "$@"
  cmake --build "$WORK/build/$name" --parallel
  cmake --install "$WORK/build/$name"
}

if [[ ! -d "$WORK/src/libusb" ]]; then
  git clone --depth 1 --branch v1.0.27 https://github.com/libusb/libusb.git "$WORK/src/libusb"
fi
build_cmake libusb "$WORK/src/libusb" -DLIBUSB_BUILD_TESTING=OFF -DLIBUSB_BUILD_EXAMPLES=OFF

if [[ ! -d "$WORK/src/SoapySDR" ]]; then
  git clone --depth 1 --branch soapy-sdr-0.8.1 https://github.com/pothosware/SoapySDR.git "$WORK/src/SoapySDR"
fi
build_cmake soapysdr "$WORK/src/SoapySDR" -DENABLE_PYTHON=OFF -DENABLE_TESTS=OFF -DENABLE_DOCS=OFF
build_cmake soapy-driver "$DRIVER_SRC" -DCMAKE_PREFIX_PATH="$PREFIX"
build_cmake comet-sdr-jni "$JNI_SRC" -DCMAKE_PREFIX_PATH="$PREFIX"

for library in libusb-1.0.so libSoapySDR.so libcomet_sdr_android.so; do
  found="$(find "$PREFIX" -type f -name "$library" -print -quit)"
  [[ -n "$found" ]] || { echo "Missing native output: $library" >&2; exit 1; }
  install -m 0755 "$found" "$JNI/$library"
done
find "$PREFIX" -type f -name "libSoapy*.so" ! -name "libSoapySDR.so" -exec install -m 0755 {} "$JNI/" \;
echo "Native libraries staged in $JNI"
echo "Run readelf -d on each .so and test on the actual SDR/Android device."
