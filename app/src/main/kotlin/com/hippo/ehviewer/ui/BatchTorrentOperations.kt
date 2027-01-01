package com.hippo.ehviewer.ui

import arrow.fx.coroutines.parMap
import com.ehviewer.core.model.BaseGalleryInfo
import com.ehviewer.core.util.withIOContext
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.parser.ParserUtils
import com.hippo.ehviewer.client.parser.Torrent
import moe.tarsin.coroutines.runSuspendCatching

enum class BatchTorrentPickMode(val prefValue: Int) {
    LARGEST_SIZE(0),
    LATEST_TIME(1),
    ;

    companion object {
        fun fromPreference(preference: Int): BatchTorrentPickMode = entries.find { it.prefValue == preference } ?: LARGEST_SIZE
    }
}

data class BatchTorrentResult(
    val gallery: BaseGalleryInfo,
    val magnet: String? = null,
    val error: Throwable? = null,
) {
    val isNoTorrent: Boolean get() = magnet == null && error == null
    val isFailed: Boolean get() = error != null
}

suspend fun collectBatchTorrentMagnets(galleries: Collection<BaseGalleryInfo>): List<BatchTorrentResult> = withIOContext {
    val pickMode = BatchTorrentPickMode.fromPreference(Settings.batchTorrentPickMode.value)
    galleries.parMap(concurrency = 4) { gallery ->
        runSuspendCatching {
            EhEngine.getTorrentList(gallery.gid, gallery.token).pickBatchTorrent(pickMode)?.toCompactMagnetLink()
        }.fold(
            onSuccess = { BatchTorrentResult(gallery, magnet = it) },
            onFailure = { BatchTorrentResult(gallery, error = it) },
        )
    }
}

internal fun List<Torrent>.pickBatchTorrent(pickMode: BatchTorrentPickMode) = when (pickMode) {
    BatchTorrentPickMode.LARGEST_SIZE -> maxByOrNull { it.sizeInBytes() }
    BatchTorrentPickMode.LATEST_TIME -> maxByOrNull { runCatching { ParserUtils.parseDate(it.posted) }.getOrDefault(0L) }
}

private fun Torrent.sizeInBytes(): Double {
    val match = TorrentSizeRegex.find(size) ?: return 0.0
    val value = match.groupValues[1].toDoubleOrNull() ?: return 0.0
    return value * when (match.groupValues[2].first().uppercaseChar()) {
        'K' -> 1024.0
        'M' -> 1024.0 * 1024.0
        'G' -> 1024.0 * 1024.0 * 1024.0
        'T' -> 1024.0 * 1024.0 * 1024.0 * 1024.0
        else -> 1.0
    }
}

private val TorrentSizeRegex = Regex("""(\d+(?:\.\d+)?)\s*([KMGT]?i?B)""", RegexOption.IGNORE_CASE)
