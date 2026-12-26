package com.hippo.ehviewer.ui.reader

import com.ehviewer.core.model.GalleryPreview
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhUrl
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Preview list of one gallery, shared by the detail page and the reader
 * thumbnail bar. Both screens ask for the same [gid] through [obtain], so the
 * reader starts with everything the detail page has already fetched instead of
 * re-downloading preview pages.
 */
class PreviewPagesCache private constructor(
    private val gid: Long,
    private val token: String,
    initialPageSize: Int,
    firstPage: List<GalleryPreview>,
) {
    private val previews = ConcurrentHashMap<Int, GalleryPreview>()
    private val loadedPages = Collections.synchronizedSet(hashSetOf<Int>())
    private val pageLocks = HashMap<Int, Mutex>()

    @Volatile
    var pageSize: Int = initialPageSize
        private set

    init {
        merge(initialPageSize, firstPage)
    }

    private fun merge(size: Int, page: List<GalleryPreview>) {
        if (size > 0) pageSize = size
        if (page.isNotEmpty()) {
            page.forEach { previews[it.position] = it }
            val currentSize = pageSize
            if (currentSize > 0) loadedPages.add(page.first().position / currentSize)
        }
    }

    operator fun contains(position: Int): Boolean = previews.containsKey(position)

    operator fun get(position: Int): GalleryPreview? = previews[position]

    fun pageOf(position: Int): Int = if (pageSize > 0) position / pageSize else 0

    /** Everything known so far; used to seed the reader bar without waiting. */
    fun snapshot(): List<GalleryPreview> = previews.values.toList()

    private fun previewsOfPage(page: Int): List<GalleryPreview> {
        val size = pageSize
        if (size <= 0) return emptyList()
        val from = page * size
        return (from until from + size).mapNotNull { previews[it] }
    }

    /**
     * Returns the previews of [page], fetching the preview HTML only when that
     * page has not been loaded yet. Already loaded pages return their cached
     * previews instead of an empty list so callers can always render what they
     * get back.
     */
    suspend fun ensurePage(page: Int): List<GalleryPreview> {
        if (page in loadedPages) return previewsOfPage(page)
        val lock = synchronized(pageLocks) { pageLocks.getOrPut(page) { Mutex() } }
        return lock.withLock {
            if (page in loadedPages) {
                previewsOfPage(page)
            } else {
                val list = fetchPreviewPage(gid, token, page)
                if (pageSize == 0 && list.isNotEmpty()) pageSize = list.size
                list.forEach { previews[it.position] = it }
                loadedPages.add(page)
                list
            }
        }
    }

    companion object {
        private const val MAX_ENTRIES = 6
        private val caches = object : LinkedHashMap<Long, PreviewPagesCache>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, PreviewPagesCache>?) = size > MAX_ENTRIES
        }

        /**
         * Returns the shared cache for [gid]. When the caller brings a preview
         * list (the detail page does) it is merged into the existing entry, so
         * a cache created earlier by the reader is upgraded in place.
         */
        fun obtain(
            gid: Long,
            token: String,
            pageSize: Int = 0,
            firstPage: List<GalleryPreview> = emptyList(),
        ): PreviewPagesCache = synchronized(caches) {
            val existing = caches[gid]
            if (existing != null && existing.token == token) {
                existing.merge(pageSize, firstPage)
                existing
            } else {
                PreviewPagesCache(gid, token, pageSize, firstPage).also { caches[gid] = it }
            }
        }
    }
}

private suspend fun fetchPreviewPage(gid: Long, token: String, page: Int): List<GalleryPreview> {
    var lastError: Throwable? = null
    for (attempt in 0 until 3) {
        try {
            return EhEngine.getPreviewList(EhUrl.getGalleryDetailUrl(gid, token, page)).previews
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            lastError = e
            logcat("PreviewPagesCache") { "Preview page $page attempt ${attempt + 1} failed: ${e.message}" }
            if (attempt < 2) delay(400L * (attempt + 1))
        }
    }
    throw lastError ?: IllegalStateException("Failed to load preview page $page")
}
