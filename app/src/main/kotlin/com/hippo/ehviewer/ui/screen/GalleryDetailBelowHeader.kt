package com.hippo.ehviewer.ui.screen

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import arrow.fx.coroutines.parZip
import com.ehviewer.core.database.model.Filter
import com.ehviewer.core.database.model.FilterMode
import com.ehviewer.core.domain.extractSimilarTitleKeyword
import com.ehviewer.core.i18n.R
import com.ehviewer.core.model.GalleryComment
import com.ehviewer.core.model.GalleryDetail
import com.ehviewer.core.model.GalleryInfo.Companion.NOT_FAVORITED
import com.ehviewer.core.model.GalleryTagGroup
import com.ehviewer.core.model.TagNamespace
import com.ehviewer.core.model.VoteStatus
import com.ehviewer.core.ui.component.CrystalCard
import com.ehviewer.core.ui.component.FilledTertiaryIconButton
import com.ehviewer.core.ui.component.FilledTertiaryIconToggleButton
import com.ehviewer.core.ui.component.GalleryDetailRating
import com.ehviewer.core.ui.component.GalleryRatingBar
import com.ehviewer.core.ui.icons.EhIcons
import com.ehviewer.core.ui.icons.filled.Magnet
import com.ehviewer.core.util.launchIO
import com.ehviewer.core.util.logcat
import com.ehviewer.core.util.withUIContext
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhFilter.remember
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.EhUtils
import com.hippo.ehviewer.client.data.ListUrlBuilder
import com.hippo.ehviewer.client.exception.EhException
import com.hippo.ehviewer.client.exception.NoHathClientException
import com.hippo.ehviewer.client.parser.ArchiveParser
import com.hippo.ehviewer.client.parser.TorrentResult
import com.hippo.ehviewer.collectAsState
import com.hippo.ehviewer.ui.destinations.GalleryCommentsScreenDestination
import com.hippo.ehviewer.ui.getFavoriteIcon
import com.hippo.ehviewer.ui.jumpToReaderByPage
import com.hippo.ehviewer.ui.main.ArchiveDownload
import com.hippo.ehviewer.ui.main.ArchiveList
import com.hippo.ehviewer.ui.main.GalleryCommentCard
import com.hippo.ehviewer.ui.main.GalleryTags
import com.hippo.ehviewer.ui.main.TorrentList
import com.hippo.ehviewer.ui.modifyFavorites
import com.hippo.ehviewer.ui.openBrowser
import com.hippo.ehviewer.ui.tools.DialogState
import com.hippo.ehviewer.ui.tools.awaitConfirmationOrCancel
import com.hippo.ehviewer.ui.tools.awaitResult
import com.hippo.ehviewer.ui.tools.awaitSelectAction
import com.hippo.ehviewer.ui.tools.awaitSelectItem
import com.hippo.ehviewer.ui.tools.showNoButton
import com.hippo.ehviewer.util.FavouriteStatusRouter
import com.hippo.ehviewer.util.addTextToClipboard
import com.hippo.ehviewer.util.bgWork
import com.hippo.ehviewer.util.displayString
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import io.ktor.http.encodeURLParameter
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import moe.tarsin.coroutines.runSuspendCatching
import moe.tarsin.coroutines.runSwallowingWithUI
import moe.tarsin.navigate
import moe.tarsin.snackbar
import moe.tarsin.string

