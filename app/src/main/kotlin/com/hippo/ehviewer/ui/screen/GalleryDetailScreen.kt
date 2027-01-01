package com.hippo.ehviewer.ui.screen

import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.collection.SieveCache
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NewLabel
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AppBarRow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastJoinToString
import com.ehviewer.core.data.model.findBaseInfo
import com.ehviewer.core.database.model.DownloadInfo
import com.ehviewer.core.database.model.Filter
import com.ehviewer.core.database.model.FilterMode
import com.ehviewer.core.files.toOkioPath
import com.ehviewer.core.i18n.R
import com.ehviewer.core.model.BaseGalleryInfo
import com.ehviewer.core.model.GalleryDetail
import com.ehviewer.core.model.GalleryInfo
import com.ehviewer.core.ui.util.LocalWindowSizeClass
import com.ehviewer.core.ui.util.isExpanded
import com.ehviewer.core.ui.util.launchInVM
import com.ehviewer.core.ui.util.rememberInVM
import com.ehviewer.core.util.launch
import com.ehviewer.core.util.launchIO
import com.ehviewer.core.util.logcat
import com.ehviewer.core.util.withIOContext
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhFilter.remember
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.EhUtils
import com.hippo.ehviewer.client.data.ListUrlBuilder
import com.hippo.ehviewer.client.data.fillInfo
import com.hippo.ehviewer.download.DownloadManager
import com.hippo.ehviewer.spider.SpiderDen
import com.hippo.ehviewer.ui.MainActivity
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.main.GalleryDetailErrorTip
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.hippo.ehviewer.ui.navToReader
import com.hippo.ehviewer.ui.openBrowser
import com.hippo.ehviewer.ui.tools.awaitConfirmationOrCancel
import com.hippo.ehviewer.ui.tools.awaitSelectTags
import com.hippo.ehviewer.ui.tools.dialog
import com.hippo.ehviewer.util.AppHelper
import com.hippo.ehviewer.util.addTextToClipboard
import com.hippo.ehviewer.util.awaitActivityResult
import com.hippo.ehviewer.util.bgWork
import com.hippo.ehviewer.util.displayString
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import kotlinx.serialization.Serializable
import moe.tarsin.coroutines.runSuspendCatching
import moe.tarsin.navigate
import moe.tarsin.snackbar
import moe.tarsin.tip

typealias VoteTag = suspend GalleryDetail.(String, Int) -> Unit

val detailCache = SieveCache<Long, GalleryDetail>(25)

@Serializable
sealed interface GalleryDetailScreenArgs

@Serializable
data class GalleryInfoArgs(
    val galleryInfo: BaseGalleryInfo,
) : GalleryDetailScreenArgs

