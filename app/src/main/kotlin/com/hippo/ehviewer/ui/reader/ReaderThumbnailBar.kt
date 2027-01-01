package com.hippo.ehviewer.ui.reader

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomAppBarDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil3.BitmapImage
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import com.ehviewer.core.model.GalleryPreview
import com.ehviewer.core.model.V2GalleryPreview
import com.hippo.ehviewer.gallery.PageLoader
import com.hippo.ehviewer.ui.main.requestOf
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private val THUMB_HEIGHT = 104.dp
private const val DEFAULT_ASPECT = 0.707f
private const val LOCAL_THUMB_MAX_PX = 320
private const val MAX_LOCAL_THUMBS = 64
private const val LOCAL_THUMB_CONCURRENCY = 2

/**
 * Preview state of the reader thumbnail bar. Held by the reader screen rather
 * than the bar itself, because the bar is removed from composition whenever
 * the app bars hide; keeping it here avoids re-downloading preview pages and
 * re-rendering placeholders every time the bars come back.
 */
@Stable
class ReaderThumbnailState(gid: Long, token: String) {
    private val cache = PreviewPagesCache.obtain(gid, token)
    internal val previews = mutableStateMapOf<Int, GalleryPreview>()
    internal val listState = LazyListState()

    init {
        // The detail page may already have loaded every preview; start with it.
        seed(cache.snapshot())
    }

    private fun seed(list: List<GalleryPreview>) {
        list.forEach { preview ->
            if (previews[preview.position] != preview) previews[preview.position] = preview
        }
    }

    /** Loads the preview page holding [currentPage] (1-based), if needed. */
    suspend fun load(currentPage: Int) {
        loadPage(0)
        val page = cache.pageOf((currentPage - 1).coerceAtLeast(0))
        if (page > 0) loadPage(page)
    }

    private suspend fun loadPage(page: Int) {
        val loaded = withContext(Dispatchers.IO) {
            try {
                cache.ensurePage(page)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyList()
            }
        }
        seed(loaded)
    }
}

/**
 * Thumbnail state for readers without online previews (local library archives
 * and folders). Pages are decoded on demand into small bitmaps; the map is
 * capped and evicts pages farthest from the last requested one so browsing
 * the bar of a long gallery stays bounded.
 */
@Stable
class LocalThumbnailState(private val pageLoader: PageLoader) {
    internal val thumbs = mutableStateMapOf<Int, ImageBitmap>()
    internal val listState = LazyListState()
    private val failed = HashSet<Int>()
    private val locks = HashMap<Int, Mutex>()
    private val semaphore = Semaphore(LOCAL_THUMB_CONCURRENCY)
    private var center = 0

    /** Warms the thumbnail of [currentPage] (1-based) while reading. */
    suspend fun load(currentPage: Int) {
        loadThumb((currentPage - 1).coerceIn(0, (pageLoader.size - 1).coerceAtLeast(0)))
    }

