package com.hippo.ehviewer.local

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.net.toUri
import com.ehviewer.core.files.delete
import com.ehviewer.core.files.exists
import com.ehviewer.core.files.isDirectory
import com.ehviewer.core.files.isFile
import com.ehviewer.core.files.list
import com.ehviewer.core.files.metadataOrNull
import com.ehviewer.core.files.mkdirs
import com.ehviewer.core.files.openFileDescriptor
import com.ehviewer.core.files.openInputStream
import com.ehviewer.core.files.openOutputStream
import com.ehviewer.core.files.toOkioPath
import com.ehviewer.core.files.toUri
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.gallery.openArchiveForReading
import com.hippo.ehviewer.spider.COMIC_INFO_FILE
import com.hippo.ehviewer.util.displayName
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path
import okio.Path.Companion.toOkioPath
import splitties.init.appCtx


data class LocalRemovalResult(val removed: Int, val failed: Int)

object LocalLibrary {
    private val _items = MutableStateFlow<List<LocalGallery>>(emptyList())
    val items = _items.asStateFlow()
    private val _ignored = MutableStateFlow<Set<String>>(emptySet())
    val ignored = _ignored.asStateFlow()
    private val _hidden = MutableStateFlow<List<LocalGallery>>(emptyList())
    val hidden = _hidden.asStateFlow()
    private val _matchingIds = MutableStateFlow<Set<String>>(emptySet())
    val matchingIds = _matchingIds.asStateFlow()

    private val matchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val matchQueue = Channel<String>(Channel.UNLIMITED)
    private val matchLock = Any()
    private val queuedMatchIds = mutableSetOf<String>()
    @Volatile
    private var matchWorkerStarted = false

    @Volatile
    private var loaded = false
    @Volatile
    private var ignoredPaths: Set<String> = emptySet()
    @Volatile
    private var lastRootModified: Long = 0L

    fun rootPath(): Path? = rootPath(Settings.localLibraryUri.value)

    fun rootPath(uriString: String): Path? = uriString.takeIf { it.isNotBlank() }?.toUri()?.toOkioPath()

    fun hasRootChanged(): Boolean {
        val root = rootPath() ?: return false
        val modified = runCatching { root.metadataOrNull()?.lastModifiedAtMillis ?: 0L }.getOrDefault(0L)
        return lastRootModified != 0L && modified != 0L && modified != lastRootModified
    }

    fun itemPath(item: LocalGallery): Path? = rootPath()?.let { it / item.relPath }

    fun coverFile(id: String): File = File(File(appCtx.filesDir, "local_covers"), "$id.jpg")

    private fun coversDir() = File(appCtx.filesDir, "local_covers")

    private fun indexFile() = File(File(appCtx.filesDir, "local_library").apply { mkdirs() }, "index.json")

    suspend fun ensureLoaded() {
        if (loaded) return
        withContext(Dispatchers.IO) {
            if (loaded) return@withContext
            val stored = runCatching {
                json.decodeFromString(LocalIndex.serializer(), indexFile().readText())
            }.getOrNull()
            _items.value = stored?.items.orEmpty()
            val storedHidden = resolveHiddenEntries(stored)
            _hidden.value = storedHidden
            ignoredPaths = storedHidden.mapTo(mutableSetOf()) { it.relPath }
            _ignored.value = ignoredPaths
            lastRootModified = stored?.rootModified ?: 0L
            loaded = true
        }
    }

    private fun writeIndex(list: List<LocalGallery>) {
        runCatching {
            val hiddenList = _hidden.value
            indexFile().writeText(
                json.encodeToString(
                    LocalIndex.serializer(),
                    LocalIndex(list, hiddenList.map { it.relPath }, hiddenList, lastRootModified),
                ),
            )
        }.onFailure { logcat(it) }
    }

