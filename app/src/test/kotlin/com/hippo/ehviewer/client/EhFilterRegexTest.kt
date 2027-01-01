package com.hippo.ehviewer.client

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EhFilterRegexTest {
    @Test
    fun invalidCommentRegexReturnsNull() {
        assertNull(EhFilter.compileCommentRegex("[unclosed"))
    }

    @Test
    fun validCommentRegexMatches() {
        val regex = EhFilter.compileCommentRegex("""spam\s+\d+""")
        assertTrue(regex?.containsMatchIn("spam 123") == true)
    }
}
