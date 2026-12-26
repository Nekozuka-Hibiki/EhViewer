package com.hippo.ehviewer.client

import org.junit.Assert.assertEquals
import org.junit.Test

class EhCacheKeyFactoryTest {
    @Test
    fun imageKeyCombinesGalleryAndPageIndex() {
        assertEquals("image:1734567:12", getImageKey(1734567L, 12))
    }

    @Test
    fun thumbKeyStripsKnownCdnPrefixes() {
        assertEquals("abc123.webp", getThumbKey("https://ehgt.org/abc123.webp"))
        assertEquals("abc.jpg", getThumbKey("https://s.exhentai.org/t/abc.jpg"))
        assertEquals("abc.webp", getThumbKey("https://s.exhentai.org/abc.webp"))
        assertEquals("relative.webp", getThumbKey("relative.webp"))
    }

    @Test
    fun v2PreviewKeyUsesCompactFormForHathUrls() {
        assertEquals("\$2/17-3", getV2PreviewKey("https://abc.hath.network/c2/123456/17-3.webp"))
        assertEquals("\$m/17-4", getV2PreviewKey("https://abc.hath.network/cm/token/17-4.jpg"))
    }

    @Test
    fun v2PreviewKeyFallsBackToFullUrl() {
        val url = "https://example.org/unmatched.webp"
        assertEquals("\$" + url, getV2PreviewKey(url))
    }
}
