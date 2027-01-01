package com.hippo.ehviewer.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.hippo.ehviewer.dailycheck.extractHvEncounterUrl
import com.hippo.ehviewer.ui.screen.wrapTagKeyword
import com.hippo.ehviewer.ui.tools.toBBCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MainScreenLogicTest {
    @Test
    fun extractHvEncounterUrlDecodesEntitiesAndPrefersMonsterLink() {
        val html = """
            <a href="https://e-hentai.org/news.php">Other news</a>
            <a href="https://hentaiverse.org/?s=Battle&amp;ss=ba">You have encountered a monster!</a>
        """.trimIndent()
        assertEquals("https://hentaiverse.org/?s=Battle&ss=ba", extractHvEncounterUrl(html))
        assertNull(extractHvEncounterUrl("""<a href="javascript:alert(1)">You have encountered a monster!</a>"""))
    }

    @Test
    fun toBBCodeClosesAndReopensOverlappingSpans() {
        val text = AnnotatedString(
            text = "0123456789",
            spanStyles = listOf(
                AnnotatedString.Range(SpanStyle(fontWeight = FontWeight.Bold), 0, 5),
                AnnotatedString.Range(SpanStyle(fontStyle = FontStyle.Italic), 2, 10),
            ),
        )
        assertEquals("[b]01[i]234[/i][/b][i]56789[/i]", text.toBBCode())
    }

    @Test
    fun wrapTagKeywordHandlesPlainAndPrefixedTags() {
        assertEquals("foo$", wrapTagKeyword("foo"))
        assertEquals("\"foo bar$\"", wrapTagKeyword("foo bar"))
        assertEquals("female:\"big breasts$\"", wrapTagKeyword("female:big breasts"))
        assertEquals("weak:female:\"big breasts$\"", wrapTagKeyword("weak:female:big breasts"))
    }
}
