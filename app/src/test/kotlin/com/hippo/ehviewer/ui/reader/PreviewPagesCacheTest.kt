package com.hippo.ehviewer.ui.reader

import com.ehviewer.core.model.V1GalleryPreview
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewPagesCacheTest {
    private fun previews(range: IntRange) = range.map {
        V1GalleryPreview(url = "https://example.org/$it.jpg", position = it, pToken = "token")
    }

    @Test
    fun obtainReusesCacheForSameGalleryAndToken() {
        val gid = 990001L
        val first = PreviewPagesCache.obtain(gid, "tok", pageSize = 2, firstPage = previews(0..1))
        val second = PreviewPagesCache.obtain(gid, "tok", pageSize = 2, firstPage = previews(2..3))
        assertSame(first, second)
        assertTrue(first.contains(0))
        assertTrue(first.contains(3))
        assertEquals(listOf(0, 1, 2, 3), first.snapshot().map { it.position }.sorted())
        assertEquals(1, first.pageOf(3))
        assertNull(first[9])
    }

    @Test
    fun obtainStartsFreshCacheWhenTokenChanges() {
        val gid = 990002L
        val old = PreviewPagesCache.obtain(gid, "old", pageSize = 2, firstPage = previews(0..1))
        val fresh = PreviewPagesCache.obtain(gid, "new", pageSize = 2)
        assertTrue(old !== fresh)
        assertFalse(fresh.contains(0))
        assertEquals(2, fresh.pageSize)
    }

    @Test
    fun loadedPageIsServedFromCacheWithoutFetching() = runBlocking {
        val gid = 990003L
        val cache = PreviewPagesCache.obtain(gid, "tok", pageSize = 3, firstPage = previews(0..2))
        val page = cache.ensurePage(0)
        assertEquals(listOf(0, 1, 2), page.map { it.position })
    }

    @Test
    fun snapshotReturnsEverythingKnownSoFar() {
        val gid = 990004L
        val cache = PreviewPagesCache.obtain(gid, "tok", pageSize = 2, firstPage = previews(5..6))
        assertEquals(2, cache.pageSize)
        assertEquals(2, cache.snapshot().size)
        assertEquals(2, cache.pageOf(5))
        assertNotNull(cache[6])
    }
}
