package com.hippo.ehviewer.ui.reader

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerScope
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.FixedScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.times
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import arrow.core.partially1
import com.ehviewer.core.ui.util.thenIf
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.gallery.Page
import com.hippo.ehviewer.gallery.PageLoader
import com.hippo.ehviewer.gallery.PageStatus
import com.hippo.ehviewer.gallery.statusObserved
import eu.kanade.tachiyomi.ui.reader.viewer.NavigationRegions
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation.NavigationRegion
import eu.kanade.tachiyomi.ui.reader.viewer.getAction
import kotlin.contracts.contract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.OverzoomEffect
import me.saket.telephoto.zoomable.Viewport
import me.saket.telephoto.zoomable.ZoomLimit
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableContentLocation
import me.saket.telephoto.zoomable.ZoomableState
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.spatial.CoordinateSpace
import me.saket.telephoto.zoomable.zoomable

@Composable
fun PagerViewer(
    pagerState: PagerState,
    slots: State<List<PageSlot>>,
    isRtl: Boolean,
    isVertical: Boolean,
    pageLoader: PageLoader,
    navigator: () -> NavigationRegions,
    onSelectPage: (Page) -> Unit,
    onMenuRegionClick: () -> Unit,
    modifier: Modifier = Modifier,
    onBoundary: (next: Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val scaleType by Settings.imageScaleType.collectAsState()
    val landscapeZoom by Settings.landscapeZoom.collectAsState()
    val zoomStart by Settings.zoomStart.collectAsState()
    val pageSpacing by Settings.readerDoublePageSpacing.collectAsState()
    val alignment = Alignment.fromPreferences(zoomStart, isRtl, isVertical)
    val layoutSize by remember(pagerState) {
        derivedStateOf {
            pagerState.layoutInfo.viewportSize.toSize()
        }
    }
    val key = { index: Int -> slots.value[index].start }
    val content: @Composable PagerScope.(Int) -> Unit = { index ->
        PageContainer(
            slot = slots.value[index],
            pageLoader = pageLoader,
            isRtl = isRtl && !isVertical,
            scaleType = scaleType,
            landscapeZoom = landscapeZoom,
            pageSpacing = pageSpacing,
            alignment = alignment,
            layoutSize = layoutSize,
            navigator = navigator,
            pagerState = pagerState,
            onSelectPage = onSelectPage,
            onMenuRegionClick = onMenuRegionClick,
            scope = scope,
            onBoundary = onBoundary,
        )
    }
    if (isVertical) {
        VerticalPager(
            state = pagerState,
            modifier = modifier,
            beyondViewportPageCount = 1,
            key = key,
            pageContent = content,
        )
    } else {
        val isRtlLayout = LocalLayoutDirection.current == LayoutDirection.Rtl
        HorizontalPager(
            state = pagerState,
            modifier = modifier,
            beyondViewportPageCount = 1,
            reverseLayout = isRtl xor isRtlLayout,
            key = key,
            pageContent = content,
        )
    }
}

@Composable
private fun PageContainer(
    slot: PageSlot,
    pageLoader: PageLoader,
    isRtl: Boolean,
    scaleType: Int,
    landscapeZoom: Boolean,
    pageSpacing: Int,
    alignment: Alignment.Horizontal,
    layoutSize: Size,
    navigator: () -> NavigationRegions,
    pagerState: PagerState,
    onSelectPage: (Page) -> Unit,
    onMenuRegionClick: () -> Unit,
    scope: CoroutineScope,
    onBoundary: (next: Boolean) -> Unit = {},
) {
    @Suppress("NAME_SHADOWING")
    val isRtl by rememberUpdatedState(isRtl)
    val zoomableState = rememberZoomableState(zoomSpec = PagerZoomSpec)
    val spacingPx = with(LocalDensity.current) { pageSpacing.dp.toPx() }
    val size = when (slot) {
        is PageSlot.Single -> slot.page.contentSize
        is PageSlot.Double -> {
            val aspect = slot.first.aspect + slot.second.aspect
            val contentWidth = (layoutSize.height * aspect).coerceAtMost((layoutSize.width - spacingPx).coerceAtLeast(0f))
            Size(contentWidth + spacingPx, contentWidth / aspect)
        }
    }
    if (size != Size.Zero && layoutSize != Size.Zero) {
        val contentScale = ContentScale.fromPreferences(scaleType, size, layoutSize)
        zoomableState.contentScale = contentScale
        LaunchedEffect(size, contentScale, alignment) {
            val contentSize = if (contentScale is FixedScale) { // Original
                size
            } else {
                size * contentScale.computeScaleFactor(size, layoutSize)
            }
            val horizontalAlignment = if (contentSize.width > layoutSize.width) {
                alignment
            } else {
                Alignment.CenterHorizontally
            }
            val verticalAlignment = if (contentSize.height > layoutSize.height) {
                Alignment.Top
            } else {
                Alignment.CenterVertically
            }
            zoomableState.contentAlignment = horizontalAlignment + verticalAlignment
        }
        LaunchedEffect(size) {
            val contentLocation = ZoomableContentLocation.scaledInsideAndCenterAligned(size)
            zoomableState.setContentLocation(contentLocation)
        }
        if (landscapeZoom && slot is PageSlot.Single && contentScale == ContentScale.Fit && size.width > size.height) {
            LaunchedEffect(alignment) {
                val zoomFraction = snapshotFlow { zoomableState.zoomFraction }.first { it != null }
                if (zoomFraction == 0f) {
                    delay(500)
                    val contentSize = with(zoomableState.coordinateSystem) {
                        unscaledContentBounds(false).sizeIn(CoordinateSpace.Viewport)
                    }
                    val scale = ContentScale.FillHeight.computeScaleFactor(contentSize, layoutSize)
                    val targetScale = scale.scaleX.coerceAtMost(zoomableState.zoomSpec.maximum.factor)
                    val offset = alignment.align(0, layoutSize.width.toInt(), LayoutDirection.Ltr)
                    zoomableState.zoomTo(targetScale, Offset(offset.toFloat(), 0f))
                }
            }
        }
    }
    val longPressZoom = rememberLongPressZoom(scope, zoomableState)
    var viewportCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val pageAtOffset: (Offset) -> Page = { offset ->
        when (slot) {
            is PageSlot.Single -> slot.page
            is PageSlot.Double -> {
                if (size == Size.Zero) {
                    slot.first
                } else {
                    val bounds = with(zoomableState.coordinateSystem) { contentBounds(false).rectIn(CoordinateSpace.Viewport) }
                    if ((offset.x < bounds.center.x) != isRtl) slot.first else slot.second
                }
            }
        }
    }
    val onLongPressMenu = { offset: Offset -> onSelectPage(pageAtOffset(offset)) }
    val onLongClick: (Offset) -> Unit = { offset ->
        longPressZoom.handleLongPress(offset) { onSelectPage(pageAtOffset(offset)) }
    }
    val onTap: ZoomableState?.(Offset) -> Unit = { offset ->
        scope.launch {
            with(pagerState) {
                // Don't use `layoutSize` as it may capture outdated value
                val size = layoutInfo.viewportSize.toSize()
                val (w, h) = size
                val (x, y) = offset
                val distance = size.width
                val bounds = size.toRect()
                when (navigator().getAction(Offset(x / w, y / h))) {
                    NavigationRegion.MENU -> onMenuRegionClick()
                    NavigationRegion.NEXT -> {
                        val canPan = if (isRtl) panRight(distance, bounds) else panLeft(distance, bounds)
                        if (!canPan) {
                            moveToNext { onBoundary(true) }
                        }
                    }
                    NavigationRegion.PREV -> {
                        val canPan = if (isRtl) panLeft(distance, bounds) else panRight(distance, bounds)
                        if (!canPan) {
                            moveToPrevious { onBoundary(false) }
                        }
                    }
                    NavigationRegion.RIGHT -> {
                        if (!panLeft(distance, bounds)) {
                            if (isRtl) moveToPrevious { onBoundary(false) } else moveToNext { onBoundary(true) }
                        }
                    }
                    NavigationRegion.LEFT -> {
                        if (!panRight(distance, bounds)) {
                            if (isRtl) moveToNext { onBoundary(true) } else moveToPrevious { onBoundary(false) }
                        }
                    }
                }
            }
        }
    }
    Box(
        modifier = Modifier.fillMaxSize().longPressZoomObserver(longPressZoom)
            .onGloballyPositioned { viewportCoordinates = it }
            .thenIf(slot is PageSlot.Double) {
                zoomable(
                    state = zoomableState,
                    onClick = onTap.partially1(zoomableState),
                    onLongClick = onLongClick,
                    onDoubleClick = DoubleTapZoom,
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        when (slot) {
            is PageSlot.Single -> PagerItem(
                page = slot.page,
                pageLoader = pageLoader,
                contentScale = ContentScale.Inside,
                modifier = Modifier.pointerInput(onTap) {
                    detectTapGestures(onLongPress = onLongPressMenu, onTap = onTap.partially1(null))
                },
                contentModifier = Modifier.zoomable(
                    state = zoomableState,
                    onClick = onTap.partially1(zoomableState),
                    onLongClick = onLongClick,
                    onDoubleClick = DoubleTapZoom,
                ),
                zoomableState = zoomableState,
                viewportCoordinates = { viewportCoordinates },
                anchor = slot.start,
            )
            is PageSlot.Double -> Row(
                modifier = Modifier.requiredSize(
                    DpSize(
                        with(LocalDensity.current) { size.width.toDp() },
                        with(LocalDensity.current) { size.height.toDp() },
                    ),
                ),
                horizontalArrangement = Arrangement.spacedBy(pageSpacing.dp),
            ) {
                (if (isRtl) [slot.second, slot.first] else [slot.first, slot.second]).forEach { page ->
                    key(page.index) {
                        val aspect = page.aspect
                        PagerItem(
                            page = page,
                            pageLoader = pageLoader,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.weight(aspect),
                            contentModifier = Modifier.weight(aspect),
                            zoomableState = zoomableState,
                            viewportCoordinates = { viewportCoordinates },
                            anchor = slot.start,
                        )
                    }
                }
            }
        }
    }
}

private val Page.contentSize
    @Composable
    get() = (statusObserved as? PageStatus.Ready)?.image?.intrinsicSize?.toSize() ?: Size.Zero

private val Page.aspect
    @Composable
    get() = with(contentSize) { if (this == Size.Zero) PAGER_DEFAULT_ASPECT else width / height }

private suspend fun ZoomableState?.panLeft(distance: Float, bounds: Rect): Boolean = if (canPan { it.right - bounds.right }) {
    panBy(Offset(-distance, 0f))
    true
} else {
    false
}

private suspend fun ZoomableState?.panRight(distance: Float, bounds: Rect): Boolean = if (canPan { bounds.left - it.left }) {
    panBy(Offset(distance, 0f))
    true
} else {
    false
}

private inline fun ZoomableState?.canPan(getRemaining: (Rect) -> Float): Boolean {
    // TODO: Remove when K2 mode in IDE is stable
    contract {
        returns(true) implies (this@canPan != null)
    }
    return this != null && Settings.navigateToPan.value &&
        getRemaining(with(coordinateSystem) { contentBounds(false).rectIn(CoordinateSpace.Viewport) }) > 1f
}

private val PagerZoomSpec = ZoomSpec(
    maximum = ZoomLimit(factor = 8f),
    minimum = ZoomLimit(factor = 1f, overzoomEffect = OverzoomEffect.Disabled),
)
