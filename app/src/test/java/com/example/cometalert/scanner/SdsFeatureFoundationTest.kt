package com.example.cometalert.scanner

import com.example.cometalert.scanner.favorites.SdsFavoritesFile
import com.example.cometalert.scanner.audio.Sds200AudioPipeline
import com.example.cometalert.scanner.radioreference.RadioReferenceCredentials
import com.example.cometalert.scanner.radioreference.RadioReferenceSoapClient
import com.example.cometalert.scanner.waterfall.SdsGwfFrameParser
import com.example.cometalert.scanner.waterfall.SdsGstStatusParser
import com.example.cometalert.scanner.audio.PcmFrame
import com.example.cometalert.scanner.audio.SdsWavRecorder
import java.io.File
import java.io.RandomAccessFile
import com.example.cometalert.scanner.protocol.SdsCapability
import com.example.cometalert.scanner.protocol.SdsModel
import com.example.cometalert.scanner.protocol.SdsModelCapabilities
import com.example.cometalert.scanner.protocol.SdsUdpXmlFragmentReassembler
import com.example.cometalert.scanner.protocol.SdsUdpLineFragmentReassembler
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
        assertTrue(handheld.supportsWaterfall("1.26.01"))
        assertFalse(handheld.supportsWaterfall(null))
    }
    @Test fun nameTagEnforcesPrintableAsciiAndLength() {
        SdsFavoritesFile.validateNameTag("Kenora Dispatch")
        assertFalse(runCatching { SdsFavoritesFile.validateNameTag("x".repeat(65)) }.isSuccess)
        assertFalse(runCatching { SdsFavoritesFile.validateNameTag("bad\nname") }.isSuccess)
    }
    @Test fun sds200RtpPcmuDecoderIsModelGated() {
        val pipeline = Sds200AudioPipeline(SdsModelCapabilities.forModel(SdsModel.SDS200))
        val packet = byteArrayOf(0x80.toByte(), 0x00, 0x00, 0x01, 0, 0, 0, 1, 0, 0, 0, 1, 0xff.toByte())
        val frame = pipeline.decodeRtp(packet)
        assertEquals(1, frame.sequence)
        assertArrayEquals(byteArrayOf(0, 0), frame.pcm16le)
        val handheld = Sds200AudioPipeline(SdsModelCapabilities.forModel(SdsModel.SDS100))
        assertFalse(runCatching { handheld.decodeRtp(packet) }.isSuccess)
    }

    @Test fun gstParserUsesDocumentedTailOffsets() {
        val raw = "GST,01010,Line 1,*,Line 2,_,Line 3,,Line 4,****,Line 5,____,0,2,0,1,1555500,NFM,120,1550000,1540000,1560000,1,2"
        val status = SdsGstStatusParser.parse(raw)
        assertNotNull(status)
        assertEquals("1", status!!.waterfallMode)
        assertEquals("NFM", status.modulation)
        assertEquals("1550000", status.centerFrequency)
        assertEquals("1540000", status.lowerFrequency)
        assertEquals("1560000", status.upperFrequency)
        assertNull(SdsGstStatusParser.parse("GST,01010,too,few"))
    }

    @Test fun gwfParserRequiresExactly240HexadecimalBins() {
        val line = "GWF," + (0 until 240).joinToString(",") { it.toString(16) } + ","
        val frame = SdsGwfFrameParser.parse(line)
        assertNotNull(frame)
        assertEquals(240, frame!!.bins.size)
        assertEquals(239, frame.bins.last())
        assertNull(SdsGwfFrameParser.parse("GWF,1,2,3"))
        assertNull(SdsGwfFrameParser.parse("GWF," + (0 until 239).joinToString(",") { it.toString(16) }))
        assertNull(SdsGwfFrameParser.parse("GWF," + (0 until 239).joinToString(",") { it.toString(16) } + ",xyz"))
    }

    @Test fun wavRecorderWritesValidPcmHeaderAndPayload() {
        val file = File.createTempFile("comet-sds", ".wav")
        try {
            SdsWavRecorder(file).use { it.write(PcmFrame(byteArrayOf(0, 0, 1, 0), 1, 1L)) }
            RandomAccessFile(file, "r").use { input ->
                val header = ByteArray(44)
                input.readFully(header)
                assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
                assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
                assertEquals("data", String(header, 36, 4, Charsets.US_ASCII))
                assertEquals(4, (header[40].toInt() and 255) or ((header[41].toInt() and 255) shl 8))
                assertEquals(48L, file.length())
            }
        } finally { file.delete() }
    }

    @Test fun radioReferenceRejectsCleartextEndpoints() {
        val credentials = RadioReferenceCredentials("app", "user", "password")
        assertFalse(runCatching { RadioReferenceSoapClient("http://api.radioreference.com/soap2/", credentials) }.isSuccess)
        assertTrue(runCatching { RadioReferenceSoapClient("https://api.example.invalid/soap", credentials) }.isSuccess)
    }


    @Test fun udpLineReassemblerJoinsLargeSpectrumDatagramsAndDropsExpiredPartial() {
        val reassembler = SdsUdpLineFragmentReassembler(timeoutMs = 350)
        val sweep = "GWF," + (0 until 240).joinToString(",") { (it * 100_000).toString(16) } + "\r"
        assertTrue(sweep.length > 1400)
        assertTrue(reassembler.feed(sweep.substring(0, 900), 100).isEmpty())
        val complete = reassembler.feed(sweep.substring(900), 120)
        assertEquals(1, complete.size)
        assertNotNull(SdsGwfFrameParser.parse(complete.single()))

        val lost = SdsUdpLineFragmentReassembler(timeoutMs = 250)
        assertTrue(lost.feed("GWF,1,2,3", 1).isEmpty())
        assertTrue(lost.feed("4,5,6\r", 252).single() == "4,5,6")
    }

    @Test fun udpXmlReassemblerHandlesHeaderAndRootSplitAcrossDatagrams() {
        val reassembler = SdsUdpXmlFragmentReassembler(timeoutMs = 350)
        assertTrue(reassembler.feed("GSI,<X", 100)!!.isEmpty())
        assertTrue(reassembler.feed("ML>\r<ScannerInfo><Property Name=\"Model\" ", 110)!!.isEmpty())
        assertTrue(reassembler.feed("Value=\"SDS200\"/></ScannerInfo>", 120)!!.single().contains("</ScannerInfo>\r"))
    }

    @Test fun udpXmlReassemblerWaitsForBalancedRootAndIgnoresQuotedGreaterThan() {
        val reassembler = SdsUdpXmlFragmentReassembler()
        assertTrue(reassembler.feed("GLT,<XML>\r<GLT note=\"a>b\"><Entry/></GL", 10)!!.isEmpty())
        val complete = reassembler.feed("T>", 20)!!.single()
        assertTrue(complete.startsWith("GLT,<XML>\r"))
        assertTrue(complete.endsWith("</GLT>\r"))
    }

    @Test fun udpXmlReassemblerExpiresAndEnforcesMaximumSize() {
        val timed = SdsUdpXmlFragmentReassembler(timeoutMs = 250)
        timed.feed("PSI,<XML>\r<ScannerInfo>", 1)
        assertFalse(runCatching { timed.feed("</ScannerInfo>", 252) }.isSuccess)
        val bounded = SdsUdpXmlFragmentReassembler(maxBytes = 32)
        assertFalse(runCatching { bounded.feed("GSI,<XML>\r<ScannerInfo>" + "x".repeat(40), 1) }.isSuccess)
    }

}
