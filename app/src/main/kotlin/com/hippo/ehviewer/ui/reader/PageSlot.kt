package com.hippo.ehviewer.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalWindowInfo
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.gallery.Page
import com.hippo.ehviewer.gallery.PageLoader
import com.hippo.ehviewer.gallery.PageStatus
import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.scan

// A wide page takes a whole spread by itself; two untagged halves of one scan
// should have close aspect ratios before we treat them as a pair.
private const val WIDE_ASPECT = 1.2f
private const val PAIR_ASPECT_TOLERANCE = 0.1f

sealed interface PageSlot {
    val start: Int
    val last: Int

    data class Single(val page: Page) : PageSlot {
        override val start = page.index
        override val last = page.index
    }

    data class Double(val first: Page, val second: Page) : PageSlot {
        override val start = first.index
        override val last = second.index
    }
}

@Composable
fun rememberPagerSlots(pageLoader: PageLoader, isWebtoon: Boolean): State<List<PageSlot>> {
    val mode by Settings.doublePageMode.collectAsState()
    val offset = Settings.doublePageOffset.collectAsState()
    val landscape = with(LocalWindowInfo.current.containerSize) { width > height }
    val doublePage = rememberUpdatedState(!isWebtoon && (mode == 1 || mode == 2 && landscape))
    @OptIn(ExperimentalCoroutinesApi::class)
    val aspectsState = remember(pageLoader) {
        snapshotFlow { doublePage.value }.flatMapLatest { enabled ->
            if (enabled) pageLoader.aspectsFlow else flowOf(PageAspects())
        }
    }.collectAsState(PageAspects())
    val storedLone = remember(pageLoader) {
        mutableStateOf(pageLoader.info?.gid?.let { Settings.getSpreadPages(it) }.orEmpty())
    }
    LaunchedEffect(aspectsState.value) {
        val gid = pageLoader.info?.gid ?: return@LaunchedEffect
        val detected = storedLone.value + aspectsState.value.map.filterValues { it > WIDE_ASPECT }.keys
        if (detected != storedLone.value) {
            storedLone.value = detected
            Settings.saveSpreadPages(gid, detected)
        }
    }
    return remember(pageLoader) {
        derivedStateOf {
            val aspects = aspectsState.value.map
            val lone = storedLone.value + aspects.filterValues { it > WIDE_ASPECT }.keys
            slotPages(pageLoader.pages, doublePage.value, offset.value, lone, aspects)
        }
    }
}

private data class PageAspects(val map: Map<Int, Float> = emptyMap())

private val PageLoader.aspectsFlow
    get() = pages.map { page ->
        page.statusFlow.map { status ->
            val aspect = (status as? PageStatus.Ready)?.image?.intrinsicSize?.let { size ->
                if (size.height > 0) size.width.toFloat() / size.height else null
            }
            page.index to aspect
        }
    }.merge().scan(PageAspects()) { acc, update ->
        val index: Int = update.first
        val aspect: Float? = update.second
        val map = acc.map.toMutableMap()
        if (aspect == null) {
            map.remove(index)
        } else {
            map[index] = aspect
        }
        PageAspects(map)
    }

private fun canPairShapes(first: Float?, second: Float?) =
    first == null || second == null || abs(first - second) <= PAIR_ASPECT_TOLERANCE

private fun slotPages(
    pages: List<Page>,
    doublePage: Boolean,
    offset: Boolean,
    lone: Set<Int>,
    aspects: Map<Int, Float>,
) = buildList {
    val defaultBase = if (offset) 1 else 0
    var lastLone = -1
    var index = 0
    while (index < pages.size) {
        val isLone = index in lone
        if (isLone) lastLone = index
        // Parity restarts right after the previous spread, so one wide page does not
        // scramble the pairing of every remaining page in the gallery.
        val base = maxOf(defaultBase, lastLone + 1)
        val aligned = (index - base) % 2 == 0
        val next = index + 1
        val canPair = doublePage && aligned && next < pages.size &&
            !isLone && next !in lone &&
            canPairShapes(aspects[index], aspects[next])
        if (canPair) {
            add(PageSlot.Double(pages[index], pages[next]))
            index += 2
        } else {
            add(PageSlot.Single(pages[index]))
            index++
        }
    }
}

fun List<PageSlot>.slotOf(page: Int) = indexOfLast { it.start <= page }.coerceAtLeast(0)
