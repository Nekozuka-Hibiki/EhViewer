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
import android.graphics.Rect
import androidx.collection.LruCache
import androidx.compose.runtime.mutableIntStateOf
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okio.Path.Companion.toPath
import splitties.init.appCtx
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicLong

/**
 * Phone-gallery style detail layer for full-bitmap pages. At 1x view the page stays
 * a normal Coil bitmap (so 1280px online images render natively and uniformly).
 * Path-backed sources open directly; ByteBufferSource (archive pages) is staged
 * immediately on IO to a temporary cache file so native page leases are released
 * right away and later decodes never read freed native memory.
 * When the user pinches in past
 * the base bitmap's resolution, only the currently visible source region is
 * re-decoded at native/adaptive resolution on a background thread and overlaid
 * by [BitmapPainter] in the same draw coordinate space (no seams, no misalignment).
 */
class DetailPatchLayer(
    private val source: ImageSource,
    val originalWidth: Int,
    val originalHeight: Int,
) : AutoCloseable {
    val revision = mutableIntStateOf(0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = AtomicBoolean(false)
    private val sourceClosed = AtomicBoolean(false)
    private val initLock = Any()
    @Volatile
    private var region: RegionImage? = null
    @Volatile
    private var tempFile: File? = null
    private val staged = if (source is ByteBufferSource) CompletableDeferred<PathSource?>() else null
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    // Single patch never exceeds ~MAX_PATCH_PIXELS (40MB), and the cache holds at
    // least two largest patches at once, so new patches never evict the one being drawn.
    // Evicted bitmaps are left to the GC rather than recycled while draw references exist.
    private val patches = object : LruCache<String, Patch>(MAX_PATCH_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Patch) = value.bitmap.byteCount.coerceAtLeast(1)
    }

    init {
        val byteSrc = source as? ByteBufferSource
        if (byteSrc != null) {
            val job = scope.launch {
                staged?.complete(runCatching { stageToTempFile(byteSrc) }.getOrNull())
            }
            // Runs after the staging write loop has fully exited (even if cancelled
            // before start or closed early), so the native buffer is never released
            // while another thread is still reading it.
            job.invokeOnCompletion {
                staged?.complete(null)
                closeSourceOnce()
            }
        }
    }

    private fun closeSourceOnce() {
        if (sourceClosed.compareAndSet(false, true)) runCatching { source.close() }
    }

    private suspend fun obtainRegion(): RegionImage? {
        if (closed.get()) return null
        region?.let { return it }
        val effectiveSrc = when (val src = source) {
            is PathSource -> src
            is ByteBufferSource -> staged?.await() ?: return null
        }
        if (closed.get()) return null
        return synchronized(initLock) {
            if (closed.get()) {
                null
            } else {
                region ?: RegionImage.create(effectiveSrc, originalWidth, originalHeight)?.also { region = it }
            }
        }
    }

    /** Non-blocking: queue a patch for the visible source span if not already cached. */
    fun requestVisible(srcLeft: Float, srcTop: Float, srcRight: Float, srcBottom: Float, effectiveScale: Float) {
        if (closed.get()) return
        val l = quantizeFloor((srcLeft - PATCH_MARGIN).coerceAtLeast(0f))
        val t = quantizeFloor((srcTop - PATCH_MARGIN).coerceAtLeast(0f))
        val r = quantizeCeil((srcRight + PATCH_MARGIN).coerceAtMost(originalWidth.toFloat()), originalWidth)
        val b = quantizeCeil((srcBottom + PATCH_MARGIN).coerceAtMost(originalHeight.toFloat()), originalHeight)
        if (r - l <= 0 || b - t <= 0) return
        val ideal = RegionImage.sampleSizeFor(effectiveScale)
        val sample = computePatchSample(r - l, b - t, ideal)
        val key = patchKey(l, t, r, b, sample)
        if (patches.get(key) != null) return
        if (!inFlight.add(key)) return
        scope.launch {
            try {
                val bmp = obtainRegion()?.decodeRegionRect(Rect(l, t, r, b), sample)
                if (bmp != null && !closed.get()) {
                    patches.put(key, Patch(bmp, l, t, r, b, sample))
                    revision.intValue++
                }
            } finally {
                inFlight.remove(key)
            }
        }
    }

    /** Snapshot ordered coarsest-first so higher-resolution patches draw on top. */
    fun snapshot(): List<Patch> = patches.snapshot().values.sortedBy { it.sampleSize }

    fun clearPatches() {
        if (closed.get()) return
        val hadAny = patches.size() > 0
        if (hadAny) {
            patches.evictAll()
            revision.intValue++
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (source !is ByteBufferSource) closeSourceOnce()
        scope.cancel()
        val r = synchronized(initLock) {
            region.also { region = null }
        }
        r?.close()
        tempFile?.let { f -> runCatching { f.delete() } }
        tempFile = null
        patches.evictAll()
    }

    /** Copy direct ByteBuffer bytes to a temp cache file via channel (no heap copy). */
    private fun stageToTempFile(src: ByteBufferSource): PathSource? = runCatching {
        val dir = appCtx.cacheDir
        val file = File(dir, "detail_patch_${System.nanoTime()}_${tempCounter.incrementAndGet()}.tmp")
        tempFile = file
        FileOutputStream(file).channel.use { channel ->
            val buf = src.source.duplicate().also { it.rewind() }
            while (buf.hasRemaining()) {
                channel.write(buf)
            }
        }
        if (closed.get()) {
            runCatching { file.delete() }
            return null
        }
        object : PathSource {
            override val source = file.absolutePath.toPath()
            override val type: String = "bin"
            override fun close() = Unit
        }
    }.onFailure {
        tempFile?.let { f -> runCatching { f.delete() } }
        tempFile = null
    }.getOrNull()

    data class Patch(
        val bitmap: Bitmap,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val sampleSize: Int,
    )

    companion object {
        private const val STEP = 256
        private const val PATCH_MARGIN = 256f
        private const val MAX_PATCH_CACHE_BYTES = 96 * 1024 * 1024
        private val tempCounter = AtomicLong(0)
        private const val MAX_PATCH_PIXELS = 10L * 1024 * 1024

        private fun quantizeFloor(v: Float): Int = (floor(v / STEP) * STEP).toInt()

        private fun quantizeCeil(v: Float, max: Int): Int =
            (ceil(v / STEP) * STEP).toInt().coerceIn(0, max)

        internal fun patchKey(l: Int, t: Int, r: Int, b: Int, sample: Int): String = "$sample:$l,$t,$r,$b"

        /** Raise sampleSize (in powers of two) until the decoded patch fits pixel budget. */
        internal fun computePatchSample(width: Int, height: Int, idealSample: Int): Int {
            if (width <= 0 || height <= 0) return idealSample.coerceAtLeast(1)
            var sample = idealSample.coerceAtLeast(1)
            while (sample < 1024) {
                val w = (width / sample).coerceAtLeast(1).toLong()
                val h = (height / sample).coerceAtLeast(1).toLong()
                if (w * h <= MAX_PATCH_PIXELS) break
                sample *= 2
            }
            return sample
        }
    }
}
