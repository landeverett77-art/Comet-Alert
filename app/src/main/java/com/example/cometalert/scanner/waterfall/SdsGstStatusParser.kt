package com.example.cometalert.scanner.waterfall

data class SdsGstStatus(
    val waterfallMode: String,
    val modulation: String,
    val markerFrequency: String,
    val centerFrequency: String,
    val lowerFrequency: String,
    val upperFrequency: String
)

/** Decodes only the exact display-line plus 12-field GST response shape. */
object SdsGstStatusParser {
    fun parse(line: String): SdsGstStatus? {
        val fields = line.trimEnd('\r', '\n').split(',')
        if (fields.firstOrNull() != "GST") return null
        val displayForm = fields.getOrNull(1) ?: return null
        if (displayForm.length !in 5..20 || displayForm.any { it != '0' && it != '1' }) return null
        val tail = 2 + 2 * displayForm.length
        if (fields.size != tail + 12) return null
        return SdsGstStatus(
            waterfallMode = fields[tail + 3],
            markerFrequency = fields[tail + 4],
            modulation = fields[tail + 5],
            centerFrequency = fields[tail + 7],
            lowerFrequency = fields[tail + 8],
            upperFrequency = fields[tail + 9]
        )
    }
}
