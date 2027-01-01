package com.hippo.ehviewer.client.parser

import com.hippo.ehviewer.util.calculateFraction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlParserAndMathTest {
    @Test
    fun galleryDetailUrlParserValidatesHostAndGid() {
        val strict = GalleryDetailUrlParser.parse("https://exhentai.org/g/12345/abcdef0123")
        assertEquals(12345L, strict?.gid)
        assertEquals("abcdef0123", strict?.token)

        val nonStrict = GalleryDetailUrlParser.parse("12345/abcdef0123", strict = false)
        assertEquals(12345L, nonStrict?.gid)

        assertNull(GalleryDetailUrlParser.parse("https://exhentaiXorg/g/12345/abcdef0123"))
        assertNull(GalleryDetailUrlParser.parse("https://exhentai.org/g/0/abcdef0123"))
        assertNull(GalleryDetailUrlParser.parse("https://exhentai.org/g/99999999999999999999999/abcdef0123"))
    }

    @Test
    fun galleryPageUrlParserValidatesHostGidAndPage() {
        val strict = GalleryPageUrlParser.parse("https://e-hentai.org/s/abcdef0123/901103-12")
        assertEquals(901103L, strict?.gid)
        assertEquals("abcdef0123", strict?.pToken)
        assertEquals(11, strict?.page)

        val nonStrict = GalleryPageUrlParser.parse("abcdef0123/901103-1", strict = false)
        assertEquals(0, nonStrict?.page)

        assertNull(GalleryPageUrlParser.parse("https://e-hentaiXorg/s/abcdef0123/901103-1"))
        assertNull(GalleryPageUrlParser.parse("https://e-hentai.org/s/abcdef0123/901103-0"))
        assertNull(GalleryPageUrlParser.parse("https://e-hentai.org/s/abcdef0123/99999999999999999999999-1"))
        assertNull(GalleryPageUrlParser.parse("https://e-hentai.org/s/abcdef0123/901103-99999999999999"))
    }

    @Test
    fun calculateFractionHandlesDegenerateAndNaNInputs() {
        assertEquals(0f, calculateFraction(0f, 0f, 0f), 0f)
        assertEquals(0f, calculateFraction(-100f, 0f, Float.NaN), 0f)
        assertEquals(0.5f, calculateFraction(-100f, 0f, -50f), 0.0001f)
        assertEquals(0f, calculateFraction(-100f, 0f, -150f), 0f)
        assertEquals(1f, calculateFraction(-100f, 0f, 50f), 0f)
    }
}
