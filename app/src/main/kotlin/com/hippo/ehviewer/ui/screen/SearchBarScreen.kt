package com.hippo.ehviewer.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AppBarWithSearch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SearchBarColors
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarDefaults.InputField
import androidx.compose.material3.SearchBarScrollBehavior
import androidx.compose.material3.SearchBarState
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.ehviewer.core.database.dao.SearchDao
import com.ehviewer.core.database.model.Search
import com.ehviewer.core.i18n.R
import com.ehviewer.core.model.TagNamespace
import com.ehviewer.core.ui.util.ifNotNullThen
import com.ehviewer.core.ui.util.ifTrueThen
import com.ehviewer.core.util.launch
import com.hippo.ehviewer.EhApplication.Companion.searchDatabase
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhTagDatabase
import com.hippo.ehviewer.ui.LocalNavDrawerState
import com.hippo.ehviewer.ui.destinations.ImageSearchScreenDestination
import com.hippo.ehviewer.ui.theme.scrim
import com.hippo.ehviewer.ui.tools.DialogState
import com.hippo.ehviewer.ui.tools.awaitConfirmationOrCancel
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import moe.tarsin.navigate

fun interface SuggestionProvider {
    suspend fun providerSuggestions(text: String): List<Suggestion>
}

abstract class Suggestion {
    abstract val keyword: String
    open val hint: String? = null
    abstract fun onClick()
    open val canDelete: Boolean = false
    open val canOpenDirectly: Boolean = false
}

suspend fun SearchDao.suggestions(prefix: String, limit: Int) = (if (prefix.isBlank()) list(limit) else rawSuggestions(prefix, limit))

@Composable
fun rememberSearchBarScrollBehavior(): SearchBarScrollBehavior {
    val enterAlways = SearchBarDefaults.enterAlwaysSearchBarScrollBehavior()
    return remember(enterAlways) {
        object : SearchBarScrollBehavior by enterAlways {
            override val nestedScrollConnection = object : NestedScrollConnection by enterAlways.nestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset = Offset.Zero
            }
        }
    }
}

val SearchBarScrollBehavior.overHalf
    get() = scrollState.scrollOffset < (scrollState.scrollOffsetLimit / 2)

// Expand uses SlowSpatial so the bar visibly grows into full screen. Collapse asks for a slightly
// softer expressive spatial spring instead of motionScheme.defaultSpatialSpec(), which
// CustomMotionScheme replaces with the critically damped effects spring; that is meant for
// alpha/color, and made the bounds/shape collapse noticeably more abrupt than the expand.
@Composable
fun rememberSearchBarState(): SearchBarState = androidx.compose.material3.rememberSearchBarState(
    animationSpecForExpand = MaterialTheme.motionScheme.slowSpatialSpec(),
    animationSpecForCollapse = spring(dampingRatio = 0.85f, stiffness = 280f),
)

val SearchBarState.toExpand
    get() = targetValue == SearchBarValue.Expanded

// Hysteresis: expand switches to the expanded chrome around the middle of the growth, while
// collapse keeps it all the way back to the bar and only hands off in the last stretch, so the
// icons/placeholder don't swap while the surface is still half-screen sized.
private const val ChromeExpandProgress = 0.5f
private const val ChromeCollapseProgress = 0.2f
private val ChromeCrossfadeSpec = tween<Float>(100)
private val TrailingSizeSpec = tween<IntSize>(100)

private enum class OverlaySlot { Input, Content }

private data class OverlayGeometry(
    val surfaceLeft: Float,
    val surfaceTop: Float,
    val surfaceWidth: Float,
    val surfaceHeight: Float,
    val cornerPx: Float,
    val inputLeft: Float,
    val inputTop: Float,
    val inputWidth: Float,
    val inputHeight: Float,
    val contentLeft: Float,
    val contentTop: Float,
    val contentWidth: Float,
    val contentHeight: Float,
)