    suspend fun refresh(): Int = withContext(Dispatchers.IO) {
        val refreshStartMs = SystemClock.elapsedRealtime()
        ensureLoaded()
        val root = rootPath() ?: throw IllegalStateException("Local library folder is not configured")
        check(root.isDirectory) { "Local library folder is unavailable" }
        val currentHidden = _hidden.value
        val survivingHidden = currentHidden.filter { (root / it.relPath).exists() }
        if (survivingHidden.size != currentHidden.size) {
            val survivingIds = survivingHidden.mapTo(mutableSetOf()) { it.id }
            currentHidden.filter { it.id !in survivingIds }.forEach { stale ->
                runCatching { coverFile(stale.id).delete() }.onFailure { logcat(it) }
            }
            _hidden.value = survivingHidden
            ignoredPaths = survivingHidden.mapTo(mutableSetOf()) { it.relPath }
            _ignored.value = ignoredPaths
        }
        val previous = _items.value.associateBy { it.relPath }
        val scanned = mutableListOf<LocalGallery>()
        scanDirectory(root, "", 0, previous, scanned)
        val keepCovers = buildSet {
            scanned.mapTo(this) { it.coverKey }
            _hidden.value.mapTo(this) { it.coverKey }
        }.filterTo(mutableSetOf()) { it.isNotEmpty() }
        coversDir().listFiles()?.forEach { file ->
            if (file.isFile && file.nameWithoutExtension !in keepCovers) {
                runCatching { file.delete() }.onFailure { logcat(it) }
            }
        }
        _items.value = scanned
        lastRootModified = runCatching { root.metadataOrNull()?.lastModifiedAtMillis ?: 0L }.getOrDefault(0L)
        writeIndex(scanned)
        logcat("LocalScan") { "refresh root scanned=${scanned.size} ignored=${ignoredPaths.size} previous=${previous.size} costMs=${SystemClock.elapsedRealtime() - refreshStartMs}" }
        scanned.size
    }

    private class ChildEntry(
        val path: Path,
        val name: String,
        val isDir: Boolean,
        val lastModified: Long,
    )

    /**
     * One batched children query per directory (name, mime type, last modified)
     * instead of a separate metadata query per child. SAF providers do IPC per
     * query, so listing hundreds of images used to cost hundreds of round trips.
     */
    private fun listChildren(dir: Path): List<ChildEntry> {
        val uri = runCatching { dir.toUri() }.getOrNull() ?: return physicalChildren(dir)
        if (!uri.toString().startsWith("content:")) return physicalChildren(dir)
        return runCatching {
            val docId = DocumentsContract.getDocumentId(uri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, docId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
            val out = ArrayList<ChildEntry>()
            appCtx.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                val idxName = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val idxMime = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val idxMod = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                while (c.moveToNext()) {
                    val name = (if (idxName >= 0) c.getString(idxName) else null) ?: continue
                    val mime = if (idxMime >= 0) c.getString(idxMime) else null
                    val mod = if (idxMod >= 0 && !c.isNull(idxMod)) c.getLong(idxMod) else 0L
                    out.add(ChildEntry(dir / name, name, mime == DocumentsContract.Document.MIME_TYPE_DIR, mod))
                }
            } ?: return emptyList()
            out
        }.onFailure { logcat(it) }.getOrDefault(emptyList())
    }

    private fun physicalChildren(dir: Path): List<ChildEntry> = runCatching {
        dir.list().map { child ->
            val meta = runCatching { child.metadataOrNull() }.getOrNull()
            ChildEntry(child, child.name, meta?.isDirectory == true, meta?.lastModifiedAtMillis ?: 0L)
        }
    }.onFailure { logcat(it) }.getOrDefault(emptyList())

