package com.hippo.ehviewer.ui.screen

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.paging.LoadState
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.cachedIn
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import arrow.fx.coroutines.parMap
import com.ehviewer.core.i18n.R
import com.ehviewer.core.model.GalleryDetail
import com.ehviewer.core.model.GalleryPreview
import com.ehviewer.core.model.V2GalleryPreview
import com.ehviewer.core.ui.util.rememberInVM
import com.ehviewer.core.util.logcat
import com.ehviewer.core.util.withIOContext
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.coil.ehPreview
import com.hippo.ehviewer.coil.justDownload
import com.hippo.ehviewer.ktbuilder.execute
import com.hippo.ehviewer.ui.main.EhPreviewItem
import com.hippo.ehviewer.ui.reader.PreviewPagesCache
import com.hippo.ehviewer.ui.tools.foldToLoadResult
import com.hippo.ehviewer.ui.tools.getClippedRefreshKey
import com.hippo.ehviewer.ui.tools.getLimit
import com.hippo.ehviewer.ui.tools.getOffset
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch as launchOnScope
import moe.tarsin.coroutines.runSuspendCatching
import splitties.init.appCtx

internal class PreviewPager(
    val items: LazyPagingItems<GalleryPreview>,
    val prefetcher: PreviewPagePrefetcher,
)

// Two full-span rows ("header" and "body") precede preview positions in both grids.
internal const val PREVIEW_LEADING_ITEMS = 2

/**
 * Warms preview images around the viewport and chains sprite sheets into Coil caches.
 * V2 previews share one sprite sheet per preview page (deduplicated by url); V1
 * previews are individual images so only the first row per page is warmed.
 *
 * Chain policy (V2 only):
 * 1. Page 0 sheet first (coalesced with the visible item's identical request);
 * 2. Pages 1..2 next into memory cache (the first 3 sheets stay memory-resident);
 * 3. If [Settings.previewAutoComplete] is on, remaining pages are fetched strictly
 *    one page at a time into disk cache only (justDownload, no bitmap decode), with
 *    spacing and pauses during touch scroll / inactive screen / app background.
 */
internal class PreviewPagePrefetcher(
    context: Context,
    private val cache: PreviewPagesCache,
    private val pageSize: Int,
    private val totalPositions: Int,
    private val columns: Int,
    private val isV2: Boolean,
    scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val prefetcherScope = CoroutineScope(scope.coroutineContext + job)

    @Volatile
    var isChainPaused: () -> Boolean = { false }

    private val pageCount = if (pageSize > 0) (totalPositions + pageSize - 1) / pageSize else 0
    private val visibleRequested = ConcurrentHashMap.newKeySet<Int>()
    private val activeVisible = AtomicInteger(0)

    init {
        prefetcherScope.launchOnScope(Dispatchers.IO) { runChain() }
    }

    fun cancel() {
        job.cancel()
    }

    /** Warms the pages of the visible range plus one preview page above and below it. */
    fun prefetchAround(firstPage: Int, lastPage: Int) {
        if (pageCount <= 0 || pageSize <= 0) return
        val from = firstPage.coerceIn(0, pageCount - 1)
        val to = lastPage.coerceIn(from, pageCount - 1)
        val targets = LinkedHashSet<Int>()
        for (page in from..to) targets.add(page)
        (from - 1).takeIf { it >= 0 }?.let(targets::add)
        (to + 1).takeIf { it < pageCount }?.let(targets::add)
        for (page in targets) {
            if (!visibleRequested.add(page)) continue
            activeVisible.incrementAndGet()
            prefetcherScope.launchOnScope(Dispatchers.IO) {
                try {
                    if (!fetchSprites(page, diskOnly = false)) {
                        visibleRequested.remove(page)
                    }
                } catch (e: CancellationException) {
                    throw e
                } finally {
                    activeVisible.decrementAndGet()
                }
            }
        }
    }

    private suspend fun runChain() {
        if (!isV2 || pageCount <= 0) return
        // Page 0's sheet: identical ImageRequest to the visible card, Coil coalesces them.
        waitWhilePaused()
        fetchSprites(0, diskOnly = false)
        // Pages 1 and 2 complete the first 3 sheets into memory for fast browsing.
        for (page in 1 until minOf(3, pageCount)) {
            waitWhilePaused()
            fetchSprites(page, diskOnly = false)
            delay(150L)
        }
        logcat("GalleryDetail") { "Preview lead sheets done pageCount=$pageCount autoComplete=${Settings.previewAutoComplete.value}" }
        // Optional slow continuation for the rest of the book (disk cache only).
        for (page in 3 until pageCount) {
            if (!Settings.previewAutoComplete.value) {
                logcat("GalleryDetail") { "Preview auto-complete disabled at page $page" }
                return
            }
            waitWhilePaused()
            if (!Settings.previewAutoComplete.value) return
            var ok = fetchSprites(page, diskOnly = true)
            if (!ok) {
                // Back off before retrying once so main-site rate limits are not provoked.
                delay(60_000L)
                waitWhilePaused()
                if (!Settings.previewAutoComplete.value) return
                ok = fetchSprites(page, diskOnly = true)
                if (!ok) {
                    logcat("GalleryDetail") { "Preview auto-complete stopped after repeated failure at page $page" }
                    return
                }
            }
            delay(700L)
        }
        logcat("GalleryDetail") { "Preview auto-complete finished all $pageCount pages" }
    }

    private suspend fun waitWhilePaused() {
        while (isChainPaused() || activeVisible.get() > 0) {
            delay(250L)
        }
    }

    private suspend fun fetchSprites(page: Int, diskOnly: Boolean): Boolean {
        val list = try {
            cache.ensurePage(page)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat("GalleryDetail") { "Fetch preview page $page failed: ${e.message}" }
            return false
        }
        val previews = list.ifEmpty { listOfNotNull(cache[page * pageSize]) }
        if (previews.isEmpty()) return true
        val toFetch = if (previews.first() is V2GalleryPreview) {
            previews.distinctBy { it.url }
        } else {
            previews.take(columns)
        }
        var allOk = true
        for (preview in toFetch) {
            val builder = ImageRequest.Builder(appContext).ehPreview(preview)
            if (diskOnly) builder.justDownload()
            val ok = try {
                builder.build().execute() is SuccessResult
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat("GalleryDetail") { "Prefetch image of page $page failed: ${e.message}" }
                false
            }
            if (!ok) allOk = false
        }
        return allOk
    }
}

