/*
 * Copyright 2022 Tarsin Norbin
 *
 * This file is part of EhViewer
 *
 * EhViewer is free software: you can redistribute it and/or
 * modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * EhViewer is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with EhViewer.
 * If not, see <https://www.gnu.org/licenses/>.
 */
package com.hippo.ehviewer.ui.reader

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import com.hippo.ehviewer.image.RegionImage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Draws a [RegionImage] by decoding only tiles intersecting the visible viewport
 * at the current display density (including user zoom from [graphicsScale]).
 * A small full-image preview stays underneath as a placeholder while higher
 * resolution tiles decode asynchronously, avoiding blank frames when zooming
 * across sample-size tiers.
 */
class TiledPainter(
    private val region: RegionImage,
    private val graphicsScale: () -> Float = { 1f },
    private val visibleContentRect: ((Size) -> Rect)? = null,
) : Painter() {
    override val intrinsicSize = Size(region.width.toFloat(), region.height.toFloat())

    private val revision = mutableIntStateOf(0)
    private val revisionSeq = AtomicInteger(0)
    private val inFlight = ConcurrentHashMap.newKeySet<Long>()
    private val failedTiles = ConcurrentHashMap.newKeySet<Long>()
    private val missing = ArrayList<Pair<Int, Int>>()

    @Volatile
    private var preview: Bitmap? = null

    @Volatile
    private var previewSampleSize = 0

    @Volatile
    private var failedPreviewSample = 0
    private val previewDst = RectF()
    private val tileDst = RectF()
    private val tiledPaint = Paint().apply {
        // No anti-aliasing on tile edges: overlapping neighbor tiles already cover
        // fractional boundaries, and AA would draw semi-transparent seam lines.
        isAntiAlias = false
        isFilterBitmap = true
        isDither = true
    }

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        tiledPaint.colorFilter = colorFilter?.asAndroidColorFilter()
        return true
    }

    private suspend fun invalidate() {
        val next = revisionSeq.incrementAndGet()
        withContext(Dispatchers.Main.immediate) {
            revision.intValue = next
        }
    }

    override fun DrawScope.onDraw() {
        // Subscribe to tile-decode completion so Compose invalidates this draw pass.
        revision.intValue
        val baseScale = if (region.width > 0) size.width / region.width else 1f
        if (baseScale <= 0f) return

        // Low-resolution full-image preview stays visible under every sample-size tier.
        val targetPreviewSample = previewSampleSize()
        if ((preview == null || previewSampleSize != targetPreviewSample) &&
            failedPreviewSample != targetPreviewSample &&
            inFlight.add(PREVIEW_KEY)
        ) {
            region.scope.launch {
                try {
                    val decoded = region.preview(targetPreviewSample)
                    if (decoded != null) {
                        preview = decoded
                        previewSampleSize = targetPreviewSample
                        invalidate()
                    } else {
                        failedPreviewSample = targetPreviewSample
                    }
                } finally {
                    inFlight.remove(PREVIEW_KEY)
                }
            }
        }
        preview?.let { bmp ->
            previewDst.right = size.width
            previewDst.bottom = size.height
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawBitmap(bmp, null, previewDst, tiledPaint)
            }
        }

        val painterBounds = Rect(0f, 0f, size.width, size.height)
        val visible = (visibleContentRect?.invoke(size) ?: painterBounds).intersect(painterBounds)
        // Layout coordinates not ready yet (or page panned offscreen): preview only.
        if (visible.width <= 0f || visible.height <= 0f) return

        val zoomFactor = graphicsScale().let { if (it.isFinite() && it > 0f) it else 1f }
        val sampleSize = RegionImage.sampleSizeFor(baseScale * zoomFactor)

        val sourcePerPainter = region.width / size.width
        val srcLeft = visible.left * sourcePerPainter
        val srcTop = visible.top * sourcePerPainter
        val srcRight = visible.right * sourcePerPainter
        val srcBottom = visible.bottom * sourcePerPainter
        val txRange = RegionImage.tileIndexRange(srcLeft, srcRight, region.width)
        val tyRange = RegionImage.tileIndexRange(srcTop, srcBottom, region.height)
        if (txRange.isEmpty() || tyRange.isEmpty()) return

        missing.clear()
        for (ty in tyRange) {
            for (tx in txRange) {
                val bmp = region.cachedTile(tx, ty, sampleSize)
                if (bmp != null) {
                    drawTile(bmp, tx, ty, sampleSize, baseScale)
                } else {
                    missing.add(tx to ty)
                }
            }
        }

        if (missing.isNotEmpty()) {
            // Decode tiles closest to the screen center first.
            val centerTx = (txRange.first + txRange.last) * 0.5f
            val centerTy = (tyRange.first + tyRange.last) * 0.5f
            missing.sortBy { (tx, ty) ->
                val dx = tx - centerTx
                val dy = ty - centerTy
                dx * dx + dy * dy
            }
            for ((tx, ty) in missing) {
                val key = RegionImage.tileKey(tx, ty, sampleSize)
                if (key !in failedTiles && inFlight.add(key)) {
                    region.scope.launch {
                        try {
                            if (region.tile(tx, ty, sampleSize) != null) {
                                invalidate()
                            } else {
                                failedTiles.add(key)
                            }
                        } finally {
                            inFlight.remove(key)
                        }
                    }
                }
            }
        }
    }

    private fun DrawScope.drawTile(bmp: Bitmap, tx: Int, ty: Int, sampleSize: Int, contentScale: Float) {
        val b = RegionImage.tileBounds(tx, ty, sampleSize, region.width, region.height)
        tileDst.set(
            b.left * contentScale,
            b.top * contentScale,
            b.right * contentScale,
            b.bottom * contentScale,
        )
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawBitmap(bmp, null, tileDst, tiledPaint)
        }
    }

    private fun previewSampleSize(): Int {
        // Keep the preview bitmap's long edge around 1024 px at most.
        val longest = maxOf(region.width, region.height).toFloat()
        val power = highestPowerOfTwo(floor(longest / 1024f).toInt().coerceAtLeast(1))
        return power
    }

    private fun highestPowerOfTwo(value: Int): Int = if (value <= 1) {
        1
    } else {
        1 shl (31 - Integer.numberOfLeadingZeros(value))
    }
}

private const val PREVIEW_KEY = -1L
