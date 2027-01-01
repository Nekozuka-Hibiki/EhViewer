package com.hippo.ehviewer.ui.reader

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import arrow.core.Either
import arrow.core.Either.Companion.catch
import arrow.core.raise.ensure
import arrow.core.right
import com.ehviewer.core.i18n.R
import com.ehviewer.core.model.BaseGalleryInfo
import com.ehviewer.core.ui.util.Await
import com.ehviewer.core.ui.util.asyncInVM
import com.ehviewer.core.ui.util.rememberSystemUiController
import com.ehviewer.core.ui.util.thenIf
import com.ehviewer.core.util.launch
import com.ehviewer.core.util.launchIO
import com.ehviewer.core.util.logcat
import com.ehviewer.core.util.unreachable
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.download.DownloadManager
import com.hippo.ehviewer.download.archiveFile
import com.hippo.ehviewer.gallery.Page
import com.hippo.ehviewer.gallery.PageLoader
import com.hippo.ehviewer.gallery.PageStatus
import com.hippo.ehviewer.gallery.status
import com.hippo.ehviewer.gallery.unblock
import com.hippo.ehviewer.gallery.useArchivePageLoader
import com.hippo.ehviewer.gallery.useEhPageLoader
import com.hippo.ehviewer.gallery.useLocalFolderPageLoader
import com.hippo.ehviewer.local.LocalLibrary
import com.hippo.ehviewer.ui.MainActivity
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.main.JumpToPageDialog
import com.hippo.ehviewer.ui.theme.EhTheme
import com.hippo.ehviewer.ui.tools.DialogState
import com.hippo.ehviewer.ui.tools.awaitInputText
import com.hippo.ehviewer.ui.tools.dialog
import com.hippo.ehviewer.util.displayString
import com.hippo.ehviewer.util.hasAds
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import eu.kanade.tachiyomi.ui.reader.PageIndicatorText
import eu.kanade.tachiyomi.ui.reader.ReaderAppBars
import eu.kanade.tachiyomi.ui.reader.ReaderContentOverlay
import eu.kanade.tachiyomi.ui.reader.ReaderPageSheetMeta
import eu.kanade.tachiyomi.ui.reader.setting.ReadingModeType
import eu.kanade.tachiyomi.ui.reader.setting.ReaderNavPosition
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import moe.tarsin.coroutines.runSuspendCatching
import moe.tarsin.snackbar
import moe.tarsin.string
import okio.Path.Companion.toPath

@Serializable
sealed interface ReaderScreenArgs {
    @Serializable
    data class Gallery(val info: BaseGalleryInfo, val page: Int) : ReaderScreenArgs

    @Serializable
    data class Archive(val path: String) : ReaderScreenArgs

    @Serializable
    data class Local(
        val path: String,
        val title: String,
        val isDirectory: Boolean,
        val startPage: Int = 0,
        val id: String = "",
    ) : ReaderScreenArgs
}

