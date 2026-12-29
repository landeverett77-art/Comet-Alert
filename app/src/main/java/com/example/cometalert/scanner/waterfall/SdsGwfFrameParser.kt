package com.example.cometalert.scanner.waterfall

/** Strict parser for the specification-shaped GWF response: exactly 240 integer bins. */
object SdsGwfFrameParser {
    fun parse(line: String): WaterfallFrame? {
        val fields = line.trimEnd('\\r', '\\n').split(',')
        if (fields.firstOrNull() != "GWF") return null
        val values = fields.drop(1).let { if (it.lastOrNull() == "") it.dropLast(1) else it }
        if (values.size != 240) return null
        val bins = values.map { it.toIntOrNull() ?: return null }
        return WaterfallFrame(bins.toIntArray())
    }
}
