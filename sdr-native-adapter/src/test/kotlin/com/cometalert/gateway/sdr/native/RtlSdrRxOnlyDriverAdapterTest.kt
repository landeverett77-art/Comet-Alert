package com.cometalert.gateway.sdr.native

import com.cometalert.gateway.sdr.IqSampleFormat
import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RtlSdrRxOnlyDriverAdapterTest {
    private class FakeRtlSdr : RtlSdrCLibrary {
        private val handle = Memory(8)
        private var centerFrequency = 100_000_000
        private var sampleRate = 2_048_000
        var closed = false
        var lastGainTenthsDb = 0

        override fun rtlsdr_get_device_count() = 1
        override fun rtlsdr_get_index_by_serial(serial: String) = if (serial == "TEST") 0 else -1
        override fun rtlsdr_open(device: PointerByReference, index: Int): Int {
            device.value = handle
            return 0
        }
        override fun rtlsdr_close(device: Pointer): Int { closed = true; return 0 }
        override fun rtlsdr_get_usb_strings(device: Pointer, manufacturer: ByteArray, product: ByteArray, serial: ByteArray): Int {
            "TestVendor".toByteArray().copyInto(manufacturer)
            "RTL2832U".toByteArray().copyInto(product)
            "TEST".toByteArray().copyInto(serial)
            return 0
        }
        override fun rtlsdr_get_tuner_type(device: Pointer) = 5
        override fun rtlsdr_get_center_freq(device: Pointer) = centerFrequency
        override fun rtlsdr_set_center_freq(device: Pointer, frequency: Int): Int { centerFrequency = frequency; return 0 }
        override fun rtlsdr_get_sample_rate(device: Pointer) = sampleRate
        override fun rtlsdr_set_sample_rate(device: Pointer, rate: Int): Int { sampleRate = rate; return 0 }
        override fun rtlsdr_get_tuner_gains(device: Pointer, gains: IntArray?): Int {
            if (gains == null) return 2
            gains[0] = 0
            gains[1] = 490
            return 2
        }
        override fun rtlsdr_set_tuner_gain_mode(device: Pointer, manual: Int) = 0
        override fun rtlsdr_set_tuner_gain(device: Pointer, gainTenthsDb: Int): Int { lastGainTenthsDb = gainTenthsDb; return 0 }
        override fun rtlsdr_get_tuner_gain(device: Pointer) = lastGainTenthsDb
        override fun rtlsdr_reset_buffer(device: Pointer) = 0
        override fun rtlsdr_read_sync(device: Pointer, buffer: ByteArray, length: Int, bytesRead: IntByReference): Int {
            val pattern = byteArrayOf(0, 128.toByte(), 255.toByte(), 64)
            for (i in 0 until length) buffer[i] = pattern[i % pattern.size]
            bytesRead.value = length
            return 0
        }
    }

    @Test
    fun readsAndConvertsCu8AndCs16WithoutClaimingOverflow() {
        val fake = FakeRtlSdr()
        val adapter = RtlSdrRxOnlyDriverAdapter(lib = fake)
        adapter.activateRxStream(IqSampleFormat.CU8)
        val cu8 = ByteBuffer.allocateDirect(4)
        val cu8Result = adapter.readRxSamples(cu8, 1_000)
        assertEquals(2, cu8Result.samplesRead)
        assertFalse(cu8Result.hardwareOverflow)
        assertEquals(4, cu8.position())
        assertEquals(0, cu8.get(0).toInt() and 0xFF)
        assertEquals(128, cu8.get(1).toInt() and 0xFF)

        adapter.deactivateRxStream()
        adapter.activateRxStream(IqSampleFormat.CS16)
        val cs16 = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN)
        val cs16Result = adapter.readRxSamples(cs16, 1_000)
        assertEquals(2, cs16Result.samplesRead)
        assertEquals(-32768, cs16.getShort(0).toInt())
        assertEquals(0, cs16.getShort(2).toInt())
        assertEquals(32512, cs16.getShort(4).toInt())
        assertEquals(-16384, cs16.getShort(6).toInt())
        adapter.close()
        assertTrue(fake.closed)
    }

    @Test
    fun reportsTunerCapabilitiesAndClampsToDiscreteGain() {
        val fake = FakeRtlSdr()
        val adapter = RtlSdrRxOnlyDriverAdapter(lib = fake, serialFilter = "TEST")
        assertEquals("librtlsdr", adapter.readIdentity().driver)
        assertEquals("TEST", adapter.readIdentity().serial)
        assertEquals(1_766_000_000L, adapter.readRxFrequencyRanges().single().maxHz)
        assertEquals(49.0, adapter.readRxOverallGainRange().maxDb)
        adapter.setRxOverallGain(47.8)
        assertEquals(490, fake.lastGainTenthsDb)
        assertEquals(433_920_000L, adapter.setRxCenterFrequency(433_920_000L))
        assertFailsWith<IllegalArgumentException> { adapter.setRxCenterFrequency(0x1_0000_0000L) }
        adapter.close()
    }
}
