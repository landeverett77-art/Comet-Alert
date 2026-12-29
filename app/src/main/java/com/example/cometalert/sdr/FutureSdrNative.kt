package com.example.cometalert.sdr

/**
 * Optional native FutureSDR availability probe.
 *
 * The app continues to use the Kotlin receive-only DSP path when the native
 * library has not been built or cannot be loaded. This avoids making the
 * existing Android build depend on a local Rust toolchain.
 */
object FutureSdrNative {
    private val libraryLoaded: Boolean = runCatching {
        System.loadLibrary("comet_futuresdr")
        true
    }.getOrDefault(false)

    val isAvailable: Boolean
        get() = libraryLoaded

    fun runtimeVersion(): String? {
        if (!libraryLoaded) return null
        return runCatching { nativeRuntimeVersion() }.getOrNull()
    }

    @JvmStatic
    private external fun nativeRuntimeVersion(): String
}