private fun computeOverlayGeometry(
    bar: Rect,
    fullWidth: Float,
    fullHeight: Float,
    progress: Float,
    insetLeft: Float,
    insetRight: Float,
    bottomPadding: Float,
): OverlayGeometry {
    val p = progress.coerceIn(0f, 1f)
    val surfaceWidth = lerp(bar.width, fullWidth, p)
    val surfaceHeight = lerp(bar.height, fullHeight, p)
    val surfaceLeft = lerp(bar.left, 0f, p)
    val surfaceTop = lerp(bar.top, 0f, p)
    val inputLeft = surfaceLeft + insetLeft * p
    val inputWidth = (surfaceWidth - (insetLeft + insetRight) * p).coerceAtLeast(0f)
    // Keep the input field anchored at the collapsed bar's row while the surface grows around it.
    val inputTop = bar.top
    val inputHeight = bar.height
    val contentTop = inputTop + inputHeight
    val contentHeight = (surfaceTop + surfaceHeight - contentTop - bottomPadding * p).coerceAtLeast(0f)
    return OverlayGeometry(
        surfaceLeft = surfaceLeft,
        surfaceTop = surfaceTop,
        surfaceWidth = surfaceWidth,
        surfaceHeight = surfaceHeight,
        cornerPx = bar.height / 2f * (1f - p),
        inputLeft = inputLeft,
        inputTop = inputTop,
        inputWidth = inputWidth,
        inputHeight = inputHeight,
        contentLeft = inputLeft,
        contentTop = contentTop,
        contentWidth = inputWidth,
        contentHeight = contentHeight,
    )
}

private fun LayoutCoordinates?.overlayBarRect(fullWidth: Float, density: Density): Rect =
    this?.takeIf { it.isAttached }?.boundsInRoot()
        ?: Rect(0f, 0f, fullWidth, with(density) { SearchBarDefaults.InputFieldHeight.toPx() })

