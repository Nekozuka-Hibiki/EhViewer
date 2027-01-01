package com.hippo.ehviewer.ui.screen

import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ehviewer.core.i18n.R
import com.ehviewer.core.util.launchIO
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.collectAsState as collectPrefAsState
import com.hippo.ehviewer.local.ArchiveImportDuplicatePolicy
import com.hippo.ehviewer.local.LocalGallery
import com.hippo.ehviewer.local.LocalLibrary
import com.hippo.ehviewer.local.localFolderContent
import com.hippo.ehviewer.local.localFolderExists
import com.hippo.ehviewer.local.naturalCompare
import com.hippo.ehviewer.ui.DrawerHandle
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.destinations.LocalDetailScreenDestination
import com.hippo.ehviewer.ui.destinations.LocalSettingsScreenDestination
import com.hippo.ehviewer.ui.tools.DialogState
import com.hippo.ehviewer.ui.tools.awaitSelectItem
import com.hippo.ehviewer.ui.tools.dialog
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import com.ehviewer.core.util.launch
import moe.tarsin.coroutines.runSuspendCatching
import moe.tarsin.navigate
import moe.tarsin.launchSnackbar

private const val MIN_REFRESH_DURATION_MS = 500L

context(_: DialogState)
suspend fun chooseArchiveDuplicatePolicy(duplicates: List<String>, labels: List<String>): ArchiveImportDuplicatePolicy? {
    if (duplicates.isEmpty()) return ArchiveImportDuplicatePolicy.Skip
    return when (withContext(Dispatchers.Main) {
        awaitSelectItem(items = labels, title = R.string.local_import_duplicate, selected = 0)
    }) {
        0 -> ArchiveImportDuplicatePolicy.Skip
        1 -> ArchiveImportDuplicatePolicy.Replace
        2 -> ArchiveImportDuplicatePolicy.Copy
        else -> null
    }
}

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
    val localGridView by Settings.localLibraryGridView.collectPrefAsState()
    val thumbColumns by Settings.listThumbColumns.collectPrefAsState()
    val matchingIds by LocalLibrary.matchingIds.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    var pendingChanges by remember { mutableStateOf(false) }
    var matchTarget by remember { mutableStateOf<LocalGallery?>(null) }
    val searchBarState = rememberSearchBarState()
    val scrollBehavior = rememberSearchBarScrollBehavior()
    var keyword by rememberSaveable { mutableStateOf("") }
    var currentDir by rememberSaveable { mutableStateOf("") }
    var lastRootUri by rememberSaveable { mutableStateOf(rootUri) }
    var lastScrolledDir by rememberSaveable { mutableStateOf(currentDir) }
    var loaded by remember { mutableStateOf(false) }
    var showHiddenDialog by remember { mutableStateOf(false) }
    val selectedIds = remember { mutableStateMapOf<String, LocalGallery>() }
    val selectMode = selectedIds.isNotEmpty()
    val context = LocalContext.current
    val title = stringResource(id = R.string.local_library)
    val scanFailed = stringResource(id = R.string.local_scan_failed)
    val importFailed = stringResource(id = R.string.local_import_failed)
    val duplicateLabels = listOf(
        stringResource(id = R.string.local_import_duplicate_skip),
        stringResource(id = R.string.local_import_duplicate_replace),
        stringResource(id = R.string.local_import_duplicate_copy),
    )
    val deleteFailed = stringResource(id = R.string.local_delete_failed)
    val restoreFailed = stringResource(id = R.string.local_restore_failed)
    val localSettingsLabel = stringResource(id = R.string.local_settings)
    val hiddenLabel = stringResource(id = R.string.local_hidden_title)
    val selectedLabel = stringResource(id = R.string.local_selected_count, selectedIds.size)
    val folderTitle = currentDir.substringAfterLast('/')
    val barTitle = when {
        selectMode -> selectedLabel
        currentDir.isNotEmpty() -> folderTitle
        else -> title
    }
    val searchFieldHint = stringResource(id = R.string.search_bar_hint, barTitle)
    val hasRoot = rootUri.isNotBlank()
    DrawerHandle(!searchBarState.toExpand && !selectMode)
    LaunchedEffect(selectMode) {
        if (selectMode) searchBarState.animateToCollapsed()
    }

    fun toggleSelection(item: LocalGallery) {
        if (selectedIds.remove(item.id) == null) {
            selectedIds[item.id] = item
        }
    }

    fun enterSelection(item: LocalGallery) {
        selectedIds[item.id] = item
    }

    fun exitSelection() {
        selectedIds.clear()
    }

    fun openFolder(path: String) {
        exitSelection()
        keyword = ""
        currentDir = path
    }

    fun closeFolder() {
        exitSelection()
        keyword = ""
        currentDir = currentDir.substringBeforeLast('/', "")
    }

    BackHandler(enabled = selectMode) { exitSelection() }
    BackHandler(enabled = !selectMode && currentDir.isNotEmpty()) { closeFolder() }

    fun startRefresh() {
        if (refreshing) return
        refreshing = true
        pendingChanges = false
        launchIO {
            try {
                val startedAt = SystemClock.elapsedRealtime()
                runSuspendCatching { LocalLibrary.refresh() }.onFailure {
                    logcat(it)
                    launchSnackbar(scanFailed)
                }
                // Keep the indicator visible long enough to animate back instead of
                // flashing and snapping when the scan finishes in a few milliseconds.
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                if (elapsed < MIN_REFRESH_DURATION_MS) delay(MIN_REFRESH_DURATION_MS - elapsed)
            } finally {
                refreshing = false
                pendingChanges = false
            }
        }
    }

    val rootPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            refreshing = true
            launchIO {
                try {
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
                        // Validate the new root before committing it so a failed pick
                        // does not overwrite a working library folder.
                        LocalLibrary.refresh(documentUri.toString())
                        Settings.localLibraryUri.value = documentUri.toString()
                    }.onFailure {
                        logcat(it)
                        launchSnackbar(it.message?.takeIf { it.isNotBlank() }?.let { "$scanFailed: $it" } ?: scanFailed)
                    }
                } finally {
                    refreshing = false
                    pendingChanges = false
                }
            }
        }
    }

    val archivePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val deleteAfter = Settings.localLibraryImportDeleteSource.value
            refreshing = true
            launchIO {
                try {
                    runSuspendCatching {
                        val duplicates = LocalLibrary.findDuplicateArchives(uris)
                        val policy = chooseArchiveDuplicatePolicy(duplicates, duplicateLabels)
                        if (policy != null) LocalLibrary.importArchives(uris, deleteAfter, policy) else 0
                    }.onSuccess { count -> launchSnackbar(context.getString(R.string.local_import_done, count)) }
                        .onFailure {
                            logcat(it)
                            launchSnackbar(importFailed)
                        }
                } finally {
                    refreshing = false
                    pendingChanges = false
                }
            }
        }
    }

    LaunchedEffect(rootUri) {
        if (rootUri != lastRootUri) {
            lastRootUri = rootUri
            pendingChanges = false
            currentDir = ""
            keyword = ""
            exitSelection()
        }
        runSuspendCatching { LocalLibrary.ensureLoaded() }.onFailure { logcat(it) }
        loaded = true
        if (rootUri.isNotBlank() && LocalLibrary.hasRootChanged()) {
            pendingChanges = true
        }
    }

    // A refresh, deletion or root change can remove the folder we are browsing.
    LaunchedEffect(loaded, items) {
        if (loaded && currentDir.isNotEmpty() && !localFolderExists(items, currentDir)) {
            currentDir = ""
            exitSelection()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (rootUri.isBlank()) return@LifecycleEventEffect
        launchIO {
            if (!refreshing && LocalLibrary.hasRootChanged()) {
                pendingChanges = true
            }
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

    val query = keyword.trim().lowercase()
    val searching = query.isNotEmpty()
    val folderContent = remember(items, currentDir) { localFolderContent(items, currentDir) }
    val sortedFolders = remember(folderContent) {
        folderContent.folders.sortedWith(Comparator { a, b -> naturalCompare(a.name, b.name) })
    }
    val visibleItems = remember(items, currentDir, query, sortMode) {
        val prefix = if (currentDir.isEmpty()) "" else "$currentDir/"
        val source = if (query.isEmpty()) {
            folderContent.items
        } else {
            items.filter { item ->
                (prefix.isEmpty() || item.relPath.startsWith(prefix)) &&
                    (item.title.lowercase().contains(query) ||
                        item.authors.any { it.lowercase().contains(query) } ||
                        item.tags.any { it.lowercase().contains(query) })
            }
        }
        val comparator = if (sortMode == 1) {
            compareByDescending<LocalGallery> { it.lastModified }
        } else {
            compareBy<LocalGallery> { it.title.lowercase() }
        }
        source.sortedWith(comparator)
    }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    LaunchedEffect(currentDir) {
        if (currentDir != lastScrolledDir) {
            lastScrolledDir = currentDir
            listState.scrollToItem(0)
            gridState.scrollToItem(0)
        }
    }
    val localEmptyText = stringResource(id = if (searching) R.string.local_search_empty else R.string.local_empty)
    val displayFolders = if (searching) emptyList() else sortedFolders

    SearchBarScreen(
        onApplySearch = { keyword = it },
        searchBarState = searchBarState,
        title = barTitle,
        searchFieldHint = if (selectMode) selectedLabel else searchFieldHint,
        localSearch = false,
        suggestionProvider = null,
        includeEhSuggestions = false,
        scrollBehavior = scrollBehavior,
        inputEnabled = !selectMode,
        leadingIcon = when {
            selectMode -> {
                {
                    IconButton(onClick = { exitSelection() }, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(id = R.string.local_exit_selection))
                    }
                }
            }
            currentDir.isNotEmpty() -> {
                {
                    IconButton(onClick = { closeFolder() }, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.AutoMirrored.Default.ArrowBack, contentDescription = stringResource(id = R.string.action_back))
                    }
                }
            }
            else -> null
        },
        trailingIcon = {
            if (selectMode) {
                IconButton(
                    onClick = {
                        if (visibleItems.isNotEmpty()) selectedIds.putAll(visibleItems.associateBy { it.id })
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
                    onClick = { archivePicker.launch(arrayOf("*/*")) },
                    enabled = hasRoot,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(id = R.string.local_import))
                }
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
                    onClick = { navigator.navigate(LocalSettingsScreenDestination) },
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(Icons.Default.Settings, contentDescription = localSettingsLabel)
                }
            }
        },
    ) { paddingValues ->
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
                    if (refreshing) {
                        CircularWavyProgressIndicator()
                        Text(
                            text = stringResource(id = R.string.local_scanning),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    } else {
                        Text(
                            text = stringResource(id = R.string.local_not_configured),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Button(onClick = { rootPicker.launch(null) }, shapes = ButtonDefaults.shapes()) {
                            Text(stringResource(id = R.string.local_choose_folder))
                        }
                    }
                }
            }
        } else {
            val refreshState = rememberPullToRefreshState()
            Column(modifier = Modifier.padding(paddingValues).fillMaxSize()) {
                if (!selectMode && currentDir.isNotEmpty()) {
                    LocalBreadcrumb(currentDir = currentDir, onNavigate = { openFolder(it) })
                }
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = { startRefresh() },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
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
                    val empty = displayFolders.isEmpty() && visibleItems.isEmpty()
                    if (!localGridView) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection).fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = contentTopPadding, bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (empty) {
                                item(key = "empty") {
                                    LocalEmptyHint(text = localEmptyText)
                                }
                            }
                            if (!selectMode) {
                                items(displayFolders, key = { "folder:${it.path}" }) { folder ->
                                    LocalFolderRow(
                                        folder = folder,
                                        modifier = Modifier.animateItem(),
                                        onClick = { openFolder(folder.path) },
                                    )
                                }
                            }
                            items(visibleItems, key = { it.id }) { item ->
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
                                        pathLabel = if (searching) searchPathLabel(item.group, currentDir) else null,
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
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(thumbColumns.coerceIn(1, 8)),
                            state = gridState,
                            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection).fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = contentTopPadding, bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (empty) {
                                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                                    LocalEmptyHint(text = localEmptyText)
                                }
                            }
                            if (!selectMode) {
                                items(displayFolders, key = { "folder:${it.path}" }) { folder ->
                                    LocalFolderGridItem(
                                        folder = folder,
                                        onClick = { openFolder(folder.path) },
                                    )
                                }
                            }
                            items(visibleItems, key = { it.id }) { item ->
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
private fun LocalBreadcrumb(currentDir: String, onNavigate: (String) -> Unit) {
    val rootLabel = stringResource(id = R.string.local_library)
    val segments = buildList {
        add("" to rootLabel)
        var acc = ""
        for (part in currentDir.split('/')) {
            if (part.isEmpty()) continue
            acc = if (acc.isEmpty()) part else "$acc/$part"
            add(acc to part)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        segments.forEachIndexed { index, (path, label) ->
            if (index > 0) {
                Text(
                    text = "/",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (index == segments.lastIndex) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 220.dp),
                )
            } else {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onNavigate(path) }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/** Folder of a search result, relative to the folder being searched. */
private fun searchPathLabel(group: String, currentDir: String): String? {
    if (group.isBlank() || group == currentDir) return null
    val base = if (currentDir.isEmpty()) "" else "$currentDir/"
    return if (base.isNotEmpty() && group.startsWith(base)) group.removePrefix(base) else group
}

/**
 * Empty state for the local library. Uses a MaterialShapes shape as a decorative backdrop for
 * the folder icon, following the M3 shape guidance (abstract shapes are for decorative/visual
 * elements and should be used sparingly).
 */
@Composable
private fun LocalEmptyHint(text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(MaterialShapes.Cookie9Sided.toShape())
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.FolderZip,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(40.dp),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
