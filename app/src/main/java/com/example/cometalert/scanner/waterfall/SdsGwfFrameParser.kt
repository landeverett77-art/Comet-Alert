package com.example.cometalert.scanner.waterfall

/** Physical SDS200 LAN GWF values are 240 lowercase hexadecimal strings plus a trailing comma.
 * Decoded integers are raw uncalibrated codes, not dBm/RSSI or calibrated power.
 */
object SdsGwfFrameParser {
    fun parse(line: String): WaterfallFrame? {
        val fields = line.trimEnd('\r', '\n').split(',')
        if (fields.firstOrNull() != "GWF") return null
        val values = fields.drop(1).let { if (it.lastOrNull() == "") it.dropLast(1) else it }
        if (values.size != 240) return null
        if (values.any { it.isEmpty() || !it.matches(Regex("[0-9a-f]+")) }) return null
        val bins = values.map { it.toIntOrNull(16) ?: return null }
        return WaterfallFrame(bins.toIntArray())
    }
}
