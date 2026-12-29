package com.example.cometalert.sdr.embedded.native

import android.content.Context
import android.hardware.usb.UsbDevice
import com.example.cometalert.sdr.embedded.usb.UsbSdrBridge
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android-only RTL-SDR path. The UsbDeviceConnection remains open until
 * nativeClose() has completed libusb teardown.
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
    @Volatile private var nativeHandle: Long = 0L

    suspend fun openFirstSupportedDevice(): UsbDevice? {
        check(!closed.get()) { "Receiver is closed" }
        val fd = usb.findAndOpen(
            vendorIds = SUPPORTED_VID_PIDS.map { it.first }.toSet(),
            productIds = SUPPORTED_VID_PIDS.map { it.second }.toSet()
        ) ?: return null
        try {
            nativeHandle = nativeOpenFromFd(fd)
            check(nativeHandle != 0L) { "librtlsdr returned a null device handle" }
            return null // Device identity is queried separately by UsbManager if needed.
        } catch (t: Throwable) {
            usb.close()
            throw t
        }
    }

    fun configureRx(frequencyHz: Long, sampleRateHz: Int, tunerGainTenthsDb: Int) {
        checkOpen()
        require(frequencyHz in 1L..0xFFFF_FFFFL)
        require(sampleRateHz > 0)
        nativeConfigureRx(nativeHandle, frequencyHz, sampleRateHz, tunerGainTenthsDb)
    }

    /** Reads interleaved unsigned 8-bit I/Q into a direct buffer; returns bytes read. */
    fun readCu8Samples(buffer: ByteBuffer): Int {
        checkOpen()
        require(buffer.isDirect) { "IQ buffer must be direct" }
        require(buffer.remaining() > 0 && buffer.remaining() % 2 == 0) {
            "CU8 buffer length must be a positive multiple of two"
        }
        val start = buffer.position()
        val bytesRead = nativeReadSync(nativeHandle, buffer, buffer.remaining())
        require(bytesRead in 0..buffer.remaining() && bytesRead % 2 == 0) {
            "Native librtlsdr returned invalid byte count: $bytesRead"
        }
        buffer.position(start + bytesRead)
        return bytesRead
    }

    private fun checkOpen() {
        check(!closed.get() && nativeHandle != 0L) { "RTL-SDR receiver is not open" }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            val handle = nativeHandle
            nativeHandle = 0L
            try {
                if (handle != 0L) nativeClose(handle)
            } finally {
                // Do not close the Java USB fd until libusb has closed its wrapped handle.
                usb.close()
            }
        }
    }

    private external fun nativeOpenFromFd(fd: Int): Long
    private external fun nativeConfigureRx(handle: Long, freqHz: Long, sampleRateHz: Int, tunerGainTenthsDb: Int)
    private external fun nativeReadSync(handle: Long, buffer: ByteBuffer, byteLength: Int): Int
    private external fun nativeClose(handle: Long)
}
