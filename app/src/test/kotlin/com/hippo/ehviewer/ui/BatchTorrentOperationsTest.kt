package com.hippo.ehviewer.ui

import com.hippo.ehviewer.client.parser.ParserUtils
import com.hippo.ehviewer.client.parser.Torrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchTorrentOperationsTest {
    @Test
    fun parseDateSupportsDateTimeAndDateOnlyFormats() {
        val dateOnly = ParserUtils.parseDate("2026-12-30")
        val sameDayMorning = ParserUtils.parseDate("2026-12-30 08:15")
        val sameDayEvening = ParserUtils.parseDate("2026-12-30 23:45")
        assertTrue(dateOnly < sameDayMorning)
        assertTrue(sameDayMorning < sameDayEvening)
    }

    @Test
    fun pickBatchTorrentSelectsLargestOrLatestIncludingSameDayTimes() {
        val olderLarge = torrent(posted = "2026-12-28 20:00", size = "2.5 GiB", name = "older-large")
        val newerSmallMorning = torrent(posted = "2026-12-30 09:00", size = "500 MiB", name = "morning")
        val newerSmallEvening = torrent(posted = "2026-12-30 18:30", size = "400 MiB", name = "evening")
        val dateOnlyNewest = torrent(posted = "2026-12-31", size = "100 MiB", name = "date-only")

        val list = listOf(olderLarge, newerSmallMorning, newerSmallEvening)
        assertEquals("older-large", list.pickBatchTorrent(BatchTorrentPickMode.LARGEST_SIZE)?.name)
        assertEquals("evening", list.pickBatchTorrent(BatchTorrentPickMode.LATEST_TIME)?.name)
        assertEquals(
            "date-only",
            (list + dateOnlyNewest).pickBatchTorrent(BatchTorrentPickMode.LATEST_TIME)?.name,
        )
    }

    private fun torrent(posted: String, size: String, name: String) = Torrent(
        outdated = false,
        posted = posted,
        size = size,
        seeds = 1,
        peers = 0,
        downloads = 1,
        uploader = "tester",
        url = "https://e-hentai.org/torrent/1/$name.torrent",
        name = name,
    )
}
