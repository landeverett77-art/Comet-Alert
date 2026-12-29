package com.example.cometalert.sdr.embedded.native

import android.content.Context
import com.example.cometalert.sdr.embedded.usb.UsbSdrBridge
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android-only RTL-SDR path. Android owns the USB permission and connection;
 * the connection remains open until librtlsdr/libusb teardown has completed.
 */
class AndroidRtlSdrNativeBridge(context: Context) : AutoCloseable {
    companion object {
        init {
            System.loadLibrary("comet_rtlsdr_jni")
        }

        private val SUPPORTED_VID_PIDS = setOf(
            0x0BDA to 0x2832,
            0x0BDA to 0x2838,
            0x0BDA to 0x2830,
            0x0BDA to 0x2831
        )
    }

    private val usb = UsbSdrBridge(context)
    private val closed = AtomicBoolean(false)

    @Volatile
    private var nativeHandle: Long = 0L

    @Synchronized
    suspend fun openFirstSupportedDevice(): Boolean {
        check(!closed.get()) { "Receiver is closed" }
        check(nativeHandle == 0L) { "RTL-SDR receiver is already open" }

        val allowedVids = SUPPORTED_VID_PIDS.mapTo(mutableSetOf()) { it.first }
        val allowedPids = SUPPORTED_VID_PIDS.mapTo(mutableSetOf()) { it.second }
        val fd = usb.findAndOpen(allowedVids, allowedPids) ?: return false

        try {
            val handle = nativeOpenFromFd(fd)
            check(handle != 0L) { "librtlsdr returned a null device handle" }
            nativeHandle = handle
            return true
        } catch (failure: Throwable) {
            usb.close()
            throw failure
        }
    }

    @Synchronized
    fun configureRx(frequencyHz: Long, sampleRateHz: Int, tunerGainTenthsDb: Int) {
        checkOpen()
        require(frequencyHz in 1L..0xFFFF_FFFFL) { "Frequency exceeds librtlsdr's 32-bit API" }
        require(sampleRateHz in 225_001..3_200_000) { "Unsupported RTL-SDR sample rate" }
        nativeConfigureRx(nativeHandle, frequencyHz, sampleRateHz, tunerGainTenthsDb)
    }

    /**
     * Reads interleaved unsigned 8-bit I/Q into a direct buffer.
     * Returns the number of bytes read and advances the caller's position.
     */
    @Synchronized
    fun readCu8Samples(buffer: ByteBuffer): Int {
        checkOpen()
        require(buffer.isDirect) { "IQ buffer must be direct" }
        val requestedBytes = buffer.remaining()
        require(requestedBytes > 0 && requestedBytes % 2 == 0) {
            "CU8 buffer length must be a positive multiple of two"
        }

        // JNI's direct-buffer address starts at the slice's position (the
        // caller's current position), not at the original buffer's position.
        val destination = buffer.slice()
        val bytesRead = nativeReadSync(nativeHandle, destination, requestedBytes)
        require(bytesRead in 0..requestedBytes && bytesRead % 2 == 0) {
            "Native librtlsdr returned invalid byte count: $bytesRead"
        }
        buffer.position(buffer.position() + bytesRead)
        return bytesRead
    }

    private fun checkOpen() {
        check(!closed.get() && nativeHandle != 0L) { "RTL-SDR receiver is not open" }
    }

    @Synchronized
    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val handle = nativeHandle
            nativeHandle = 0L
            try {
                if (handle != 0L) nativeClose(handle)
            } finally {
                // Keep UsbDeviceConnection alive until libusb has closed its handle.
                usb.close()
            }
        }
    }

    private external fun nativeOpenFromFd(fd: Int): Long
    private external fun nativeConfigureRx(
        handle: Long,
        freqHz: Long,
        sampleRateHz: Int,
        tunerGainTenthsDb: Int
    )
    private external fun nativeReadSync(handle: Long, buffer: ByteBuffer, byteLength: Int): Int
    private external fun nativeClose(handle: Long)
}
