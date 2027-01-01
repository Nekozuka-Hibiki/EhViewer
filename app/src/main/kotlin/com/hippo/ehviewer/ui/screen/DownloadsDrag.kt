package com.hippo.ehviewer.ui.screen

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.positionChange
import com.ehviewer.core.database.model.DownloadInfo
import com.hippo.ehviewer.download.DownloadMove
import sh.calvin.reorderable.DragGestureDetector

internal class GalleryDrag(val gid: Long, val origin: Int, source: List<DownloadInfo>) {
    val rows = mutableStateListOf<DownloadInfo>().apply { addAll(source) }
    var move: DownloadMove? = null
}

internal fun galleryDragDetector(onCancel: () -> Unit) = DragGestureDetector { onStart, onEnd, onStop, onMove ->
    awaitEachGesture {
        val down = awaitFirstDown()
        // Reserve presses on the handle so the card's long-press selection stays independent.
        down.consume()
        var overSlop = 0f
        val start = awaitVerticalTouchSlopOrCancellation(down.id) { change, excess ->
            change.consume()
            overSlop = excess
        } ?: return@awaitEachGesture

        onStart(start.position)
        onMove(start, Offset(0f, overSlop))
        if (verticalDrag(start.id) { onMove(it, Offset(0f, it.positionChange().y)) }) {
            onEnd()
        } else {
            onCancel()
            onStop()
        }
    }
}
