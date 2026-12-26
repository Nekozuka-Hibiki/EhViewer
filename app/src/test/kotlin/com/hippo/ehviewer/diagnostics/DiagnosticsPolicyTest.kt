package com.hippo.ehviewer.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsPolicyTest {
    @Test
    fun shortEntryIsUnchanged() {
        val line = "2026-01-01 INFO/EhDns: lookup ok\n"
        assertEquals(line, DiagnosticsPolicy.truncateLogEntry(line, 256))
    }

    @Test
    fun longAsciiEntryIsTruncated() {
        val out = DiagnosticsPolicy.truncateLogEntry("a".repeat(100), 10)
        assertTrue(out.startsWith("a".repeat(10)))
        assertTrue(out.contains("truncated 90 bytes"))
        assertTrue(out.toByteArray().size < 100)
    }

    @Test
    fun truncationDoesNotSplitUtf8Characters() {
        val out = DiagnosticsPolicy.truncateLogEntry("日".repeat(10), 5)
        assertEquals("日", out.substringBefore('\n'))
        assertTrue(out.contains("truncated 27 bytes"))
    }
}