@Composable
context(_: DialogState, _: DestinationsNavigator, _: CoroutineScope)
fun SearchBarScreen(
    onApplySearch: (String) -> Unit,
    searchBarState: SearchBarState,
    title: String?,
    searchFieldHint: String,
    searchFieldState: TextFieldState = rememberTextFieldState(),
    suggestionProvider: SuggestionProvider? = null,
    localSearch: Boolean = true,
    includeEhSuggestions: Boolean = true,
    scrollBehavior: SearchBarScrollBehavior,
    inputEnabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: @Composable () -> Unit = {},
    filter: @Composable (() -> Unit)? = null,
    floatingActionButton: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    var suggestions by remember { mutableStateOf(emptyList<Suggestion>()) }
    val mSearchDatabase = searchDatabase.searchDao()
    val ioScope = rememberCoroutineScope { Dispatchers.IO }
    val uiScope = rememberCoroutineScope()
    val context = LocalContext.current
    // Keep the expanded content until M3's dialog actually closes (currentValue flips at
    // progress <= 2%). Gating on targetValue too swapped the icons/placeholder the instant
    // collapse started while the full-screen surface was still shrinking, which showed up
    // as a jump; the collapsed bar underneath is covered by the dialog until handoff.
    val expanded = searchBarState.currentValue == SearchBarValue.Expanded
    // One fixed palette for both the collapsed bar and the expanded dialog. The contained
    // colors switch between two container colors based on isExpanded, which made the bar
    // change color for a frame on expand and the collapse handoff flash.
    val searchBarColors = SearchBarDefaults.colors(dividerColor = Color.Transparent)

    class TagSuggestion(
        override val hint: String?,
        override val keyword: String,
    ) : Suggestion() {
        override fun onClick() {
            val query = searchFieldState.text.toString()
            val (index, keyword) = if (localSearch) {
                query.lastIndexOf(' ') to
                    "${keyword.substringAfter(':')} "
            } else {
                query.lastIndexOfAny(TagTerminators) to
                    if (keyword.endsWith(':')) keyword else "${wrapTagKeyword(keyword)} "
            }
            val keywords = if (index == -1) {
                keyword
            } else {
                "${query.substring(0, index + 1).trimEnd()} $keyword"
            }
            searchFieldState.setTextAndPlaceCursorAtEnd(keywords)
        }
    }

    class KeywordSuggestion(
        override val keyword: String,
    ) : Suggestion() {
        override val canDelete = true
        override fun onClick() {
            searchFieldState.setTextAndPlaceCursorAtEnd(keyword)
        }
    }

    fun mergedSuggestionFlow(): Flow<Suggestion> = with(context) {
        flow {
            val query = searchFieldState.text.toString()
            suggestionProvider?.run { providerSuggestions(query).forEach { emit(it) } }
            if (includeEhSuggestions) {
                mSearchDatabase.suggestions(query, 128).forEach { emit(KeywordSuggestion(it)) }
                val index = if (localSearch) query.lastIndexOf(' ') else query.lastIndexOfAny(TagTerminators)
                val keyword = query.substring(index + 1).trimStart()
                if (keyword.isNotEmpty()) {
                    val tagSuggestions = withContext(Dispatchers.Default) {
                        EhTagDatabase.suggestion(keyword, Settings.showTagTranslations.value).take(50)
                    }
                    tagSuggestions.forEach { emit(TagSuggestion(it.hint, it.tag)) }
                }
            }
        }
    }

    suspend fun updateSuggestions() {
        suggestions = mergedSuggestionFlow().toList()
    }

    if (expanded) {
        LaunchedEffect(Unit) {
            snapshotFlow { searchFieldState.text }.collectLatest { text ->
                if (text.isNotEmpty()) delay(120)
                updateSuggestions()
            }
        }
    }

    fun hideSearchView() {
        launch { searchBarState.animateToCollapsed() }
    }

    fun onApplySearch() {
        // May have invalid whitespaces if pasted from clipboard, replace them with spaces
        val query = searchFieldState.text.trim().replace(WhitespaceRegex, " ")
        if (query.isNotEmpty()) {
            ioScope.launch {
                mSearchDatabase.deleteQuery(query)
                val search = Search(System.currentTimeMillis(), query)
                mSearchDatabase.insert(search)
            }
        }
        onApplySearch(query)
    }

    fun deleteKeyword(keyword: String) {
        uiScope.launch {
            awaitConfirmationOrCancel(confirmText = R.string.delete) {
                Text(text = stringResource(id = R.string.delete_search_history, keyword))
            }
            withContext(Dispatchers.IO) {
                mSearchDatabase.deleteQuery(keyword)
            }
            updateSuggestions()
        }
    }

    var barCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val overlayVisible by remember(searchBarState) {
        derivedStateOf {
            searchBarState.progress > 0f &&
                (searchBarState.isAnimating || searchBarState.targetValue == SearchBarValue.Expanded)
        }
    }
    // A saved state restored mid-animation has targetValue == progress and is no longer
    // animating; left alone it would keep the overlay half-open. Snap it back to collapsed.
    LaunchedEffect(searchBarState) {
        val progress = searchBarState.progress
        if (!searchBarState.isAnimating && progress > 0f && progress < 1f) {
            searchBarState.snapTo(0f)
        }
    }
    // Passed down as a State so only the small chrome slots recompose when it flips, instead of
    // the whole screen on every animation frame.
    val chromeExpanded = remember(searchBarState) { mutableStateOf(false) }
    LaunchedEffect(searchBarState) {
        snapshotFlow { searchBarState.progress }.collect { progress ->
            when {
                progress > ChromeExpandProgress -> chromeExpanded.value = true
                progress <= ChromeCollapseProgress -> chromeExpanded.value = false
            }
        }
    }
    BackHandler(enabled = overlayVisible) {
        hideSearchView()
    }
    Box(modifier = Modifier.fillMaxSize()) {
        val collapsedPlaceholder = title ?: searchFieldHint
        val inputField: @Composable (State<Boolean>?) -> Unit = { chrome ->
            InputField(
                textFieldState = searchFieldState,
                searchBarState = searchBarState,
                onSearch = {
                    hideSearchView()
                    onApplySearch()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = inputEnabled,
                placeholder = {
                    if (chrome == null) {
                        Text(collapsedPlaceholder, overflow = TextOverflow.Ellipsis, maxLines = 1)
                    } else {
                        Crossfade(
                            targetState = chrome.value,
                            animationSpec = ChromeCrossfadeSpec,
                            label = "search_bar_placeholder",
                        ) { expandedChrome ->
                            Text(
                                if (expandedChrome) searchFieldHint else collapsedPlaceholder,
                                overflow = TextOverflow.Ellipsis,
                                maxLines = 1,
                            )
                        }
                    }
                },
                leadingIcon = {
                    // A custom leading icon owns the collapsed bar, while the expanded overlay
                    // keeps its own back arrow so it can still collapse the search view.
                    if (chrome == null) {
                        if (leadingIcon != null) {
                            leadingIcon()
                        } else {
                            val drawerState = LocalNavDrawerState.current
                            IconButton(onClick = { uiScope.launch { drawerState.open() } }, shapes = IconButtonDefaults.shapes()) {
                                Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.action_open_navigation))
                            }
                        }
                    } else {
                        Crossfade(
                            targetState = chrome.value,
                            animationSpec = ChromeCrossfadeSpec,
                            label = "search_bar_leading",
                        ) { expandedChrome ->
                            if (expandedChrome) {
                                IconButton(onClick = { hideSearchView() }, shapes = IconButtonDefaults.shapes()) {
                                    Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = stringResource(R.string.action_back))
                                }
                            } else {
                                IconButton(onClick = {}, shapes = IconButtonDefaults.shapes()) {
                                    Icon(Icons.Default.Menu, contentDescription = stringResource(R.string.action_open_navigation))
                                }
                            }
                        }
                    }
                },
                trailingIcon = {
                    if (chrome == null) {
                        Row {
                            trailingIcon()
                        }
                    } else {
                        AnimatedContent(
                            targetState = chrome.value,
                            transitionSpec = {
                                (fadeIn(ChromeCrossfadeSpec) togetherWith fadeOut(ChromeCrossfadeSpec)) using SizeTransform(
                                    clip = false,
                                    sizeAnimationSpec = { _, _ -> TrailingSizeSpec },
                                )
                            },
                            label = "search_bar_trailing",
                        ) { expandedChrome ->
                            if (expandedChrome) {
                                AnimatedContent(targetState = searchFieldState.text.isNotEmpty()) { hasText ->
                                    if (hasText) {
                                        IconButton(onClick = { searchFieldState.clearText() }, shapes = IconButtonDefaults.shapes()) {
                                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_clear))
                                        }
                                    } else {
                                        IconButton(onClick = { navigate(ImageSearchScreenDestination) }, shapes = IconButtonDefaults.shapes()) {
                                            Icon(Icons.Default.ImageSearch, contentDescription = stringResource(R.string.image_search))
                                        }
                                    }
                                }
                            } else {
                                // Collapsed actions belong to the screen underneath; swallow taps
                                // while they are fading through the overlay.
                                Box(Modifier.blockPointerInput()) {
                                    Row {
                                        trailingIcon()
                                    }
                                }
                            }
                        }
                    }
                },
            )
        }
        val suggestionsContent: @Composable () -> Unit = {
            Column(Modifier.fillMaxSize()) {
                filter?.invoke()
                LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    items(suggestions, key = { it.keyword.hashCode() * 31 + it.canDelete.hashCode() }) { suggestion ->
                        ListItem(
                            onClick = { suggestion.onClick() },
                            supportingContent = suggestion.hint.ifNotNullThen { Text(text = checkNotNull(suggestion.hint)) },
                            leadingContent = suggestion.canOpenDirectly.ifTrueThen {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Default.MenuBook,
                                    contentDescription = null,
                                )
                            },
                            trailingContent = suggestion.canDelete.ifTrueThen {
                                IconButton(onClick = { deleteKeyword(suggestion.keyword) }, shapes = IconButtonDefaults.shapes()) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = stringResource(R.string.delete),
                                    )
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.animateItem(),
                            content = { Text(text = suggestion.keyword) },
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (overlayVisible) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
            Scaffold(
                topBar = {
                    Box {
                        // Keep the status bar scrim that the old SearchBar-based top bar drew; the
                        // AppBarWithSearch container itself is transparent so content scrolls behind it.
                        Box(
                            Modifier.windowInsetsTopHeight(WindowInsets.statusBars).fillMaxWidth()
                                .background(MaterialTheme.colorScheme.background.scrim()),
                        )
                        AppBarWithSearch(
                            state = searchBarState,
                            inputField = {
                                Box(
                                    modifier = Modifier.onGloballyPositioned { barCoordinates = it },
                                    propagateMinConstraints = true,
                                ) {
                                    inputField(null)
                                }
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 8.dp),
                            colors = SearchBarDefaults.appBarWithSearchColors(
                                searchBarColors = searchBarColors,
                                scrolledSearchBarContainerColor = searchBarColors.containerColor,
                                appBarContainerColor = Color.Transparent,
                                scrolledAppBarContainerColor = Color.Transparent,
                            ),
                            scrollBehavior = scrollBehavior,
                        )
                    }
                },
                floatingActionButton = floatingActionButton,
                content = { padding ->
                    val top = with(LocalDensity.current) {
                        object : PaddingValues by padding {
                            override fun calculateTopPadding() = (-scrollBehavior.scrollState.scrollOffsetLimit).takeIf { it != Float.MAX_VALUE }?.toDp() ?: 0.dp
                        }
                    }
                    content(top)
                },
            )
        }
        if (overlayVisible) {
            SearchBarOverlay(
                state = searchBarState,
                barCoordinates = barCoordinates,
                colors = searchBarColors,
                inputField = { inputField(chromeExpanded) },
                content = suggestionsContent,
            )
        }
    }
}