@Composable
private fun Background(
    color: Color,
    content: @Composable () -> Unit,
) = Box(Modifier.fillMaxSize().background(color), contentAlignment = Alignment.Center) {
    EhTheme(useDarkTheme = color != Color.White, content = content)
}

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.ReaderScreen(args: ReaderScreenArgs, navigator: DestinationsNavigator) = Screen(navigator) {
    val bgColor by collectBackgroundColorAsState()
    val uiController = rememberSystemUiController()
    DisposableEffect(uiController) {
        val lightStatusBar = uiController.statusBarDarkContentEnabled
        uiController.statusBarDarkContentEnabled = bgColor == Color.White
        onDispose {
            uiController.statusBarDarkContentEnabled = lightStatusBar
        }
    }

    val sessionCandidates = remember { consumeFavoriteReaderContext(args) }
    var currentArgs by remember { mutableStateOf(args) }
    var lastGoodArgs by remember { mutableStateOf(args) }
    val switchFailedText = stringResource(R.string.switch_gallery_failed)

    Await(
        block = asyncInVM(currentArgs) { alive ->
            suspendCancellableCoroutine { cont ->
                with(alive) {
                    launchIO {
                        catch {
                            usePageLoader(
                                currentArgs,
                                onCancelPasswd = {
                                    if (currentArgs.isSameGalleryTarget(lastGoodArgs)) navigator.popBackStack() else currentArgs = lastGoodArgs
                                },
                            ) { loader ->
                                cont.resume(loader.right())
                                awaitCancellation()
                            }
                        }.let { left -> cont.resume(left) }
                    }
                }
            }
        }.value.run {
            { await() }
        },
        placeholder = {
            Background(bgColor) {
                CircularWavyProgressIndicator()
            }
        },
    ) { result ->
        when (result) {
            is Either.Left -> {
                val failedSwitch = !currentArgs.isSameGalleryTarget(lastGoodArgs)
                LaunchedEffect(currentArgs) {
                    if (failedSwitch) {
                        snackbar(switchFailedText)
                        currentArgs = lastGoodArgs
                    }
                }
                Background(bgColor) {
                    Text(
                        text = result.value.displayString(),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
            is Either.Right -> {
                val loader = result.value
                val info = (currentArgs as? ReaderScreenArgs.Gallery)?.info
                LaunchedEffect(loader) {
                    lastGoodArgs = currentArgs
                }
                key(loader) {
                    ReaderScreen(loader, info, currentArgs, sessionCandidates = sessionCandidates, onSwitchGallery = { currentArgs = it })
                }
            }
        }
    }
}

@Composable
context(activity: MainActivity, _: SnackbarHostState, _: DialogState, _: CoroutineScope, _: DestinationsNavigator)
fun ReaderScreen(
    pageLoader: PageLoader,
    info: BaseGalleryInfo?,
    currentGalleryArgs: ReaderScreenArgs,
    sessionCandidates: List<BaseGalleryInfo>? = null,
    onSwitchGallery: (ReaderScreenArgs) -> Unit,
) {
    LaunchedEffect(Unit) {
        val orientation = activity.requestedOrientation
        Settings.orientationMode.valueFlow()
            .onCompletion { activity.requestedOrientation = orientation }
            .collect { activity.setOrientation(it) }
    }
    LaunchedEffect(pageLoader) {
        with(Settings) {
            merge(cropBorder.changesFlow(), stripExtraneousAds.changesFlow()).collect {
                pageLoader.restart()
            }
        }
    }
    val longPressZoomEnabled by Settings.longPressToZoom.collectAsState()
    val readerLongTapActionEnabled by Settings.readerLongTapAction.collectAsState()
    val showPageNumber by Settings.showPageNumber.collectAsState()
    val showSeekbar by Settings.showReaderSeekbar.collectAsState()
    val showThumbnailBar by Settings.showReaderThumbnailBar.collectAsState()
    val readingMode by Settings.readingMode.collectAsState {
        when (val mode = ReadingModeType.fromPreference(it)) {
            ReadingModeType.DEFAULT -> ReadingModeType.CONTINUOUS_VERTICAL
            else -> mode
        }
    }
    val navPosition by Settings.readerNavPosition.collectAsState { ReaderNavPosition.fromPreference(it) }
    val navHeight by Settings.readerNavHeight.collectAsState()
    val volumeKeysEnabled by Settings.readWithVolumeKeys.collectAsState()
    val volumeKeysInverted by Settings.readWithVolumeKeysInverted.collectAsState()
    val fullscreen by Settings.fullscreen.collectAsState()
    val cutoutShort by Settings.cutoutShort.collectAsState()
    val keepScreenOn by Settings.keepScreenOn.collectAsState()
    val uiController = rememberSystemUiController()
    DisposableEffect(uiController) {
        uiController.showTransientSystemBarsBySwipe = true
        onDispose {
            uiController.isSystemBarsVisible = true
            uiController.showTransientSystemBarsBySwipe = false
        }
    }
    val lazyListState = rememberLazyListState(LazyLayoutCacheWindow(SCROLL_FRACTION, SCROLL_FRACTION), pageLoader.startPage)
    val isWebtoon by rememberUpdatedState(ReadingModeType.isWebtoon(readingMode))
    val slots = rememberPagerSlots(pageLoader, isWebtoon)
    val pagerState = rememberPagerState(slots.value.slotOf(pageLoader.startPage)) { slots.value.size }
    val syncState = rememberSliderPagerDoubleSyncState(lazyListState, pagerState, pageLoader, slots)
    var appbarVisible by remember { mutableStateOf(false) }
    var autoPlay by remember { mutableStateOf(false) }
    var readerJumpOpen by remember { mutableStateOf(false) }
    var fingerDown by remember { mutableStateOf(false) }
    val autoIntervalSec by Settings.autoPageTurningInterval.collectAsState { it.coerceIn(1, 30) }
    var pageSheet by remember { mutableStateOf<Page?>(null) }
    var pageSheetContent by remember { mutableStateOf<Page?>(null) }
    val switchGalleryEnabled by Settings.readerAutoSwitchGallery.collectAsState()
    var switchHint by remember { mutableStateOf<SwitchGalleryHint?>(null) }
    var switching by remember { mutableStateOf(false) }
    val lastBoundaryAt = remember { longArrayOf(0L) }

    fun currentPageIndex() = if (isWebtoon) lazyListState.firstVisibleItemIndex else slots.value.getOrNull(pagerState.currentPage)?.last ?: pageLoader.startPage

    fun slotPagesAt(slotIndex: Int): List<Page> = when (val slot = slots.value.getOrNull(slotIndex)) {
        is PageSlot.Single -> listOf(slot.page)
        is PageSlot.Double -> listOf(slot.first, slot.second)
        null -> emptyList()
    }

    fun slotReady(slotIndex: Int) = slotPagesAt(slotIndex).none {
        it.status is PageStatus.Loading || it.status is PageStatus.Queued
    }

    fun performSwitch(next: Boolean) {
        if (switching) return
        val target = findAdjacentGalleryTarget(currentGalleryArgs, next, sessionCandidates) ?: run {
            switchHint = null
            return
        }
        switching = true
        switchHint = null
        autoPlay = false
        appbarVisible = false
        pageSheet = null
        launch {
            runSuspendCatching {
                // Persist local progress before switching so switching right back reads fresh values.
                if (currentGalleryArgs is ReaderScreenArgs.Local) {
                    LocalLibrary.saveProgress(currentGalleryArgs.id, pageLoader.startPage)
                }
                onSwitchGallery(target.args)
            }
        }
    }

    fun requestBoundarySwitch(next: Boolean) {
        if (!switchGalleryEnabled || switching) return
        val now = SystemClock.elapsedRealtime()
        val hint = switchHint
        if (hint != null && hint.next == next) {
            val interval = now - lastBoundaryAt[0]
            lastBoundaryAt[0] = now
            if (interval > 400L && hint.title != null) performSwitch(next)
            return
        }
        lastBoundaryAt[0] = now
        val target = findAdjacentGalleryTarget(currentGalleryArgs, next, sessionCandidates)
        switchHint = SwitchGalleryHint(next = next, title = target?.title, pageIndex = currentPageIndex())
    }

    val focusRequester = remember { FocusRequester() }
    Box(
        Modifier.keyEventHandler(
            volumeKeysEnabled = { volumeKeysEnabled && !appbarVisible && pageSheet == null },
            volumeKeysInverted = { volumeKeysInverted },
            movePrevious = { launch { if (isWebtoon) lazyListState.scrollUp { requestBoundarySwitch(false) } else pagerState.moveToPrevious { requestBoundarySwitch(false) } } },
            moveNext = { launch { if (isWebtoon) lazyListState.scrollDown { requestBoundarySwitch(true) } else pagerState.moveToNext { requestBoundarySwitch(true) } } },
        ).focusRequester(focusRequester).focusable().thenIf(keepScreenOn) { keepScreenOn() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        fingerDown = event.changes.any { it.pressed }
                    }
                }
            },
    ) {
        LaunchedEffect(Unit) {
            focusRequester.requestFocus()
        }
        LaunchedEffect(pageSheet) {
            if (pageSheet == null) {
                delay(300)
                pageSheetContent = null
            }
        }
        LaunchedEffect(switchHint) {
            if (switchHint != null) {
                delay(4000)
                switchHint = null
            }
        }
        LaunchedEffect(switchHint, isWebtoon) {
            val current = switchHint ?: return@LaunchedEffect
            snapshotFlow { if (isWebtoon) lazyListState.firstVisibleItemIndex else slots.value.getOrNull(pagerState.currentPage)?.last ?: pageLoader.startPage }.collect { index ->
                if (index != current.pageIndex) switchHint = null
            }
        }
        LaunchedEffect(appbarVisible) {
            if (appbarVisible) switchHint = null
        }
        BackHandler(enabled = pageSheet != null) {
            pageSheet = null
        }
        // Auto page turning for paged modes: waits for the current page to finish
        // loading, then counts down the interval while not paused by menu/touch.
        LaunchedEffect(autoPlay, isWebtoon, autoIntervalSec, pagerState.currentPage) {
            if (!autoPlay || isWebtoon) return@LaunchedEffect
            if (pagerState.currentPage >= slots.value.size - 1) {
                autoPlay = false
                logcat("AutoPlay") { "stop at last page ${pagerState.currentPage}/${slots.value.size}" }
                return@LaunchedEffect
            }
            while (!slotReady(pagerState.currentPage)) {
                delay(300)
            }
            var remainingMs = autoIntervalSec * 1000L
            while (remainingMs > 0) {
                val tickMs = 200L
                delay(tickMs)
                if (appbarVisible || pageSheet != null || fingerDown) continue
                while (!slotReady(pagerState.currentPage)) {
                    delay(300)
                }
                remainingMs -= tickMs
            }
            val target = pagerState.currentPage + 1
            if (target >= slots.value.size) {
                autoPlay = false
                logcat("AutoPlay") { "stop after page ${pagerState.currentPage}/${slots.value.size}" }
            } else {
                pagerState.performScrollToPage(target)
            }
        }
        // Auto scroll for webtoon: interval seconds ≈ time to scroll one viewport height.
        LaunchedEffect(autoPlay, isWebtoon, autoIntervalSec) {
            if (!autoPlay || !isWebtoon) return@LaunchedEffect
            var lastTime = withFrameNanos { it }
            while (autoPlay && isWebtoon) {
                val now = withFrameNanos { it }
                val dtMs = ((now - lastTime) / 1_000_000f).coerceAtMost(100f)
                lastTime = now
                if (!appbarVisible && pageSheet == null && !fingerDown) {
                    val vh = lazyListState.layoutInfo.viewportSize.height
                    if (vh > 0) {
                        if (!lazyListState.canScrollForward) {
                            autoPlay = false
                            logcat("AutoPlay") { "webtoon reached end" }
                            break
                        }
                        val delta = (vh / (autoIntervalSec * 1000f)) * dtMs
                        lazyListState.scrollBy(delta)
                    }
                }
            }
        }
        syncState.Sync(isWebtoon) { appbarVisible = false }
        val bgColor by collectBackgroundColorAsState()
        val isDarkTheme = isSystemInDarkTheme()
        LaunchedEffect(isDarkTheme, fullscreen) {
            snapshotFlow { appbarVisible }.collectLatest { visible ->
                if (visible || !fullscreen) {
                    uiController.isSystemBarsVisible = true
                } else {
                    // Let the bars finish sliding out before the system bars retreat,
                    // so the two window animations do not compete for frames.
                    delay(240)
                    uiController.isSystemBarsVisible = false
                }
                uiController.statusBarDarkContentEnabled = if (visible) !isDarkTheme else bgColor == Color.White
            }
        }
        var showNavigationOverlay by remember {
            val showOnStart = Settings.showNavigationOverlayNewUser.value || Settings.showNavigationOverlayOnStart.value
            Settings.showNavigationOverlayNewUser.value = false
            mutableStateOf(showOnStart)
        }
        val onSelectPage = { page: Page ->
            if (Settings.readerLongTapAction.value) {
                pageSheetContent = page
                pageSheet = page
            }
        }
        val openPageActions: () -> Unit = {
            val index = (syncState.sliderValue - 1).coerceIn(0, (pageLoader.size - 1).coerceAtLeast(0))
            pageLoader.pages.getOrNull(index)?.let { page ->
                pageSheetContent = page
                pageSheet = page
            }
        }
        EhTheme(useDarkTheme = bgColor != Color.White) {
            val insets = if (fullscreen) {
                if (cutoutShort) {
                    WindowInsets()
                } else {
                    WindowInsets.displayCutout
                }
            } else {
                WindowInsets.systemBars
            }
            GalleryPager(
                type = readingMode,
                pagerState = pagerState,
                lazyListState = lazyListState,
                pageLoader = pageLoader,
                slots = slots,
                showNavigationOverlay = showNavigationOverlay,
                onNavigationModeChange = { showNavigationOverlay = true },
                onSelectPage = onSelectPage,
                onMenuRegionClick = { appbarVisible = !appbarVisible },
                onBoundary = ::requestBoundarySwitch,
                modifier = Modifier.background(bgColor).pointerInput(syncState) {
                    awaitEachGesture {
                        waitForUpOrCancellation()
                        syncState.reset()
                        showNavigationOverlay = false
                    }
                }.fillMaxSize().windowInsetsPadding(insets),
            )
        }
        val brightness by Settings.customBrightness.collectAsState()
        val brightnessValue by Settings.customBrightnessValue.collectAsState()
        val colorOverlayEnabled by Settings.colorFilter.collectAsState()
        val colorOverlay by Settings.colorFilterValue.collectAsState()
        val colorOverlayMode by Settings.colorFilterMode.collectAsState {
            when (it) {
                0 -> BlendMode.SrcOver
                1 -> BlendMode.Multiply
                2 -> BlendMode.Screen
                3 -> BlendMode.Overlay
                4 -> BlendMode.Lighten
                5 -> BlendMode.Darken
                else -> unreachable()
            }
        }
        ReaderContentOverlay(
            brightness = { brightnessValue }.takeIf { brightness && brightnessValue < 0 },
            color = { colorOverlay }.takeIf { colorOverlayEnabled },
            colorBlendMode = colorOverlayMode,
        )
        AnimatedVisibility(
            visible = switchHint != null,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 56.dp),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            switchHint?.let { hint ->
                SwitchGalleryHintCard(hint = hint, onSwitch = { performSwitch(hint.next) })
            }
        }
        if (brightness) {
            LaunchedEffect(Unit) {
                Settings.customBrightnessValue.valueFlow().sample(100)
                    .onCompletion { activity.setCustomBrightnessValue(0) }
                    .collect { activity.setCustomBrightnessValue(it) }
            }
        }
        if (showPageNumber && !appbarVisible) {
            val hapticFeedback = LocalHapticFeedback.current
            CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodySmall) {
                Box(
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onLongClickLabel = if (longPressZoomEnabled && readerLongTapActionEnabled) stringResource(R.string.page_actions) else null,
                            onLongClick = if (longPressZoomEnabled && readerLongTapActionEnabled) {
                                {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    openPageActions()
                                }
                            } else {
                                null
                            },
                            onClick = { readerJumpOpen = true },
                        )
                        // Invisible hit area; the text stays flush with the bottom edge
                        // and it stays compact so it rarely overlaps page-turn taps.
                        .sizeIn(minWidth = 64.dp, minHeight = 40.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    PageIndicatorText(
                        currentPage = syncState.sliderValue,
                        totalPages = pageLoader.size,
                    )
                }
            }
        }
        val galleryInfo = pageLoader.info
        val thumbnailState = remember(galleryInfo?.gid, galleryInfo?.token) {
            galleryInfo?.let { ReaderThumbnailState(it.gid, it.token) }
        }
        val localThumbnailState = remember(pageLoader, galleryInfo) {
            if (galleryInfo == null) LocalThumbnailState(pageLoader) else null
        }
        // Keep the current page's previews warm while reading, so showing the
        // bars does not start with empty placeholders.
        LaunchedEffect(thumbnailState, localThumbnailState, showThumbnailBar, syncState.sliderValue) {
            if (showThumbnailBar) {
                thumbnailState?.load(syncState.sliderValue)
                localThumbnailState?.load(syncState.sliderValue)
            }
        }
        val thumbnailBar: (@Composable () -> Unit)? = when {
            !showThumbnailBar -> null
            thumbnailState != null -> {
                {
                    ReaderThumbnailBar(
                        state = thumbnailState,
                        totalPages = pageLoader.size,
                        currentPage = syncState.sliderValue,
                        onSelectPage = syncState::sliderScrollTo,
                    )
                }
            }
            localThumbnailState != null -> {
                {
                    LocalReaderThumbnailBar(
                        state = localThumbnailState,
                        totalPages = pageLoader.size,
                        currentPage = syncState.sliderValue,
                        onSelectPage = syncState::sliderScrollTo,
                    )
                }
            }
            else -> null
        }
        ReaderAppBars(
            visible = appbarVisible,
            title = pageLoader.title,
            isRtl = readingMode == ReadingModeType.RIGHT_TO_LEFT,
            showSeekBar = showSeekbar,
            navPosition = navPosition,
            navHeight = navHeight,
            currentPage = syncState.sliderValue,
            totalPages = pageLoader.size,
            onSliderValueChange = syncState::sliderScrollTo,
            thumbnailBar = thumbnailBar,
            autoPlay = autoPlay,
            onToggleAutoPlay = {
                autoPlay = !autoPlay
                logcat("AutoPlay") { "toggle on=$autoPlay webtoon=$isWebtoon interval=${autoIntervalSec}s" }
            },
            autoInterval = autoIntervalSec,
            onAdjustAutoInterval = { delta ->
                Settings.autoPageTurningInterval.value = (Settings.autoPageTurningInterval.value + delta).coerceIn(1, 30)
            },
            // Page number is the primary entry; keep the top bar button as a fallback
            // when the page number is hidden.
            onClickPageActions = if (longPressZoomEnabled && readerLongTapActionEnabled && !showPageNumber) openPageActions else null,
            onClickSettings = {
                launch {
                    dialog { cont ->
                        fun dispose() = cont.resume(Unit)
                        var isColorFilter by remember { mutableStateOf(false) }
                        val scrim by animateColorAsState(
                            targetValue = if (isColorFilter) Color.Transparent else BottomSheetDefaults.ScrimColor,
                            label = "ScrimColor",
                        )
                        ModalBottomSheet(
                            onDismissRequest = { dispose() },
                            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)),
                            // Yeah, I know color state should not be read here, but we have to do it...
                            scrimColor = scrim,
                            dragHandle = null,
                            contentWindowInsets = { WindowInsets() },
                        ) {
                            SettingsPager(isWebtoon = isWebtoon, modifier = Modifier.fillMaxSize()) { page ->
                                isColorFilter = page == 2
                                appbarVisible = !isColorFilter
                            }
                        }
                    }
                }
            },
        )
        if (readerJumpOpen) {
            JumpToPageDialog(
                title = stringResource(id = R.string.jump_to_reader_title),
                totalPages = pageLoader.size,
                initialPage = syncState.sliderValue,
                onJump = { pageNum -> syncState.sliderScrollTo(pageNum) },
                onDismiss = { readerJumpOpen = false },
                showFirstPage = true,
            )
        }
        val sheetScrimSpec = spring<Float>(dampingRatio = 1.0f, stiffness = 1600f)
        AnimatedVisibility(
            visible = pageSheet != null,
            enter = fadeIn(sheetScrimSpec),
            exit = fadeOut(sheetScrimSpec),
        ) {
            Box(
                modifier = Modifier.fillMaxSize().background(BottomSheetDefaults.ScrimColor)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { pageSheet = null },
            )
        }
        AnimatedVisibility(
            visible = pageSheet != null,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(spring(dampingRatio = 0.9f, stiffness = 700f)) +
                slideInVertically(spring(dampingRatio = 0.9f, stiffness = 700f)) { it },
            exit = slideOutVertically(spring(dampingRatio = 1.0f, stiffness = 3800f)) { it },
        ) {
            pageSheetContent?.let { sheetPage ->
                val blocked = sheetPage.status is PageStatus.Blocked
                Surface(
                    modifier = Modifier.fillMaxWidth().clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = BottomSheetDefaults.ContainerColor,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        BottomSheetDefaults.DragHandle()
                        ReaderPageSheetMeta(
                            retry = { pageLoader.retryPage(sheetPage.index) },
                            retryOrigin = { pageLoader.retryPage(sheetPage.index, true) },
                            share = { launchIO { with(pageLoader) { shareImage(sheetPage, info) } } },
                            copy = { launchIO { with(pageLoader) { copy(sheetPage) } } },
                            save = { launchIO { with(pageLoader) { save(sheetPage) } } },
                            saveTo = { launchIO { with(pageLoader) { saveTo(sheetPage) } } },
                            showAds = { sheetPage.unblock() }.takeIf { blocked },
                            dismiss = { pageSheet = null },
                        )
                    }
                }
            }
        }
    }
}

