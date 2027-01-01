package com.hippo.ehviewer.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.ehviewer.core.files.delete
import com.ehviewer.core.files.sendTo
import com.ehviewer.core.files.toOkioPath
import com.ehviewer.core.i18n.R
import com.ehviewer.core.util.launch
import com.ehviewer.core.util.logcat
import com.ehviewer.core.util.withIOContext
import com.hippo.ehviewer.BuildConfig
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.asMutableState
import com.hippo.ehviewer.backup.DataBackup
import com.hippo.ehviewer.backup.DataBackupCategory
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.data.FavListUrlBuilder
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.ktor.isCronetAvailable
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.hippo.ehviewer.ui.showRestartDialog
import com.hippo.ehviewer.util.AdsPlaceholderFile
import com.hippo.ehviewer.util.ProgressDialog
import com.hippo.ehviewer.util.ReadableTime
import com.hippo.ehviewer.util.displayPath
import com.hippo.ehviewer.util.getAppLanguage
import com.hippo.ehviewer.util.getLanguageDisplayName
import com.hippo.ehviewer.util.getLanguages
import com.hippo.ehviewer.util.openAppLinkSettings
import com.hippo.ehviewer.util.setAppLanguage
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.merge
import moe.tarsin.coroutines.runSuspendCatching
import moe.tarsin.launchSnackbar
import moe.tarsin.string

