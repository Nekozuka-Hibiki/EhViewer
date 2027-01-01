package com.hippo.ehviewer.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
import android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import arrow.fx.coroutines.parMap
import arrow.fx.coroutines.parMapNotNull
import com.ehviewer.core.files.delete
import com.ehviewer.core.files.find
import com.ehviewer.core.files.isDirectory
import com.ehviewer.core.files.list
import com.ehviewer.core.files.mkdirs
import com.ehviewer.core.files.toOkioPath
import com.ehviewer.core.files.toUri
import com.ehviewer.core.i18n.R
import com.ehviewer.core.model.BaseGalleryInfo
import com.ehviewer.core.model.GalleryInfo
import com.ehviewer.core.util.isAtLeastQ
import com.ehviewer.core.util.launch
import com.ehviewer.core.util.launchIO
import com.ehviewer.core.util.logcat
import com.ehviewer.core.util.withUIContext
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.asMutableState
import com.hippo.ehviewer.client.EhEngine.fillGalleryListByApi
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.parser.GalleryDetailUrlParser
import com.hippo.ehviewer.download.DownloadManager
import com.hippo.ehviewer.download.downloadLocation
import com.hippo.ehviewer.download.setDownloadLocation
import com.hippo.ehviewer.spider.COMIC_INFO_FILE
import com.hippo.ehviewer.spider.MIN_SPEED_LEVEL
import com.hippo.ehviewer.spider.SpiderDen
import com.hippo.ehviewer.spider.SpiderQueen.Companion.SPIDER_INFO_FILENAME
import com.hippo.ehviewer.spider.readComicInfo
import com.hippo.ehviewer.spider.readCompatFromPath
import com.hippo.ehviewer.spider.speedLevelToSpeed
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.destinations.ArchiveBotScreenDestination
import com.hippo.ehviewer.ui.keepNoMediaFileStatus
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.hippo.ehviewer.ui.tools.awaitConfirmationOrCancel
import com.hippo.ehviewer.ui.tools.dialog
import com.hippo.ehviewer.util.AppConfig
import com.hippo.ehviewer.util.displayPath
import com.hippo.ehviewer.util.requestPermission
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import java.io.File
import kotlin.coroutines.resume
import moe.tarsin.coroutines.runSuspendCatching
import moe.tarsin.launchSnackbar
import moe.tarsin.string
import okio.Path
import okio.Path.Companion.toOkioPath
import splitties.init.appCtx

private const val URI_FLAGS = FLAG_GRANT_READ_URI_PERMISSION or FLAG_GRANT_WRITE_URI_PERMISSION