private fun Modifier.blockPointerInput(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}

@Composable
private fun SearchBarOverlay(
    state: SearchBarState,
    barCoordinates: LayoutCoordinates?,
    colors: SearchBarColors,
    inputField: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val insetLeft = WindowInsets.safeDrawing.getLeft(density, layoutDirection).toFloat()
    val insetRight = WindowInsets.safeDrawing.getRight(density, layoutDirection).toFloat()
    val bottomPadding = with(density) { 8.dp.toPx() }
    val surfaceColor = colors.containerColor
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }
    LaunchedEffect(state.targetValue) {
        if (state.targetValue == SearchBarValue.Collapsed) keyboard?.hide()
    }
    // Geometry is read in measure/draw/layer lambdas rather than during composition, so the
    // animation does not recompose the input field and suggestion list on every frame.
    Layout(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            }
            .drawBehind {
                val fullWidth = size.width.toFloat()
                val fullHeight = size.height.toFloat()
                val bar = barCoordinates.overlayBarRect(fullWidth, this)
                val geo = computeOverlayGeometry(
                    bar = bar,
                    fullWidth = fullWidth,
                    fullHeight = fullHeight,
                    progress = state.progress,
                    insetLeft = insetLeft,
                    insetRight = insetRight,
                    bottomPadding = bottomPadding,
                )
                drawRoundRect(
                    color = surfaceColor,
                    topLeft = Offset(geo.surfaceLeft, geo.surfaceTop),
                    size = Size(geo.surfaceWidth, geo.surfaceHeight),
                    cornerRadius = CornerRadius(geo.cornerPx),
                )
            },
        content = {
            Box(
                modifier = Modifier
                    .layoutId(OverlaySlot.Input)
                    .focusRequester(focusRequester),
                propagateMinConstraints = true,
            ) {
                inputField()
            }
            Box(
                modifier = Modifier
                    .layoutId(OverlaySlot.Content)
                    .drawWithContent {
                        // Content is laid out once at the expanded size and only clipped to the
                        // shrinking surface here, so LazyColumn items never reflow mid-animation.
                        val fullWidth = size.width + insetLeft + insetRight
                        val bar = barCoordinates.overlayBarRect(fullWidth, this)
                        val fullHeight = size.height + bar.top + bar.height + bottomPadding
                        val geo = computeOverlayGeometry(
                            bar = bar,
                            fullWidth = fullWidth,
                            fullHeight = fullHeight,
                            progress = state.progress,
                            insetLeft = insetLeft,
                            insetRight = insetRight,
                            bottomPadding = bottomPadding,
                        )
                        val clipLeft = (geo.contentLeft - insetLeft).coerceAtLeast(0f)
                        val clipRight = clipLeft + geo.contentWidth
                        val clipBottom = geo.contentHeight
                        if (clipRight > clipLeft && clipBottom > 0f) {
                            clipRect(left = clipLeft, top = 0f, right = clipRight, bottom = clipBottom) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
                    .graphicsLayer {
                        val p = state.progress.coerceIn(0f, 1f)
                        alpha = if (state.targetValue == SearchBarValue.Collapsed) p * p else p
                    }
                    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                    .imePadding(),
            ) {
                content()
            }
        },
    ) { measurables, constraints ->
        val fullWidth = constraints.maxWidth.toFloat()
        val fullHeight = constraints.maxHeight.toFloat()
        val bar = barCoordinates.overlayBarRect(fullWidth, this)
        val geo = computeOverlayGeometry(
            bar = bar,
            fullWidth = fullWidth,
            fullHeight = fullHeight,
            progress = state.progress,
            insetLeft = insetLeft,
            insetRight = insetRight,
            bottomPadding = bottomPadding,
        )
        val inputMeasurable = measurables.first { it.layoutId == OverlaySlot.Input }
        val contentMeasurable = measurables.first { it.layoutId == OverlaySlot.Content }
        val inputPlaceable = inputMeasurable.measure(
            Constraints.fixed(
                geo.inputWidth.roundToInt().coerceAtLeast(0),
                geo.inputHeight.roundToInt().coerceAtLeast(0),
            ),
        )
        val expandedContentWidth = (fullWidth - insetLeft - insetRight).coerceAtLeast(0f)
        val expandedContentHeight = (fullHeight - bar.top - bar.height - bottomPadding).coerceAtLeast(0f)
        val contentPlaceable = contentMeasurable.measure(
            Constraints.fixed(
                expandedContentWidth.roundToInt().coerceAtLeast(0),
                expandedContentHeight.roundToInt().coerceAtLeast(0),
            ),
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            inputPlaceable.place(geo.inputLeft.roundToInt(), geo.inputTop.roundToInt())
            contentPlaceable.place(insetLeft.roundToInt(), (bar.top + bar.height).roundToInt())
        }
    }
}

fun wrapTagKeyword(keyword: String, translate: Boolean = false): String {
    val trimmed = keyword.trim()
    val colonIndex = trimmed.lastIndexOf(':')
    if (colonIndex < 0) {
        return if (translate) {
            EhTagDatabase.getTranslation(tag = trimmed) ?: trimmed
        } else if (trimmed.contains(' ')) {
            "\"$trimmed$\""
        } else {
            "$trimmed$"
        }
    }
    val prefix = trimmed.substring(0, colonIndex)
    val tag = trimmed.substring(colonIndex + 1)
    return if (translate) {
        val namespacePrefix = TagNamespace.from(prefix)?.prefix
        val newPrefix = EhTagDatabase.getTranslation(tag = prefix) ?: prefix
        val newTag = EhTagDatabase.getTranslation(namespacePrefix, tag) ?: tag
        "$newPrefix：$newTag"
    } else if (tag.contains(' ')) {
        "$prefix:\"$tag$\""
    } else {
        "$trimmed$"
    }
}

private val TagTerminators = charArrayOf('"', '$')
private val WhitespaceRegex = Regex("\\s+")
