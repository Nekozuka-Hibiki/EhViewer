package com.hippo.ehviewer.ui.screen

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import arrow.core.partially1
import com.ehviewer.core.data.model.asGalleryDetail
import com.ehviewer.core.data.model.findBaseInfo
import com.ehviewer.core.database.model.DownloadInfo
import com.ehviewer.core.database.model.Filter
import com.ehviewer.core.database.model.FilterMode
import com.ehviewer.core.i18n.R
import com.ehviewer.core.model.GalleryInfo
import com.ehviewer.core.ui.component.FastScrollLazyVerticalGrid
import com.ehviewer.core.ui.util.LocalWindowSizeClass
import com.ehviewer.core.ui.util.TransitionsVisibilityScope
import com.ehviewer.core.ui.util.isExpanded
import com.ehviewer.core.ui.util.rememberInVM
import com.ehviewer.core.util.launch
import com.ehviewer.core.util.launchIO
import com.ehviewer.core.util.launchUI
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhFilter.remember
import com.hippo.ehviewer.client.EhUtils
import com.hippo.ehviewer.client.data.ListUrlBuilder
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.download.DownloadManager
import com.hippo.ehviewer.ui.GalleryInfoBottomSheet
import com.hippo.ehviewer.ui.MainActivity
import com.hippo.ehviewer.ui.confirmRemoveDownload
import com.hippo.ehviewer.ui.main.GalleryDetailErrorTip
import com.hippo.ehviewer.ui.main.GalleryDetailHeaderCard
import com.hippo.ehviewer.ui.main.JumpToPageDialog
import com.hippo.ehviewer.ui.navToReader
import com.hippo.ehviewer.ui.startDownload
import com.hippo.ehviewer.ui.startUpdateDownload
import com.hippo.ehviewer.ui.tools.DialogState
import com.hippo.ehviewer.ui.tools.awaitConfirmationOrCancel
import com.hippo.ehviewer.ui.tools.dialog
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlinx.coroutines.CoroutineScope
import moe.tarsin.navigate
import moe.tarsin.snackbar
import moe.tarsin.string

// Above this item index the back-to-top button jumps instead of animating through every preview.
private const val BACK_TO_TOP_ANIMATE_INDEX = 12