private enum class BackupAction {
    EXPORT,
    IMPORT,
}

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.AdvancedScreen(navigator: DestinationsNavigator) = Screen(navigator) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val context = LocalContext.current
    val exportFailed = stringResource(id = R.string.settings_advanced_export_data_failed)
    val importFailed = stringResource(id = R.string.cant_read_the_file)
    val importSucceed = stringResource(id = R.string.settings_advanced_import_data_successfully)
    val allBackupCategories = remember { DataBackupCategory.entries.toSet() }
    var backupAction by remember { mutableStateOf<BackupAction?>(null) }
    var selectedCategories by remember { mutableStateOf(allBackupCategories) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var importOptions by remember { mutableStateOf(allBackupCategories) }
    var backupBusy by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            val categories = selectedCategories
            launch {
                backupBusy = true
                try {
                    runSuspendCatching {
                        withIOContext {
                            DataBackup.export(context, uri, categories)
                        }
                    }.onSuccess {
                        launchSnackbar(string(R.string.settings_advanced_export_data_to, uri.displayPath))
                    }.onFailure {
                        logcat(it)
                        launchSnackbar(exportFailed)
                    }
                } finally {
                    backupBusy = false
                }
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            // Pick the file first, then offer only the categories actually in it.
            launch {
                backupBusy = true
                try {
                    runSuspendCatching {
                        withIOContext { DataBackup.availableCategories(context, uri) }
                    }.onSuccess { available ->
                        if (available.isEmpty()) {
                            launchSnackbar(importFailed)
                        } else {
                            importUri = uri
                            importOptions = available
                            selectedCategories = available
                            backupAction = BackupAction.IMPORT
                        }
                    }.onFailure {
                        logcat(it)
                        launchSnackbar(importFailed)
                    }
                } finally {
                    backupBusy = false
                }
            }
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.settings_advanced)) },
                navigationIcon = { NavigationIcon() },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        Column(modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection).verticalScroll(rememberScrollState()).padding(paddingValues)) {
            SettingsSection(stringResource(id = R.string.settings_section_content_ads))
            val stripAds = Settings.stripExtraneousAds.asMutableState()
            SwitchPreference(
                title = stringResource(id = R.string.settings_block_extraneous_ads),
                summary = stringResource(id = R.string.settings_block_extraneous_ads_summary),
                state = stripAds,
            )
            AnimatedVisibility(visible = stripAds.value) {
                LauncherPreference(
                    title = stringResource(id = R.string.settings_ads_placeholder),
                    summary = stringResource(id = R.string.settings_ads_placeholder_summary),
                    contract = ActivityResultContracts.PickVisualMedia(),
                    key = PickVisualMediaRequest(mediaType = ImageOnly),
                ) { uri ->
                    withIOContext {
                        if (uri != null) {
                            uri.toOkioPath() sendTo AdsPlaceholderFile
                        } else {
                            AdsPlaceholderFile.delete()
                        }
                    }
                }
            }
            SettingsSection(stringResource(id = R.string.settings_section_language_ui))
            var currentLanguage by remember { mutableStateOf(getAppLanguage()) }
            val languages = remember { getLanguages() }
            DropdownListPreference(
                value = currentLanguage,
                onValueChange = {
                    setAppLanguage(it)
                    currentLanguage = it
                },
                items = languages,
                title = { Text(stringResource(id = R.string.settings_advanced_app_language_title)) },
                summary = { Text(languages[currentLanguage] ?: getLanguageDisplayName(currentLanguage)) },
            )
            SwitchPreference(
                title = stringResource(id = R.string.desktop_site),
                summary = stringResource(id = R.string.desktop_site_summary),
                state = Settings.desktopSite.asMutableState(),
            )
            SettingsSection(stringResource(id = R.string.settings_section_network_direct))
            val fronting = Settings.fronting.asMutableState()
            SwitchPreference(
                title = stringResource(R.string.settings_advanced_fronting),
                summary = stringResource(R.string.settings_advanced_fronting_summary),
                state = fronting,
            )
            // Only STANDARD mode uses Cronet; fronting injects DNS/TLS hooks
            // that Cronet cannot accept, so hide these to avoid a misleading
            // state.
            AnimatedVisibility(!fronting.value && isCronetAvailable) {
                Column {
                    val enableCronet = Settings.enableCronet.asMutableState()
                    if (BuildConfig.DEBUG || !enableCronet.value) {
                        SwitchPreference(
                            title = stringResource(R.string.settings_advanced_enable_cronet),
                            state = enableCronet,
                        )
                    }
                    AnimatedVisibility(enableCronet.value) {
                        SwitchPreference(
                            title = stringResource(id = R.string.settings_advanced_enable_quic),
                            state = Settings.enableQuic.asMutableState(),
                        )
                    }
                }
            }
            LaunchedEffect(Unit) {
                merge(
                    Settings.fronting.changesFlow(),
                    Settings.enableCronet.changesFlow(),
                    Settings.enableQuic.changesFlow(),
                ).collectLatest {
                    showRestartDialog()
                }
            }
            SettingsSection(stringResource(id = R.string.settings_section_performance_images))
            val thresholdState = Settings.hardwareBitmapThreshold.asMutableState()
            val thresholdDefaultLabel = stringResource(id = R.string.settings_advanced_hardware_bitmap_threshold_default)
            val thresholdOptions = remember(thresholdDefaultLabel, thresholdState.value) {
                buildMap {
                    put(8192, thresholdDefaultLabel)
                    put(6144, "6144 px")
                    put(4096, "4096 px")
                    put(3072, "3072 px")
                    put(2048, "2048 px")
                    // Keep a previously slider-saved custom value selectable.
                    if (thresholdState.value !in keys) put(thresholdState.value, "${thresholdState.value} px")
                }
            }
            DropdownListPreference(
                state = thresholdState,
                items = thresholdOptions,
                title = { Text(stringResource(id = R.string.settings_advanced_hardware_bitmap_threshold)) },
                summary = {
                    Text(
                        stringResource(
                            id = R.string.settings_advanced_hardware_bitmap_threshold_summary,
                            thresholdOptions[thresholdState.value] ?: "${thresholdState.value} px",
                        ),
                    )
                },
            )
            SettingsSection(stringResource(id = R.string.settings_section_cache_data))
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.settings_advanced_read_cache_size),
                entry = com.hippo.ehviewer.R.array.read_cache_size_entries,
                entryValueRes = com.hippo.ehviewer.R.array.read_cache_size_entry_values,
                state = Settings.readCacheSize.asMutableState(),
            )
            Preference(
                title = stringResource(id = R.string.settings_advanced_export_data),
                summary = stringResource(id = R.string.settings_advanced_export_data_summary),
            ) {
                selectedCategories = allBackupCategories
                backupAction = BackupAction.EXPORT
            }
            Preference(
                title = stringResource(id = R.string.settings_advanced_import_data),
                summary = stringResource(id = R.string.settings_advanced_import_data_summary),
            ) {
                runCatching {
                    importLauncher.launch("application/zip")
                }.onFailure {
                    logcat("AdvancedScreen", it)
                    launchSnackbar(importFailed)
                }
            }
            val hasSignedIn by Settings.hasSignedIn.collectAsState()
            if (hasSignedIn) {
                val backupNothing = stringResource(id = R.string.settings_advanced_backup_favorite_nothing)
                val backupFailed = stringResource(id = R.string.settings_advanced_backup_favorite_failed)
                val backupSucceed = stringResource(id = R.string.settings_advanced_backup_favorite_success)
                Preference(
                    title = stringResource(id = R.string.settings_advanced_backup_favorite),
                    summary = stringResource(id = R.string.settings_advanced_backup_favorite_summary),
                ) {
                    val favListUrlBuilder = FavListUrlBuilder()
                    var favTotal = 0
                    var favIndex = 0
                    tailrec suspend fun doBackup() {
                        val result = EhEngine.getFavorites(favListUrlBuilder.build())
                        if (result.galleryInfoList.isEmpty()) {
                            launchSnackbar(backupNothing)
                        } else {
                            if (favTotal == 0) favTotal = result.countArray.sum()
                            favIndex += result.galleryInfoList.size
                            val status = "($favIndex/$favTotal)"
                            EhDB.putLocalFavorites(result.galleryInfoList)
                            launchSnackbar(string(R.string.settings_advanced_backup_favorite_start, status))
                            if (result.next != null) {
                                delay(Settings.downloadDelay.value.toLong())
                                favListUrlBuilder.setIndex(result.next, true)
                                doBackup()
                            }
                        }
                    }
                    launch {
                        runSuspendCatching {
                            doBackup()
                        }.onSuccess {
                            launchSnackbar(backupSucceed)
                        }.onFailure {
                            logcat(it)
                            launchSnackbar(backupFailed)
                        }
                    }
                }
            }
            SettingsSection(stringResource(id = R.string.settings_section_system))
            Preference(
                title = stringResource(id = R.string.open_by_default),
                summary = stringResource(id = R.string.open_by_default_summary),
            ) {
                openAppLinkSettings()
            }
        }
    }
    backupAction?.let { action ->
        BackupCategoryDialog(
            title = stringResource(
                id = if (action == BackupAction.EXPORT) {
                    R.string.settings_backup_export_title
                } else {
                    R.string.settings_backup_import_title
                },
            ),
            confirmText = stringResource(
                id = if (action == BackupAction.EXPORT) {
                    R.string.settings_advanced_export_data
                } else {
                    R.string.settings_advanced_import_data
                },
            ),
            selected = selectedCategories,
            onSelectionChange = { selectedCategories = it },
            onDismiss = { backupAction = null },
            options = if (action == BackupAction.IMPORT) importOptions else allBackupCategories,
            onConfirm = {
                val actionValue = action
                backupAction = null
                when (actionValue) {
                    BackupAction.EXPORT -> {
                        runCatching {
                            exportLauncher.launch("EhViewer-backup-" + ReadableTime.getFilenamableTime() + ".zip")
                        }.onFailure {
                            logcat("AdvancedScreen", it)
                            launchSnackbar(exportFailed)
                        }
                    }
                    BackupAction.IMPORT -> {
                        val uri = importUri
                        val categories = selectedCategories
                        if (uri == null) {
                            launchSnackbar(importFailed)
                        } else {
                            launch {
                                backupBusy = true
                                try {
                                    runSuspendCatching {
                                        withIOContext { DataBackup.restore(context, uri, categories) }
                                    }.onSuccess {
                                        launchSnackbar(importSucceed)
                                    }.onFailure {
                                        logcat(it)
                                        launchSnackbar(importFailed)
                                    }
                                } finally {
                                    backupBusy = false
                                }
                            }
                        }
                    }
                }
            },
        )
    }
    if (backupBusy) {
        ProgressDialog()
    }
}
