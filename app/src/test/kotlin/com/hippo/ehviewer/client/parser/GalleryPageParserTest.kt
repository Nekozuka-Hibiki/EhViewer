package com.hippo.ehviewer.client.parser

import com.hippo.ehviewer.client.exception.ParseException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryPageParserTest {
    @Test
    fun parsesAllFieldsAndUnescapesXmlEntities() {
        val html = """
            <img id="img" src="https://example.invalid/image.jpg?a=1&amp;b=2" style="width:100px" />
            <a id="loadfail" onclick="return nl('12345-abcde')">Click here</a>
            <a href="https://e-hentai.org/fullimg/12345/1/abc/?k=1&amp;t=2">Download original</a>
            <script>var showkey="deadbeef012";</script>
        """.trimIndent()
        val result = GalleryPageParser.parse(html)
        assertEquals("https://example.invalid/image.jpg?a=1&b=2", result.imageUrl)
        assertEquals("12345-abcde", result.skipHathKey)
        assertEquals("https://e-hentai.org/fullimg/12345/1/abc/?k=1&t=2", result.originImageUrl)
        assertEquals("deadbeef012", result.showKey)
    }

    @Test
    fun allowsMissingOptionalFields() {
        val html = """<img id="img" src="https://example.invalid/page.png" style="height:200px" />"""
        val result = GalleryPageParser.parse(html)
        assertEquals("https://example.invalid/page.png", result.imageUrl)
        assertNull(result.skipHathKey)
        assertNull(result.originImageUrl)
        assertNull(result.showKey)
    }

    @Test(expected = ParseException::class)
    fun throwsWhenImageUrlMissing() {
        GalleryPageParser.parse("<div>no image here</div>")
    }
}
