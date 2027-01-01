package com.hippo.ehviewer.diagnostics

/**
 * Single switchboard for the in-app diagnostic recorder.
 *
 * [DEFAULT_ENABLED] is true in development builds so issues can be diagnosed
 * out of the box; switching it to false (release builds) makes the recorder
 * fully opt-in. Either way, turning the switch off under Privacy -> Debug logs
 * uninstalls the logcat logger and stops the writer thread, so a disabled
 * recorder leaves no collector, thread, allocation or disk I/O behind. All
 * extra-sensitive output lives in [DiagnosticsSensitive] behind
 * [COLLECT_SENSITIVE].
 */
object DiagnosticsPolicy {
    const val PREF_KEY = "diagnostics_log"
    const val DEFAULT_ENABLED = true
    const val COLLECT_SENSITIVE = true
    const val MAX_LOG_BYTES = 4 * 1024 * 1024
    const val MAX_BACKUP_FILES = 3

    /** Upper bound for one entry, so a single huge trace can't dominate a file. */
    const val MAX_SINGLE_ENTRY_BYTES = MAX_LOG_BYTES / 4

    /**
     * Caps [line] to [maxBytes] bytes without splitting a UTF-8 character and
     * appends a marker with the dropped byte count.
     */
    fun truncateLogEntry(line: String, maxBytes: Int = MAX_SINGLE_ENTRY_BYTES): String {
        val bytes = line.toByteArray()
        if (bytes.size <= maxBytes) return line
        var end = maxBytes
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
        val head = String(bytes, 0, end, Charsets.UTF_8)
        return "$head\n... [truncated ${bytes.size - end} bytes]\n"
    }

    /** Tags whose messages can carry URLs, tokens, hosts or network topology. */
    val SENSITIVE_LOG_TAGS = setOf(
        "EhRequest", "EhDns", "EhTls", "EhNet", "Vpn", "ImageHost", "EhIpHealth", "ArchiveBot", "Diag",
        "LocalMatch", "LocalScan",
    )

    fun allowsTag(tag: String): Boolean = COLLECT_SENSITIVE || tag !in SENSITIVE_LOG_TAGS
}
