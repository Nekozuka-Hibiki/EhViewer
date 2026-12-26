package com.hippo.ehviewer.ui.screen

import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlin.math.roundToInt
import com.ehviewer.core.files.isDirectory
import com.ehviewer.core.files.toOkioPath
import com.ehviewer.core.i18n.R
import com.ehviewer.core.util.launchIO
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.collectAsState as collectPrefAsState
import com.hippo.ehviewer.local.LocalGallery
import com.hippo.ehviewer.local.LocalLibrary
import com.hippo.ehviewer.ui.DrawerHandle
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.destinations.LocalDetailScreenDestination
import com.hippo.ehviewer.ui.destinations.LocalSettingsScreenDestination
import com.hippo.ehviewer.ui.tools.DialogState
import com.hippo.ehviewer.ui.tools.dialog
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlin.coroutines.resume
import com.ehviewer.core.util.launch
import moe.tarsin.coroutines.runSuspendCatching
import moe.tarsin.navigate
import moe.tarsin.launchSnackbar

context(_: DialogState)
suspend fun confirmDeleteLocal(item: LocalGallery): Int = confirmDeleteLocal(item.title, 1)

context(_: DialogState)
suspend fun confirmDeleteLocal(count: Int): Int = confirmDeleteLocal(null, count)

context(_: DialogState)
private suspend fun confirmDeleteLocal(titleText: String?, count: Int): Int = dialog { cont ->
    AlertDialog(
        onDismissRequest = { cont.cancel() },
        title = {
            Text(titleText ?: stringResource(id = R.string.local_delete_many_title, count))
        },
        text = {
            Text(
                stringResource(
                    id = if (count > 1) R.string.local_delete_confirm_many else R.string.local_delete_confirm,
                    count,
                ),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { cont.resume(1) },
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(id = R.string.local_delete_file))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { cont.resume(2) }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(id = R.string.local_remove_only))
                }
                TextButton(onClick = { cont.cancel() }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(id = android.R.string.cancel))
                }
            }
        },
    )
}

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.LocalScreen(navigator: DestinationsNavigator) = Screen(navigator) {
    val rootUri by Settings.localLibraryUri.collectPrefAsState()
    val items by LocalLibrary.items.collectAsState()
    val hidden by LocalLibrary.hidden.collectAsState()
    val sortMode by Settings.localLibrarySort.collectPrefAsState()
    val groupView by Settings.localLibraryGroupView.collectPrefAsState()
    val localGridView by Settings.localLibraryGridView.collectPrefAsState()
    val thumbColumns by Settings.thumbColumns.collectPrefAsState()
    val matchingIds by LocalLibrary.matchingIds.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    var pendingChanges by remember { mutableStateOf(false) }
    var matchTarget by remember { mutableStateOf<LocalGallery?>(null) }
    var searchBarExpanded by rememberSaveable { mutableStateOf(false) }
    var searchBarOffsetY by remember { mutableIntStateOf(0) }
    var keyword by rememberSaveable { mutableStateOf("") }
    var showHiddenDialog by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateMapOf<String, LocalGallery>() }
    val selectMode = selectedIds.isNotEmpty()
    val context = LocalContext.current
    val density = LocalDensity.current
    val title = stringResource(id = R.string.local_library)
    val searchFieldHint = stringResource(id = R.string.search_bar_hint, title)
    val scanFailed = stringResource(id = R.string.local_scan_failed)
    val importFailed = stringResource(id = R.string.local_import_failed)
    val deleteFailed = stringResource(id = R.string.local_delete_failed)
    val restoreFailed = stringResource(id = R.string.local_restore_failed)
    val localSettingsLabel = stringResource(id = R.string.local_settings)
    val hiddenLabel = stringResource(id = R.string.local_hidden_title)
    val selectedLabel = stringResource(id = R.string.local_selected_count, selectedIds.size)
    val hasRoot = rootUri.isNotBlank()
    DrawerHandle(!searchBarExpanded && !selectMode)

    fun toggleSelection(item: LocalGallery) {
        if (selectedIds.remove(item.id) == null) {
            selectedIds[item.id] = item
        }
    }

    fun enterSelection(item: LocalGallery) {
        searchBarExpanded = false
        selectedIds[item.id] = item
    }

    fun exitSelection() {
        selectedIds.clear()
    }

    BackHandler(enabled = selectMode) { exitSelection() }

    fun startRefresh() {
        if (refreshing) return
        refreshing = true
        pendingChanges = false
        launchIO {
            runSuspendCatching { LocalLibrary.refresh() }.onFailure {
                logcat(it)
                launchSnackbar(scanFailed)
            }
            refreshing = false
            pendingChanges = false
        }
    }

    val rootPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            refreshing = true
            launchIO {
                runSuspendCatching {
                    val resolver = context.contentResolver
                    resolver.takePersistableUriPermission(
                        treeUri,
                        FLAG_GRANT_READ_URI_PERMISSION or FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                    val documentUri = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        DocumentsContract.getTreeDocumentId(treeUri),
                    )
                    val root = documentUri.toOkioPath()
                    check(root.isDirectory) { "Local library folder is unavailable" }
                    Settings.localLibraryUri.value = documentUri.toString()
                    LocalLibrary.refresh()
                }.onFailure {
                    logcat(it)
                    launchSnackbar(scanFailed)
                }
                refreshing = false
                pendingChanges = false
            }
        }
    }

    val archivePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val deleteAfter = Settings.localLibraryImportDeleteSource.value
            refreshing = true
            launchIO {
                runSuspendCatching { LocalLibrary.importArchives(uris, deleteAfter) }
                    .onSuccess { count -> launchSnackbar(context.getString(R.string.local_import_done, count)) }
                    .onFailure {
                        logcat(it)
                        launchSnackbar(importFailed)
                    }
                refreshing = false
                pendingChanges = false
            }
        }
    }

    LaunchedEffect(rootUri) {
        pendingChanges = false
        runSuspendCatching { LocalLibrary.ensureLoaded() }.onFailure { logcat(it) }
        if (rootUri.isNotBlank() && LocalLibrary.hasRootChanged()) {
            pendingChanges = true
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (rootUri.isNotBlank() && !refreshing && LocalLibrary.hasRootChanged()) {
            pendingChanges = true
        }
    }

    DisposableEffect(rootUri) {
        if (rootUri.isBlank()) {
            return@DisposableEffect onDispose {}
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (!refreshing) pendingChanges = true
            }
        }
        val registered = runCatching {
            context.contentResolver.registerContentObserver(Uri.parse(rootUri), true, observer)
        }.isSuccess
        onDispose {
            if (registered) {
                runCatching { context.contentResolver.unregisterContentObserver(observer) }
            }
        }
    }

    val filtered = remember(items, keyword) {
        val query = keyword.trim().lowercase()
        if (query.isEmpty()) {
            items
        } else {
            items.filter { item ->
                item.title.lowercase().contains(query) ||
                    item.authors.any { it.lowercase().contains(query) } ||
                    item.tags.any { it.lowercase().contains(query) } ||
                    item.group.lowercase().contains(query)
            }
        }
    }
    val sorted = remember(filtered, sortMode, groupView) {
        val bySecondary = if (sortMode == 1) {
            compareByDescending<LocalGallery> { it.lastModified }
        } else {
            compareBy<LocalGallery> { it.title.lowercase() }
        }
        val comparator = if (groupView) {
            compareBy<LocalGallery> { it.group.lowercase() }.then(bySecondary)
        } else {
            bySecondary
        }
        filtered.sortedWith(comparator)
    }
    val grouped = remember(sorted, groupView) {
        if (groupView) sorted.groupBy { it.group } else mapOf("" to sorted)
    }

    SearchBarScreen(
        onApplySearch = { keyword = it },
        expanded = searchBarExpanded && !selectMode,
        onExpandedChange = { if (!selectMode) searchBarExpanded = it },
        title = if (selectMode) selectedLabel else title,
        searchFieldHint = if (selectMode) selectedLabel else searchFieldHint,
        localSearch = false,
        suggestionProvider = null,
        includeEhSuggestions = false,
        searchBarOffsetY = { searchBarOffsetY },
        leadingIcon = if (selectMode) {
            {
                IconButton(onClick = { exitSelection() }, shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(id = R.string.local_exit_selection))
                }
            }
        } else {
            null
        },
        trailingIcon = {
            if (selectMode) {
                IconButton(
                    onClick = {
                        if (sorted.isNotEmpty()) selectedIds.putAll(sorted.associateBy { it.id })
                    },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(Icons.Default.DoneAll, contentDescription = stringResource(id = R.string.local_select_all))
                }
                IconButton(
                    onClick = {
                        val targets = selectedIds.values.toList()
                        if (targets.isNotEmpty()) {
                            launch {
                                val choice = confirmDeleteLocal(targets.size)
                                if (choice != 0) {
                                    runSuspendCatching {
                                        LocalLibrary.removeAll(targets.map { it.id }, deleteFiles = choice == 1)
                                    }.onSuccess { result ->
                                        selectedIds.clear()
                                        pendingChanges = false
                                        val message = when {
                                            result.failed > 0 -> context.getString(
                                                R.string.local_remove_partial,
                                                result.removed,
                                                result.failed,
                                            )
                                            choice == 2 -> context.getString(R.string.local_hidden_done, result.removed)
                                            else -> context.getString(R.string.local_remove_done, result.removed)
                                        }
                                        launchSnackbar(message)
                                    }.onFailure {
                                        logcat(it)
                                        launchSnackbar(deleteFailed)
                                    }
                                }
                            }
                        }
                    },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(id = R.string.local_delete_selected))
                }
            } else {
                IconButton(
                    onClick = { Settings.localLibraryGridView.value = !localGridView },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = if (localGridView) Icons.AutoMirrored.Default.ViewList else Icons.Default.GridView,
                        contentDescription = stringResource(id = R.string.action_toggle_view),
                    )
                }
                if (hidden.isNotEmpty()) {
                    IconButton(
                        onClick = { showHiddenDialog = true },
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(Icons.Default.VisibilityOff, contentDescription = hiddenLabel)
                    }
                }
                IconButton(
                    onClick = { archivePicker.launch(arrayOf("*/*")) },
                    enabled = hasRoot,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(id = R.string.local_import))
                }
                IconButton(
                    onClick = { navigator.navigate(LocalSettingsScreenDestination) },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(Icons.Default.Settings, contentDescription = localSettingsLabel)
                }
            }
        },
    ) { paddingValues ->
        val searchBarConnection = remember {
            val topPaddingPx = with(density) { paddingValues.calculateTopPadding().roundToPx() }
            object : NestedScrollConnection {
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    val dy = -consumed.y
                    searchBarOffsetY = (searchBarOffsetY - dy).roundToInt().coerceIn(-topPaddingPx, 0)
                    return Offset.Zero // We never consume it
                }
            }
        }
        if (!hasRoot) {
            Box(
                modifier = Modifier.padding(paddingValues).fillMaxSize().padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderZip,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(id = R.string.local_not_configured),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(onClick = { rootPicker.launch(null) }, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(id = R.string.local_choose_folder))
                    }
                }
            }
        } else {
            val refreshState = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { startRefresh() },
                modifier = Modifier.padding(paddingValues).fillMaxSize(),
                state = refreshState,
                indicator = {
                    PullToRefreshDefaults.LoadingIndicator(
                        modifier = Modifier.align(Alignment.TopCenter),
                        isRefreshing = refreshing,
                        state = refreshState,
                    )
                },
            ) {
                val showHint = pendingChanges && !refreshing
                val contentTopPadding = if (showHint) 56.dp else 8.dp
                if (!localGridView) {
                    LazyColumn(
                        modifier = Modifier.nestedScroll(searchBarConnection).fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = contentTopPadding, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (grouped.isEmpty()) {
                            item(key = "empty") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(id = R.string.local_empty),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                }
                            }
                        }
                        grouped.forEach { (group, list) ->
                            if (groupView) {
                                item(key = "group:$group") { LocalGroupHeader(group) }
                            }
                            items(list, key = { it.id }) { item ->
                                val selected = item.id in selectedIds
                                CheckableItem(
                                    checked = selected,
                                    modifier = Modifier.animateItem(),
                                ) {
                                    LocalGalleryRow(
                                        item = item,
                                        modifier = Modifier.fillMaxWidth(),
                                        matching = item.id in matchingIds,
                                        selectMode = selectMode,
                                        onClick = {
                                            if (selectMode) {
                                                toggleSelection(item)
                                            } else {
                                                navigator.navigate(LocalDetailScreenDestination(item.id))
                                            }
                                        },
                                        onLongClick = {
                                            if (selectMode) toggleSelection(item) else enterSelection(item)
                                        },
                                        onMatch = { matchTarget = item },
                                        onDelete = {
                                            launch {
                                                val choice = confirmDeleteLocal(item)
                                                if (choice != 0) {
                                                    runSuspendCatching { LocalLibrary.remove(item, choice == 1) }
                                                        .onFailure {
                                                            logcat(it)
                                                            launchSnackbar(deleteFailed)
                                                        }
                                                        .onSuccess {
                                                            pendingChanges = false
                                                            val message = if (choice == 2) {
                                                                context.getString(R.string.local_hidden_done, 1)
                                                            } else {
                                                                context.getString(R.string.local_remove_done, 1)
                                                            }
                                                            launchSnackbar(message)
                                                        }
                                                }
                                            }
                                        },
                                        onSelectAction = { enterSelection(item) },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val gridState = rememberLazyGridState()
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(thumbColumns.coerceIn(1, 8)),
                        state = gridState,
                        modifier = Modifier.nestedScroll(searchBarConnection).fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = contentTopPadding, bottom = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (grouped.isEmpty()) {
                            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(id = R.string.local_empty),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                }
                            }
                        }
                        grouped.forEach { (group, list) ->
                            if (groupView) {
                                item(key = "group:$group", span = { GridItemSpan(maxLineSpan) }) { LocalGroupHeader(group) }
                            }
                            items(list, key = { it.id }) { item ->
                                val selected = item.id in selectedIds
                                CheckableItem(checked = selected) {
                                    LocalGalleryGridItem(
                                        item = item,
                                        matching = item.id in matchingIds,
                                        onClick = {
                                            if (selectMode) {
                                                toggleSelection(item)
                                            } else {
                                                navigator.navigate(LocalDetailScreenDestination(item.id))
                                            }
                                        },
                                        onLongClick = {
                                            if (selectMode) toggleSelection(item) else enterSelection(item)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                // Drawn after the list so it sits above list items and receives clicks.
                if (showHint) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 8.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        tonalElevation = 3.dp,
                        shadowElevation = 2.dp,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { startRefresh() }
                                    .padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(id = R.string.local_refresh_hint),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                            IconButton(
                                onClick = { pendingChanges = false },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(id = android.R.string.cancel),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (showHiddenDialog) {
        LocalHiddenDialog(
            onDismiss = { showHiddenDialog = false },
            onUnhide = { ids ->
                launch {
                    runSuspendCatching { LocalLibrary.unhide(ids) }.onFailure {
                        logcat(it)
                        launchSnackbar(restoreFailed)
                    }
                }
            },
        )
    }
    matchTarget?.let { target ->
        LocalMatchDialog(item = target, onDismiss = { matchTarget = null })
    }
}

@Composable
private fun LocalGroupHeader(group: String) {
    val groupTitle = if (group.isBlank()) {
        stringResource(id = R.string.local_root_group)
    } else {
        group
    }
    Text(
        text = groupTitle,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 2.dp),
    )
}
