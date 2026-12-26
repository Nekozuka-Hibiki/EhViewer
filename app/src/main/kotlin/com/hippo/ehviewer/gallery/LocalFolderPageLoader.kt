package com.hippo.ehviewer.gallery

import android.graphics.Bitmap
import com.ehviewer.core.files.isFile
import com.ehviewer.core.files.list
import com.ehviewer.core.files.openInputStream
import com.ehviewer.core.files.openOutputStream
import com.hippo.ehviewer.image.ImageSource
import com.hippo.ehviewer.image.PathSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import okio.Path

private val LOCAL_IMAGE_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heif", "heic", "jxl",
)

private fun localImageExtension(name: String): String =
    name.substringAfterLast('.', "").lowercase()

private fun localNaturalCompare(a: String, b: String): Int {
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]
        val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            var ni = i
            while (ni < a.length && a[ni].isDigit()) ni++
            var nj = j
            while (nj < b.length && b[nj].isDigit()) nj++
            val na = a.substring(i, ni).trimStart('0').ifEmpty { "0" }
            val nb = b.substring(j, nj).trimStart('0').ifEmpty { "0" }
            val cmp = if (na.length != nb.length) na.length - nb.length else na.compareTo(nb)
            if (cmp != 0) return cmp
            i = ni
            j = nj
        } else {
            val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
            if (cmp != 0) return cmp
            i++
            j++
        }
    }
    return (a.length - i) - (b.length - j)
}

suspend fun <T> useLocalFolderPageLoader(
    directory: Path,
    displayTitle: String,
    startPage: Int,
    progressSaver: (suspend (Int) -> Unit)? = null,
    block: suspend (PageLoader) -> T,
): T = coroutineScope {
    val images = directory.list()
        .filter { !it.name.startsWith(".") && localImageExtension(it.name) in LOCAL_IMAGE_EXTENSIONS && it.isFile }
        .sortedWith(Comparator { a, b -> localNaturalCompare(a.name, b.name) })
    require(images.isNotEmpty()) { "No images in folder" }
    val outerScope = this
    val loader = object : PageLoader(outerScope, null, startPage, images.size, false, progressSaver) {
        override val title = displayTitle

        override fun getImageExtension(index: Int): String? =
            localImageExtension(images[index].name).ifEmpty { null }

        override fun save(index: Int, file: Path): Boolean = runCatching {
            images[index].openInputStream().use { input ->
                file.openOutputStream().use { output ->
                    input.copyTo(output)
                }
            }
        }.isSuccess

        override fun openSource(index: Int): ImageSource = object : PathSource {
            override val source: Path = images[index]
            override val type: String = getImageExtension(index) ?: "jpg"
            override fun close() = Unit
        }

        override fun prefetchPages(pages: List<Int>, bounds: IntRange) = Unit

        override fun onRequest(index: Int, force: Boolean, orgImg: Boolean) = notifySourceReady(index)

        override suspend fun loadThumbnail(index: Int, maxSize: Int): Bitmap? = try {
            val bytes = images[index].openInputStream().use { it.readBytes() }
            decodeThumbnail(bytes, maxSize)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            null
        }
    }
    try {
        block(loader)
    } finally {
        loader.close()
    }
}