internal fun File.hasDownloadContents(): Boolean = listFiles()?.any { it.name != ".nomedia" || !it.isFile } == true

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.DownloadScreen(navigator: DestinationsNavigator) = Screen(navigator) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.settings_download)) },
                navigationIcon = { NavigationIcon() },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        Column(modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection).verticalScroll(rememberScrollState()).padding(paddingValues)) {
            var downloadLocationState by remember { mutableStateOf(runCatching { downloadLocation }.getOrNull()) }
            val cannotGetDownloadLocation = stringResource(id = R.string.settings_download_cant_get_download_location)
            suspend fun saveLocation(path: Path?) {
                val selected = path ?: AppConfig.defaultDownloadDir.toOkioPath()
                check(selected.isDirectory) { "Download location is unavailable" }
                keepNoMediaFileStatus(selected)
                setDownloadLocation(path)
                downloadLocationState = selected
            }
            val selectDownloadDirLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri ->
                treeUri?.run {
                    launchIO {
                        val resolver = contextOf<Context>().contentResolver
                        var addedFlags = 0
                        runSuspendCatching {
                            val document = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
                            val previous = resolver.persistedUriPermissions.firstOrNull { it.uri == treeUri }
                            val read = if (previous?.isReadPermission == true) FLAG_GRANT_READ_URI_PERMISSION else 0
                            val write = if (previous?.isWritePermission == true) FLAG_GRANT_WRITE_URI_PERMISSION else 0
                            resolver.takePersistableUriPermission(treeUri, URI_FLAGS)
                            addedFlags = URI_FLAGS xor (read or write)
                            val writable = resolver.query(document, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {
                                it.moveToFirst() && it.getInt(0) and Document.FLAG_DIR_SUPPORTS_CREATE != 0
                            } == true
                            check(writable) { "Download location does not support creating documents" }
                            saveLocation(document.toOkioPath())
                        }.onFailure { failure ->
                            if (addedFlags != 0) {
                                runCatching { resolver.releasePersistableUriPermission(treeUri, addedFlags) }.onFailure { logcat(it) }
                            }
                            logcat(failure)
                            launchSnackbar(cannotGetDownloadLocation)
                        }
                    }
                }
            }
            SettingsSection(stringResource(id = R.string.settings_section_storage))
            Preference(
                title = stringResource(id = R.string.settings_download_download_location),
                summary = downloadLocationState?.toUri()?.displayPath,
            ) {
                launchIO {
                    val defaultDownloadDir = AppConfig.defaultDownloadDir
                    val hasDownloads = defaultDownloadDir.hasDownloadContents()
                    val canReset = Settings.snapshot()[Settings.downloadScheme] != null
                    if (hasDownloads || canReset) {
                        val pickNew = dialog { result ->
                            AlertDialog(
                                onDismissRequest = { result.cancel() },
                                title = { Text(stringResource(if (hasDownloads) R.string.waring else R.string.settings_download_download_location)) },
                                text = if (hasDownloads) ({ Text(stringResource(R.string.default_download_dir_not_empty)) }) else null,
                                confirmButton = {
                                    TextButton(onClick = { result.resume(true) }, shapes = ButtonDefaults.shapes()) {
                                        Text(stringResource(R.string.pick_new_download_location))
                                    }
                                },
                                dismissButton = {
                                    TextButton(
                                        onClick = { if (canReset) result.resume(false) else result.cancel() },
                                        shapes = ButtonDefaults.shapes(),
                                    ) {
                                        Text(stringResource(if (canReset) R.string.reset_download_location else android.R.string.cancel))
                                    }
                                },
                            )
                        }
                        if (!pickNew) {
                            runSuspendCatching { saveLocation(null) }.onFailure {
                                logcat(it)
                                launchSnackbar(cannotGetDownloadLocation)
                            }
                            return@launchIO
                        }
                    }
                    try {
                        withUIContext { selectDownloadDirLauncher.launch(null) }
                    } catch (_: ActivityNotFoundException) {
                        // Best effort for devices without DocumentsUI
                        if (!isAtLeastQ && requestPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                            runSuspendCatching {
                                val path = Environment.getExternalStorageDirectory().toOkioPath() / AppConfig.APP_DIRNAME
                                path.mkdirs()
                                saveLocation(path)
                                return@launchIO
                            }.onFailure {
                                logcat(it)
                            }
                        }
                        launchSnackbar(cannotGetDownloadLocation)
                    }
                }
            }
            val mediaScan = Settings.mediaScan.asMutableState()
            SwitchPreference(
                title = stringResource(id = R.string.settings_download_media_scan),
                summary = if (mediaScan.value) stringResource(id = R.string.settings_download_media_scan_summary_on) else stringResource(id = R.string.settings_download_media_scan_summary_off),
                state = mediaScan,
            )
            SettingsSection(stringResource(id = R.string.settings_section_download_behavior))
            val multiThreadDownload = Settings.multiThreadDownload.asMutableState()
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.settings_download_concurrency),
                summary = stringResource(id = R.string.settings_download_concurrency_summary, multiThreadDownload.value),
                entry = com.hippo.ehviewer.R.array.multi_thread_download_entries,
                entryValueRes = com.hippo.ehviewer.R.array.multi_thread_download_entry_values,
                state = multiThreadDownload,
            )
            val preloadImage = Settings.preloadImage.asMutableState()
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.settings_download_preload_image),
                summary = stringResource(id = R.string.settings_download_preload_image_summary, preloadImage.value),
                entry = com.hippo.ehviewer.R.array.preload_image_entries,
                entryValueRes = com.hippo.ehviewer.R.array.preload_image_entry_values,
                state = preloadImage,
            )
            SwitchPreference(
                title = stringResource(id = R.string.settings_download_download_origin_image),
                summary = stringResource(id = R.string.settings_download_download_origin_image_summary),
                state = Settings.downloadOriginImage.asMutableState(),
            )
            SwitchPreference(
                title = stringResource(id = R.string.settings_download_auto_resume),
                summary = stringResource(id = R.string.settings_download_auto_resume_summary),
                state = Settings.autoResumeDownloads.asMutableState(),
            )
            val downloadDelay = Settings.downloadDelay.asMutableState()
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.settings_download_download_delay),
                summary = stringResource(id = R.string.settings_download_download_delay_summary, downloadDelay.value),
                entry = com.hippo.ehviewer.R.array.download_delay_entries,
                entryValueRes = com.hippo.ehviewer.R.array.download_delay_entry_values,
                state = downloadDelay,
            )
            SettingsSection(stringResource(id = R.string.settings_section_network_timeouts))
            val timeoutSpeed = Settings.timeoutSpeed.asMutableState()
            val timeoutSpeedSummary = if (timeoutSpeed.value == MIN_SPEED_LEVEL) {
                stringResource(id = R.string.settings_download_timeout_speed_summary_off)
            } else {
                stringResource(
                    id = R.string.settings_download_timeout_speed_summary,
                    "${speedLevelToSpeed(timeoutSpeed.value)} KB/s",
                )
            }
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.settings_download_timeout_speed),
                summary = timeoutSpeedSummary,
                entry = com.hippo.ehviewer.R.array.timeout_speed_entries,
                entryValueRes = com.hippo.ehviewer.R.array.timeout_speed_entry_values,
                state = timeoutSpeed,
            )
            val watchdogTimeout = Settings.imageWatchdogTimeout.asMutableState()
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.settings_download_image_watchdog_timeout),
                summary = stringResource(id = R.string.settings_download_image_watchdog_timeout_summary, watchdogTimeout.value),
                entry = com.hippo.ehviewer.R.array.image_watchdog_timeout_entries,
                entryValueRes = com.hippo.ehviewer.R.array.image_watchdog_timeout_entry_values,
                state = watchdogTimeout,
            )
            val connectTimeout = Settings.imageConnectTimeout.asMutableState()
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.settings_download_image_connect_timeout),
                summary = stringResource(id = R.string.settings_download_image_connect_timeout_summary, connectTimeout.value),
                entry = com.hippo.ehviewer.R.array.image_connect_timeout_entries,
                entryValueRes = com.hippo.ehviewer.R.array.image_connect_timeout_entry_values,
                state = connectTimeout,
            )
            SettingsSection(stringResource(id = R.string.settings_section_archives))
            SwitchPreference(
                title = stringResource(id = R.string.settings_download_save_as_cbz),
                summary = stringResource(id = R.string.settings_download_save_as_cbz_summary),
                state = Settings.saveAsCbz.asMutableState(),
            )
            val batchTorrentPickMode = Settings.batchTorrentPickMode.asMutableState()
            val batchTorrentPickEntries = stringArrayResource(id = com.hippo.ehviewer.R.array.batch_torrent_pick_mode_entries)
            SimpleMenuPreferenceInt(
                title = stringResource(id = R.string.batch_torrent_pick_mode),
                summary = stringResource(
                    id = R.string.batch_torrent_pick_mode_summary,
                    batchTorrentPickEntries.getOrElse(batchTorrentPickMode.value) { "" },
                ),
                entry = com.hippo.ehviewer.R.array.batch_torrent_pick_mode_entries,
                entryValueRes = com.hippo.ehviewer.R.array.batch_torrent_pick_mode_values,
                state = batchTorrentPickMode,
            )
            val archiveBotKey by Settings.archiveBotApiKey.collectAsState()
            Preference(
                title = stringResource(id = R.string.archive_bot),
                summary = stringResource(if (archiveBotKey.isBlank()) R.string.settings_download_archive_bot_key_unset else R.string.settings_download_archive_bot_key_set),
            ) {
                navigator.navigate(ArchiveBotScreenDestination)
            }
            SettingsSection(stringResource(id = R.string.settings_section_maintenance))
            val restoreFailed = stringResource(id = R.string.settings_download_restore_failed)
            WorkPreference(
                title = stringResource(id = R.string.settings_download_restore_download_items),
                summary = stringResource(id = R.string.settings_download_restore_download_items_summary),
            ) {
                var restoreDirCount = 0
                suspend fun getRestoreItem(file: Path): RestoreItem? {
                    if (!file.isDirectory) return null
                    return runSuspendCatching {
                        val (gid, token) = file.find(SPIDER_INFO_FILENAME)?.let {
                            readCompatFromPath(it)?.run {
                                GalleryDetailUrlParser.Result(gid, token)
                            }
                        } ?: file.find(COMIC_INFO_FILE)?.let {
                            readComicInfo(it)?.run {
                                GalleryDetailUrlParser.parse(web)
                            }
                        } ?: return null
                        val dirname = file.name
                        if (DownloadManager.containDownloadInfo(gid)) {
                            // Restore download dir to avoid redownload
                            val dbdirname = EhDB.getDownloadDirname(gid)
                            if (null == dbdirname || dirname != dbdirname) {
                                EhDB.putDownloadDirname(gid, dirname)
                                restoreDirCount++
                            }
                            return null
                        }
                        RestoreItem(dirname, gid, token)
                    }.onFailure {
                        logcat(it)
                    }.getOrNull()
                }
                runSuspendCatching {
                    val result = downloadLocation.list().parMapNotNull { getRestoreItem(it) }.also {
                        fillGalleryListByApi(it, EhUrl.referer)
                    }
                    if (result.isEmpty()) {
                        launchSnackbar(restoreCountMsg(restoreDirCount))
                    } else {
                        val count = result.parMap {
                            if (it.pages != 0) {
                                EhDB.putDownloadDirname(it.gid, it.dirname)
                                DownloadManager.restoreDownload(it.galleryInfo, it.dirname)
                                SpiderDen(it.galleryInfo, it.dirname).writeComicInfo(false)
                                true
                            } else {
                                false
                            }
                        }.count { it }
                        launchSnackbar(restoreCountMsg(count + restoreDirCount))
                    }
                }.onFailure {
                    logcat(it)
                    launchSnackbar(restoreFailed)
                }
            }
            WorkPreference(
                title = stringResource(id = R.string.settings_download_clean_redundancy),
                summary = stringResource(id = R.string.settings_download_clean_redundancy_summary),
            ) {
                fun isRedundant(file: Path): Boolean {
                    if (!file.isDirectory) return false
                    val name = file.name
                    val gid = name.substringBefore('-').toLongOrNull() ?: return false
                    return name != DownloadManager.getDownloadInfo(gid)?.dirname
                }
                val list = downloadLocation.list().filter(::isRedundant)
                if (list.isNotEmpty()) {
                    awaitConfirmationOrCancel(
                        confirmText = R.string.delete,
                        title = R.string.settings_download_clean_redundancy,
                    ) {
                        LazyColumn {
                            items(list) {
                                Text(it.name, modifier = Modifier.padding(vertical = 8.dp))
                            }
                        }
                    }
                }
                val cnt = list.count { runCatching { it.delete() }.getOrNull() != null }
                launchSnackbar(finalClearRedundancyMsg(cnt))
            }
        }
    }
}

private class RestoreItem(
    val dirname: String,
    gid: Long,
    token: String,
    val galleryInfo: BaseGalleryInfo = BaseGalleryInfo(gid, token),
) : GalleryInfo by galleryInfo
private fun restoreCountMsg(cnt: Int): String = if (cnt == 0) {
    appCtx.getString(R.string.settings_download_restore_not_found)
} else {
    appCtx.getString(R.string.settings_download_restore_successfully, cnt)
}

private fun finalClearRedundancyMsg(cnt: Int): String = if (cnt == 0) {
    appCtx.getString(R.string.settings_download_clean_redundancy_no_redundancy)
} else {
    appCtx.getString(R.string.settings_download_clean_redundancy_done, cnt)
}
