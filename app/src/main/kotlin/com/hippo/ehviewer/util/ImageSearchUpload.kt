/*
 * Image preparation for E-Hentai image search (image_lookup.php).
 *
 * E-Hentai expects a multipart file upload. Keep the original bytes whenever
 * the image is already a supported type (JPEG/PNG/GIF) so exact-hash matching
 * still works; only unsupported formats (HEIC/WebP/...) or oversized files are
 * re-encoded to a bounded JPEG for similarity search.
 */
package com.hippo.ehviewer.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import com.ehviewer.core.i18n.R
import com.hippo.ehviewer.client.exception.EhException
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import splitties.init.appCtx

class ImageUpload(
    val bytes: ByteArray,
    val fileName: String,
    val contentType: String,
)

private const val MAX_ORIGINAL_BYTES = 4 * 1024 * 1024
private const val MAX_READ_BYTES = 32 * 1024 * 1024
private const val MAX_JPEG_DIMENSION = 2048
private const val JPEG_QUALITY = 88

private enum class ImageType(val extension: String, val mime: String) {
    JPEG("jpg", "image/jpeg"),
    PNG("png", "image/png"),
    GIF("gif", "image/gif"),
}

suspend fun prepareImageSearchUpload(uri: Uri): ImageUpload = withContext(Dispatchers.IO) {
    val bytes = readBoundedBytes(uri)
    if (bytes != null) {
        val type = detectImageType(bytes)
        if (type != null && bytes.size <= MAX_ORIGINAL_BYTES) {
            ImageUpload(bytes, "image.${type.extension}", type.mime)
        } else {
            ImageUpload(encodeBytesAsJpeg(bytes), "image.jpg", "image/jpeg")
        }
    } else {
        // Too large to buffer in memory; decode from the stream with
        // inSampleSize so only the downscaled bitmap is allocated.
        ImageUpload(encodeStreamAsJpeg(uri), "image.jpg", "image/jpeg")
    }
}

/** Reads the whole image, or returns null when it exceeds [MAX_READ_BYTES]. */
private fun readBoundedBytes(uri: Uri): ByteArray? {
    val stream = runCatching { appCtx.contentResolver.openInputStream(uri) }.getOrNull()
        ?: throw EhException(R.string.image_search_read_failed)
    return stream.use { input ->
        val out = ByteArrayOutputStream()
        val chunk = ByteArray(64 * 1024)
        try {
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                if (out.size() + n > MAX_READ_BYTES) return null
                out.write(chunk, 0, n)
            }
        } catch (_: IOException) {
            throw EhException(R.string.image_search_read_failed)
        }
        out.toByteArray().takeIf { it.isNotEmpty() }
            ?: throw EhException(R.string.image_search_read_failed)
    }
}

private fun detectImageType(bytes: ByteArray): ImageType? = when {
    bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte() -> ImageType.JPEG
    bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
        bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() && bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte() -> ImageType.PNG
    bytes.size >= 6 &&
        bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() &&
        bytes[3] == '8'.code.toByte() && (bytes[4] == '7'.code.toByte() || bytes[4] == '9'.code.toByte()) &&
        bytes[5] == 'a'.code.toByte() -> ImageType.GIF
    else -> null
}

private fun sampleSizeFor(width: Int, height: Int): Int {
    var sampleSize = 1
    while (max(width, height) / sampleSize > MAX_JPEG_DIMENSION) {
        sampleSize *= 2
    }
    return sampleSize
}

private fun encodeBytesAsJpeg(bytes: ByteArray): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw EhException(R.string.image_search_read_failed)
    val decoded = BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight) },
    ) ?: throw EhException(R.string.image_search_read_failed)
    return try {
        toJpeg(decoded)
    } finally {
        decoded.recycle()
    }
}

private fun encodeStreamAsJpeg(uri: Uri): ByteArray {
    val resolver = appCtx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching {
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw EhException(R.string.image_search_read_failed)
    val decoded = runCatching {
        resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(
                it,
                null,
                BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight) },
            )
        }
    }.getOrNull() ?: throw EhException(R.string.image_search_read_failed)
    return try {
        toJpeg(decoded)
    } finally {
        decoded.recycle()
    }
}

/** Downscales to [MAX_JPEG_DIMENSION], flattens alpha onto white and encodes JPEG. */
private fun toJpeg(decoded: Bitmap): ByteArray {
    var scaled: Bitmap? = null
    var opaque: Bitmap? = null
    try {
        val source = if (max(decoded.width, decoded.height) > MAX_JPEG_DIMENSION) {
            val scale = MAX_JPEG_DIMENSION.toFloat() / max(decoded.width, decoded.height)
            Bitmap.createScaledBitmap(
                decoded,
                max(1, (decoded.width * scale).toInt()),
                max(1, (decoded.height * scale).toInt()),
                true,
            ).also { scaled = it }
        } else {
            decoded
        }
        val flattened = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        opaque = flattened
        Canvas(flattened).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, 0f, 0f, null)
        }
        return ByteArrayOutputStream().use { out ->
            if (!flattened.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                throw EhException(R.string.image_search_read_failed)
            }
            out.toByteArray()
        }
    } finally {
        if (scaled !== decoded) scaled?.recycle()
        opaque?.recycle()
    }
}
