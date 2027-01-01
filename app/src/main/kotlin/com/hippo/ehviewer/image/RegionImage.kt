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
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.media.ExifInterface
import android.os.ParcelFileDescriptor
import androidx.collection.LruCache
import com.ehviewer.core.files.openFileDescriptor
import com.ehviewer.core.files.openInputStream
import com.ehviewer.core.util.logcat
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Region-backed decoder for very large pages. Instead of decoding the entire
 * image into one huge bitmap (which risks OOM and exceeds hardware bitmap
 * texture limits), keep a [BitmapRegionDecoder] and decode only the tiles the
 * renderer asks for, bounded by an LRU cache.
 *
 * Only created for images whose dimensions exceed the safe full-decode limits;
 * normal pages keep the original Coil path untouched.
 */
class RegionImage private constructor(
    private val decoder: BitmapRegionDecoder,
    private val pfd: ParcelFileDescriptor?,
    // Retained so the backing ByteBuffer stays reachable while BitmapRegionDecoder is open.
    private val buffer: ByteBuffer?,
    val width: Int,
    val height: Int,
) : AutoCloseable {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = AtomicBoolean(false)

    // Evicted tiles are left to the GC rather than eagerly recycled: a tile may
    // still be referenced by the current draw pass when it leaves the cache.
    private val tiles = object : LruCache<Long, Bitmap>(MAX_TILE_CACHE_BYTES) {
        override fun sizeOf(key: Long, value: Bitmap) = value.byteCount.coerceAtLeast(1)
    }

    val allocationSize: Long
        get() = tiles.size().toLong()

    /** A tiny full-image preview used as a placeholder while tiles decode. */
    fun preview(sampleSize: Int): Bitmap? = synchronized(decoder) {
        if (closed.get()) return null
        val bitmap = runCatching {
            decoder.decodeRegion(
                Rect(0, 0, width, height),
                BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                },
            )
        }.getOrNull()
        if (bitmap == null) {
            logcat("RegionDecode") { "preview failed ${width}x${height} sampleSize=$sampleSize" }
        }
        bitmap
    }

    /** Non-blocking lookup of an already decoded tile. */
    fun cachedTile(tx: Int, ty: Int, sampleSize: Int): Bitmap? =
        if (closed.get()) null else tiles.get(tileKey(tx, ty, sampleSize))

    /** Decode (or fetch from cache) a single tile at grid position (tx, ty). */
    fun tile(tx: Int, ty: Int, sampleSize: Int): Bitmap? {
        if (closed.get()) return null
        val key = tileKey(tx, ty, sampleSize)
        tiles.get(key)?.let { return it }
        return synchronized(decoder) {
            if (closed.get()) return null
            tiles.get(key) ?: runCatching {
                val b = tileBounds(tx, ty, sampleSize, width, height)
                decoder.decodeRegion(
                    Rect(b.left, b.top, b.right, b.bottom),
                    BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    },
                )
            }.getOrNull()?.also { tiles.put(key, it) }.also { bitmap ->
                if (bitmap == null) {
                    logcat("RegionDecode") { "tile failed ${width}x${height} tile=($tx,$ty) sampleSize=$sampleSize" }
                }
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        logcat("RegionDecode") { "close ${width}x${height} cachedBytes=$allocationSize" }
        scope.cancel()
        synchronized(decoder) {
            runCatching { decoder.recycle() }
            pfd?.close()
            tiles.evictAll()
        }
    }

    data class TileBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

    companion object {
        const val TILE_SIZE = 1024

        // Lower region thresholds bring more high-res pages and long webtoons into
        // tiled decoding, so keep per-page tile cache tighter to bound multi-page RAM.
        private val MAX_TILE_CACHE_BYTES: Int =
            (Runtime.getRuntime().maxMemory() / 14L).toInt().coerceIn(24 * 1024 * 1024, 48 * 1024 * 1024)

        // Extra neighbor pixels (measured in decoded output pixels) around each
        // tile so bilinear filtering never clamps to a tile edge and draws seams.
        private const val TILE_OVERLAP_OUTPUT_PX = 2
        private const val MAX_SAMPLE_SIZE = 64

        internal const val SOURCE_EDGE_LIMIT = 4096
        internal const val REGION_AREA_LIMIT = 8L * 1024 * 1024

        /** Fixed safety-valve threshold, decoupled from the hardware bitmap setting. */
        internal fun shouldUseRegion(width: Int, height: Int): Boolean {
            if (width <= 0 || height <= 0) return false
            return maxOf(width, height) > SOURCE_EDGE_LIMIT ||
                width.toLong() * height > REGION_AREA_LIMIT
        }

        fun tileKey(tx: Int, ty: Int, sampleSize: Int): Long =
            (tx.toLong() shl 40) or (ty.toLong() shl 20) or sampleSize.toLong()

        /** Largest power of two <= 1/contentScale so tile pixels >= screen pixels. */
        internal fun sampleSizeFor(contentScale: Float): Int {
            if (contentScale.isNaN() || contentScale <= 0f) return MAX_SAMPLE_SIZE
            val ideal = (1f / contentScale).toInt().coerceIn(1, MAX_SAMPLE_SIZE)
            var power = 1
            while (power * 2 <= ideal) power *= 2
            return power
        }

        /** Source rect for tile (tx, ty) expanded by overlap, clamped to image bounds. */
        internal fun tileBounds(
            tx: Int,
            ty: Int,
            sampleSize: Int,
            imageWidth: Int,
            imageHeight: Int,
        ): TileBounds {
            val overlap = TILE_OVERLAP_OUTPUT_PX * sampleSize.coerceAtLeast(1)
            val left = (tx * TILE_SIZE - overlap).coerceIn(0, imageWidth)
            val top = (ty * TILE_SIZE - overlap).coerceIn(0, imageHeight)
            val right = (tx * TILE_SIZE + TILE_SIZE + overlap).coerceIn(left, imageWidth)
            val bottom = (ty * TILE_SIZE + TILE_SIZE + overlap).coerceIn(top, imageHeight)
            return TileBounds(left, top, right, bottom)
        }

        /** Inclusive tile indices covering [startPx, endPx) in source coordinates. */
        internal fun tileIndexRange(startPx: Float, endPx: Float, imageLength: Int): IntRange {
            if (imageLength <= 0 || endPx <= 0f || startPx >= imageLength || startPx >= endPx) {
                return IntRange.EMPTY
            }
            val last = (imageLength - 1) / TILE_SIZE
            val from = kotlin.math.floor(startPx / TILE_SIZE).toInt().coerceIn(0, last)
            val to = (kotlin.math.ceil(endPx / TILE_SIZE).toInt() - 1).coerceIn(from, last)
            return from..to
        }

        /** RIFF/WEBP with VP8X animation flag or ANIM chunk. */
        internal fun isAnimatedWebPHeader(header: ByteArray?): Boolean {
            if (header == null || header.size < 30) return false
            fun ascii(offset: Int) = header.decodeToString(offset, offset + 4)
            if (ascii(0) != "RIFF" || ascii(8) != "WEBP") return false
            // VP8X is always the first chunk of an extended WebP; flags byte is at offset 20.
            if (ascii(12) == "VP8X" && (header[20].toInt() and 0x02) != 0) return true
            return ascii(12) == "ANIM"
        }

        private fun readHeader(src: ImageSource, maxBytes: Int = 64): ByteArray? = runCatching {
            when (src) {
                is PathSource -> src.source.openInputStream().use { input ->
                    val buf = ByteArray(maxBytes)
                    var read = 0
                    while (read < maxBytes) {
                        val n = input.read(buf, read, maxBytes - read)
                        if (n <= 0) break
                        read += n
                    }
                    buf.copyOf(read)
                }
                is ByteBufferSource -> {
                    val buf = src.source.duplicate().also { it.rewind() }
                    val bytes = ByteArray(minOf(maxBytes, buf.remaining()))
                    buf.get(bytes)
                    bytes
                }
            }
        }.getOrNull()

        /** True when an EXIF orientation tag requires no rotation or mirroring. */
        internal fun isNormalOrientation(orientation: Int): Boolean =
            orientation == ExifInterface.ORIENTATION_UNDEFINED ||
                orientation == ExifInterface.ORIENTATION_NORMAL

        /**
         * BitmapRegionDecoder ignores EXIF orientation. Only call after
         * [shouldUseRegion] matches so normal pages pay no extra read overhead.
         */
        internal fun hasNormalOrientation(src: ImageSource): Boolean = runCatching {
            val orientation = when (src) {
                is PathSource -> src.source.openFileDescriptor("r").use {
                    ExifInterface(it.fileDescriptor).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                }
                is ByteBufferSource -> {
                    val buf = src.source.duplicate().also { it.rewind() }
                    ExifInterface(ByteBufferInputStream(buf)).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
                }
            }
            isNormalOrientation(orientation)
        }.getOrDefault(true)

        /** Read only the dimensions, without decoding pixels. */
        fun probe(src: ImageSource): Pair<Int, Int>? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val dimensions = runCatching {
                when (src) {
                    is PathSource -> src.source.openFileDescriptor("r").use {
                        BitmapFactory.decodeFileDescriptor(it.fileDescriptor, null, bounds)
                    }
                    is ByteBufferSource -> {
                        val buf = src.source.duplicate().also { it.rewind() }
                        BitmapFactory.decodeStream(ByteBufferInputStream(buf), null, bounds)
                    }
                }
                if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight else null
            }.getOrNull() ?: return null
            // BitmapRegionDecoder only reads the first frame: keep animated formats
            // on their normal animated decode paths.
            if (bounds.outMimeType == "image/gif" ||
                (bounds.outMimeType == "image/webp" && isAnimatedWebPHeader(readHeader(src)))
            ) {
                logcat("RegionDecode") { "skip animated image ${dimensions.first}x${dimensions.second}" }
                return null
            }
            return dimensions
        }

        fun create(src: ImageSource, width: Int, height: Int): RegionImage? = runCatching {
            when (src) {
                is PathSource -> {
                    val pfd = src.source.openFileDescriptor("r")
                    val decoder = runCatching {
                        BitmapRegionDecoder.newInstance(pfd.fileDescriptor, false)
                    }.getOrElse { pfd.close(); throw it }
                    RegionImage(decoder, pfd, null, width, height)
                }
                is ByteBufferSource -> {
                    val buf = src.source.duplicate().also { it.rewind() }
                    val decoder = BitmapRegionDecoder.newInstance(ByteBufferInputStream(buf), false)
                        ?: error("BitmapRegionDecoder unavailable for this format")
                    RegionImage(decoder, null, buf, width, height)
                }
            }
        }.onFailure {
            logcat("RegionDecode") { "create failed ${width}x${height} src=${src::class.simpleName}: ${it.message}" }
        }.getOrNull().also { region ->
            if (region != null) {
                logcat("RegionDecode") { "enabled ${width}x${height} src=${src::class.simpleName}" }
            }
        }
    }
}

/** Minimal InputStream over a ByteBuffer for [BitmapFactory.decodeStream]. */
private class ByteBufferInputStream(private val buf: ByteBuffer) : java.io.InputStream() {
    override fun read(): Int = if (buf.hasRemaining()) buf.get().toInt() and 0xff else -1

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (!buf.hasRemaining()) return -1
        val count = minOf(len, buf.remaining())
        buf.get(b, off, count)
        return count
    }
}
