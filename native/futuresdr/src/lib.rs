//! Comet Alert's optional FutureSDR Android runtime boundary.
//!
//! The first native milestone verifies that the pinned, hardware-independent
//! FutureSDR runtime can be loaded through JNI. IQ transport and the Kotlin
//! receive-only scanner remain authoritative until the native DSP graph has
//! passed recorded-IQ parity and device tests.

use jni::objects::JClass;
use jni::sys::jstring;
use jni::JNIEnv;

const UPSTREAM_REVISION: &str = "42832f5473ec19ce641c58a4792befdc57945ff5";

/// Return native runtime identity after initializing FutureSDR logging/runtime
/// support. This probe intentionally does not open hardware or start a graph.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_example_cometalert_sdr_FutureSdrNative_nativeRuntimeVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    futuresdr::runtime::init();

    let version = format!(
        "FutureSDR 0.10.0 / {} / Android / hardware-features=disabled",
        UPSTREAM_REVISION
    );

    env.new_string(version)
        .expect("JNI string allocation failed")
        .into_raw()
}
