package com.cometalert.gateway.sdr.native

import com.cometalert.gateway.sdr.*
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Receive-only RTL2832U/librtlsdr adapter.
 *
 * librtlsdr's synchronous read API blocks until its requested transfer completes;
 * timeoutUs is therefore not enforceable at this boundary. Callers must run reads
 * on the adapter worker and cancel by closing the adapter from its owner lifecycle.
 */
class RtlSdrRxOnlyDriverAdapter(
    private val lib: RtlSdrCLibrary = Native.load("rtlsdr", RtlSdrCLibrary::class.java),
    private val deviceIndex: Int = 0,
    serialFilter: String? = null
) : RxOnlySdrAdapter {

    private val devPtr: Pointer
    private val resolvedIndex: Int
    private var activeFormat: IqSampleFormat? = null
    private var transferBuffer = ByteArray(0)
    private val closed = AtomicBoolean(false)

    init {
        resolvedIndex = if (!serialFilter.isNullOrBlank()) {
            val index = lib.rtlsdr_get_index_by_serial(serialFilter)
            require(index >= 0) { "No RTL-SDR device found matching serial='$serialFilter' (code=$index)" }
            index
        } else {
            deviceIndex
        }

        val count = lib.rtlsdr_get_device_count()
        require(resolvedIndex in 0 until count) {
            "RTL-SDR device index $resolvedIndex out of range (detected devices: $count)"
        }

        val ref = PointerByReference()
        val status = lib.rtlsdr_open(ref, resolvedIndex)
        check(status == 0 && ref.value != null) {
            "rtlsdr_open(index=$resolvedIndex) failed with code $status"
        }
        val opened = checkNotNull(ref.value)
        try {
            check(lib.rtlsdr_set_tuner_gain_mode(opened, 1) == 0) {
                "rtlsdr_set_tuner_gain_mode(manual=1) failed"
            }
        } catch (failure: Throwable) {
            runCatching { lib.rtlsdr_close(opened) }
            throw failure
        }
        devPtr = opened
    }

    override fun readIdentity(): DeviceIdentityDto {
        ensureOpen()
        val manufacturer = ByteArray(256)
        val product = ByteArray(256)
        val serial = ByteArray(256)
        lib.rtlsdr_get_usb_strings(devPtr, manufacturer, product, serial)

        val tunerName = when (lib.rtlsdr_get_tuner_type(devPtr)) {
            1 -> "E4000"
            2 -> "FC0012"
            3 -> "FC0013"
            4 -> "FC2580"
            5 -> "R820T"
            6 -> "R828D"
            else -> "RTL2832U-Unknown"
        }
        return DeviceIdentityDto(
            driver = "librtlsdr",
            hardware = "${product.decodeCString().ifEmpty { "RTL2832U" }} ($tunerName)",
            serial = serial.decodeCString().ifEmpty { "index-$resolvedIndex" },
            firmwareVersion = null,
            antennas = listOf("RX")
        )
    }

    override fun readRxFrequencyRanges(): List<FrequencyRangeDto> {
        ensureOpen()
        return when (lib.rtlsdr_get_tuner_type(devPtr)) {
            1 -> listOf(
                FrequencyRangeDto(52_000_000L, 1_100_000_000L),
                FrequencyRangeDto(1_250_000_000L, 2_200_000_000L)
            )
            2 -> listOf(FrequencyRangeDto(22_000_000L, 948_600_000L))
            3 -> listOf(FrequencyRangeDto(22_000_000L, 1_100_000_000L))
            4 -> listOf(
                FrequencyRangeDto(146_000_000L, 308_000_000L),
                FrequencyRangeDto(438_000_000L, 924_000_000L)
            )
            5, 6 -> listOf(FrequencyRangeDto(24_000_000L, 1_766_000_000L))
            else -> listOf(FrequencyRangeDto(24_000_000L, 1_766_000_000L))
        }
    }

    override fun readRxSampleRates(): List<Double> = listOf(
        250_000.0, 1_024_000.0, 1_536_000.0,
        1_792_000.0, 2_048_000.0, 2_400_000.0
    )

    override fun readRxSampleRateRanges(): List<SampleRateRangeDto> = listOf(
        SampleRateRangeDto(225_001.0, 300_000.0),
        SampleRateRangeDto(900_001.0, 3_200_000.0)
    )

    override fun readRxOverallGainRange(): GainElementDto =
        queryTunerGainElement().copy(name = "OVERALL")

    override fun readRxGainElements(): List<GainElementDto> =
        listOf(queryTunerGainElement())

    override fun readSupportedSampleFormats(): Set<IqSampleFormat> =
        setOf(IqSampleFormat.CU8, IqSampleFormat.CS16)

    @Synchronized
    override fun setRxCenterFrequency(frequencyHz: Long): Long {
        ensureOpen()
        require(frequencyHz in 1L..0xFFFF_FFFFL) {
            "Frequency $frequencyHz Hz exceeds librtlsdr uint32 range"
        }
        val status = lib.rtlsdr_set_center_freq(devPtr, frequencyHz.toInt())
        check(status == 0) { "rtlsdr_set_center_freq($frequencyHz) failed with code $status" }
        return Integer.toUnsignedLong(lib.rtlsdr_get_center_freq(devPtr))
    }

    @Synchronized
    override fun setRxSampleRate(rateHz: Double) {
        ensureOpen()
        require(rateHz.isFinite() && rateHz in 1.0..Int.MAX_VALUE.toDouble())
        val targetRate = rateHz.roundToInt()
        val status = lib.rtlsdr_set_sample_rate(devPtr, targetRate)
        check(status == 0) { "rtlsdr_set_sample_rate($targetRate) failed with code $status" }
    }

    @Synchronized
    override fun setRxOverallGain(gainDb: Double) {
        ensureOpen()
        require(gainDb.isFinite())
        val gains = querySupportedTenthDbGains()
        val requested = (gainDb * 10.0).roundToInt()
        val nearest = gains.minByOrNull { abs(it.toLong() - requested.toLong()) } ?: 0
        val status = lib.rtlsdr_set_tuner_gain(devPtr, nearest)
        check(status == 0) { "rtlsdr_set_tuner_gain($nearest) failed with code $status" }
    }

    override fun setRxElementGain(name: String, gainDb: Double) {
        require(name == "TUNER") { "Unsupported RTL-SDR gain element: $name" }
        setRxOverallGain(gainDb)
    }

    override fun setRxAntenna(name: String) {
        ensureOpen()
        require(name == "RX") { "Unsupported RTL-SDR antenna: $name" }
    }

    @Synchronized
    override fun activateRxStream(format: IqSampleFormat) {
        ensureOpen()
        require(format in readSupportedSampleFormats()) { "Unsupported RTL-SDR format: $format" }
        check(activeFormat == null) { "RTL-SDR RX stream is already active" }
        check(lib.rtlsdr_reset_buffer(devPtr) == 0) { "rtlsdr_reset_buffer failed" }
        activeFormat = format
    }

    @Synchronized
    override fun readRxSamples(buffer: ByteBuffer, timeoutUs: Long): RxReadResult {
        ensureOpen()
        require(timeoutUs > 0L) { "timeoutUs must be positive" }
        val format = activeFormat ?: error("RTL-SDR RX stream is not active")
        val remaining = buffer.remaining()
        require(buffer.isDirect) { "RTL-SDR reads require a direct ByteBuffer" }
        require(remaining >= format.bytesPerSample && remaining % format.bytesPerSample == 0) {
            "Buffer remaining ($remaining bytes) must be a positive multiple of ${format.bytesPerSample} for $format"
        }

        val sampleCount = remaining / format.bytesPerSample
        val rawByteCount = Math.multiplyExact(sampleCount, 2)
        if (transferBuffer.size < rawByteCount) transferBuffer = ByteArray(rawByteCount)

        val bytesReadRef = IntByReference()
        val status = lib.rtlsdr_read_sync(devPtr, transferBuffer, rawByteCount, bytesReadRef)
        check(status == 0) { "rtlsdr_read_sync failed with code $status" }

        val bytesRead = bytesReadRef.value
        require(bytesRead in 0..rawByteCount && bytesRead % 2 == 0) {
            "librtlsdr returned invalid IQ byte count $bytesRead for request $rawByteCount"
        }
        val samplesRead = bytesRead / 2
        when (format) {
            IqSampleFormat.CU8 -> buffer.put(transferBuffer, 0, bytesRead)
            IqSampleFormat.CS16 -> {
                val output = buffer.slice().order(ByteOrder.LITTLE_ENDIAN)
                for (index in 0 until bytesRead) {
                    val unsigned = transferBuffer[index].toInt() and 0xFF
                    output.putShort(((unsigned - 128) shl 8).toShort())
                }
                buffer.position(buffer.position() + samplesRead * format.bytesPerSample)
            }
            else -> error("Unsupported RTL-SDR format: $format")
        }

        // A short read is reported as a partial read, not mislabeled as a hardware overrun.
        return RxReadResult(
            samplesRead = samplesRead,
            hardwareOverflow = false,
            timestampNs = System.nanoTime()
        )
    }

    @Synchronized
    override fun deactivateRxStream() {
        activeFormat = null
    }

    @Synchronized
    override fun close() {
        if (closed.compareAndSet(false, true)) {
            activeFormat = null
            lib.rtlsdr_close(devPtr)
        }
    }

    private fun querySupportedTenthDbGains(): IntArray {
        val count = lib.rtlsdr_get_tuner_gains(devPtr, null)
        if (count <= 0) return intArrayOf(0)
        val gains = IntArray(count)
        val actual = lib.rtlsdr_get_tuner_gains(devPtr, gains)
        check(actual >= 0) { "rtlsdr_get_tuner_gains failed with code $actual" }
        return if (actual in 1..count) gains.copyOf(actual) else gains
    }

    private fun queryTunerGainElement(): GainElementDto {
        val gains = querySupportedTenthDbGains().sorted()
        val minDb = (gains.firstOrNull() ?: 0) / 10.0
        val maxDb = (gains.lastOrNull() ?: 0) / 10.0
        val stepDb = gains.zipWithNext { a, b -> (b - a) / 10.0 }
            .filter { it > 0.0 }.minOrNull() ?: 0.1
        return GainElementDto("TUNER", minDb, maxDb, stepDb)
    }

    private fun ensureOpen() {
        check(!closed.get()) { "RtlSdrRxOnlyDriverAdapter is already closed" }
    }

    private fun ByteArray.decodeCString(): String {
        val end = indexOf(0)
        return if (end >= 0) String(this, 0, end, Charsets.UTF_8).trim()
        else String(this, Charsets.UTF_8).trim()
    }
}
