package com.hippo.ehviewer.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SpiderQueenNodeKeyTest {
    @Test
    fun stripsKeystampAndQueryWhileKeepingHostAndFileIdentity() {
        val urlA = "https://124-162-143-102.hath.network:20002/h/abc123;keystamp=1798747800-deadbeef;fileindex=1;xres=1280/002.webp"
        val urlB = "https://124-162-143-102.hath.network:20002/h/abc123;keystamp=1798748100-cafebabe;fileindex=1;xres=1280/002.webp"
        val otherNode = "https://103-205-4-35.hath.network:9362/h/abc123;keystamp=1798748100-cafebabe;fileindex=1;xres=1280/002.webp"
        assertEquals(normalizeImageNodeKey(urlA), normalizeImageNodeKey(urlB))
        assertNotEquals(normalizeImageNodeKey(urlA), normalizeImageNodeKey(otherNode))
    }

    @Test
    fun handlesOmUrlsAndQueryParams() {
        val url1 = "https://example.hath.network/om/123/abc.webp?nl=456-789"
        val url2 = "https://example.hath.network/om/123/abc.webp"
        assertEquals(url2, normalizeImageNodeKey(url1))
        assertEquals(url2, normalizeImageNodeKey(url2))
    }
}
