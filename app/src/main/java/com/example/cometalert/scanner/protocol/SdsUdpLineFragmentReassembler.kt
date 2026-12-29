package com.example.cometalert.scanner.protocol

/**
 * Bounded CR/LF line reassembly for non-XML SDS200 UDP replies such as GWF sweep frames.
 * Partial datagrams are retained only for timeoutMs; expired or oversized fragments are dropped.
 */
class SdsUdpLineFragmentReassembler(
    private val timeoutMs: Long = 350L,
    private val maxBytes: Int = 64 * 1024
) {
    private val pending = StringBuilder()
    private var startedAtMs: Long? = null

    @Synchronized
    fun feed(fragment: String, nowMs: Long = System.currentTimeMillis()): List<String> {
        val started = startedAtMs
        if (started != null && nowMs - started > timeoutMs) {
            pending.setLength(0)
            startedAtMs = null
        }
        val lines = mutableListOf<String>()
        fragment.forEach { c ->
            if (c == '\r' || c == '\n') {
                val line = pending.toString().trim()
                pending.setLength(0)
                startedAtMs = null
                if (line.isNotEmpty()) lines += line
            } else {
                if (pending.isEmpty()) startedAtMs = nowMs
                pending.append(c)
                if (pending.length > maxBytes) {
                    pending.setLength(0)
                    startedAtMs = null
                    throw IllegalStateException("SDS UDP line fragment exceeded the size limit.")
                }
            }
        }
        return lines
    }

    @Synchronized
    fun reset() {
        pending.setLength(0)
        startedAtMs = null
    }
}
