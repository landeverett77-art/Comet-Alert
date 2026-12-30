package com.example.cometalert.scanner.protocol

/**
 * Reassembles SDS200 UDP XML replies that may be split at arbitrary datagram boundaries.
 * One bounded in-flight response is maintained per command token. Completed messages are
 * returned in the line format consumed by SdsXmlResponseAssembler: command header, XML, CR.
 */
class SdsUdpXmlFragmentReassembler(
    private val timeoutMs: Long = 350L,
    private val maxBytes: Int = 1024 * 1024
) {
    init {
        require(timeoutMs > 0L) { "timeoutMs must be positive." }
        require(maxBytes > 0) { "maxBytes must be positive." }
    }
    private val roots = mapOf(
        "GSI" to "ScannerInfo", "PSI" to "ScannerInfo", "GLT" to "GLT",
        "AST" to "AST", "MSI" to "MSI"
    )
    private val pendingByCommand = LinkedHashMap<String, StringBuilder>()
    private var wire = StringBuilder()
    private var activeCommand: String? = null
    private var startedAt = 0L

    @Synchronized
    fun reset() {
        pendingByCommand.clear()
        wire = StringBuilder()
        activeCommand = null
        startedAt = 0L
    }

    /**
     * Returns null when the bytes are ordinary non-XML scanner traffic, an empty list while
     * an XML reply is incomplete, or completed protocol messages when the root closes.
     */
    @Synchronized
    fun feed(fragment: String, nowMs: Long = android.os.SystemClock.elapsedRealtime()): List<String>? {
        if ((activeCommand != null || wire.isNotEmpty()) && nowMs - startedAt > timeoutMs) {
            reset()
            throw IllegalStateException("SDS UDP XML fragment timed out.")
        }
        if (activeCommand == null && wire.isEmpty()) {
            val trimmed = fragment.trimStart()
            val candidate = roots.keys.any { command ->
                val header = "$command,<XML>"
                header.startsWith(trimmed, ignoreCase = true) || trimmed.startsWith(header, ignoreCase = true)
            }
            if (!candidate) return null
            startedAt = nowMs
        }
        wire.append(fragment)
        if (wire.length > maxBytes) {
            reset()
            throw IllegalStateException("SDS UDP XML fragment exceeded the size limit.")
        }

        if (activeCommand == null) {
            val text = wire.toString()
            val command = roots.keys.firstOrNull { text.startsWith("$it,<XML>", ignoreCase = true) }
                ?: return emptyList()
            activeCommand = command
            pendingByCommand[command] = StringBuilder()
            wire.delete(0, command.length + ",<XML>".length)
        }

        val command = activeCommand ?: return emptyList()
        val xml = wire.toString().trimStart('\r', '\n', ' ', '\t')
        val root = roots.getValue(command)
        val completeEnd = findRootEnd(xml, root)
        if (completeEnd < 0) return emptyList()

        val completeXml = xml.substring(0, completeEnd)
        val message = "$command,<XML>\r$completeXml\r"
        pendingByCommand.remove(command)
        wire = StringBuilder()
        activeCommand = null
        startedAt = 0L
        return listOf(message)
    }

    /** Finds the matching root close tag while ignoring comments, CDATA and quoted '>' chars. */
    private fun findRootEnd(xml: String, root: String): Int {
        var depth = 0
        var i = 0
        var sawRoot = false
        while (i < xml.length) {
            val open = xml.indexOf('<', i)
            if (open < 0) return -1
            if (xml.startsWith("<!--", open)) {
                val end = xml.indexOf("-->", open + 4)
                if (end < 0) return -1
                i = end + 3
                continue
            }
            if (xml.startsWith("<![CDATA[", open)) {
                val end = xml.indexOf("]]>", open + 9)
                if (end < 0) return -1
                i = end + 3
                continue
            }
            if (xml.startsWith("<?", open) || xml.startsWith("<!", open)) {
                val end = xml.indexOf('>', open + 2)
                if (end < 0) return -1
                i = end + 1
                continue
            }
            var quote: Char? = null
            var end = open + 1
            while (end < xml.length) {
                val c = xml[end]
                if (quote != null) {
                    if (c == quote) quote = null
                } else if (c == '"' || c == '\'') quote = c
                else if (c == '>') break
                end++
            }
            if (end >= xml.length) return -1
            val raw = xml.substring(open + 1, end).trim()
            val closing = raw.startsWith("/")
            val selfClosing = raw.endsWith("/")
            val name = raw.removePrefix("/").substringBefore(' ').substringBefore('\t').removeSuffix("/")
            if (name.isNotEmpty()) {
                if (!sawRoot) {
                    if (closing || !name.equals(root, true)) return -1
                    sawRoot = true
                    if (!selfClosing) depth = 1
                    else return end + 1
                } else if (closing) {
                    depth--
                    if (depth == 0 && name.equals(root, true)) return end + 1
                } else if (!selfClosing) depth++
            }
            i = end + 1
        }
        return -1
    }
}
