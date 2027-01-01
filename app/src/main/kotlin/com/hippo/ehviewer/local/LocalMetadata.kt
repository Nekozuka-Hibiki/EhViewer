package com.hippo.ehviewer.local

import okio.Path.Companion.toOkioPath
import com.hippo.ehviewer.spider.readComicInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import splitties.init.appCtx

@Serializable
data class LocalGallery(
    val id: String,
    val relPath: String,
    val isDirectory: Boolean,
    val title: String,
    val alternateTitle: String? = null,
    val authors: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val language: String? = null,
    val rating: String? = null,
    val webUrl: String? = null,
    val gid: Long = 0,
    val token: String = "",
    val pages: Int = 0,
    val lastModified: Long = 0,
    val group: String = "",
    val coverKey: String = "",
    val progressPage: Int = 0,
    val lastReadAt: Long = 0,
    val matchedOnline: Boolean = false,
    val matchTried: Boolean = false,
    val unlinked: Boolean = false,
)

@Serializable
internal data class LocalIndex(
    val items: List<LocalGallery> = emptyList(),
    val ignored: List<String> = emptyList(),
    val hidden: List<LocalGallery> = emptyList(),
    val rootModified: Long = 0,
)

/**
 * Hidden entries stored in the index. Older indexes only kept hidden paths in
 * [LocalIndex.ignored], so they are migrated into minimal gallery snapshots.
 */
internal fun resolveHiddenEntries(stored: LocalIndex?): List<LocalGallery> =
    stored?.hidden.orEmpty().ifEmpty {
        stored?.ignored.orEmpty().map { relPath ->
            LocalGallery(
                id = sha1(relPath),
                relPath = relPath,
                isDirectory = false,
                title = stripExtension(relPath.substringAfterLast('/')).ifBlank { relPath },
            )
        }
    }

internal const val MAX_SCAN_DEPTH = 8
internal const val COVER_READ_LIMIT = 4 * 1024 * 1024
internal val ARCHIVE_EXTENSIONS = setOf("zip", "cbz", "rar", "cbr", "7z", "cb7", "tar", "cbt")
internal val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "avif", "heif", "heic", "jxl")
internal val GALLERY_URL_REGEX = Regex("""/g/(\d+)/([0-9a-fA-F]+)""")

internal val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun extensionOf(name: String) = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
internal fun isArchiveName(name: String) = !name.startsWith(".") && extensionOf(name) in ARCHIVE_EXTENSIONS
internal fun isImageName(name: String) = !name.startsWith(".") && extensionOf(name) in IMAGE_EXTENSIONS
internal fun isZipName(name: String) = extensionOf(name) in setOf("zip", "cbz")
internal fun shouldConsider(name: String) = !name.startsWith(".") && name != "__MACOSX"

internal fun sha1(text: String): String {
    val digest = MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
    return digest.joinToString("") { "%02x".format(it) }
}

internal fun stripExtension(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(0, dot) else name
}

/** Compares names naturally so "2.zip" sorts before "10.zip". */
internal fun naturalCompare(a: String, b: String): Int {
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

internal fun ByteBuffer.copyBytes(): ByteArray {
    val dup = duplicate()
    val array = ByteArray(dup.remaining())
    dup.get(array)
    return array
}

internal fun readLimited(input: InputStream, limit: Int): ByteArray? {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    var total = 0
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        total += read
        if (total > limit) return null
        output.write(buffer, 0, read)
    }
    return output.toByteArray()
}

internal class MutableScanMeta {
    var title: String = ""
    var alternateTitle: String? = null
    val authors = mutableListOf<String>()
    val tags = mutableListOf<String>()
    var language: String? = null
    var rating: String? = null
    var webUrl: String? = null
    var declaredPages: Int = 0

    fun addAuthors(values: List<String>?) {
        values.orEmpty().forEach { raw ->
            val value = raw.trim()
            if (value.isNotEmpty() && value !in authors) authors += value
        }
    }

    fun addTags(values: List<String>?) {
        values.orEmpty().forEach { raw ->
            val value = raw.trim()
            if (value.isNotEmpty() && value !in tags) tags += value
        }
    }
}

internal data class ZipInspection(
    val imageCount: Int,
    val coverBytes: ByteArray?,
    val comicXml: String?,
    val metadataJson: String?,
)

internal data class NativeInspection(val pageCount: Int, val coverBytes: ByteArray?)

internal fun applyComicInfo(xmlText: String, meta: MutableScanMeta) {
    val temp = runCatching { File.createTempFile("local_comic_", ".xml", appCtx.cacheDir) }.getOrNull() ?: return
    try {
        temp.writeText(xmlText, Charsets.UTF_8)
        val info = readComicInfo(temp.toOkioPath()) ?: return
        info.series?.trim()?.takeIf { it.isNotEmpty() }?.let { meta.title = it }
        info.alternateSeries?.trim()?.takeIf { it.isNotEmpty() }?.let { meta.alternateTitle = it }
        meta.addAuthors(info.writer)
        meta.addAuthors(info.penciller)
        meta.addTags(info.genre)
        meta.addTags(info.characters)
        meta.addTags(info.teams)
        info.languageISO?.trim()?.takeIf { it.isNotEmpty() }?.let { meta.language = it.uppercase(Locale.ROOT) }
        info.communityRating?.trim()?.takeIf { it.isNotEmpty() }?.let { meta.rating = it }
        info.web?.trim()?.takeIf { it.isNotEmpty() }?.let { meta.webUrl = it }
        if (info.pageCount > 0) meta.declaredPages = info.pageCount
    } finally {
        runCatching { temp.delete() }
    }
}

internal fun applyMetadataJson(text: String, meta: MutableScanMeta) {
    val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
    if (meta.title.isBlank()) obj.optNonBlank("title")?.let { meta.title = it }
    if (meta.alternateTitle == null) {
        (obj.optNonBlank("title_jpn") ?: obj.optNonBlank("alternateTitle"))?.let { meta.alternateTitle = it }
    }
    meta.addAuthors(extractStrings(obj.opt("author")))
    meta.addAuthors(extractStrings(obj.opt("writers")))
    meta.addTags(extractStrings(obj.opt("tags")))
    if (meta.webUrl == null) {
        (obj.optNonBlank("url") ?: obj.optNonBlank("web"))?.let { meta.webUrl = it }
    }
}

internal fun JSONObject.optNonBlank(key: String): String? =
    optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }

internal fun extractStrings(value: Any?): List<String> = when (value) {
    is JSONArray -> (0 until value.length()).mapNotNull { index ->
        value.opt(index)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }
    is String -> value.split(',', ';').mapNotNull { it.trim().takeIf { part -> part.isNotEmpty() } }
    else -> emptyList()
}

internal fun parseGalleryLink(webUrl: String?): Pair<Long, String> {
    val match = webUrl?.let { GALLERY_URL_REGEX.find(it) } ?: return 0L to ""
    val gid = match.groupValues.getOrNull(1)?.toLongOrNull() ?: 0L
    val token = match.groupValues.getOrNull(2)?.lowercase(Locale.ROOT).orEmpty()
    return if (gid > 0 && token.isNotEmpty()) gid to token else 0L to ""
}
