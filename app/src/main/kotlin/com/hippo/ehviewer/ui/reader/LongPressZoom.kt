package com.hippo.ehviewer.ui.reader

import androidx.compose.animation.core.SnapSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import com.hippo.ehviewer.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.ZoomableState

@Composable
fun rememberLongPressZoom(
    scope: CoroutineScope,
    zoomableState: ZoomableState,
): LongPressZoomState {
    return remember(scope, zoomableState) { LongPressZoomState(scope, zoomableState) }
}

/**
 * Long press temporarily zooms the current page in around the finger (like Venera).
 * While held, dragging pans the zoomed image. Releasing only restores the zoom and
 * NEVER opens the page menu. The page menu is only opened directly on long press when
 * zoom is disabled or the image is already pinch-zoomed, or from the top-bar action icon.
 */
@Stable
class LongPressZoomState internal constructor(
    private val scope: CoroutineScope,
    private val zoomableState: ZoomableState,
) {
    internal var active = false
        private set
    private var pointerId: PointerId? = null
    private var zoomJob: Job? = null

    fun handleLongPress(centroid: Offset, onMenu: () -> Unit) {
        if (!Settings.longPressToZoom.value || (zoomableState.zoomFraction ?: 0f) > 0.01f) {
            onMenu()
            return
        }
        val focal = if (Settings.longPressZoomPosition.value == 1) Offset.Unspecified else centroid
        active = true
        pointerId = null
        zoomJob?.cancel()
        zoomJob = scope.launch {
            zoomableState.zoomTo(zoomFactor = LONG_PRESS_ZOOM_FACTOR, centroid = focal)
        }
    }

    internal fun onPointerEvent(event: PointerEvent) {
        val pressed = event.changes.firstOrNull { it.pressed }
        if (!active) {
            // Track the current finger while inactive so a release without any move
            // events still ends the session.
            if (pressed != null) {
                if (pointerId == null) pointerId = pressed.id
            } else if (event.changes.isNotEmpty()) {
                pointerId = null
            }
            return
        }
        val change = (if (pointerId != null) event.changes.firstOrNull { it.id == pointerId } else null)
            ?: pressed
            ?: event.changes.firstOrNull()
        if (change == null) {
            finish()
            return
        }
        pointerId = change.id
        if (!change.pressed) {
            finish()
            return
        }
        val delta = change.positionChange()
        if (delta != Offset.Zero) {
            // Consume on the Initial pass so telephoto's own pan gesture does not run
            // alongside our programmatic pan.
            change.consume()
            scope.launch {
                zoomableState.panBy(offset = delta, animationSpec = SnapSpec())
            }
        }
    }

    private fun finish() {
        active = false
        pointerId = null
        zoomJob?.cancel()
        zoomJob = scope.launch {
            zoomableState.resetZoom()
        }
    }

    private companion object {
        const val LONG_PRESS_ZOOM_FACTOR = 1.75f
    }
}

fun Modifier.longPressZoomObserver(state: LongPressZoomState): Modifier = pointerInput(state) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            state.onPointerEvent(event)
        }
    }
}
