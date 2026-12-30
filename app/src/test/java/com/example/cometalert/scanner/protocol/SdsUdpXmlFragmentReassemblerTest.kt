package com.example.cometalert.scanner.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SdsUdpXmlFragmentReassemblerTest {
    @Test
    fun reassemblesHeaderAndXmlAcrossArbitraryDatagramBoundaries() {
        val reassembler = SdsUdpXmlFragmentReassembler()
        assertTrue(reassembler.feed("GSI,<X", 100L)!!.isEmpty())
        assertTrue(reassembler.feed("ML>\r<Sca", 110L)!!.isEmpty())
        val complete = reassembler.feed("nnerInfo><Model>BCD</Model></ScannerInfo>\r", 120L)
        assertEquals(
            listOf("GSI,<XML>\r<ScannerInfo><Model>BCD</Model></ScannerInfo>\r"),
            complete
        )
    }

    @Test
    fun ignoresClosingTagTextInsideCdataAndQuotedGreaterThan() {
        val reassembler = SdsUdpXmlFragmentReassembler()
        val xml = "GSI,<XML>\\r<ScannerInfo note=\\"a > b\\"><Value><![CDATA[</ScannerInfo>]]></Value></ScannerInfo>\\r"
        val result = reassembler.feed(xml, 100L)
        assertEquals(1, result?.size)
        assertTrue(result!!.single().contains("CDATA[</ScannerInfo>]]>"))
    }

    @Test
    fun rejectsTimedOutFragmentsAndResetsState() {
        val reassembler = SdsUdpXmlFragmentReassembler(timeoutMs = 350L)
        reassembler.feed("GSI,<XML>\r<ScannerInfo>", 100L)
        assertThrows(IllegalStateException::class.java) {
            reassembler.feed("</ScannerInfo>", 451L)
        }
        val recovered = reassembler.feed("GSI,<XML>\r<ScannerInfo/>", 500L)
        assertEquals(1, recovered?.size)
    }

    @Test
    fun enforcesMaximumAccumulatedPayloadSize() {
        val reassembler = SdsUdpXmlFragmentReassembler(maxBytes = 24)
        assertThrows(IllegalStateException::class.java) {
            reassembler.feed("GSI,<XML>\r<ScannerInfo>this is too large", 100L)
        }
    }
}
