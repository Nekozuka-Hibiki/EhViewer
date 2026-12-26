package com.hippo.ehviewer.ui.reader

import com.ehviewer.core.model.BaseGalleryInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdjacentGallerySwitchTest {
    private val items = listOf("a", "b", "c")

    @Test
    fun adjacentReturnsNextAndPreviousItems() {
        assertEquals("b", adjacentAfter(items, next = true) { it == "a" })
        assertEquals("a", adjacentAfter(items, next = false) { it == "b" })
        assertEquals("b", adjacentAfter(items, next = false) { it == "c" })
    }

    @Test
    fun adjacentReturnsNullAtBoundariesAndWhenCurrentMissing() {
        assertNull(adjacentAfter(items, next = false) { it == "a" })
        assertNull(adjacentAfter(items, next = true) { it == "c" })
        assertNull(adjacentAfter(items, next = true) { it == "missing" })
        assertNull(adjacentAfter(emptyList<String>(), next = true) { true })
    }

    @Test
    fun adjacentSkipsFilteredOutCandidates() {
        val candidates = listOf("a", "b", "c", "d").filterNot { it == "b" || it == "c" }
        assertEquals("d", adjacentAfter(candidates, next = true) { it == "a" })
        assertEquals("a", adjacentAfter(candidates, next = false) { it == "d" })
    }

    @Test
    fun sameGalleryTargetMatchesLocalByIdAndRejectsOtherTypes() {
        val current = ReaderScreenArgs.Local(path = "/lib/a.zip", title = "A", isDirectory = false, startPage = 0, id = "id-a")
        val sameWithNewProgress = ReaderScreenArgs.Local(path = "/lib/a.zip", title = "A", isDirectory = false, startPage = 5, id = "id-a")
        val other = ReaderScreenArgs.Local(path = "/lib/b.zip", title = "B", isDirectory = false, startPage = 0, id = "id-b")
        val archive = ReaderScreenArgs.Archive("/lib/a.zip")

        assertTrue(current.isSameGalleryTarget(sameWithNewProgress))
        assertFalse(current.isSameGalleryTarget(other))
        assertFalse(current.isSameGalleryTarget(archive))
        assertTrue(archive.isSameGalleryTarget(ReaderScreenArgs.Archive("/lib/a.zip")))
    }

    @Test
    fun favoriteSessionAdjacentFollowsSnapshotOrder() {
        val candidates = listOf(BaseGalleryInfo(gid = 10, title = "first"), BaseGalleryInfo(gid = 20, title = "second"))
        assertEquals(20L, findSessionAdjacent(candidates, currentGid = 10L, next = true)?.gid)
        assertEquals(10L, findSessionAdjacent(candidates, currentGid = 20L, next = false)?.gid)
        assertNull(findSessionAdjacent(candidates, currentGid = 10L, next = false))
        assertNull(findSessionAdjacent(candidates, currentGid = 99L, next = true))
    }

    @Test
    fun favoriteContextOnlyConsumedOnceByMatchingGallery() {
        val items = listOf(BaseGalleryInfo(gid = 42L))
        recordFavoriteGalleryContext(clickedGid = 42L, items = items)
        assertNull(consumeFavoriteReaderContext(ReaderScreenArgs.Gallery(BaseGalleryInfo(gid = 7L), page = -1)))
        assertEquals(items, consumeFavoriteReaderContext(ReaderScreenArgs.Gallery(BaseGalleryInfo(gid = 42L), page = -1)))
        assertNull(consumeFavoriteReaderContext(ReaderScreenArgs.Gallery(BaseGalleryInfo(gid = 42L), page = -1)))
    }
}
