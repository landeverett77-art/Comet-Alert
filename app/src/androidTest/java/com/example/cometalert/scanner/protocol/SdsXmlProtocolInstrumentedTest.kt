package com.example.cometalert.scanner.protocol

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SdsXmlProtocolInstrumentedTest {
    @Test fun parsesGsiWithOptionalBatteryAndDynamicChildren() {
        val assembler=SdsXmlResponseAssembler()
        assertNull(assembler.feed("GSI,<XML>"))
        assertNull(assembler.feed("<ScannerInfo><Property Name=\"Model\" Value=\"SDS100\"/><Property Name=\"Battery\" Value=\"87\"/><MonitorList><System Name=\"Dispatch\"/></MonitorList></ScannerInfo>"))
        // A complete XML document on one CR-delimited line is emitted directly.
        val second=SdsXmlResponseAssembler()
        second.feed("GSI,<XML>")
        val document=second.feed("<ScannerInfo><Property Name=\"Model\" Value=\"SDS100\"/><MonitorList><System Name=\"Dispatch\"/></MonitorList></ScannerInfo>")
        assertNotNull(document)
        val info=SdsScannerInfo.from(document!!)
        assertEquals("SDS100",info.properties["Model"])
        assertEquals("Dispatch",info.dynamicNodes.first { it.name == "MonitorList" }.children.first().attribute("Name"))
    }
    @Test fun ignoresUnknownPropertiesAndAllowsMissingBattery() {
        val a=SdsXmlResponseAssembler()
        a.feed("PSI,<XML>")
        val doc=a.feed("<ScannerInfo><Property Name=\"Volume\" Value=\"8\"/><VendorExtension Foo=\"bar\"/></ScannerInfo>")!!
        val info=SdsScannerInfo.from(doc)
        assertEquals("8",info.properties["Volume"])
        assertNull(info.properties["Battery"])
    }
}
