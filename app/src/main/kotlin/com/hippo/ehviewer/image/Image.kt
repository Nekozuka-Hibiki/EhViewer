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
    val detailLayer: DetailPatchLayer? = null,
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
        detailLayer?.close()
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

        private suspend fun decodeCoil(src: ImageSource, checkExtraneousAds: Boolean): CoilImage {
            // Unified full-bitmap path for normal pages: screen short edge x2 target
            // with Scale.FIT and inSampleSize >= 1 never upscales smaller pages (e.g.
            // a 1280px online image decodes at native 1280px).
            val baseTarget = with(appCtx.resources.displayMetrics) {
                minOf(widthPixels, heightPixels) * 2
            }
            val dims = RegionImage.probe(src)
            val target = if (dims != null) {
                Size(minOf(dims.first, baseTarget), minOf(dims.second, baseTarget))
            } else {
                Size(baseTarget, baseTarget)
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

        private fun tryRegion(src: ImageSource): RegionImage? {
            val (w, h) = RegionImage.probe(src) ?: return null
            if (!RegionImage.shouldUseRegion(w, h)) return null
            logcat("RegionDecode") { "probe ${w}x${h} exceeds fixed safety limits" }
            return RegionImage.create(src, w, h)
        }

        suspend fun decode(src: ImageSource, checkExtraneousAds: Boolean = false): Image {
            // Region decoding is a safety valve for extreme images that would exceed
            // hardware texture limits or create a huge single bitmap.
            if (!checkExtraneousAds) {
                tryRegion(src)?.let { region ->
                    val placeholder = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).asImage()
                    return Image(placeholder, src, region)
                }
            }
            val image = decodeCoil(src, checkExtraneousAds)
            val detail = if (image is BitmapImage) {
                RegionImage.probe(src)?.let { (w, h) -> DetailPatchLayer(src, w, h) }
            } else {
                null
            }
            // For ByteBufferSource with a detail layer, DetailPatchLayer owns releasing
            // src once background staging finishes; closing now would free the native
            // page bytes while the staging copy is still reading them.
            val detailOwnsSource = detail != null && src is ByteBufferSource
            return Image(image, src, detailLayer = detail).apply {
                if (innerImage is BitmapImage && !detailOwnsSource) src.close()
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
