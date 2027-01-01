package com.hippo.ehviewer.ui.reader

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.hippo.ehviewer.gallery.PageLoader
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull

@Stable
class SliderPagerDoubleSync(
    private val lazyListState: LazyListState,
    private val pagerState: PagerState,
    private val pageLoader: PageLoader,
    private val slots: State<List<PageSlot>>,
) {
    private var sliderFollowPager by mutableStateOf(true)
    private var anchorPage = pageLoader.startPage
    var sliderValue by mutableIntStateOf(pageLoader.startPage + 1)
        private set

    fun sliderScrollTo(index: Int) {
        sliderFollowPager = false
        sliderValue = index.coerceIn(1, pageLoader.size)
    }

    fun reset() {
        sliderFollowPager = true
    }

    fun currentPageFlow(webtoon: Boolean) = if (webtoon) {
        snapshotFlow {
            with(lazyListState.layoutInfo) {
                visibleItemsInfo.lastOrNull {
                    it.offset <= maxOf(viewportStartOffset, viewportEndOffset - it.size)
                }?.index
            }
        }.filterNotNull()
    } else {
        snapshotFlow { slots.value.getOrNull(pagerState.currentPage)?.last ?: pageLoader.startPage }.distinctUntilChanged()
    }

    @Composable
    fun Sync(webtoon: Boolean, onPageSelected: () -> Unit) {
        val currentIndexFlow = remember(this, webtoon, slots) {
            val initialIndex = sliderValue - 1
            sliderFollowPager = if (webtoon) {
                lazyListState.firstVisibleItemIndex == initialIndex
            } else {
                slots.value.slotOf(initialIndex) == pagerState.currentPage
            }
            currentPageFlow(webtoon)
        }
        // Slot layout can change mid-read (spread discovered, mode/rotation change).
        // Re-anchor to the first page of the current slot so discovering a spread
        // never jumps forward past it.
        LaunchedEffect(slots.value, webtoon) {
            if (sliderFollowPager && !webtoon) {
                val target = slots.value.slotOf(anchorPage)
                if (target != pagerState.currentPage) pagerState.requestScrollToPage(target)
            }
        }
        if (sliderFollowPager) {
            LaunchedEffect(currentIndexFlow) {
                currentIndexFlow.drop(1).collect { index ->
                    sliderValue = index + 1
                    pageLoader.startPage = index
                    anchorPage = if (webtoon) index else (slots.value.getOrNull(pagerState.currentPage)?.start ?: index)
                    onPageSelected()
                }
            }
        } else {
            LaunchedEffect(this, webtoon) {
                snapshotFlow { slots.value.slotOf(sliderValue - 1) }.collectLatest { slot ->
                    if (webtoon) {
                        lazyListState.scrollToItem(slot)
                    } else {
                        pagerState.animateScrollToPage(slot)
                    }
                    val targetSlot = slots.value.getOrNull(slot)
                    pageLoader.startPage = targetSlot?.last ?: (sliderValue - 1)
                    anchorPage = targetSlot?.start ?: (sliderValue - 1)
                    sliderFollowPager = true
                }
            }
        }
    }
}

@Stable
@Composable
fun rememberSliderPagerDoubleSyncState(
    lazyListState: LazyListState,
    pagerState: PagerState,
    pageLoader: PageLoader,
    slots: State<List<PageSlot>>,
): SliderPagerDoubleSync = remember(lazyListState, pagerState, pageLoader, slots) {
    SliderPagerDoubleSync(lazyListState, pagerState, pageLoader, slots)
}