context(_: Context, _: DialogState, nav: DestinationsNavigator)
suspend fun <T> usePageLoader(args: ReaderScreenArgs, onCancelPasswd: (() -> Unit)? = null, block: suspend (PageLoader) -> T): T = when (args) {
    is ReaderScreenArgs.Gallery -> {
        val info = args.info
        val page = args.page.takeUnless { it == -1 } ?: EhDB.getReadProgress(info.gid)
        val archive = DownloadManager.getDownloadInfo(info.gid)?.archiveFile
        if (archive != null) {
            useArchivePageLoader(archive, info, page, info.hasAds, { error("Managed Archive have password???") }, block = { loader -> block(loader) })
        } else {
            useEhPageLoader(info, page) { loader -> block(loader) }
        }
    }
    is ReaderScreenArgs.Archive -> useArchivePageLoader(
        args.path.toPath(),
        passwdProvider = { invalidator ->
            awaitInputText(
                title = string(R.string.archive_need_passwd),
                hint = string(R.string.archive_passwd),
                onUserDismiss = {
                    if (onCancelPasswd != null) onCancelPasswd() else nav.popBackStack()
                },
            ) { text ->
                ensure(text.isNotBlank()) { string(R.string.passwd_cannot_be_empty) }
                ensure(invalidator(text)) { string(R.string.passwd_wrong) }
            }
        },
        block = block,
    )
    is ReaderScreenArgs.Local -> {
        val progressSaver: suspend (Int) -> Unit = { page -> LocalLibrary.saveProgress(args.id, page) }
        if (args.isDirectory) {
            useLocalFolderPageLoader(args.path.toPath(), args.title, args.startPage, progressSaver, block)
        } else {
            useArchivePageLoader(
                file = args.path.toPath(),
                info = null,
                startPage = args.startPage,
                hasAds = false,
                passwdProvider = { invalidator ->
                    awaitInputText(
                        title = string(R.string.archive_need_passwd),
                        hint = string(R.string.archive_passwd),
                        onUserDismiss = {
                            if (onCancelPasswd != null) onCancelPasswd() else nav.popBackStack()
                        },
                    ) { text ->
                        ensure(text.isNotBlank()) { string(R.string.passwd_cannot_be_empty) }
                        ensure(invalidator(text)) { string(R.string.passwd_wrong) }
                    }
                },
                localTitle = args.title,
                progressSaver = progressSaver,
                block = block,
            )
        }
    }
}

@Composable
private fun collectBackgroundColorAsState(): State<Color> {
    val grey = colorResource(com.hippo.ehviewer.R.color.reader_background_dark)
    val dark = isSystemInDarkTheme()
    return Settings.readerTheme.collectAsState { theme ->
        when (theme) {
            0 -> Color.White
            2 -> grey
            3 -> if (dark) grey else Color.White
            else -> Color.Black
        }
    }
}