    private suspend fun scanDirectory(
        directory: Path,
        relDir: String,
        depth: Int,
        previous: Map<String, LocalGallery>,
        scanned: MutableList<LocalGallery>,
    ) {
        if (depth > MAX_SCAN_DEPTH) return
        for (child in listChildren(directory).filter { shouldConsider(it.name) }) {
            val relPath = if (relDir.isEmpty()) child.name else "$relDir/${child.name}"
            if (relPath in ignoredPaths) continue
            try {
                if (child.isDir) {
                    val imageNames = listChildren(child.path)
                        .filter { shouldConsider(it.name) && !it.isDir && isImageName(it.name) }
                        .map { it.name }
                    if (imageNames.isNotEmpty()) {
                        buildEntry(child.path, relPath, true, relDir, previous, child.lastModified, imageNames)?.let(scanned::add)
                    } else {
                        scanDirectory(child.path, relPath, depth + 1, previous, scanned)
                    }
                } else if (isArchiveName(child.name)) {
                    buildEntry(child.path, relPath, false, relDir, previous, child.lastModified, emptyList())?.let(scanned::add)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Skip unreadable subdirectories instead of aborting the whole library scan.
                logcat(t)
            }
        }
    }

    private suspend fun buildEntry(
        path: Path,
        relPath: String,
        isDirectory: Boolean,
        group: String,
        previous: Map<String, LocalGallery>,
        lastModified: Long,
        imageNames: List<String>,
    ): LocalGallery? {
        val id = sha1(relPath)
        val fallbackTitle = stripExtension(relPath.substringAfterLast('/')).ifBlank { "Untitled" }
        val old = previous[relPath]

        if (isDirectory) {
            if (imageNames.isEmpty()) return null
            if (old != null && old.isDirectory && old.lastModified == lastModified && old.pages == imageNames.size &&
                (old.coverKey.isEmpty() || coverFile(id).exists())
            ) {
                return old.copy(group = group)
            }
            val meta = MutableScanMeta()
            readTextFile(path, COMIC_INFO_FILE, 1_048_576)?.let { applyComicInfo(it, meta) }
            readTextFile(path, "metadata.json", 1_048_576)?.let { applyMetadataJson(it, meta) }
            val coverImage = imageNames.sortedWith(Comparator { a, b -> naturalCompare(a, b) }).first()
            val coverBytes = runCatching {
                (path / coverImage).openInputStream().use { readLimited(it, 20 * 1024 * 1024) }
            }.getOrNull()
            val coverKey = if (saveCover(id, coverBytes)) id else ""
            val (gid, token) = parseGalleryLink(meta.webUrl)
            return mergeWithPrevious(
                LocalGallery(
                    id = id,
                    relPath = relPath,
                    isDirectory = true,
                    title = meta.title.ifBlank { fallbackTitle },
                    alternateTitle = meta.alternateTitle,
                    authors = meta.authors.toList(),
                    tags = meta.tags.toList(),
                    language = meta.language,
                    rating = meta.rating,
                    webUrl = meta.webUrl,
                    gid = gid,
                    token = token,
                    pages = imageNames.size,
                    lastModified = lastModified,
                    group = group,
                    coverKey = coverKey,
                    progressPage = old?.progressPage ?: 0,
                    lastReadAt = old?.lastReadAt ?: 0L,
                    matchTried = old?.matchTried ?: false,
                ),
                old,
                group,
            )
        }

        if (old != null && !old.isDirectory && old.lastModified == lastModified &&
            (old.coverKey.isEmpty() || coverFile(id).exists())
        ) {
            return old.copy(group = group)
        }

        val meta = MutableScanMeta()
        var pages = 0
        var coverBytes: ByteArray? = null
        if (isZipName(path.name)) {
            val zip = runCatching { inspectZip(path) }.onFailure { logcat(it) }.getOrNull()
            if (zip != null) {
                zip.comicXml?.let { applyComicInfo(it, meta) }
                zip.metadataJson?.let { applyMetadataJson(it, meta) }
                pages = zip.imageCount
                coverBytes = zip.coverBytes
            }
        }
        if (pages <= 0) {
            val native = runCatching { inspectNative(path) }.onFailure { logcat(it) }.getOrNull()
            if (native != null) {
                pages = native.pageCount
                if (coverBytes == null) coverBytes = native.coverBytes
            }
        }
        if (pages <= 0) pages = meta.declaredPages
        val coverKey = if (saveCover(id, coverBytes)) id else ""
        val (gid, token) = parseGalleryLink(meta.webUrl)
        return mergeWithPrevious(
            LocalGallery(
                id = id,
                relPath = relPath,
                isDirectory = false,
                title = meta.title.ifBlank { fallbackTitle },
                alternateTitle = meta.alternateTitle,
                authors = meta.authors.toList(),
                tags = meta.tags.toList(),
                language = meta.language,
                rating = meta.rating,
                webUrl = meta.webUrl,
                gid = gid,
                token = token,
                pages = pages,
                lastModified = lastModified,
                group = group,
                coverKey = coverKey,
                progressPage = old?.progressPage ?: 0,
                lastReadAt = old?.lastReadAt ?: 0L,
                matchTried = old?.matchTried ?: false,
            ),
            old,
            group,
        )
    }

    private fun mergeWithPrevious(scanned: LocalGallery, old: LocalGallery?, group: String): LocalGallery {
        if (old == null) return scanned
        if (old.unlinked) {
            return scanned.copy(
                group = group,
                webUrl = null,
                gid = 0,
                token = "",
                matchedOnline = false,
                unlinked = true,
            )
        }
        if (old.matchedOnline && old.gid > 0 && old.token.isNotBlank()) {
            return scanned.copy(
                group = group,
                title = old.title,
                alternateTitle = old.alternateTitle ?: scanned.alternateTitle,
                authors = old.authors.ifEmpty { scanned.authors },
                tags = old.tags.ifEmpty { scanned.tags },
                language = old.language ?: scanned.language,
                rating = old.rating ?: scanned.rating,
                webUrl = old.webUrl ?: scanned.webUrl,
                gid = old.gid,
                token = old.token,
                matchedOnline = true,
                matchTried = true,
                unlinked = false,
            )
        }
        return scanned
    }


    private fun naturalCompare(a: String, b: String): Int {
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


    /**
     * Reads the central directory via [ZipFile] (seekable, only directory + cover
     * bytes read) and falls back to streaming when the SAF fd cannot be reopened.
     * The old pure-ZipInputStream pass decompressed every image to count pages.
     */
    private fun inspectZip(path: Path): ZipInspection = runCatching { inspectZipRandomAccess(path) }
        .getOrElse { inspectZipStream(path) }

    private fun inspectZipRandomAccess(path: Path): ZipInspection {
        val pfd = path.openFileDescriptor("r")
        val zip = try {
            ZipFile(java.io.File("/proc/self/fd/${pfd.fd}"))
        } catch (t: Throwable) {
            pfd.close()
            throw t
        }
        try {
            val imageEntries = zip.entries().asSequence()
                .filter { e ->
                    !e.isDirectory && !e.name.startsWith("__MACOSX/") && isImageName(e.name.substringAfterLast('/'))
                }
                .sortedWith(Comparator { a, b -> naturalCompare(a.name.substringAfterLast('/'), b.name.substringAfterLast('/')) })
                .toList()
            var comicXml: String? = null
            var metadataJson: String? = null
            zip.entries().asSequence().forEach { e ->
                if (!e.isDirectory && !e.name.startsWith("__MACOSX/")) {
                    val base = e.name.substringAfterLast('/')
                    when {
                        base.equals(COMIC_INFO_FILE, ignoreCase = true) && comicXml == null ->
                            zip.getInputStream(e).use { input -> comicXml = readLimited(input, 1_048_576)?.toString(Charsets.UTF_8) }
                        base.equals("metadata.json", ignoreCase = true) && metadataJson == null ->
                            zip.getInputStream(e).use { input -> metadataJson = readLimited(input, 1_048_576)?.toString(Charsets.UTF_8) }
                    }
                }
            }
            val coverBytes = imageEntries.firstOrNull()?.let { first ->
                runCatching { zip.getInputStream(first).use { input -> readLimited(input, 20 * 1024 * 1024) } }.getOrNull()
            }
            return ZipInspection(imageEntries.size, coverBytes, comicXml, metadataJson)
        } finally {
            runCatching { zip.close() }
            runCatching { pfd.close() }
        }
    }

    private fun inspectZipStream(path: Path): ZipInspection {
        var imageCount = 0
        var coverBytes: ByteArray? = null
        var comicXml: String? = null
        var metadataJson: String? = null
        path.openInputStream().use { input ->
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    val name = entry.name
                    if (!entry.isDirectory && !name.startsWith("__MACOSX/")) {
                        val base = name.substringAfterLast('/')
                        when {
                            base.equals(COMIC_INFO_FILE, ignoreCase = true) && comicXml == null -> {
                                comicXml = readLimited(zip, 1_048_576)?.toString(Charsets.UTF_8)
                            }
                            base.equals("metadata.json", ignoreCase = true) && metadataJson == null -> {
                                metadataJson = readLimited(zip, 1_048_576)?.toString(Charsets.UTF_8)
                            }
                            isImageName(base) -> {
                                imageCount++
                                if (coverBytes == null) coverBytes = readLimited(zip, 20 * 1024 * 1024)
                            }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        }
        return ZipInspection(imageCount, coverBytes, comicXml, metadataJson)
    }

    private suspend fun inspectNative(path: Path): NativeInspection {
        val reader = openArchiveForReading(path, sort = false)
        try {
            val count = reader.pageCount
            val coverBytes = if (count > 0) runCatching {
                if (reader.needsPassword) null else reader.read(0).use { page -> page.buffer.copyBytes() }
            }.getOrNull() else null
            return NativeInspection(count, coverBytes)
        } finally {
            runCatching { reader.close() }
        }
    }

    private fun saveCover(id: String, bytes: ByteArray?): Boolean {
        if (bytes == null || bytes.isEmpty()) return false
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
            var sample = 1
            while (bounds.outWidth / sample > 720 || bounds.outHeight / sample > 720) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return false
            val maxEdge = 480f
            val scale = minOf(1f, maxEdge / maxOf(bitmap.width, bitmap.height).toFloat())
            val scaled = if (scale < 1f) {
                val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
                val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, width, height, true).also {
                    if (it !== bitmap) bitmap.recycle()
                }
            } else {
                bitmap
            }
            coversDir().mkdirs()
            FileOutputStream(coverFile(id)).use { output ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 82, output)
            }
            scaled.recycle()
            true
        }.onFailure { logcat(it) }.getOrDefault(false)
    }

    suspend fun importArchives(uris: List<Uri>, deleteSources: Boolean): Int = withContext(Dispatchers.IO) {
        val root = rootPath() ?: throw IllegalStateException("Local library folder is not configured")
        check(root.isDirectory) { "Local library folder is unavailable" }
        val resolver = appCtx.contentResolver
        ensureLoaded()
        val beforeIds = _items.value.map { it.id }.toSet()
        var imported = 0
        for (uri in uris) {
            val name = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: continue
            if (!isArchiveName(name)) continue
            val target = uniquePath(root, name)
            try {
                val input = resolver.openInputStream(uri) ?: continue
                input.use { source ->
                    target.openOutputStream().use { destination ->
                        source.copyTo(destination)
                    }
                }
            } catch (e: Throwable) {
                runCatching { target.delete() }
                throw e
            }
            imported++
            if (deleteSources) {
                runCatching { resolver.delete(uri, null, null) }.onFailure { logcat(it) }
            }
        }
        if (imported > 0) {
            refresh()
            if (Settings.localLibraryAutoMatch.value) {
                enqueueAutoMatch(newUnlinkedIds(beforeIds))
            }
        }
        imported
    }

    suspend fun importFolder(treeUri: Uri, deleteSources: Boolean): Int = withContext(Dispatchers.IO) {
        val root = rootPath() ?: throw IllegalStateException("Local library folder is not configured")
        check(root.isDirectory) { "Local library folder is unavailable" }
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        val source = documentUri.toOkioPath()
        check(source.isDirectory) { "Source folder is unavailable" }
        val name = queryDisplayName(documentUri)?.trim().orEmpty().ifEmpty { "Imported folder" }
        val destination = uniquePath(root, name)
        ensureLoaded()
        val beforeIds = _items.value.map { it.id }.toSet()
        val copied = copyTree(source, destination, 0)
        if (copied > 0) {
            if (deleteSources) deleteTree(source)
            refresh()
            if (Settings.localLibraryAutoMatch.value) {
                enqueueAutoMatch(newUnlinkedIds(beforeIds))
            }
            1
        } else {
            runCatching { destination.delete() }
            0
        }
    }

    private fun copyTree(source: Path, destination: Path, depth: Int): Int {
        destination.mkdirs()
        var copied = 0
        for (child in source.list()) {
            val name = child.name
            if (!shouldConsider(name)) continue
            val meta = child.metadataOrNull() ?: continue
            if (meta.isDirectory) {
                if (depth < MAX_SCAN_DEPTH) copied += copyTree(child, destination / name, depth + 1)
            } else {
                val target = destination / name
                child.openInputStream().use { input ->
                    target.openOutputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                copied++
            }
        }
        return copied
    }

    private fun deleteTree(path: Path) {
        val meta = path.metadataOrNull() ?: return
        if (meta.isDirectory) {
            path.list().forEach { child -> runCatching { deleteTree(child) } }
        }
        runCatching { path.delete() }
    }

    suspend fun remove(gallery: LocalGallery, deleteFile: Boolean): Boolean {
        val result = removeAll(listOf(gallery.id), deleteFile)
        check(result.failed == 0) { "Failed to delete ${gallery.relPath}" }
        return result.removed > 0
    }

    /**
     * Removes [ids] from the local library in one pass.
     *
     * When [deleteFiles] is false the entries are only hidden: the archives or
     * folders stay on disk and the local metadata, cover and reading progress
     * are kept so [unhide] can bring them back. When true, both the files on
     * disk and everything built locally for them (index entry, cover, progress)
     * are deleted.
     */
    suspend fun removeAll(ids: Collection<String>, deleteFiles: Boolean): LocalRemovalResult =
        withContext(Dispatchers.IO) {
            ensureLoaded()
            val targets = _items.value.filter { it.id in ids }
            if (targets.isEmpty()) return@withContext LocalRemovalResult(0, 0)
            val root = if (deleteFiles) {
                val path = rootPath() ?: throw IllegalStateException("Local library folder is not configured")
                check(path.isDirectory) { "Local library folder is unavailable" }
                path
            } else {
                null
            }
            val removed = mutableSetOf<String>()
            val hiddenList = _hidden.value.toMutableList()
            var failed = 0
            for (item in targets) {
                if (deleteFiles && root != null) {
                    val target = root / item.relPath
                    try {
                        deleteTree(target)
                        check(!target.exists()) { "Failed to delete ${item.relPath}" }
                    } catch (e: Throwable) {
                        logcat(e)
                        failed++
                        continue
                    }
                    runCatching { coverFile(item.id).delete() }.onFailure { logcat(it) }
                    hiddenList.removeAll { it.id == item.id || it.relPath == item.relPath }
                } else {
                    hiddenList.removeAll { it.id == item.id }
                    hiddenList += item
                }
                removed += item.id
            }
            if (removed.isNotEmpty()) {
                val remaining = _items.value.filterNot { it.id in removed }
                _items.value = remaining
                _hidden.value = hiddenList
                ignoredPaths = hiddenList.mapTo(mutableSetOf()) { it.relPath }
                _ignored.value = ignoredPaths
                _matchingIds.value = _matchingIds.value - removed
                writeIndex(remaining)
                if (deleteFiles) {
                    logcat("LocalLibrary") { "deleted=${removed.size} failed=$failed" }
                } else {
                    logcat("LocalLibrary") { "hidden=${hiddenList.size} count=${removed.size}" }
                }
            }
            LocalRemovalResult(removed.size, failed)
        }

    /**
     * Restores hidden entries back to the local list. Entries whose files are
     * gone are dropped together with their covers. Returns the number restored.
     */
    suspend fun unhide(ids: Collection<String>): Int = withContext(Dispatchers.IO) {
        ensureLoaded()
        val root = rootPath() ?: throw IllegalStateException("Local library folder is not configured")
        check(root.isDirectory) { "Local library folder is unavailable" }
        val idSet = ids.toSet()
        val oldHidden = _hidden.value
        val restored = mutableListOf<LocalGallery>()
        val remaining = mutableListOf<LocalGallery>()
        for (item in oldHidden) {
            if (item.id !in idSet) {
                remaining += item
            } else if ((root / item.relPath).exists()) {
                restored += item
            } else {
                runCatching { coverFile(item.id).delete() }.onFailure { logcat(it) }
            }
        }
        if (restored.isEmpty() && remaining.size == oldHidden.size) return@withContext 0
        _hidden.value = remaining
        ignoredPaths = remaining.mapTo(mutableSetOf()) { it.relPath }
        _ignored.value = ignoredPaths
        if (restored.isNotEmpty()) {
            val restoredPaths = restored.mapTo(mutableSetOf()) { it.relPath }
            val merged = _items.value.filterNot { it.relPath in restoredPaths } + restored
            _items.value = merged
            writeIndex(merged)
            // Rescan keeps metadata fresh while the restored progress and matching survive via previous items.
            refresh()
        } else {
            writeIndex(_items.value)
        }
        restored.size
    }

    suspend fun restoreIgnored() = withContext(Dispatchers.IO) {
        ensureLoaded()
        val ids = _hidden.value.map { it.id }
        if (ids.isNotEmpty()) unhide(ids)
    }

    suspend fun saveProgress(id: String, page: Int) = withContext(Dispatchers.IO) {
        ensureLoaded()
        val updated = _items.value.map { item ->
            if (item.id == id) {
                item.copy(progressPage = page.coerceAtLeast(0), lastReadAt = System.currentTimeMillis())
            } else {
                item
            }
        }
        _items.value = updated
        writeIndex(updated)
    }

    private fun newUnlinkedIds(beforeIds: Set<String>): List<String> = _items.value
        .filter { it.id !in beforeIds && (it.gid <= 0 || it.token.isBlank()) && !it.unlinked }
        .map { it.id }

    fun unlinkedIds(): List<String> = _items.value
        .filter { (it.gid <= 0 || it.token.isBlank()) && !it.unlinked }
        .map { it.id }

    fun enqueueAutoMatch(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val accepted = mutableListOf<String>()
        synchronized(matchLock) {
            val validIds = _items.value
                .filter { item ->
                    item.id in ids && (item.gid <= 0 || item.token.isBlank()) && !item.unlinked
                }
                .map { it.id }
            for (id in validIds) {
                if (queuedMatchIds.add(id)) {
                    accepted += id
                    matchQueue.trySend(id)
                }
            }
            if (!matchWorkerStarted) {
                matchWorkerStarted = true
                matchScope.launch { runMatchWorker() }
            }
        }
        if (accepted.isNotEmpty()) {
            _matchingIds.value = _matchingIds.value + accepted
        }
    }

    private suspend fun runMatchWorker() {
        for (id in matchQueue) {
            try {
                delay(2000)
                runAutoMatch(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(e)
            } finally {
                synchronized(matchLock) { queuedMatchIds.remove(id) }
                _matchingIds.value = _matchingIds.value - id
            }
        }
    }

    private suspend fun runAutoMatch(id: String) {
        ensureLoaded()
        val current = _items.value.firstOrNull { it.id == id } ?: return
        if (current.unlinked || (current.gid > 0 && current.token.isNotBlank())) return
        val detail = runCatching { LocalOnlineMatcher.findOnlineDetail(current) }.getOrNull()
        val target = _items.value.firstOrNull { it.id == id } ?: return
        if (target.gid > 0 && target.token.isNotBlank()) return
        if (detail != null) {
            replaceItem(id) { LocalOnlineMatcher.applyDetail(it, detail, overwriteAll = false) }
            logcat("LocalMatch") { "auto bound gid=${detail.gid}" }
        } else {
            replaceItem(id) { it.copy(matchTried = true) }
            logcat("LocalMatch") { "auto unresolved id=$id" }
        }
    }

    suspend fun bindOnline(itemId: String, gid: Long, token: String): Boolean = withContext(Dispatchers.IO) {
        ensureLoaded()
        val detail = LocalOnlineMatcher.fetchDetail(gid, token)
        if (detail == null) {
            logcat("LocalMatch") { "manual bind detail failed gid=$gid" }
            return@withContext false
        }
        if (_items.value.none { it.id == itemId }) return@withContext false
        replaceItem(itemId) { LocalOnlineMatcher.applyDetail(it, detail, overwriteAll = true) }
        logcat("LocalMatch") { "manual bound gid=$gid" }
        true
    }

    suspend fun unbindOnline(itemId: String) = withContext(Dispatchers.IO) {
        ensureLoaded()
        replaceItem(itemId) { item ->
            item.copy(
                webUrl = null,
                gid = 0,
                token = "",
                matchedOnline = false,
                matchTried = false,
                unlinked = true,
            )
        }
    }

    private fun replaceItem(id: String, transform: (LocalGallery) -> LocalGallery) {
        val updated = _items.value.map { item -> if (item.id == id) transform(item) else item }
        _items.value = updated
        writeIndex(updated)
    }

    private fun uniquePath(root: Path, name: String): Path {
        val cleanName = name.trim().ifEmpty { "Untitled" }
        val dot = cleanName.lastIndexOf('.')
        val stem = if (dot > 0) cleanName.substring(0, dot) else cleanName
        val ext = if (dot > 0) cleanName.substring(dot) else ""
        var candidate = root / cleanName
        var index = 1
        while (candidate.exists()) {
            candidate = root / "$stem ($index)$ext"
            index++
        }
        return candidate
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        appCtx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: runCatching { uri.toOkioPath().displayName }.getOrNull()
}
