package com.hippo.ehviewer.ui.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ehviewer.core.database.model.DownloadInfo
import com.ehviewer.core.i18n.R
import com.ehviewer.core.model.BaseGalleryInfo
import com.hippo.ehviewer.download.DownloadManager
import com.hippo.ehviewer.local.LocalLibrary

internal data class SwitchGalleryHint(
    val next: Boolean,
    val title: String?,
    val pageIndex: Int,
)

internal data class AdjacentGalleryTarget(val title: String, val args: ReaderScreenArgs)

internal fun <T> adjacentAfter(items: List<T>, next: Boolean, match: (T) -> Boolean): T? {
    val index = items.indexOfFirst(match)
    if (index == -1) return null
    return items.getOrNull(index + if (next) 1 else -1)
}

internal fun ReaderScreenArgs.isSameGalleryTarget(other: ReaderScreenArgs): Boolean = when (this) {
    is ReaderScreenArgs.Gallery -> other is ReaderScreenArgs.Gallery && info.gid == other.info.gid
    is ReaderScreenArgs.Local -> other is ReaderScreenArgs.Local && id == other.id
    is ReaderScreenArgs.Archive -> other is ReaderScreenArgs.Archive && path == other.path
}

/**
 * Ordered favorites snapshot captured when tapping an item in favorites (not local downloads only).
 * Consumed once when the reader opens for that exact gallery so other entry points never mix lists.
 */
private val favoriteContextLock = Any()
private var pendingFavoriteContext: Pair<Long, List<BaseGalleryInfo>>? = null

internal fun recordFavoriteGalleryContext(clickedGid: Long, items: List<BaseGalleryInfo>) {
    synchronized(favoriteContextLock) {
        pendingFavoriteContext = clickedGid to items
    }
}

internal fun consumeFavoriteReaderContext(initialArgs: ReaderScreenArgs): List<BaseGalleryInfo>? = synchronized(favoriteContextLock) {
    val current = pendingFavoriteContext ?: return null
    val args = initialArgs as? ReaderScreenArgs.Gallery ?: return null
    if (current.first != args.info.gid) return null
    pendingFavoriteContext = null
    current.second
}

internal fun findSessionAdjacent(candidates: List<BaseGalleryInfo>, currentGid: Long, next: Boolean): BaseGalleryInfo? =
    adjacentAfter(candidates, next) { it.gid == currentGid }

/**
 * Adjacent gallery follows the session list when opened from favorites, otherwise the download list order
 * (across labels) or the local library item order.
 */
internal fun findAdjacentGalleryTarget(
    current: ReaderScreenArgs,
    next: Boolean,
    sessionCandidates: List<BaseGalleryInfo>? = null,
): AdjacentGalleryTarget? {
    if (sessionCandidates != null && current is ReaderScreenArgs.Gallery) {
        val item = findSessionAdjacent(sessionCandidates, current.info.gid, next) ?: return null
        return AdjacentGalleryTarget(item.title.orEmpty(), ReaderScreenArgs.Gallery(item, page = -1))
    }
    return when (current) {
        is ReaderScreenArgs.Gallery -> {
            val downloads = DownloadManager.downloadInfoList.filter { it.state == DownloadInfo.STATE_FINISH && !it.archiving }
            val item = adjacentAfter(downloads, next) { it.gid == current.info.gid } ?: return null
            AdjacentGalleryTarget(item.galleryInfo.title.orEmpty(), ReaderScreenArgs.Gallery(item.galleryInfo, page = -1))
        }
        is ReaderScreenArgs.Local -> {
            val hiddenIds = LocalLibrary.hidden.value.mapTo(HashSet()) { it.id }
            val items = LocalLibrary.items.value.filter { it.id !in hiddenIds && it.pages > 0 }
            val item = adjacentAfter(items, next) { it.id == current.id } ?: return null
            val root = LocalLibrary.rootPath() ?: return null
            val path = (root / item.relPath).toString()
            AdjacentGalleryTarget(
                title = item.title,
                args = ReaderScreenArgs.Local(
                    path = path,
                    title = item.title,
                    isDirectory = item.isDirectory,
                    startPage = item.progressPage,
                    id = item.id,
                ),
            )
        }
        is ReaderScreenArgs.Archive -> null
    }
}

@Composable
internal fun SwitchGalleryHintCard(hint: SwitchGalleryHint, onSwitch: () -> Unit, modifier: Modifier = Modifier) {
    val actionText = when {
        hint.title == null && hint.next -> stringResource(R.string.switch_gallery_no_next)
        hint.title == null -> stringResource(R.string.switch_gallery_no_prev)
        hint.next -> stringResource(R.string.switch_gallery_last_page)
        else -> stringResource(R.string.switch_gallery_first_page)
    }
    Surface(
        onClick = onSwitch,
        enabled = hint.title != null,
        modifier = modifier.sizeIn(maxWidth = 420.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(text = actionText, style = MaterialTheme.typography.labelLarge)
            if (hint.title != null) {
                Text(
                    text = hint.title,
                    modifier = Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