@Composable
context(ctx: Context, _: CoroutineScope, _: DestinationsNavigator, _: DialogState, _: SnackbarHostState)
fun BelowHeader(galleryDetail: GalleryDetail, voteTag: VoteTag, onJumpClick: () -> Unit) {
    @Composable
    fun EhIconButton(
        icon: ImageVector,
        text: String,
        onClick: () -> Unit,
    ) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTertiaryIconButton(onClick = onClick) {
            Icon(
                imageVector = icon,
                contentDescription = text,
            )
        }
        Text(text = text)
    }

    @Composable
    fun GalleryDetailComment(commentsList: List<GalleryComment>) {
        val maxShowCount = 2
        val commentText = when {
            commentsList.isEmpty() -> stringResource(R.string.no_comments)
            commentsList.size <= maxShowCount -> stringResource(R.string.no_more_comments)
            else -> stringResource(R.string.more_comment)
        }
        fun navigateToCommentScreen() {
            navigate(GalleryCommentsScreenDestination(galleryDetail.gid))
        }
        CrystalCard {
            commentsList.take(maxShowCount).forEach { item ->
                GalleryCommentCard(
                    modifier = Modifier.padding(vertical = 4.dp),
                    comment = item,
                    onCardClick = ::navigateToCommentScreen,
                    onUserClick = ::navigateToCommentScreen,
                    onUrlClick = {
                        if (it.startsWith("#c")) {
                            navigateToCommentScreen()
                        } else {
                            if (!jumpToReaderByPage(it, galleryDetail)) if (!navWithUrl(it)) openBrowser(it)
                        }
                    },
                    maxLines = 5,
                    ellipsis = true,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = dimensionResource(id = com.hippo.ehviewer.R.dimen.strip_item_padding_v))
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = ::navigateToCommentScreen),
                contentAlignment = Alignment.Center,
            ) {
                Text(commentText)
            }
        }
    }
    suspend fun showNewerVersionDialog() {
        val items = galleryDetail.newerVersions.map {
            string(R.string.newer_version_title, it.title, it.posted)
        }
        val selected = awaitSelectItem(items)
        val info = galleryDetail.newerVersions[selected]
        withUIContext {
            // Can't use GalleryInfoArgs as thumbKey is null
            navigate(info.gid asDstWith info.token)
        }
    }
    val keylineMargin = dimensionResource(com.hippo.ehviewer.R.dimen.keyline_margin)
    Spacer(modifier = Modifier.size(keylineMargin))
    if (galleryDetail.newerVersions.isNotEmpty()) {
        Box(contentAlignment = Alignment.Center) {
            CrystalCard(
                onClick = { launchIO { showNewerVersionDialog() } },
                modifier = Modifier.fillMaxWidth().height(32.dp),
            ) {
            }
            Text(text = stringResource(id = R.string.newer_version_available))
        }
        Spacer(modifier = Modifier.size(keylineMargin))
    }
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
    ) {
        val favSlot by FavouriteStatusRouter.collectAsState(galleryDetail) { it }
        val favButtonText = if (favSlot != NOT_FAVORITED) {
            galleryDetail.favoriteName ?: stringResource(id = R.string.local_favorites)
        } else {
            stringResource(id = R.string.not_favorited)
        }
        val favoritesLock = remember { MutatorMutex() }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val removeSucceed = stringResource(R.string.remove_from_favorite_success)
            val addSucceed = stringResource(R.string.add_to_favorite_success)
            val addFailed = stringResource(R.string.add_to_favorite_failure)
            FilledTertiaryIconToggleButton(
                checked = favSlot != NOT_FAVORITED,
                onCheckedChange = {
                    launchIO {
                        favoritesLock.mutate {
                            runSuspendCatching {
                                modifyFavorites(galleryDetail)
                            }.onSuccess { add ->
                                if (add) {
                                    snackbar(addSucceed)
                                } else {
                                    snackbar(removeSucceed)
                                }
                            }.onFailure {
                                // TODO: We don't know if it's add or remove
                                snackbar(addFailed)
                            }
                        }
                    }
                },
            ) {
                Icon(
                    imageVector = getFavoriteIcon(favSlot != NOT_FAVORITED),
                    contentDescription = favButtonText,
                )
            }
            Text(text = favButtonText)
        }
        EhIconButton(
            icon = Icons.Default.Search,
            text = stringResource(id = R.string.similar_gallery),
            onClick = {
                val keyword = extractSimilarTitleKeyword(EhUtils.getSuitableTitle(galleryDetail))
                val artistTag = galleryDetail.tagGroups.artistTag()
                if (null != keyword) {
                    navigate(
                        ListUrlBuilder(
                            mode = ListUrlBuilder.MODE_NORMAL,
                            keyword = "title:\"$keyword\"",
                        ).asDst(),
                    )
                } else if (artistTag != null) {
                    navigate(
                        ListUrlBuilder(
                            mode = ListUrlBuilder.MODE_TAG,
                            keyword = artistTag,
                        ).asDst(),
                    )
                } else {
                    val uploader = galleryDetail.uploader
                    if (!uploader.isNullOrBlank()) {
                        navigate(
                            ListUrlBuilder(
                                mode = ListUrlBuilder.MODE_UPLOADER,
                                keyword = uploader,
                            ).asDst(),
                        )
                    }
                }
            },
        )
        val signInFirst = stringResource(R.string.sign_in_first)
        val noArchive = stringResource(R.string.no_archives)
        val downloadStarted = stringResource(R.string.download_archive_started)
        val downloadFailed = stringResource(R.string.download_archive_failure)
        var cachedArchive by remember(galleryDetail) { mutableStateOf<ArchiveParser.Result?>(null) }
        fun showArchiveDialog() {
            launchIO {
                if (galleryDetail.apiUid < 0) {
                    snackbar(signInFirst)
                } else {
                    runSuspendCatching {
                        val (archiveList, funds) = cachedArchive ?: bgWork {
                            EhEngine.getArchiveList(galleryDetail.gid, galleryDetail.token)
                        }.also { cachedArchive = it }
                        if (archiveList.isEmpty()) {
                            snackbar(noArchive)
                        } else {
                            val selected = showNoButton {
                                ArchiveList(
                                    funds = funds,
                                    items = archiveList,
                                    gid = galleryDetail.gid,
                                    token = galleryDetail.token,
                                    onOfficialClick = { resume(ArchiveDownload.Official(it)) },
                                    onBotDownload = { resume(ArchiveDownload.Bot(it)) },
                                )
                            }
                            when (selected) {
                                is ArchiveDownload.Official -> EhUtils.downloadArchive(galleryDetail, selected.archive)
                                is ArchiveDownload.Bot -> EhUtils.downloadArchiveUrl(galleryDetail, selected.url)
                            }
                            snackbar(downloadStarted)
                        }
                    }.onFailure {
                        when (it) {
                            is NoHathClientException -> snackbar(it.message ?: it.displayString())
                            is EhException -> snackbar(it.displayString())
                            else -> {
                                logcat(it)
                                snackbar(downloadFailed)
                            }
                        }
                    }
                }
            }
        }
        EhIconButton(
            icon = Icons.Default.FolderZip,
            text = stringResource(id = R.string.archive),
            onClick = ::showArchiveDialog,
        )
        val torrentText = stringResource(R.string.torrent_count, galleryDetail.torrentCount)
        val noTorrents = stringResource(R.string.no_torrents)
        var cachedTorrent by remember(galleryDetail) { mutableStateOf<Pair<TorrentResult, String?>?>(null) }
        suspend fun showTorrentDialog() {
            val (torrentList, key) = cachedTorrent ?: bgWork {
                parZip(
                    { EhEngine.getTorrentList(galleryDetail.gid, galleryDetail.token) },
                    { EhEngine.getTorrentKey() },
                    { list, k -> list to k },
                )
            }.also { cachedTorrent = it }
            if (torrentList.isEmpty()) {
                snackbar(noTorrents)
            } else {
                val selected = showNoButton(false) {
                    TorrentList(
                        items = torrentList,
                        onItemClick = { resume(it) },
                    )
                }
                val hash = selected.url.dropLast(8).takeLast(40)
                val name = selected.name.encodeURLParameter()
                val tracker = EhUrl.getTrackerUrl(galleryDetail.gid, key).encodeURLParameter()
                val link = "magnet:?xt=urn:btih:$hash&dn=$name&tr=$tracker"
                val intent = Intent(Intent.ACTION_VIEW, link.toUri())
                try {
                    ctx.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    withUIContext { addTextToClipboard(link, true) }
                }
            }
        }
        EhIconButton(
            icon = EhIcons.Default.Magnet,
            text = torrentText,
            onClick = {
                launchIO {
                    when {
                        galleryDetail.torrentCount <= 0 -> snackbar(noTorrents)
                        else -> runSwallowingWithUI { showTorrentDialog() }
                    }
                }
            },
        )
        EhIconButton(
            icon = Icons.Default.ArrowForward,
            text = stringResource(id = R.string.jump_short),
            onClick = onJumpClick,
        )
    }
    Spacer(modifier = Modifier.size(keylineMargin))
    fun getAllRatingText(rating: Float, ratingCount: Int): String = string(
        R.string.rating_text,
        string(getRatingText(rating)),
        rating,
        ratingCount,
    )
    var ratingText by rememberSaveable {
        mutableStateOf(getAllRatingText(galleryDetail.rating, galleryDetail.ratingCount))
    }
    val rateSucceed = stringResource(R.string.rate_successfully)
    val rateFailed = stringResource(R.string.rate_failed)
    val signInFirst = stringResource(R.string.sign_in_first)
    fun showRateDialog() {
        launchIO {
            if (galleryDetail.apiUid < 0) {
                snackbar(signInFirst)
                return@launchIO
            }
            val pendingRating = awaitResult(galleryDetail.rating.coerceAtLeast(.5f), title = R.string.rate) {
                Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    var text by remember { mutableIntStateOf(getRatingText(expectedValue)) }
                    Text(text = stringResource(id = text), style = MaterialTheme.typography.bodyLarge)
                    Spacer(modifier = Modifier.size(keylineMargin))
                    GalleryRatingBar(
                        rating = expectedValue,
                        onRatingChange = {
                            expectedValue = it.coerceAtLeast(.5f)
                            text = getRatingText(expectedValue)
                        },
                    )
                }
            }
            galleryDetail.runSuspendCatching {
                EhEngine.rateGallery(apiUid, apiKey, gid, token, pendingRating)
            }.onSuccess { result ->
                galleryDetail.apply {
                    rating = result.rating
                    ratingCount = result.ratingCount
                }
                ratingText = getAllRatingText(result.rating, result.ratingCount)
                snackbar(rateSucceed)
            }.onFailure {
                logcat(it)
                snackbar(rateFailed)
            }
        }
    }
    CrystalCard(onClick = ::showRateDialog) {
        Column(
            modifier = Modifier.padding(8.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            GalleryDetailRating(rating = galleryDetail.rating)
            Spacer(modifier = Modifier.size(keylineMargin))
            Text(text = ratingText)
        }
    }
    Spacer(modifier = Modifier.size(keylineMargin))
    val tags = galleryDetail.tagGroups
    if (tags.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = stringResource(id = R.string.no_tags))
        }
    } else {
        val copy = stringResource(android.R.string.copy)
        val copyTrans = stringResource(R.string.copy_trans)
        val showDefine = stringResource(R.string.show_definition)
        val addFilter = stringResource(R.string.add_filter)
        val filterAdded = stringResource(R.string.filter_added)
        val upTag = stringResource(R.string.tag_vote_up)
        val downTag = stringResource(R.string.tag_vote_down)
        val withDraw = stringResource(R.string.tag_vote_withdraw)
        fun search(tag: String) = navigate(ListUrlBuilder(mode = ListUrlBuilder.MODE_TAG, keyword = tag).asDst())
        GalleryTags(
            tagGroups = tags,
            onTagClick = ::search,
            onTagLongClick = { tag, translation, vote ->
                val rawValue = tag.substringAfter(':')
                launchIO {
                    awaitSelectAction {
                        onSelect(ctx.getString(R.string.search_bar_hint, tag)) {
                            withUIContext { search(tag) }
                        }
                        onSelect(copy) {
                            withUIContext { addTextToClipboard(tag) }
                        }
                        if (rawValue != translation) {
                            onSelect(copyTrans) {
                                withUIContext { addTextToClipboard(translation) }
                            }
                        }
                        onSelect(showDefine) {
                            withUIContext { openBrowser(EhUrl.getTagDefinitionUrl(rawValue)) }
                        }
                        onSelect(addFilter) {
                            awaitConfirmationOrCancel { Text(text = stringResource(R.string.filter_the_tag, tag)) }
                            Filter(FilterMode.TAG, tag).remember()
                            snackbar(filterAdded)
                        }
                        if (galleryDetail.apiUid >= 0) {
                            when (vote) {
                                VoteStatus.None -> {
                                    onSelect(upTag) { galleryDetail.voteTag(tag, 1) }
                                    onSelect(downTag) { galleryDetail.voteTag(tag, -1) }
                                }
                                VoteStatus.Up -> onSelect(withDraw) { galleryDetail.voteTag(tag, -1) }
                                VoteStatus.Down -> onSelect(withDraw) { galleryDetail.voteTag(tag, 1) }
                            }
                        }
                    }()
                }
            },
        )
    }
    Spacer(modifier = Modifier.size(keylineMargin))
    if (Settings.showComments.value) {
        GalleryDetailComment(galleryDetail.comments.comments)
    } else {
        // Keep a compact entry to the comment screen when inline comments are hidden.
        CrystalCard(
            onClick = { navigate(GalleryCommentsScreenDestination(galleryDetail.gid)) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = stringResource(R.string.gallery_comments))
                Icon(imageVector = Icons.Default.ArrowForward, contentDescription = null)
            }
        }
    }
    Spacer(modifier = Modifier.size(dimensionResource(id = com.hippo.ehviewer.R.dimen.strip_item_padding_v)))
}

@StringRes
private fun getRatingText(rating: Float): Int = when ((rating * 2).roundToInt()) {
    1 -> R.string.rating1
    2 -> R.string.rating2
    3 -> R.string.rating3
    4 -> R.string.rating4
    5 -> R.string.rating5
    6 -> R.string.rating6
    7 -> R.string.rating7
    8 -> R.string.rating8
    9 -> R.string.rating9
    10 -> R.string.rating10
    else -> R.string.rating_none
}

private fun List<GalleryTagGroup>.artistTag() = find { (ns, _) -> ns == TagNamespace.Artist || ns == TagNamespace.Cosplayer }
    ?.let { (ns, tags) -> tags.firstOrNull()?.let { "${ns.value}:${it.text}" } }
