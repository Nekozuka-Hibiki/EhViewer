package com.hippo.ehviewer.ui.reader

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toAndroidRectF
import androidx.compose.ui.util.fastRoundToInt
import com.hippo.ehviewer.image.DetailPatchLayer

class BitmapPainter(
    private val bitmap: Bitmap,
    override val intrinsicSize: Size,
    private val detailLayer: DetailPatchLayer? = null,
    private val graphicsScale: () -> Float = { 1f },
    private val visibleContentRect: ((Size) -> Rect)? = null,
) : Painter() {
    private val srcRect = intrinsicSize.toRect().toAndroidRectF()
    private val dstRect = RectF()
    private val patchDst = RectF()
    private val matrix = Matrix()

    // Use the overload that takes a `Matrix` to bypass the 100 MB size limit
    override fun DrawScope.onDraw() {
        val layer = detailLayer
        layer?.revision?.intValue
        drawIntoCanvas { canvas ->
            dstRect.right = size.width.fastRoundToInt().toFloat()
            dstRect.bottom = size.height.fastRoundToInt().toFloat()
            matrix.setRectToRect(srcRect, dstRect, Matrix.ScaleToFit.FILL)
            canvas.nativeCanvas.drawBitmap(bitmap, matrix, paint)

            if (layer != null) {
                val drawW = dstRect.right
                val drawH = dstRect.bottom
                val zoom = graphicsScale().let { if (it.isFinite() && it > 0f) it else 1f }
                when {
                    zoom >= DETAIL_ENTER_ZOOM && drawW > 0f && drawH > 0f -> {
                        val originalW = layer.originalWidth.toFloat()
                        val originalH = layer.originalHeight.toFloat()
                        val painterBounds = Rect(0f, 0f, size.width, size.height)
                        val visible = (visibleContentRect?.invoke(size) ?: painterBounds).intersect(painterBounds)
                        if (visible.width > 0f && visible.height > 0f) {
                            val effectiveScale = (drawW / originalW) * zoom
                            layer.requestVisible(
                                srcLeft = visible.left * (originalW / drawW),
                                srcTop = visible.top * (originalH / drawH),
                                srcRight = visible.right * (originalW / drawW),
                                srcBottom = visible.bottom * (originalH / drawH),
                                effectiveScale = effectiveScale,
                            )
                        }
                        for (patch in layer.snapshot()) {
                            patchDst.set(
                                patch.left * drawW / originalW,
                                patch.top * drawH / originalH,
                                patch.right * drawW / originalW,
                                patch.bottom * drawH / originalH,
                            )
                            canvas.nativeCanvas.drawBitmap(patch.bitmap, null, patchDst, patchPaint)
                        }
                    }
                    zoom < DETAIL_EXIT_ZOOM -> layer.clearPatches()
                }
            }
        }
    }
}

private const val DETAIL_ENTER_ZOOM = 1.8f
private const val DETAIL_EXIT_ZOOM = 1.2f

private val paint = Paint().apply {
    isAntiAlias = true
    isFilterBitmap = true
    isDither = true
}

private val patchPaint = Paint().apply {
    isFilterBitmap = true
    isDither = true
}
