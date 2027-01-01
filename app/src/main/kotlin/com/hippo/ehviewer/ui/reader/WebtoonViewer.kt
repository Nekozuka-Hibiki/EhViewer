package com.hippo.ehviewer.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.gallery.Page
import com.hippo.ehviewer.gallery.PageLoader
import eu.kanade.tachiyomi.ui.reader.viewer.NavigationRegions
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation.NavigationRegion
import eu.kanade.tachiyomi.ui.reader.viewer.getAction
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.OverzoomEffect
import me.saket.telephoto.zoomable.Viewport
import me.saket.telephoto.zoomable.ZoomLimit
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.spatial.CoordinateSpace
import me.saket.telephoto.zoomable.zoomable

@Composable
fun WebtoonViewer(
    lazyListState: LazyListState,
    withGaps: Boolean,
    pageLoader: PageLoader,
    navigator: () -> NavigationRegions,
    onSelectPage: (Page) -> Unit,
    onMenuRegionClick: () -> Unit,
    modifier: Modifier = Modifier,
    onBoundary: (next: Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val items = pageLoader.pages
    val zoomableState = rememberZoomableState(zoomSpec = WebtoonZoomSpec)
    val longPressZoom = rememberLongPressZoom(scope, zoomableState)
    var viewportCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val density = LocalDensity.current
    val paddingPercent by Settings.webtoonSidePadding.collectAsState()
    val pageSpacing by Settings.readerPageSpacing.collectAsState()
    val sidePadding by remember(density) {
        snapshotFlow {
            with(density) {
                (lazyListState.layoutInfo.viewportSize.width * paddingPercent / 100f).toDp()
            }
        }
    }.collectAsState(0.dp)
    LazyColumn(
        modifier = modifier.longPressZoomObserver(longPressZoom)
            .onGloballyPositioned { viewportCoordinates = it }
            .zoomable(
                state = zoomableState,
                onClick = { offset ->
                    scope.launch {
                        with(lazyListState) {
                            val (w, h) = layoutInfo.viewportSize
                            val (x, y) = offset
                            when (navigator().getAction(Offset(x / w, y / h))) {
                                NavigationRegion.MENU -> onMenuRegionClick()
                                NavigationRegion.NEXT, NavigationRegion.RIGHT -> scrollDown { onBoundary(true) }
                                NavigationRegion.PREV, NavigationRegion.LEFT -> scrollUp { onBoundary(false) }
                            }
                        }
                    }
                },
                onLongClick = { ofs ->
                    val viewportHeight = lazyListState.layoutInfo.viewportSize.height
                    val bounds = with(zoomableState.coordinateSystem) {
                        contentBounds(false).rectIn(CoordinateSpace.Viewport)
                    }
                    val contentY = if (bounds.height > 0f && viewportHeight > 0) {
                        (ofs.y - bounds.top) * (viewportHeight / bounds.height)
                    } else {
                        ofs.y
                    }
                    val info = lazyListState.layoutInfo.visibleItemsInfo.find { info ->
                        info.offset <= contentY && info.offset + info.size > contentY
                    }
                    if (info != null) {
                        val page = items[info.index]
                        longPressZoom.handleLongPress(ofs) { onSelectPage(page) }
                    }
                },
                onDoubleClick = DoubleTapZoom,
            ),
        state = lazyListState,
        contentPadding = PaddingValues(horizontal = sidePadding),
        verticalArrangement = Arrangement.spacedBy(if (withGaps) pageSpacing.dp else 0.dp),
    ) {
        items(items, key = { it.index }) { page ->
            PagerItem(
                page = page,
                pageLoader = pageLoader,
                contentScale = ContentScale.FillWidth,
                zoomableState = zoomableState,
                viewportCoordinates = { viewportCoordinates },
            )
        }
    }
}

private val WebtoonZoomSpec = ZoomSpec(
    maximum = ZoomLimit(factor = 8f),
    minimum = ZoomLimit(factor = 1f, overzoomEffect = OverzoomEffect.Disabled),
)