private class PrefetcherHolder {
    var key: List<GalleryPreview>? = null
    var prefetcher: PreviewPagePrefetcher? = null
}

@Composable
context(ctx: Context)
internal fun GalleryDetail.collectPreviewItems(columns: Int): PreviewPager {
    val pageSize = previewList.size
    val safePageSize = pageSize.coerceAtLeast(1)
    val pages = pages
    val previewPagesMap = PreviewPagesCache.obtain(gid, token, pageSize, previewList)
    val holder = rememberInVM { PrefetcherHolder() }
    val prefetcher = rememberInVM(previewList) {
        if (holder.key !== previewList || holder.prefetcher == null) {
            holder.prefetcher?.cancel()
            val created = PreviewPagePrefetcher(
                appCtx,
                previewPagesMap,
                pageSize,
                pages,
                columns,
                previewList.firstOrNull() is V2GalleryPreview,
                viewModelScope,
            )
            holder.key = previewList
            holder.prefetcher = created
            created
        } else {
            checkNotNull(holder.prefetcher)
        }
    }
    val items = rememberInVM(previewList) {
        Pager(
            PagingConfig(
                pageSize = safePageSize,
                // Only start loading the next page when the reader gets close to
                // the end of the loaded ones, so opening the detail page does not
                // fire a chain of preview-page requests.
                prefetchDistance = columns.coerceAtMost(100),
                initialLoadSize = safePageSize,
                jumpThreshold = 2 * safePageSize,
            ),
        ) {
            object : PagingSource<Int, GalleryPreview>() {
                override fun getRefreshKey(state: PagingState<Int, GalleryPreview>) = state.getClippedRefreshKey()
                override suspend fun load(params: LoadParams<Int>): LoadResult<Int, GalleryPreview> = withIOContext {
                    if (pageSize <= 0 || pages <= 0) {
                        return@withIOContext LoadResult.Page(emptyList(), null, null, 0, 0)
                    }
                    val key = params.key ?: 0
                    val up = getOffset(params, key, pages)
                    val end = (up + getLimit(params, key) - 1).coerceAtMost(pages - 1)
                    runSuspendCatching {
                        val pagesToLoad = (up..end).filterNot { it in previewPagesMap }.map { it / pageSize }.toSet()
                        pagesToLoad.parMap(concurrency = Settings.multiThreadDownload.value) { page -> previewPagesMap.ensurePage(page) }
                        (up..end).map { requireNotNull(previewPagesMap[it]) { "Preview missing for page $it" } }
                    }.foldToLoadResult { r ->
                        val prevK = if (up <= 0 || r.isEmpty()) null else up
                        val nextK = if (end == pages - 1) null else end + 1
                        LoadResult.Page(r, prevK, nextK, up, pages - end - 1)
                    }
                }
                override val jumpingSupported = true
            }
        }.flow.cachedIn(viewModelScope)
    }.collectAsLazyPagingItems()
    return PreviewPager(items, prefetcher)
}

context(_: Context)
internal fun LazyGridScope.galleryPreview(
    data: LazyPagingItems<GalleryPreview>,
    onClick: (Int) -> Unit,
) {
    items(
        count = data.itemCount,
        key = data.itemKey(key = { item -> item.position }),
        contentType = { "preview" },
    ) { index ->
        val item = data[index]
        EhPreviewItem(item, index) { onClick(index) }
    }
    item(
        key = "preview_footer",
        span = { GridItemSpan(maxCurrentLineSpan) },
        contentType = "preview_footer",
    ) {
        val append = data.loadState.append
        val showSpinner = when (append) {
            is LoadState.Loading -> true
            is LoadState.NotLoading -> !append.endOfPaginationReached && data.itemCount > 0
            else -> false
        }
        if (append is LoadState.Error) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.preview_load_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = { data.retry() }, shapes = ButtonDefaults.shapes()) {
                    Text(text = stringResource(R.string.action_retry))
                }
            }
        } else if (showSpinner) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularWavyProgressIndicator()
            }
        }
    }
}
