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
package com.hippo.ehviewer.image

import android.graphics.Bitmap
import android.hardware.HardwareBuffer
import androidx.compose.ui.unit.IntSize
import coil3.BitmapImage
import coil3.DrawableImage
import coil3.asImage
import coil3.Image as CoilImage
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.maxBitmapSize
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import com.ehviewer.core.files.toUri
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.coil.AnimatedWebPDrawable
import com.hippo.ehviewer.coil.BitmapImageWithExtraInfo
import com.hippo.ehviewer.coil.detectQrCode
import com.hippo.ehviewer.coil.hardwareThreshold
import com.hippo.ehviewer.coil.maybeCropBorder
import com.hippo.ehviewer.ktbuilder.execute
import com.hippo.ehviewer.ktbuilder.imageRequest
import java.nio.ByteBuffer
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.decrementAndFetch
import kotlin.concurrent.atomics.updateAndFetch
import okio.Path
import splitties.init.appCtx

class Image private constructor(
    image: CoilImage,
    private val src: ImageSource,
    val region: RegionImage? = null,
) {
    val refcnt = AtomicInt(1)

    fun pin() = refcnt.updateAndFetch { if (it != 0) it + 1 else 0 } != 0

    fun unpin() = (refcnt.decrementAndFetch() == 0).also { if (it) recycle() }

    val intrinsicSize = if (region != null) {
        IntSize(region.width, region.height)
    } else {
        with(image) { IntSize(width, height) }
    }
    // PageLoader's cache snapshots size at insertion time, when tiles are not yet
    // decoded. Give region pages a fixed representative weight so they participate
    // in cache eviction instead of counting as 1 byte.
    val allocationSize: Long = if (region != null) REGION_PAGE_CACHE_SIZE else image.size
    val hasQrCode = when (image) {
        is BitmapImageWithExtraInfo -> image.hasQrCode
        else -> false
    }

    var innerImage: CoilImage? = when (image) {
        is BitmapImageWithExtraInfo -> image.image
        else -> image
    }

    private fun recycle() {
        region?.close()
        when (val image = checkNotNull(innerImage) { "Image already recycled" }) {
            is DrawableImage -> {
                (image.drawable as? AnimatedWebPDrawable)?.dispose()
                if (region == null) src.close()
            }
            is BitmapImage -> {
                image.bitmap.recycle()
                if (region != null) src.close()
            }
        }
        innerImage = null
    }

    companion object {
        private const val MAX_DECODE_EDGE = 8192
        private const val REGION_PAGE_CACHE_SIZE = 32L * 1024 * 1024

        /** Bound oversized Coil fallback decodes to the same edge/area budget as normal pages. */
        internal fun computeFallbackDecodeSize(width: Int, height: Int): Pair<Int, Int> {
            val edge = RegionImage.SOURCE_EDGE_LIMIT
            val maxArea = RegionImage.REGION_AREA_LIMIT
            if (width <= 0 || height <= 0) return edge to edge
            val edgeScale = minOf(1.0, edge.toDouble() / maxOf(width, height).toDouble())
            val area = width.toDouble() * height.toDouble()
            val areaScale = if (area > maxArea.toDouble()) kotlin.math.sqrt(maxArea.toDouble() / area) else 1.0
            val scale = minOf(edgeScale, areaScale)
            return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
        }

        private suspend fun decodeCoil(
            src: ImageSource,
            dims: Pair<Int, Int>?,
            checkExtraneousAds: Boolean,
        ): CoilImage {
            val target = when {
                dims != null && !RegionImage.shouldUseRegion(dims.first, dims.second) -> Size.ORIGINAL
                dims != null -> {
                    val (w, h) = computeFallbackDecodeSize(dims.first, dims.second)
                    Size(w, h)
                }
                else -> Size(RegionImage.SOURCE_EDGE_LIMIT, RegionImage.SOURCE_EDGE_LIMIT)
            }
            val request = with(appCtx) {
                imageRequest {
                    when (src) {
                        is PathSource -> data(src.source.toUri())
                        is ByteBufferSource -> data(src.source)
                    }
                    size(target)
                    scale(Scale.FIT)
                    precision(Precision.INEXACT)
                    maxBitmapSize(Size(MAX_DECODE_EDGE, MAX_DECODE_EDGE))
                    // Always decode software first, then let HardwareBitmapInterceptor
                    // convert within safe edge/area limits and keep software on failure.
                    allowHardware(false)
                    hardwareThreshold(Settings.hardwareBitmapThreshold.value)
                    maybeCropBorder(Settings.cropBorder.value)
                    detectQrCode(checkExtraneousAds)
                    memoryCachePolicy(CachePolicy.DISABLED)
                }
            }
            return when (val result = request.execute()) {
                is SuccessResult -> result.image
                is ErrorResult -> throw result.throwable
            }
        }

        private fun tryRegion(src: ImageSource, dims: Pair<Int, Int>?): RegionImage? {
            val (w, h) = dims ?: return null
            if (!RegionImage.shouldUseRegion(w, h)) return null
            if (!RegionImage.hasNormalOrientation(src)) {
                logcat("RegionDecode") { "skip rotated EXIF ${w}x${h}, fallback to Coil" }
                return null
            }
            logcat("RegionDecode") { "probe ${w}x${h} exceeds region limits" }
            return RegionImage.create(src, w, h)
        }

        suspend fun decode(src: ImageSource, checkExtraneousAds: Boolean = false): Image {
            val dims = RegionImage.probe(src)
            // Region decoding bypasses Coil interceptors, so only route here when
            // neither border cropping nor extraneous-ad detection is requested.
            if (!checkExtraneousAds && !Settings.cropBorder.value) {
                tryRegion(src, dims)?.let { region ->
                    val placeholder = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImage()
                    return Image(placeholder, src, region)
                }
            }
            val image = decodeCoil(src, dims, checkExtraneousAds)
            return Image(image, src).apply {
                if (innerImage is BitmapImage) src.close()
            }
        }
    }
}

sealed interface ImageSource : AutoCloseable

interface PathSource : ImageSource {
    val source: Path
    val type: String
}

interface ByteBufferSource : ImageSource {
    val source: ByteBuffer
}

inline fun byteBufferSource(buffer: ByteBuffer, crossinline release: () -> Unit) = object : ByteBufferSource {
    override val source = buffer
    override fun close() = release()
}

external fun detectBorder(bitmap: Bitmap): IntArray
external fun hasQrCode(bitmap: Bitmap): Boolean
external fun copyBitmapToAHB(src: Bitmap, dst: HardwareBuffer, x: Int, y: Int)
