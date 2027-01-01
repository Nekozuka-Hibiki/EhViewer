package com.hippo.ehviewer.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFoldersTest {
    private fun gallery(relPath: String, coverKey: String = "cover") = LocalGallery(
        id = relPath,
        relPath = relPath,
        isDirectory = false,
        title = relPath.substringAfterLast('/'),
        coverKey = coverKey,
    )

    private val samples = listOf(
        gallery("root.zip"),
        gallery("B/1.zip"),
        gallery("B/2.zip"),
        gallery("C/sub/3.zip"),
    )

    @Test
    fun rootShowsTopLevelFoldersAndLooseGalleries() {
        val content = localFolderContent(samples, "")
        assertEquals(listOf("root.zip"), content.items.map { it.relPath })
        assertEquals(listOf("B", "C"), content.folders.map { it.name })
        val b = content.folders.first { it.name == "B" }
        assertEquals("B", b.path)
        assertEquals(2, b.galleryCount)
        assertEquals(0, b.folderCount)
        assertEquals("B/1.zip", b.coverItem?.relPath)
        val c = content.folders.first { it.name == "C" }
        assertEquals(1, c.galleryCount)
        assertEquals(1, c.folderCount)
        assertEquals("C/sub/3.zip", c.coverItem?.relPath)
    }

    @Test
    fun folderContentsStayInsideCurrentDirectory() {
        val b = localFolderContent(samples, "B")
        assertTrue(b.folders.isEmpty())
        assertEquals(listOf("B/1.zip", "B/2.zip"), b.items.map { it.relPath })

        val c = localFolderContent(samples, "C")
        assertTrue(c.items.isEmpty())
        assertEquals(listOf("C/sub"), c.folders.map { it.path })
        assertEquals("sub", c.folders.single().name)

        val sub = localFolderContent(samples, "C/sub")
        assertTrue(sub.folders.isEmpty())
        assertEquals(listOf("C/sub/3.zip"), sub.items.map { it.relPath })
    }

    @Test
    fun folderCoverPrefersGalleryWithSavedCover() {
        val items = listOf(
            gallery("B/1.zip", coverKey = ""),
            gallery("B/2.zip", coverKey = "saved"),
            gallery("B/3.zip", coverKey = "saved"),
        )
        val b = localFolderContent(items, "").folders.single()
        assertEquals("B/2.zip", b.coverItem?.relPath)
    }

    @Test
    fun folderFallsBackToFirstGalleryWhenNoCoversExist() {
        val items = listOf(
            gallery("B/2.zip", coverKey = ""),
            gallery("B/10.zip", coverKey = ""),
        )
        val b = localFolderContent(items, "").folders.single()
        // Natural order compares numeric segments, so 2 sorts before 10.
        assertEquals("B/2.zip", b.coverItem?.relPath)
    }

    @Test
    fun folderExistsChecksIndexedDescendants() {
        assertTrue(localFolderExists(samples, ""))
        assertTrue(localFolderExists(samples, "B"))
        assertTrue(localFolderExists(samples, "C/sub"))
        assertFalse(localFolderExists(samples, "C/sub2"))
        assertFalse(localFolderExists(samples, "BB"))
    }

    @Test
    fun naturalCompareOrdersNumbersByValue() {
        assertTrue(naturalCompare("2.zip", "10.zip") < 0)
        assertTrue(naturalCompare("episode 9", "episode 10") < 0)
        assertEquals(0, naturalCompare("Abc", "abc"))
        assertNull(localFolderContent(emptyList(), "").folders.firstOrNull())
    }
}
