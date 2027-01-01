package com.hippo.ehviewer.ui.settings

import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.ehviewer.core.i18n.R
import com.ehviewer.core.util.launch
import com.ehviewer.core.util.launchIO
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.asMutableState
import com.hippo.ehviewer.collectAsState as collectPrefAsState
import com.hippo.ehviewer.local.LocalLibrary
import com.hippo.ehviewer.util.displayPath
import com.hippo.ehviewer.util.bgWork
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.destinations.LocalScreenDestination
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.hippo.ehviewer.ui.screen.LocalHiddenDialog
import com.hippo.ehviewer.ui.screen.chooseArchiveDuplicatePolicy
import com.hippo.ehviewer.ui.tools.awaitSelectItem
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import moe.tarsin.coroutines.runSuspendCatching
import moe.tarsin.launchSnackbar
import moe.tarsin.navigate
import moe.tarsin.snackbar

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.LocalSettingsScreen(navigator: DestinationsNavigator) = Screen(navigator) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val context = LocalContext.current
    val rootUri by Settings.localLibraryUri.collectPrefAsState()
    val sortMode by Settings.localLibrarySort.collectPrefAsState()
    val hidden by LocalLibrary.hidden.collectAsState()
    var showHiddenDialog by remember { mutableStateOf(false) }
    val scanFailed = stringResource(id = R.string.local_scan_failed)
    val importFailed = stringResource(id = R.string.local_import_failed)
    val duplicateLabels = listOf(
        stringResource(id = R.string.local_import_duplicate_skip),
        stringResource(id = R.string.local_import_duplicate_replace),
        stringResource(id = R.string.local_import_duplicate_copy),
    )
    val restoreFailed = stringResource(id = R.string.local_restore_failed)
    val sortNameLabel = stringResource(id = R.string.local_sort_by_name)
    val sortTimeLabel = stringResource(id = R.string.local_sort_by_time)
    val notConfigured = stringResource(id = R.string.local_not_configured)
    val scanningLabel = stringResource(id = R.string.local_scanning)
    var scanning by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        LocalLibrary.ensureLoaded()
    }

    val rootPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            scanning = true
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
                        LocalLibrary.refresh(documentUri.toString())
                        Settings.localLibraryUri.value = documentUri.toString()
                    }.onFailure {
                        logcat(it)
                        launchSnackbar(it.message?.takeIf { it.isNotBlank() }?.let { "$scanFailed: $it" } ?: scanFailed)
                    }
                } finally {
                    scanning = false
                }
            }
        }
    }

    fun onImportDone(count: Int) {
        if (count <= 0) return
        launch {
            val result = snackbar(
                message = context.getString(R.string.local_import_done, count),
                actionLabel = context.getString(R.string.local_view_imported),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) navigate(LocalScreenDestination)
        }
    }

    val archivePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val deleteAfter = Settings.localLibraryImportDeleteSource.value
            launchIO {
                runSuspendCatching {
                    val duplicates = LocalLibrary.findDuplicateArchives(uris)
                    val policy = chooseArchiveDuplicatePolicy(duplicates, duplicateLabels)
                    if (policy != null) bgWork { LocalLibrary.importArchives(uris, deleteAfter, policy) } else 0
                }.onSuccess(::onImportDone)
                    .onFailure {
                        logcat(it)
                        launchSnackbar(importFailed)
                    }
            }
        }
    }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
        if (treeUri != null) {
            val deleteAfter = Settings.localLibraryImportDeleteSource.value
            launchIO {
                runSuspendCatching { bgWork { LocalLibrary.importFolder(treeUri, deleteAfter) } }
                    .onSuccess(::onImportDone)
                    .onFailure {
                        logcat(it)
                        launchSnackbar(importFailed)
                    }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.local_library)) },
                navigationIcon = { NavigationIcon() },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(rememberScrollState())
                .padding(paddingValues),
        ) {
            SettingsSection(stringResource(id = R.string.local_section_library))
            Preference(
                title = stringResource(id = R.string.local_choose_library_folder),
                summary = if (scanning) scanningLabel else rootUri.takeIf { it.isNotBlank() }?.toUri()?.displayPath ?: notConfigured,
            ) { rootPicker.launch(null) }
            Preference(title = stringResource(id = R.string.local_import_archives)) {
                archivePicker.launch(arrayOf("*/*"))
            }
            Preference(title = stringResource(id = R.string.local_import_folder)) {
                folderPicker.launch(null)
            }
            SwitchPreference(
                title = stringResource(id = R.string.local_import_delete_source),
                state = Settings.localLibraryImportDeleteSource.asMutableState(),
            )
            SettingsSection(stringResource(id = R.string.local_section_display))
            Preference(
                title = stringResource(id = R.string.local_sort_mode),
                summary = if (sortMode == 0) sortNameLabel else sortTimeLabel,
            ) {
                launch {
                    val selected = awaitSelectItem(
                        items = listOf(sortNameLabel, sortTimeLabel),
                        title = R.string.local_sort_mode,
                        selected = sortMode,
                    )
                    Settings.localLibrarySort.value = selected
                }
            }
            SettingsSection(stringResource(id = R.string.local_section_matching))
            SwitchPreference(
                title = stringResource(id = R.string.local_auto_match_import),
                state = Settings.localLibraryAutoMatch.asMutableState(),
            )
            Preference(title = stringResource(id = R.string.local_auto_match_unlinked)) {
                val ids = LocalLibrary.unlinkedIds()
                LocalLibrary.enqueueAutoMatch(ids)
                launchSnackbar(context.getString(R.string.local_auto_match_queued, ids.size))
            }
            if (hidden.isNotEmpty()) {
                Preference(title = stringResource(id = R.string.local_hidden_title_count, hidden.size)) {
                    showHiddenDialog = true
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
}
