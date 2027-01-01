package com.ehviewer.core.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GalleryTitlesTest {
    @Test
    fun selectsRequestedLanguage() {
        assertEquals("日本語", selectGalleryTitle("English", "日本語", true))
        assertEquals("English", selectGalleryTitle("English", "日本語", false))
    }

    @Test
    fun emptyOrMissingPreferredTitleFallsBack() {
        for (empty in listOf(null, "")) {
            assertEquals("English", selectGalleryTitle("English", empty, true))
            assertEquals("日本語", selectGalleryTitle(empty, "日本語", false))
            assertEquals("", selectGalleryTitle(empty, null, false))
            assertEquals("", selectGalleryTitle(null, empty, true))
        }
    }

    @Test
    fun whitespaceIsPreservedForCompatibility() {
        assertEquals(" ", selectGalleryTitle(" ", "日本語", false))
        assertEquals("\t", selectGalleryTitle("English", "\t", true))
    }

    @Test
    fun cleanSearchTitleStripsBracketsEverywhere() {
        assertEquals("Title", cleanSearchTitle("[Artist] Title (Series) [Chinese]"))
        assertEquals("Title", cleanSearchTitle("Title [Digital] (DL版)"))
        assertEquals("Title", cleanSearchTitle("{Group} Title ~Extra~"))
    }

    @Test
    fun cleanSearchTitleKeepsPrimarySideOfPipeAndDropsChapterSuffix() {
        assertEquals("Romaji", cleanSearchTitle("Romaji | English Translation"))
        assertEquals("Title", cleanSearchTitle("Title ch. 12-34"))
        assertEquals("Title", cleanSearchTitle("Title  Ch. 5"))
        assertEquals("タイトル", cleanSearchTitle("[Artist] タイトル (Series) | English Title"))
    }

    @Test
    fun cleanSearchTitleReturnsNullWhenNothingRemains() {
        assertNull(cleanSearchTitle(null))
        assertNull(cleanSearchTitle("   "))
        assertNull(cleanSearchTitle("(Only Brackets) [Artist]"))
        assertNull(cleanSearchTitle("~Only Tilde~"))
    }

    @Test
    fun cleanSearchTitleNormalizesQuotesAndWhitespace() {
        assertEquals("Title Quote", cleanSearchTitle("  Title   \"Quote\"  "))
    }

    @Test
    fun extractSimilarTitleKeywordRejectsShortAsciiOnly() {
        assertNull(extractSimilarTitleKeyword("AB"))
        assertNull(extractSimilarTitleKeyword("A B"))
        assertEquals("ABC", extractSimilarTitleKeyword("ABC"))
    }

    @Test
    fun extractSimilarTitleKeywordAllowsShortEastAsianTitle() {
        assertEquals("無題", extractSimilarTitleKeyword("無題"))
    }
}