    suspend fun loadThumb(index: Int) {
        if (index !in 0 until pageLoader.size) return
        if (thumbs.containsKey(index) || index in failed) return
        center = index
        val lock = synchronized(locks) { locks.getOrPut(index) { Mutex() } }
        lock.withLock {
            if (thumbs.containsKey(index) || index in failed) return
            val bitmap = try {
                withContext(Dispatchers.IO) {
                    semaphore.withPermit { pageLoader.loadThumbnail(index, LOCAL_THUMB_MAX_PX) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                null
            }
            if (bitmap != null) {
                thumbs[index] = bitmap.asImageBitmap()
                trim()
            } else {
                failed.add(index)
            }
        }
    }

    private fun trim() {
        while (thumbs.size > MAX_LOCAL_THUMBS) {
            val farthest = thumbs.keys.maxByOrNull { abs(it - center) } ?: break
            thumbs.remove(farthest)
        }
    }
}

@Composable
fun ReaderThumbnailBar(
    state: ReaderThumbnailState,
    totalPages: Int,
    currentPage: Int,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val previews = state.previews
    ThumbnailBarFrame(state.listState, totalPages, currentPage, onSelectPage, modifier) { index, selected ->
        val preview = previews[index]
        if (preview == null) {
            LaunchedEffect(state, index) {
                state.load(index + 1)
            }
        }
        if (preview != null) {
            ThumbnailCard(
                preview = preview,
                selected = selected,
                onClick = { onSelectPage(index + 1) },
            )
        } else {
            ThumbnailPlaceholder(onClick = { onSelectPage(index + 1) })
        }
    }
}

@Composable
fun LocalReaderThumbnailBar(
    state: LocalThumbnailState,
    totalPages: Int,
    currentPage: Int,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val thumbs = state.thumbs
    ThumbnailBarFrame(state.listState, totalPages, currentPage, onSelectPage, modifier) { index, selected ->
        val bitmap = thumbs[index]
        LaunchedEffect(index, bitmap == null) {
            if (bitmap == null) state.loadThumb(index)
        }
        if (bitmap != null) {
            LocalThumbnailCard(
                bitmap = bitmap,
                selected = selected,
                onClick = { onSelectPage(index + 1) },
            )
        } else {
            ThumbnailPlaceholder(onClick = { onSelectPage(index + 1) })
        }
    }
}

@Composable
private fun ThumbnailBarFrame(
    listState: LazyListState,
    totalPages: Int,
    currentPage: Int,
    onSelectPage: (Int) -> Unit,
    modifier: Modifier,
    itemContent: @Composable (index: Int, selected: Boolean) -> Unit,
) {
    LaunchedEffect(currentPage, totalPages) {
        val index = (currentPage - 1).coerceIn(0, totalPages - 1)
        val first = listState.firstVisibleItemIndex
        val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: first
        if (index < first || index > last) {
            listState.scrollToItem(index)
        }
    }
    val containerColor = BottomAppBarDefaults.containerColor.copy(
        alpha = if (isSystemInDarkTheme()) 0.9f else 0.95f,
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(containerColor),
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.fillMaxWidth().height(THUMB_HEIGHT + 16.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(totalPages) { index ->
                itemContent(index, index + 1 == currentPage)
            }
        }
    }
}

@Composable
private fun ThumbnailPlaceholder(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(THUMB_HEIGHT)
            .width(THUMB_HEIGHT * DEFAULT_ASPECT)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .clickable(onClick = onClick),
    )
}

@Composable
private fun ThumbnailCard(
    preview: GalleryPreview,
    selected: Boolean,
    onClick: () -> Unit,
) {
    var aspect by remember(preview) {
        mutableFloatStateOf(
            if (preview is V2GalleryPreview) {
                preview.clipWidth.toFloat() / preview.clipHeight
            } else {
                DEFAULT_ASPECT
            },
        )
    }
    val request = requestOf(preview)
    val painter = rememberAsyncImagePainter(
        model = request,
        transform = { state ->
            if (state is AsyncImagePainter.State.Success && preview is V2GalleryPreview) {
                with(preview) {
                    state.copy(
                        painter = BitmapPainter(
                            (state.result.image as BitmapImage).bitmap.asImageBitmap(),
                            IntOffset(offsetX, 0),
                            IntSize(clipWidth - 1, clipHeight - 1),
                        ),
                    )
                }
            } else {
                state
            }
        },
        onState = { state ->
            if (state is AsyncImagePainter.State.Success && preview !is V2GalleryPreview) {
                val image = state.result.image
                if (image.height > 0) {
                    aspect = (image.width.toFloat() / image.height).coerceIn(0.35f, 2.5f)
                }
            }
        },
    )
    val cardWidth = (THUMB_HEIGHT * aspect).coerceIn(44.dp, 136.dp)
    Box(
        modifier = Modifier
            .height(THUMB_HEIGHT)
            .width(cardWidth)
            .alpha(if (selected) 1f else 0.75f)
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painter,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
    }
}

@Composable
private fun LocalThumbnailCard(
    bitmap: ImageBitmap,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val aspect = remember(bitmap) {
        (bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)).coerceIn(0.35f, 2.5f)
    }
    val cardWidth = (THUMB_HEIGHT * aspect).coerceIn(44.dp, 136.dp)
    Box(
        modifier = Modifier
            .height(THUMB_HEIGHT)
            .width(cardWidth)
            .alpha(if (selected) 1f else 0.75f)
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
    }
}
