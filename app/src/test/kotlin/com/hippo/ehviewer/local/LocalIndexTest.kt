package com.hippo.ehviewer.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalIndexTest {
    @Test
    fun legacyIgnoredEntriesMigrateToHiddenSnapshots() {
        val legacy = json.decodeFromString(
            LocalIndex.serializer(),
            """{"items":[],"ignored":["a/Example Gallery.cbz","folder/Another"]}""",
        )
        val hidden = resolveHiddenEntries(legacy)
        assertEquals(2, hidden.size)
        assertEquals("a/Example Gallery.cbz", hidden[0].relPath)
        assertEquals("Example Gallery", hidden[0].title)
        assertEquals(sha1("a/Example Gallery.cbz"), hidden[0].id)
        assertFalse(hidden[0].isDirectory)
        assertEquals("folder/Another", hidden[1].relPath)
        assertEquals("Another", hidden[1].title)
    }

    @Test
    fun storedHiddenSnapshotsAreUsedDirectly() {
        val snapshot = LocalGallery(
            id = "id-1",
            relPath = "folder/book.zip",
            isDirectory = false,
            title = "Kept title",
            progressPage = 7,
            gid = 123L,
            token = "abc",
            coverKey = "id-1",
        )
        val stored = LocalIndex(
            items = emptyList(),
            ignored = listOf("legacy/path.zip"),
            hidden = listOf(snapshot),
        )
        val hidden = resolveHiddenEntries(stored)
        assertEquals(listOf(snapshot), hidden)
    }

    @Test
    fun hiddenEntriesRoundTripThroughIndexJson() {
        val item = LocalGallery(id = "visible", relPath = "v.zip", isDirectory = false, title = "Visible")
        val hidden = LocalGallery(
            id = "hidden",
            relPath = "h.zip",
            isDirectory = false,
            title = "Hidden",
            progressPage = 3,
            matchedOnline = true,
        )
        val index = LocalIndex(items = listOf(item), ignored = listOf("h.zip"), hidden = listOf(hidden))
        val text = json.encodeToString(LocalIndex.serializer(), index)
        val decoded = json.decodeFromString(LocalIndex.serializer(), text)
        assertEquals(index, decoded)
        assertEquals(listOf(item), decoded.items)
        assertEquals(listOf("h.zip"), decoded.ignored)
        assertEquals(listOf(hidden), decoded.hidden)
    }

    @Test
    fun resolvesHiddenEntriesFromNullIndex() {
        assertEquals(emptyList<LocalGallery>(), resolveHiddenEntries(null))
        assertEquals(emptyList<LocalGallery>(), resolveHiddenEntries(LocalIndex()))
    }

    @Test
    fun fileTypeHelpersIgnoreHiddenFilesAndUnknownExtensions() {
        assertTrue(isArchiveName("book.cbz"))
        assertTrue(isArchiveName("book.ZIP"))
        assertFalse(isArchiveName(".hidden.zip"))
        assertFalse(isArchiveName("book.txt"))
        assertTrue(isImageName("page.webp"))
        assertFalse(isImageName(".cover.jpg"))
        assertTrue(shouldConsider("book.cbz"))
        assertFalse(shouldConsider(".DS_Store"))
        assertFalse(shouldConsider("__MACOSX"))
        assertEquals("book", stripExtension("book.cbz"))
        assertEquals("noext", stripExtension("noext"))
    }
}