@Serializable
data class TokenArgs(
    val gid: Long,
    val token: String,
    val page: Int = 0,
) : GalleryDetailScreenArgs

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.GalleryDetailScreen(args: GalleryDetailScreenArgs, navigator: DestinationsNavigator) = Screen(navigator) {
    val (gid, token) = remember(args) {
        when (args) {
            is GalleryInfoArgs -> with(args.galleryInfo) { gid to token }
            is TokenArgs -> args.gid to args.token
        }
    }
    val galleryDetailUrl = remember(gid, token) { EhUrl.getGalleryDetailUrl(gid, token) }
    contextOf<MainActivity>().ProvideAssistContent(galleryDetailUrl)

    var galleryInfo by rememberInVM {
        val casted = args as? GalleryInfoArgs
        mutableStateOf<GalleryInfo?>(casted?.galleryInfo)
    }

    var getDetailError by rememberSaveable { mutableStateOf("") }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    if (galleryInfo !is GalleryDetail && getDetailError.isBlank()) {
        LaunchedEffect(Unit) {
            val galleryDetail = detailCache[gid]
                ?: runSuspendCatching {
                    withIOContext { EhEngine.getGalleryDetail(galleryDetailUrl) }
                }.onSuccess { galleryDetail ->
                    detailCache[galleryDetail.gid] = galleryDetail
                }.onFailure { e ->
                    galleryInfo?.let { EhDB.putHistoryInfo(it) }
                    getDetailError = e.displayString()
                }.getOrNull()
            galleryDetail?.let {
                EhDB.putHistoryInfo(it)
                galleryInfo = it
            }
        }
    }

    val voteTag: VoteTag = { tag, vote ->
        runSuspendCatching {
            EhEngine.voteTag(apiUid, apiKey, gid, token, tag, vote)
        }.onSuccess { result ->
            val new = copy(tagGroups = result).apply { fillInfo() }
            detailCache[gid] = new
            galleryInfo = new
            tip(R.string.tag_vote_successfully)
        }.onFailure { e ->
            tip(e.displayString())
        }
    }

    val signInFirst = stringResource(R.string.sign_in_first)
    val share = stringResource(R.string.share)
    val addTag = stringResource(id = R.string.action_add_tag)
    val refresh = stringResource(id = R.string.refresh)
    val clearCache = stringResource(id = R.string.clear_image_cache)
    val cacheCleared = stringResource(R.string.image_cache_cleared)
    val openInBrowser = stringResource(id = R.string.open_in_other_app)
    val exportArchive = stringResource(id = R.string.export_as_archive)
    val filterGallery = stringResource(R.string.filter_gallery)
    val filterAdded = stringResource(R.string.filter_added)
    val exportSuccess = stringResource(id = R.string.export_as_archive_success)
    val exportFailed = stringResource(id = R.string.export_as_archive_failed)
    val windowSizeClass = LocalWindowSizeClass.current
    fun showFullTitleDialog(info: GalleryInfo) = launch {
        dialog { cont ->
            AlertDialog(
                onDismissRequest = { cont.cancel() },
                title = { Text(stringResource(id = R.string.gallery_full_title)) },
                text = {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        Text(
                            text = stringResource(id = R.string.gallery_full_title_hint),
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        val jpn = info.titleJpn
                        val orig = info.title
                        if (!jpn.isNullOrBlank()) {
                            FullTitleRow(stringResource(id = R.string.key_title_jpn), jpn) { keyword ->
                                cont.cancel()
                                navigate(ListUrlBuilder(keyword = keyword).asDst())
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                        }
                        if (!orig.isNullOrBlank() && orig != jpn) {
                            FullTitleRow(stringResource(id = R.string.key_title), orig) { keyword ->
                                cont.cancel()
                                navigate(ListUrlBuilder(keyword = keyword).asDst())
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { cont.cancel() }, shapes = ButtonDefaults.shapes()) {
                        Text(stringResource(android.R.string.ok))
                    }
                },
            )
        }
    }
    Scaffold(
        topBar = {
            MediumFlexibleTopAppBar(
                title = {
                    galleryInfo?.let {
                        Text(
                            text = EhUtils.getSuitableTitle(it),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { showFullTitleDialog(it) },
                        )
                    }
                },
                navigationIcon = { NavigationIcon() },
                scrollBehavior = scrollBehavior,
                actions = {
                    AppBarRow(
                        overflowIndicator = {
                            IconButton(onClick = { it.show() }, shapes = IconButtonDefaults.shapes()) {
                                Icon(imageVector = Icons.Default.MoreVert, contentDescription = stringResource(R.string.action_more))
                            }
                        },
                        maxItemCount = if (windowSizeClass.isExpanded) 4 else 2,
                    ) {
                        clickableItem(
                            onClick = {
                                AppHelper.share(contextOf<MainActivity>(), galleryDetailUrl)
                                Settings.clipboardTextHashCode = galleryDetailUrl.hashCode()
                            },
                            icon = {
                                Icon(imageVector = Icons.Default.Share, contentDescription = share)
                            },
                            label = share,
                        )
                        clickableItem(
                            onClick = {
                                val detail = galleryInfo as? GalleryDetail ?: return@clickableItem
                                launchIO {
                                    if (detail.apiUid < 0) {
                                        snackbar(signInFirst)
                                    } else {
                                        val tags = awaitSelectTags()
                                        if (tags.isNotEmpty()) {
                                            val text = tags.fastJoinToString(",")
                                            detail.voteTag(text, 1)
                                        }
                                    }
                                }
                            },
                            icon = {
                                Icon(imageVector = Icons.Default.NewLabel, contentDescription = addTag)
                            },
                            label = addTag,
                        )
                        clickableItem(
                            onClick = {
                                launchIO {
                                    awaitConfirmationOrCancel {
                                        Text(text = stringResource(id = R.string.filter_the_gallery, gid.toString()))
                                    }
                                    Filter(FilterMode.GID, gid.toString()).remember()
                                    snackbar(filterAdded)
                                }
                            },
                            icon = {
                                Icon(imageVector = Icons.Default.Block, contentDescription = filterGallery)
                            },
                            label = filterGallery,
                        )
                        clickableItem(
                            onClick = {
                                detailCache.remove(gid)
                                galleryInfo = galleryInfo?.findBaseInfo()
                                getDetailError = ""
                            },
                            icon = {
                                Icon(imageVector = Icons.Default.Refresh, contentDescription = refresh)
                            },
                            label = refresh,
                        )
                        clickableItem(
                            onClick = {
                                val gd = galleryInfo as? GalleryDetail ?: return@clickableItem
                                launchIO {
                                    awaitConfirmationOrCancel(
                                        confirmText = R.string.clear_all,
                                        title = R.string.clear_image_cache,
                                    ) {
                                        Text(text = stringResource(id = R.string.clear_image_cache_confirm))
                                    }
                                    SpiderDen(gd).clearCache()
                                    snackbar(cacheCleared)
                                }
                            },
                            icon = {},
                            label = clearCache,
                        )
                        clickableItem(
                            onClick = {
                                openBrowser(galleryDetailUrl)
                            },
                            icon = {},
                            label = openInBrowser,
                        )
                        clickableItem(
                            onClick = {
                                launchIO {
                                    val downloadInfo = DownloadManager.getDownloadInfo(gid)
                                    val canExport = downloadInfo?.state == DownloadInfo.STATE_FINISH
                                    if (!canExport) {
                                        awaitConfirmationOrCancel(
                                            showCancelButton = false,
                                            text = { Text(text = stringResource(id = R.string.download_gallery_first)) },
                                        )
                                    } else {
                                        val info = downloadInfo.galleryInfo
                                        val uri = awaitActivityResult(
                                            CreateDocument("application/vnd.comicbook+zip"),
                                            EhUtils.getSuitableTitle(info) + ".cbz",
                                        )
                                        val dirname = downloadInfo.dirname
                                        if (uri != null && dirname != null) {
                                            val file = uri.toOkioPath()
                                            val msg = runCatching {
                                                bgWork {
                                                    withIOContext {
                                                        SpiderDen(info, dirname).exportAsCbz(file)
                                                    }
                                                }
                                                exportSuccess
                                            }.getOrElse {
                                                logcat(it)
                                                exportFailed
                                            }
                                            snackbar(message = msg)
                                        }
                                    }
                                }
                            },
                            icon = {},
                            label = exportArchive,
                        )
                    }
                },
            )
        },
    ) {
        val gi = galleryInfo
        if (gi != null) {
            if (args is TokenArgs && args.page != 0) {
                val from = stringResource(id = R.string.read_from, args.page + 1)
                val read = stringResource(id = R.string.read)
                launchInVM {
                    val result = snackbar(from, read, true)
                    if (result == SnackbarResult.ActionPerformed) {
                        navToReader(gi.findBaseInfo(), args.page)
                    }
                }
            }
            GalleryDetailContent(
                galleryInfo = gi,
                contentPadding = it,
                getDetailError = getDetailError,
                onRetry = { getDetailError = "" },
                voteTag = voteTag,
                scrollBehavior = scrollBehavior,
                modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            )
        } else if (getDetailError.isNotBlank()) {
            GalleryDetailErrorTip(error = getDetailError, onClick = { getDetailError = "" })
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularWavyProgressIndicator()
            }
        }
    }
}

@Composable
private fun FullTitleRow(label: String, text: String, onSearch: (String) -> Unit) {
    val context = LocalContext.current
    var value by remember(text) { mutableStateOf(TextFieldValue(text)) }
    val selection = value.selection
    val selectedText = if (selection.collapsed) "" else value.text.substring(selection.min, selection.max)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { with(context) { addTextToClipboard(text, true) } },
                shapes = IconButtonDefaults.shapes(),
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCopy,
                    contentDescription = stringResource(id = R.string.action_copy),
                )
            }
        }
        BasicTextField(
            value = value,
            onValueChange = { if (it.text == text) value = it },
            readOnly = true,
            textStyle = LocalTextStyle.current.copy(color = LocalContentColor.current),
            cursorBrush = SolidColor(Color.Transparent),
            modifier = Modifier.fillMaxWidth(),
        )
        if (selectedText.isNotBlank()) {
            Row {
                TextButton(
                    onClick = {
                        with(context) { addTextToClipboard(selectedText, true) }
                        value = value.copy(selection = TextRange(selection.max))
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(id = R.string.copy_selection))
                }
                TextButton(
                    onClick = { onSearch(selectedText.trim()) },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(id = R.string.search_selection))
                }
            }
        }
    }
}