@Composable
context(_: CoroutineScope, _: DestinationsNavigator, _: DialogState, _: MainActivity, _: SnackbarHostState, _: SharedTransitionScope, _: TransitionsVisibilityScope)
fun GalleryDetailContent(
    galleryInfo: GalleryInfo,
    contentPadding: PaddingValues,
    getDetailError: String,
    onRetry: () -> Unit,
    voteTag: VoteTag,
    scrollBehavior: TopAppBarScrollBehavior,
    modifier: Modifier,
) {
    val keylineMargin = dimensionResource(com.hippo.ehviewer.R.dimen.keyline_margin)
    val galleryDetail = galleryInfo.asGalleryDetail()
    val windowSizeClass = LocalWindowSizeClass.current
    val previewColumns by Settings.detailPreviewColumns.collectAsState()
    val readText = stringResource(R.string.read)
    val startPage by rememberInVM {
        EhDB.getReadProgressFlow(galleryInfo.gid)
    }.collectAsState(0)
    val readButtonText = if (startPage == 0) {
        readText
    } else {
        stringResource(R.string.read_from, startPage + 1)
    }
    val downloadState by DownloadManager.collectDownloadState(galleryInfo.gid)
    val downloadInfo = DownloadManager.getDownloadInfo(galleryInfo.gid)
    val archiving = downloadInfo?.let { DownloadManager.updatedDownloadInfo(it) { archiving } } == true
    val newerVersion = galleryDetail?.newerVersions?.lastOrNull()
    val updatable = downloadState == DownloadInfo.STATE_FINISH && newerVersion != null
    val newerVersionAlreadyInList = stringResource(R.string.newer_version_already_in_download_list)
    val downloadButtonText = if (updatable) {
        stringResource(R.string.newer_version_update)
    } else {
        when (downloadState) {
            DownloadInfo.STATE_INVALID -> stringResource(R.string.download)
            DownloadInfo.STATE_NONE -> stringResource(R.string.download_state_none)
            DownloadInfo.STATE_WAIT -> stringResource(R.string.download_state_wait)
            DownloadInfo.STATE_DOWNLOAD -> stringResource(if (archiving) R.string.download_state_archiving else R.string.download_state_downloading)
            DownloadInfo.STATE_FINISH -> stringResource(R.string.download_state_downloaded)
            DownloadInfo.STATE_FAILED -> stringResource(if (downloadInfo?.archiveFailed == true) R.string.download_state_archive_failed else R.string.download_state_failed)
            else -> error("Invalid DownloadState!!!")
        }
    }
    fun onReadButtonClick() {
        if (galleryDetail != null || downloadState != DownloadInfo.STATE_INVALID) {
            navToReader(galleryInfo.findBaseInfo(), startPage)
        }
    }
    fun onCategoryChipClick() {
        val category = galleryInfo.category
        if (category == EhUtils.NONE || category == EhUtils.PRIVATE || category == EhUtils.UNKNOWN) {
            return
        }
        navigate(ListUrlBuilder(category = category).asDst())
    }
    fun onUploaderChipClick(galleryInfo: GalleryInfo) {
        val uploader = galleryInfo.uploader
        val disowned = uploader == "(Disowned)"
        if (uploader.isNullOrEmpty() || disowned) {
            return
        }
        navigate(ListUrlBuilder(mode = ListUrlBuilder.MODE_UPLOADER, keyword = uploader).asDst())
    }

    fun onGalleryInfoCardClick() {
        galleryDetail ?: return
        launch {
            dialog { cont ->
                ModalBottomSheet(
                    onDismissRequest = { cont.cancel() },
                    contentWindowInsets = { WindowInsets() },
                ) {
                    GalleryInfoBottomSheet(galleryDetail)
                }
            }
        }
    }

    val filterAdded = stringResource(R.string.filter_added)
    fun showFilterUploaderDialog(galleryInfo: GalleryInfo) {
        val uploader = galleryInfo.uploader
        val disowned = uploader == "(Disowned)"
        if (uploader.isNullOrEmpty() || disowned) {
            return
        }
        launchIO {
            awaitConfirmationOrCancel {
                Text(text = stringResource(R.string.filter_the_uploader, uploader))
            }
            Filter(FilterMode.UPLOADER, uploader).remember()
            snackbar(filterAdded)
        }
    }
    fun onDownloadButtonClick() {
        galleryDetail ?: return
        val latestVersion = galleryDetail.newerVersions.lastOrNull()
        when {
            DownloadManager.getDownloadState(galleryDetail.gid) == DownloadInfo.STATE_FINISH && latestVersion != null -> {
                if (DownloadManager.containDownloadInfo(latestVersion.gid)) {
                    launch { snackbar(newerVersionAlreadyInList) }
                } else {
                    launch { startUpdateDownload(galleryDetail.gid, latestVersion) }
                }
            }
            DownloadManager.getDownloadState(galleryDetail.gid) == DownloadInfo.STATE_INVALID -> {
                launchUI { startDownload(false, galleryDetail.galleryInfo) }
            }
            else -> launch { confirmRemoveDownload(galleryDetail) }
        }
    }

    val previewPager = galleryDetail?.collectPreviewItems(previewColumns)
    val previews = previewPager?.items
    val previewPrefetcher = previewPager?.prefetcher
    val previewPageSize = galleryDetail?.previewList?.size ?: 0
    var previewJumpOpen by remember { mutableStateOf(false) }
    var screenActive by remember(previewPrefetcher) { mutableStateOf(true) }
    DisposableEffect(previewPrefetcher) {
        screenActive = true
        onDispose { screenActive = false }
    }
    val gridState = rememberLazyGridState()
    LaunchedEffect(previewPrefetcher, gridState, previewPageSize) {
        val prefetcher = previewPrefetcher ?: return@LaunchedEffect
        if (previewPageSize <= 0) return@LaunchedEffect
        prefetcher.isChainPaused = {
            gridState.isScrollInProgress || !screenActive ||
                !ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        snapshotFlow {
            // Header/body rows are still at the top on cold open: the first-sheet chain
            // handles pages 0..2 without competing with them.
            if (gridState.firstVisibleItemIndex < PREVIEW_LEADING_ITEMS) return@snapshotFlow null
            val indices = gridState.layoutInfo.visibleItemsInfo.mapNotNull { item ->
                when (item.key) {
                    "header", "body", "preview_footer" -> null
                    // Includes PagingPlaceholderKey items: index - 2 is exact position.
                    else -> item.index
                }
            }
            val minIndex = indices.minOrNull() ?: return@snapshotFlow null
            val maxIndex = indices.maxOrNull() ?: return@snapshotFlow null
            val firstPos = (minIndex - PREVIEW_LEADING_ITEMS).coerceAtLeast(0)
            val lastPos = (maxIndex - PREVIEW_LEADING_ITEMS).coerceAtLeast(firstPos)
            Pair(firstPos / previewPageSize, lastPos / previewPageSize)
        }.collect { pages ->
            if (pages != null) prefetcher.prefetchAround(pages.first, pages.second)
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        when {
            !windowSizeClass.isExpanded -> FastScrollLazyVerticalGrid(
                columns = GridCells.Fixed(previewColumns),
                state = gridState,
                contentPadding = contentPadding,
                modifier = modifier.padding(horizontal = keylineMargin),
                horizontalArrangement = Arrangement.spacedBy(dimensionResource(id = com.hippo.ehviewer.R.dimen.strip_item_padding)),
                verticalArrangement = Arrangement.spacedBy(dimensionResource(id = com.hippo.ehviewer.R.dimen.strip_item_padding_v)),
            ) {
                item(
                    key = "header",
                    span = { GridItemSpan(maxCurrentLineSpan) },
                    contentType = "header",
                ) {
                    GalleryDetailHeaderCard(
                        info = galleryInfo,
                        onInfoCardClick = ::onGalleryInfoCardClick,
                        onUploaderChipClick = ::onUploaderChipClick.partially1(galleryInfo),
                        onBlockUploaderIconClick = ::showFilterUploaderDialog.partially1(galleryInfo),
                        onCategoryChipClick = ::onCategoryChipClick,
                        modifier = Modifier.fillMaxWidth().padding(vertical = keylineMargin),
                    )
                }
                item(
                    key = "body",
                    span = { GridItemSpan(maxCurrentLineSpan) },
                    contentType = "body",
                ) {
                    checkNotNull(LocalPinnableContainer.current) { "Missing LocalPinnableContainer" }.run { remember { pin() } }
                    Column {
                        Row {
                            FilledTonalButton(
                                onClick = ::onDownloadButtonClick,
                                shapes = ButtonDefaults.shapes(),
                                modifier = Modifier.padding(horizontal = 4.dp).weight(1F),
                            ) {
                                Text(text = downloadButtonText, overflow = TextOverflow.Ellipsis, maxLines = 1)
                            }
                            Button(
                                onClick = ::onReadButtonClick,
                                shapes = ButtonDefaults.shapes(),
                                modifier = Modifier.padding(horizontal = 4.dp).weight(1F),
                            ) {
                                Text(text = readButtonText, overflow = TextOverflow.Ellipsis, maxLines = 1)
                            }
                        }
                        if (getDetailError.isNotBlank()) {
                            GalleryDetailErrorTip(error = getDetailError, onClick = onRetry)
                        } else if (galleryDetail != null) {
                            BelowHeader(galleryDetail, voteTag) { previewJumpOpen = true }
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize().padding(keylineMargin),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularWavyProgressIndicator()
                            }
                        }
                    }
                }
                if (galleryDetail != null && previews != null) {
                    galleryPreview(previews) { navToReader(galleryDetail.galleryInfo, it) }
                }
            }
            else -> FastScrollLazyVerticalGrid(
                columns = GridCells.Fixed(previewColumns),
                state = gridState,
                contentPadding = contentPadding,
                modifier = modifier.padding(horizontal = keylineMargin),
                horizontalArrangement = Arrangement.spacedBy(dimensionResource(id = com.hippo.ehviewer.R.dimen.strip_item_padding)),
                verticalArrangement = Arrangement.spacedBy(dimensionResource(id = com.hippo.ehviewer.R.dimen.strip_item_padding_v)),
            ) {
                item(
                    key = "header",
                    span = { GridItemSpan(maxCurrentLineSpan) },
                    contentType = "header",
                ) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        GalleryDetailHeaderCard(
                            info = galleryInfo,
                            onInfoCardClick = ::onGalleryInfoCardClick,
                            onUploaderChipClick = ::onUploaderChipClick.partially1(galleryInfo),
                            onBlockUploaderIconClick = ::showFilterUploaderDialog.partially1(galleryInfo),
                            onCategoryChipClick = ::onCategoryChipClick,
                            modifier = Modifier.width(dimensionResource(id = com.hippo.ehviewer.R.dimen.gallery_detail_card_landscape_width)).padding(vertical = keylineMargin),
                        )
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(
                                onClick = ::onReadButtonClick,
                                shapes = ButtonDefaults.shapes(),
                                modifier = Modifier.height(56.dp).padding(horizontal = 16.dp).width(192.dp),
                            ) {
                                Text(text = readButtonText, overflow = TextOverflow.Ellipsis, maxLines = 1)
                            }
                            Spacer(modifier = Modifier.height(24.dp))
                            FilledTonalButton(
                                onClick = ::onDownloadButtonClick,
                                shapes = ButtonDefaults.shapes(),
                                modifier = Modifier.height(56.dp).padding(horizontal = 16.dp).width(192.dp),
                            ) {
                                Text(text = downloadButtonText, overflow = TextOverflow.Ellipsis, maxLines = 1)
                            }
                        }
                    }
                }
                item(
                    key = "body",
                    span = { GridItemSpan(maxCurrentLineSpan) },
                    contentType = "body",
                ) {
                    checkNotNull(LocalPinnableContainer.current) { "Missing LocalPinnableContainer" }.run { remember { pin() } }
                    Column {
                        if (getDetailError.isNotBlank()) {
                            GalleryDetailErrorTip(error = getDetailError, onClick = onRetry)
                        } else if (galleryDetail != null) {
                            BelowHeader(galleryDetail, voteTag) { previewJumpOpen = true }
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize().padding(keylineMargin),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularWavyProgressIndicator()
                            }
                        }
                    }
                }
                if (galleryDetail != null && previews != null) {
                    galleryPreview(previews) { navToReader(galleryDetail.galleryInfo, it) }
                }
            }
        }
        val showBackToTop by remember { derivedStateOf { gridState.firstVisibleItemIndex > 0 } }
        AnimatedVisibility(
            visible = showBackToTop,
            modifier = Modifier.align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = contentPadding.calculateBottomPadding() + 16.dp),
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
        ) {
            FloatingActionButton(
                onClick = {
                    launch {
                        // Animating through the whole preview grid composes every intermediate
                        // preview (and the heavy header/body rows), which stutters. Jump directly
                        // when far away and only animate short distances.
                        if (gridState.firstVisibleItemIndex <= BACK_TO_TOP_ANIMATE_INDEX) {
                            gridState.animateScrollToItem(0)
                        } else {
                            gridState.scrollToItem(0)
                        }
                        scrollBehavior.state.heightOffset = 0f
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowUp,
                    contentDescription = stringResource(R.string.back_to_top),
                )
            }
        }
    }
    if (previewJumpOpen) {
        val total = galleryDetail?.pages ?: 0
        JumpToPageDialog(
            title = stringResource(id = R.string.jump_to_preview_title),
            totalPages = total,
            initialPage = 1,
            onJump = { pageNum ->
                launch {
                    val lastGridIndex = (gridState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                    val targetIndex = (pageNum - 1 + PREVIEW_LEADING_ITEMS).coerceIn(0, lastGridIndex)
                    gridState.scrollToItem(targetIndex)
                    // Programmatic scroll skips nested-scroll events, so collapse the app bar
                    // explicitly; otherwise the expanded title stays stuck over the grid.
                    scrollBehavior.state.heightOffset = scrollBehavior.state.heightOffsetLimit
                }
            },
            onDismiss = { previewJumpOpen = false },
        )
    }
}
