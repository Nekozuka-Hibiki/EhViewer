package com.hippo.ehviewer.gallery

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.nio.ByteBuffer

/** Decodes a local page into a small bitmap for the reader thumbnail bar. */
internal fun decodeThumbnail(bytes: ByteArray, maxSize: Int): Bitmap? {
    if (bytes.isEmpty()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = thumbnailSampleSize(bounds.outWidth, bounds.outHeight, maxSize)
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

/** Copies the archive page buffer so the native buffer can be released right away. */
internal fun ByteBuffer.toThumbnailBytes(): ByteArray {
    val copy = duplicate()
    return ByteArray(copy.remaining()).also { copy.get(it) }
}

private fun thumbnailSampleSize(width: Int, height: Int, maxSize: Int): Int {
    var sample = 1
    var w = width
    var h = height
    while (w / 2 >= maxSize || h / 2 >= maxSize) {
        w /= 2
        h /= 2
        sample *= 2
    }
    return sample
}
