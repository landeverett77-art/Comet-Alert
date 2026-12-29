package com.example.cometalert.scanner

import com.example.cometalert.scanner.favorites.SdsFavoritesFile
import com.example.cometalert.scanner.protocol.SdsCapability
import com.example.cometalert.scanner.protocol.SdsModel
import com.example.cometalert.scanner.protocol.SdsModelCapabilities
import org.junit.Assert.*
import org.junit.Test

class SdsFeatureFoundationTest {
    @Test fun favoritesRoundTripPreservesTabsDuplicatesAndCrLf() {
        val source = "TargetModel\tBCDx36HP\r\nConventional\tAlpha\t\r\nC-Freq\t851012500\t\r\nC-Freq\t851012500\t\r\n".toByteArray(Charsets.US_ASCII)
        val parsed = SdsFavoritesFile.parse(source)
        assertArrayEquals(source, parsed.encode())
        assertEquals(4, parsed.records.size)
        assertEquals("C-Freq", parsed.records[2].command)
    }
    @Test fun modelCapabilitiesAreStrict() {
        val handheld = SdsModelCapabilities.forModel(SdsModel.SDS100)
        assertEquals(0..15, handheld.volumeRange)
        assertTrue(SdsCapability.BATTERY_GSI in handheld.capabilities)
        assertFalse(SdsCapability.CHARGE_STATUS_GCS in handheld.capabilities)
        val sds150 = SdsModelCapabilities.forModel(SdsModelCapabilities.normalize("SDS150GBT"))
        assertEquals(SdsModel.SDS150, sds150.model)
        assertTrue(SdsCapability.CHARGE_STATUS_GCS in sds150.capabilities)
        val sds200 = SdsModelCapabilities.forModel(SdsModel.SDS200)
        assertEquals(0..29, sds200.volumeRange)
        assertEquals(0..19, sds200.squelchRange)
        assertFalse(SdsCapability.BATTERY_GSI in sds200.capabilities)
        assertTrue(handheld.supportsWaterfall("2.00.00"))
        assertFalse(handheld.supportsWaterfall("1.26.01"))
        assertFalse(handheld.supportsWaterfall(null))
    }
    @Test fun nameTagEnforcesPrintableAsciiAndLength() {
        SdsFavoritesFile.validateNameTag("Kenora Dispatch")
        assertFalse(runCatching { SdsFavoritesFile.validateNameTag("x".repeat(65)) }.isSuccess)
        assertFalse(runCatching { SdsFavoritesFile.validateNameTag("bad\nname") }.isSuccess)
    }
}
