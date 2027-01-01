package com.hippo.ehviewer.local

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.net.toUri
import com.ehviewer.core.files.delete
import com.ehviewer.core.files.exists
import com.ehviewer.core.files.isDirectory
import com.ehviewer.core.files.list
import com.ehviewer.core.files.metadataOrNull
import com.ehviewer.core.files.mkdirs
import com.ehviewer.core.files.moveTo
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
import java.io.IOException
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.tarsin.coroutines.runSuspendCatching
import okio.Path
import okio.Path.Companion.toOkioPath
import splitties.init.appCtx


data class LocalRemovalResult(val removed: Int, val failed: Int)

enum class ArchiveImportDuplicatePolicy { Skip, Replace, Copy }

object LocalLibrary {
    private const val SLOW_ENTRY_MS = 200L
    private const val AUTO_MATCH_INTERVAL_MS = 2000L
    private val _items = MutableStateFlow<List<LocalGallery>>(emptyList())
    val items = _items.asStateFlow()
    private val _hidden = MutableStateFlow<List<LocalGallery>>(emptyList())
    val hidden = _hidden.asStateFlow()
    private val _matchingIds = MutableStateFlow<Set<String>>(emptySet())
    val matchingIds = _matchingIds.asStateFlow()

    private val matchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val libraryLock = Any()
    private val refreshMutex = Mutex()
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

    suspend fun hasRootChanged(): Boolean = withContext(Dispatchers.IO) {
        val root = rootPath() ?: return@withContext false
        val modified = runCatching { root.metadataOrNull()?.lastModifiedAtMillis ?: 0L }.getOrDefault(0L)
        lastRootModified != 0L && modified != 0L && modified != lastRootModified
    }

    fun coverFile(id: String): File = File(File(appCtx.filesDir, "local_covers"), "$id.jpg")

    private fun coversDir() = File(appCtx.filesDir, "local_covers")

    private fun indexFile() = File(File(appCtx.filesDir, "local_library").apply { mkdirs() }, "index.json")

    suspend fun ensureLoaded() {
        if (loaded) return
        withContext(Dispatchers.IO) {
            synchronized(libraryLock) {
                if (loaded) return@withContext
                val stored = runCatching {
                    json.decodeFromString(LocalIndex.serializer(), indexFile().readText())
                }.getOrNull()
                _items.value = stored?.items.orEmpty()
                val storedHidden = resolveHiddenEntries(stored)
                _hidden.value = storedHidden
                ignoredPaths = storedHidden.mapTo(mutableSetOf()) { it.relPath }
                lastRootModified = stored?.rootModified ?: 0L
                loaded = true
            }
        }
    }

    private fun writeIndex(list: List<LocalGallery>) {
        runCatching {
            val hiddenList = _hidden.value
            val target = indexFile()
            val payload = json.encodeToString(
                LocalIndex.serializer(),
                LocalIndex(list, hiddenList.map { it.relPath }, hiddenList, lastRootModified),
            ).toByteArray(Charsets.UTF_8)
            val temp = File(target.parentFile, "${target.name}.tmp")
            FileOutputStream(temp).use { output ->
                output.write(payload)
                output.fd.sync()
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                throw IOException("Failed to replace local library index")
            }
        }.onFailure { logcat(it) }
    }

    suspend fun refresh(rootOverride: String? = null): Int = withContext(Dispatchers.IO) {
        refreshMutex.withLock {
            val refreshStartMs = SystemClock.elapsedRealtime()
            ensureLoaded()
            val root = rootPath(rootOverride ?: Settings.localLibraryUri.value)
                ?: throw IllegalStateException("Local library folder is not configured")
            // List the root before touching hidden entries: an unavailable root (revoked
            // SAF permission, unmounted storage) throws here and keeps the stored index
            // and hidden covers instead of treating every hidden file as deleted.
            val rootChildren = listChildren(root)
            val currentHidden = synchronized(libraryLock) { _hidden.value }
            val survivingHidden = currentHidden.filter { (root / it.relPath).exists() }
            if (survivingHidden.size != currentHidden.size) {
                val survivingIds = survivingHidden.mapTo(mutableSetOf()) { it.id }
                val deletedHiddenIds = currentHidden.filter { it.id !in survivingIds }.mapTo(mutableSetOf()) { it.id }
                currentHidden.filter { it.id in deletedHiddenIds }.forEach { stale ->
                    runCatching { coverFile(stale.id).delete() }.onFailure { logcat(it) }
                }
                synchronized(libraryLock) {
                    val updatedHidden = _hidden.value.filterNot { it.id in deletedHiddenIds }
                    _hidden.value = updatedHidden
                    ignoredPaths = updatedHidden.mapTo(mutableSetOf()) { it.relPath }
                }
            }
            val sameRoot = rootOverride == null || rootOverride == Settings.localLibraryUri.value
            val previous = synchronized(libraryLock) {
                if (sameRoot) _items.value.associateBy { it.relPath } else emptyMap()
            }
            val scanned = mutableListOf<LocalGallery>()
            val stats = ScanStats()
            logcat("LocalScan") { "refresh start root=${root.name} previous=${previous.size} hidden=${ignoredPaths.size} maxDepth=$MAX_SCAN_DEPTH" }
            scanDirectory(root, "", 0, previous, scanned, stats, rootChildren)
            val hiddenCoverKeys = synchronized(libraryLock) { _hidden.value.map { it.coverKey } }
            val keepCovers = buildSet {
                scanned.mapTo(this) { it.coverKey }
                addAll(hiddenCoverKeys)
            }.filterTo(mutableSetOf()) { it.isNotEmpty() }
            coversDir().listFiles()?.forEach { file ->
                if (file.isFile && file.nameWithoutExtension !in keepCovers) {
                    runCatching { file.delete() }.onFailure { logcat(it) }
                }
            }
            val previousIds = previous.values.mapTo(mutableSetOf()) { it.id }
            val rootModified = runCatching { root.metadataOrNull()?.lastModifiedAtMillis ?: 0L }.getOrDefault(0L)
            val mergedScanned = synchronized(libraryLock) {
                val latest = if (sameRoot) _items.value.associateBy { it.id } else emptyMap()
                val hiddenIds = _hidden.value.mapTo(mutableSetOf()) { it.id }
                scanned.mapNotNull { item ->
                    if (item.id in hiddenIds) return@mapNotNull null
                    val current = latest[item.id]
                    if (current == null && item.id in previousIds) return@mapNotNull null
                    if (current == null) return@mapNotNull item
                    // Keep reading progress and online matches updated while the scan was
                    // running instead of overwriting them with the scan-start snapshot.
                    var merged = mergeWithPrevious(item, current, item.group).copy(
                        matchTried = item.matchTried || current.matchTried,
                    )
                    if (current.lastReadAt > merged.lastReadAt) {
                        merged = merged.copy(progressPage = current.progressPage, lastReadAt = current.lastReadAt)
                    }
                    merged
                }.also { merged ->
                    lastRootModified = rootModified
                    _items.value = merged
                    writeIndex(merged)
                }
            }
            // Newly discovered galleries (picked root, refresh, imports) get matched in the
            // background when the setting is on, so shelves show online titles and metadata.
            val newlyScanned = mergedScanned.filter { it.id !in previousIds }.map { it.id }
            if (Settings.localLibraryAutoMatch.value && newlyScanned.isNotEmpty()) {
                enqueueAutoMatch(newlyScanned)
            }
            logcat("LocalScan") {
                "refresh done root=${root.name} scanned=${mergedScanned.size} folders=${stats.folders} archives=${stats.archives} " +
                    "dirs=${stats.dirsVisited} ignored=${ignoredPaths.size} errors=${stats.errors} " +
                    "depthSkipped=${stats.depthSkipped} previous=${previous.size} costMs=${SystemClock.elapsedRealtime() - refreshStartMs}"
            }
            mergedScanned.size
        }
    }

    private class ScanStats {
        var dirsVisited = 0
        var folders = 0
        var archives = 0
        var errors = 0
        var depthSkipped = 0
    }

    private class ChildEntry(
        val path: Path,
        val name: String,
        val isDir: Boolean,
        val lastModified: Long,
        val mime: String? = null,
    )

    /**
     * One batched children query per directory (name, mime type, last modified)
     * instead of a separate metadata query per child. SAF providers do IPC per
     * query, so listing hundreds of images used to cost hundreds of round trips.
     * Failures propagate so a root that cannot be listed shows an error instead
     * of silently looking empty; scanDirectory catches per-subdirectory failures.
     */
    private fun listChildren(dir: Path): List<ChildEntry> {
        val uri = runCatching { dir.toUri() }.getOrNull() ?: return physicalChildren(dir)
        if (!uri.toString().startsWith("content:")) return physicalChildren(dir)
        var docId = DocumentsContract.getDocumentId(uri)
        if (uri.authority == "com.wa2c.android.cifsdocumentsprovider.documents") docId += '/'
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(uri, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val out = ArrayList<ChildEntry>()
        val cursor = appCtx.contentResolver.query(childrenUri, projection, null, null, null)
            ?: throw IOException("Failed to query children of $dir")
        cursor.use { c ->
            val idxName = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val idxMime = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            val idxMod = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            while (c.moveToNext()) {
                val name = (if (idxName >= 0) c.getString(idxName) else null) ?: continue
                val mime = if (idxMime >= 0) c.getString(idxMime) else null
                val mod = if (idxMod >= 0 && !c.isNull(idxMod)) c.getLong(idxMod) else 0L
                out.add(ChildEntry(dir / name, name, mime == DocumentsContract.Document.MIME_TYPE_DIR, mod, mime))
            }
        }
        // Some SAF providers omit MIME_TYPE_DIR for folders; resolve it after the
        // cursor is closed so every caller sees the same directory flag.
        return out.map { entry ->
            if (entry.mime == null && !entry.isDir &&
                runCatching { entry.path.metadataOrNull()?.isDirectory }.getOrDefault(false) == true
            ) {
                ChildEntry(entry.path, entry.name, true, entry.lastModified, entry.mime)
            } else {
                entry
            }
        }
    }

    private fun readEntryText(entry: ChildEntry, limit: Int): String? = runCatching {
        entry.path.openInputStream().use { input ->
            readLimited(input, limit)?.toString(Charsets.UTF_8)
        }
    }.getOrNull()

    private fun physicalChildren(dir: Path): List<ChildEntry> = dir.list().map { child ->
        val meta = runCatching { child.metadataOrNull() }.getOrNull()
        ChildEntry(child, child.name, meta?.isDirectory == true, meta?.lastModifiedAtMillis ?: 0L)
    }

    private suspend fun scanDirectory(
        directory: Path,
        relDir: String,
        depth: Int,
        previous: Map<String, LocalGallery>,
        scanned: MutableList<LocalGallery>,
        stats: ScanStats,
        listedChildren: List<ChildEntry>? = null,
    ) {
        if (depth > MAX_SCAN_DEPTH) {
            stats.depthSkipped++
            logcat("LocalScan") { "depth limit rel=$relDir depth=$depth" }
            return
        }
        stats.dirsVisited++
        for (child in (listedChildren ?: listChildren(directory)).filter { shouldConsider(it.name) }) {
            val relPath = if (relDir.isEmpty()) child.name else "$relDir/${child.name}"
            if (relPath in ignoredPaths) continue
            try {
                if (child.isDir) {
                    val children = listChildren(child.path)
                    val directFiles = children.filter { shouldConsider(it.name) && !it.isDir }
                    val imageNames = directFiles.filter { isImageName(it.name) }.map { it.name }
                    val archiveNames = directFiles.filter { isArchiveName(it.name) }.map { it.name }
                    val subdirs = children.count { shouldConsider(it.name) && it.isDir }
                    // Only a leaf folder of images is a gallery. A folder holding archives
                    // or subfolders is a container, so a stray cover image cannot hide
                    // the archives or chapters next to it.
                    if (imageNames.isNotEmpty() && archiveNames.isEmpty() && subdirs == 0) {
                        val start = SystemClock.elapsedRealtime()
                        buildEntry(child.path, relPath, true, relDir, previous, child.lastModified, imageNames, children)?.let {
                            scanned.add(it)
                            stats.folders++
                            val cost = SystemClock.elapsedRealtime() - start
                            if (cost >= SLOW_ENTRY_MS) logcat("LocalScan") { "folder rel=$relPath pages=${it.pages} costMs=$cost" }
                        }
                    } else {
                        if (imageNames.isNotEmpty()) {
                            logcat("LocalScan") { "container rel=$relPath images=${imageNames.size} archives=${archiveNames.size} subdirs=$subdirs" }
                        }
                        scanDirectory(child.path, relPath, depth + 1, previous, scanned, stats, children)
                    }
                } else if (isArchiveName(child.name)) {
                    val start = SystemClock.elapsedRealtime()
                    val entry = buildEntry(child.path, relPath, false, relDir, previous, child.lastModified, emptyList(), emptyList())
                    if (entry != null) {
                        scanned.add(entry)
                        stats.archives++
                        val cost = SystemClock.elapsedRealtime() - start
                        if (cost >= SLOW_ENTRY_MS || entry.pages <= 0) {
                            logcat("LocalScan") { "archive rel=$relPath pages=${entry.pages} costMs=$cost" }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // Skip unreadable subdirectories instead of aborting the whole library scan.
                stats.errors++
                logcat("LocalScan") { "scan error rel=$relPath: ${t.javaClass.simpleName}: ${t.message}" }
                logcat("LocalScan", t)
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
        children: List<ChildEntry>,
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
            children.firstOrNull { it.name.equals(COMIC_INFO_FILE, ignoreCase = true) && !it.isDir }
                ?.let { readEntryText(it, 1_048_576) }?.let { applyComicInfo(it, meta) }
            children.firstOrNull { it.name.equals("metadata.json", ignoreCase = true) && !it.isDir }
                ?.let { readEntryText(it, 1_048_576) }?.let { applyMetadataJson(it, meta) }
            val coverImage = imageNames.sortedWith(Comparator { a, b -> naturalCompare(a, b) }).first()
            val coverBytes = runCatching {
                (path / coverImage).openInputStream().use { readLimited(it, COVER_READ_LIMIT) }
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
            val zip = runSuspendCatching { inspectZip(path) }.onFailure { logcat(it) }.getOrNull()
            if (zip != null) {
                zip.comicXml?.let { applyComicInfo(it, meta) }
                zip.metadataJson?.let { applyMetadataJson(it, meta) }
                pages = zip.imageCount
                coverBytes = zip.coverBytes
            }
        }
        if (pages <= 0) {
            val native = runSuspendCatching { inspectNative(path) }.onFailure { logcat(it) }.getOrNull()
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


    /**
     * Reads the central directory through the SAF file descriptor and only
     * decompresses the requested entries. When the descriptor cannot be seeked
     * or has an unusual layout, falls back to the libarchive reader (same mmap
     * path as the reader) before the expensive streaming pass, which must stay
     * the last resort for pipe-backed document providers.
     */
    private suspend fun inspectZip(path: Path): ZipInspection =
        runCatching { inspectZipRandomAccess(path) }
            .getOrElse { seekFailure ->
                logcat("LocalScan") {
                    "zip seek failed rel=${path.name}: ${seekFailure.javaClass.simpleName}: ${seekFailure.message}"
                }
                val native = runSuspendCatching { inspectNative(path, sort = true) }
                    .onFailure { failure ->
                        logcat("LocalScan") {
                            "zip native fallback failed rel=${path.name}: ${failure.javaClass.simpleName}: ${failure.message}"
                        }
                    }
                    .getOrNull()
                if (native != null && native.pageCount > 0) {
                    logcat("LocalScan") { "zip native fallback rel=${path.name} pages=${native.pageCount}" }
                    ZipInspection(native.pageCount, native.coverBytes, null, null)
                } else {
                    logcat("LocalScan") { "zip stream fallback rel=${path.name}" }
                    inspectZipStream(path)
                }
            }

    private fun inspectZipRandomAccess(path: Path): ZipInspection {
        val pfd = path.openFileDescriptor("r")
        val size = pfd.statSize
        if (size <= 0) {
            pfd.close()
            throw IOException("Archive is not seekable")
        }
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
            val reader = ZipFdReader(input.channel, size)
            val entries = reader.entries()
            val imageEntries = entries.asSequence()
                .filter { e ->
                    !e.isDirectory && !e.name.startsWith("__MACOSX/") && isImageName(e.name.substringAfterLast('/'))
                }
                .sortedWith(Comparator { a, b -> naturalCompare(a.name.substringAfterLast('/'), b.name.substringAfterLast('/')) })
                .toList()
            var comicXml: String? = null
            var metadataJson: String? = null
            entries.forEach { e ->
                if (!e.isDirectory && !e.name.startsWith("__MACOSX/")) {
                    val base = e.name.substringAfterLast('/')
                    when {
                        base.equals(COMIC_INFO_FILE, ignoreCase = true) && comicXml == null ->
                            comicXml = runCatching { reader.read(e, 1_048_576)?.toString(Charsets.UTF_8) }.getOrNull()
                        base.equals("metadata.json", ignoreCase = true) && metadataJson == null ->
                            metadataJson = runCatching { reader.read(e, 1_048_576)?.toString(Charsets.UTF_8) }.getOrNull()
                    }
                }
            }
            val coverBytes = imageEntries.firstOrNull()?.let { first ->
                runCatching { reader.read(first, COVER_READ_LIMIT) }.getOrNull()
            }
            return ZipInspection(imageEntries.size, coverBytes, comicXml, metadataJson)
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
                                if (coverBytes == null) coverBytes = readLimited(zip, COVER_READ_LIMIT)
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

    private suspend fun inspectNative(path: Path, sort: Boolean = false): NativeInspection {
        val reader = openArchiveForReading(path, sort = sort)
        try {
            val count = reader.pageCount
            val coverBytes = if (count > 0) runSuspendCatching {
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

    private fun importArchiveName(uri: Uri): String? {
        val name = (queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: return null)
            .substringAfterLast('/')
            .trim()
        return name.takeIf(::isArchiveName)
    }

    /** Names of selected archives that would collide with an existing file in the library root. */
    suspend fun findDuplicateArchives(uris: List<Uri>): List<String> = withContext(Dispatchers.IO) {
        val root = rootPath() ?: return@withContext emptyList()
        val existing = runCatching { listChildren(root) }.getOrDefault(emptyList()).mapTo(mutableSetOf()) { it.name }
        uris.mapNotNull { uri -> importArchiveName(uri)?.takeIf { it in existing } }.distinct()
    }

    suspend fun importArchives(
        uris: List<Uri>,
        deleteSources: Boolean,
        duplicatePolicy: ArchiveImportDuplicatePolicy = ArchiveImportDuplicatePolicy.Skip,
    ): Int = withContext(Dispatchers.IO) {
        val root = rootPath() ?: throw IllegalStateException("Local library folder is not configured")
        val resolver = appCtx.contentResolver
        ensureLoaded()
        var imported = 0
        for (uri in uris) {
            val name = importArchiveName(uri) ?: continue
            // Files already under the library root need no copy; copying them would
            // either duplicate the archive or fail trying to create a subpath in root.
            if (isInsideRoot(uri, root)) {
                imported++
                continue
            }
            val existing = root / name
            val hasExisting = existing.exists()
            if (hasExisting && duplicatePolicy == ArchiveImportDuplicatePolicy.Skip) continue
            val replacing = hasExisting && duplicatePolicy == ArchiveImportDuplicatePolicy.Replace
            // Stage a replacement under a hidden temp name first; the old archive is only
            // removed after the new bytes are complete, so a failed copy cannot lose it.
            val target = if (replacing) {
                uniquePath(root, ".import-${System.nanoTime()}.tmp")
            } else {
                uniquePath(root, name)
            }
            val moved = deleteSources && tryMoveDocument(uri, target)
            if (!moved) {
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
            }
            if (replacing) {
                // Rename to a visible archive name before touching the old file. Providers that
                // refuse deletion or the final rename leave a normal (1) copy instead of losing data.
                val stagedArchive = uniquePath(root, name)
                val staged = runCatching { target moveTo stagedArchive }.isSuccess && stagedArchive.exists()
                if (!staged) {
                    runCatching { target.delete() }
                    throw IOException("Failed to prepare imported archive: $name")
                }
                if (runCatching { existing.delete() }.isSuccess) {
                    val replaced = runCatching { stagedArchive moveTo existing }.isSuccess && existing.exists()
                    if (!replaced) {
                        logcat("LocalLibrary") { "Replacing $name failed, kept ${stagedArchive.name}" }
                    }
                }
            }
            imported++
            if (deleteSources && !moved) {
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
                    .recoverCatching { resolver.delete(uri, null, null) }
                    .onFailure { logcat(it) }
            }
        }
        if (imported > 0) {
            refresh()
        }
        imported
    }

    suspend fun importFolder(treeUri: Uri, deleteSources: Boolean): Int = withContext(Dispatchers.IO) {
        val root = rootPath() ?: throw IllegalStateException("Local library folder is not configured")
        val documentUri = DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            DocumentsContract.getTreeDocumentId(treeUri),
        )
        val source = documentUri.toOkioPath()
        check(source.isDirectory) { "Source folder is unavailable" }
        ensureLoaded()
        if (isInsideRoot(documentUri, root)) {
            refresh()
            return@withContext 1
        }
        val name = queryDisplayName(documentUri)?.trim().orEmpty().ifEmpty { "Imported folder" }
        val destination = uniquePath(root, name)
        if (deleteSources && tryMoveDocument(documentUri, destination)) {
            refresh()
            return@withContext 1
        }
        val result = copyTree(source, destination, 0)
        if (result.copied > 0) {
            if (deleteSources && !result.incomplete) {
                deleteTree(source)
            } else if (deleteSources) {
                logcat("LocalLibrary") { "Kept source folder $name because some entries were skipped or exceeded max depth" }
            }
            refresh()
            1
        } else {
            runCatching { destination.delete() }
            0
        }
    }

    private data class CopyTreeResult(val copied: Int, val incomplete: Boolean)

    private fun copyTree(source: Path, destination: Path, depth: Int): CopyTreeResult {
        destination.mkdirs()
        var copied = 0
        var incomplete = false
        for (child in source.list()) {
            val name = child.name
            if (!shouldConsider(name)) {
                if (name != "__MACOSX" && name != ".nomedia" && name != ".DS_Store") {
                    incomplete = true
                }
                continue
            }
            val meta = child.metadataOrNull()
            if (meta == null) {
                incomplete = true
                continue
            }
            if (meta.isDirectory) {
                if (depth < MAX_SCAN_DEPTH) {
                    val sub = copyTree(child, destination / name, depth + 1)
                    copied += sub.copied
                    if (sub.incomplete) incomplete = true
                } else {
                    incomplete = true
                }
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
        return CopyTreeResult(copied, incomplete)
    }

    private fun deleteTree(path: Path) {
        val meta = path.metadataOrNull() ?: return
        if (meta.isDirectory) {
            path.list().forEach { child -> runCatching { deleteTree(child) }.onFailure { logcat(it) } }
        }
        runCatching { path.delete() }.onFailure { failure ->
            if (failure is UnsupportedOperationException || failure.message?.contains("Delete not supported") == true) {
                logcat("LocalLibrary") { "Provider does not support deleting $path; use hide-only instead" }
            } else {
                logcat(failure)
            }
        }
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
                rootPath() ?: throw IllegalStateException("Local library folder is not configured")
            } else {
                null
            }
            val removed = mutableSetOf<String>()
            val deletedIds = mutableSetOf<String>()
            val deletedRelPaths = mutableSetOf<String>()
            val hiddenTargets = mutableListOf<LocalGallery>()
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
                    deletedIds += item.id
                    deletedRelPaths += item.relPath
                } else {
                    hiddenTargets += item
                }
                removed += item.id
            }
            if (removed.isNotEmpty()) {
                val hiddenCount = synchronized(libraryLock) {
                    val remaining = _items.value.filterNot { it.id in removed }
                    val hiddenList = _hidden.value.toMutableList()
                    if (deleteFiles) {
                        hiddenList.removeAll { it.id in deletedIds || it.relPath in deletedRelPaths }
                    } else {
                        hiddenList.removeAll { it.id in removed }
                        hiddenList += hiddenTargets
                    }
                    _items.value = remaining
                    _hidden.value = hiddenList
                    ignoredPaths = hiddenList.mapTo(mutableSetOf()) { it.relPath }
                    _matchingIds.update { it - removed }
                    writeIndex(remaining)
                    hiddenList.size
                }
                if (deleteFiles) {
                    logcat("LocalLibrary") { "deleted=${removed.size} failed=$failed" }
                } else {
                    logcat("LocalLibrary") { "hidden=$hiddenCount count=${removed.size}" }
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
        val idSet = ids.toSet()
        val oldHidden = synchronized(libraryLock) { _hidden.value }
        val restored = mutableListOf<LocalGallery>()
        val droppedIds = mutableSetOf<String>()
        for (item in oldHidden) {
            if (item.id !in idSet) {
                continue
            } else if ((root / item.relPath).exists()) {
                restored += item
            } else {
                droppedIds += item.id
                runCatching { coverFile(item.id).delete() }.onFailure { logcat(it) }
            }
        }
        if (restored.isEmpty() && droppedIds.isEmpty()) return@withContext 0
        val restoredIds = restored.mapTo(mutableSetOf()) { it.id }
        val shouldRefresh = restored.isNotEmpty()
        synchronized(libraryLock) {
            val remaining = _hidden.value.filterNot { it.id in restoredIds || it.id in droppedIds }
            _hidden.value = remaining
            ignoredPaths = remaining.mapTo(mutableSetOf()) { it.relPath }
            if (shouldRefresh) {
                val restoredPaths = restored.mapTo(mutableSetOf()) { it.relPath }
                val merged = _items.value.filterNot { it.relPath in restoredPaths } + restored
                _items.value = merged
                writeIndex(merged)
            } else {
                writeIndex(_items.value)
            }
        }
        if (shouldRefresh) {
            // Rescan keeps metadata fresh while the restored progress and matching survive via previous items.
            refresh()
        }
        restored.size
    }

    suspend fun saveProgress(id: String, page: Int) = withContext(Dispatchers.IO) {
        ensureLoaded()
        synchronized(libraryLock) {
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
    }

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
            _matchingIds.update { it + accepted }
        }
    }

    private fun needsAutoMatch(id: String): Boolean {
        val item = _items.value.firstOrNull { it.id == id } ?: return false
        return !item.unlinked && !(item.gid > 0 && item.token.isNotBlank())
    }

    private suspend fun runMatchWorker() {
        var lastAttemptAt = 0L
        for (id in matchQueue) {
            try {
                if (needsAutoMatch(id)) {
                    if (lastAttemptAt != 0L) {
                        val wait = AUTO_MATCH_INTERVAL_MS - (SystemClock.elapsedRealtime() - lastAttemptAt)
                        if (wait > 0) delay(wait)
                    }
                    lastAttemptAt = SystemClock.elapsedRealtime()
                    runAutoMatch(id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(e)
            } finally {
                synchronized(matchLock) { queuedMatchIds.remove(id) }
                _matchingIds.update { it - id }
            }
        }
    }

    private suspend fun runAutoMatch(id: String) {
        ensureLoaded()
        val current = _items.value.firstOrNull { it.id == id } ?: return
        if (current.unlinked || (current.gid > 0 && current.token.isNotBlank())) return
        val detail = runSuspendCatching { LocalOnlineMatcher.findOnlineDetail(current) }.getOrNull()
        var applied = false
        if (detail != null) {
            replaceItem(id) { item ->
                if (item.unlinked || (item.gid > 0 && item.token.isNotBlank())) {
                    item
                } else {
                    applied = true
                    LocalOnlineMatcher.applyDetail(item, detail, overwriteAll = false)
                }
            }
            if (applied) logcat("LocalMatch") { "auto bound gid=${detail.gid}" }
        } else {
            replaceItem(id) { item ->
                if (item.unlinked || (item.gid > 0 && item.token.isNotBlank())) {
                    item
                } else {
                    applied = true
                    item.copy(matchTried = true)
                }
            }
            if (applied) logcat("LocalMatch") { "auto unresolved id=$id" }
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

    private fun replaceItem(id: String, transform: (LocalGallery) -> LocalGallery) = synchronized(libraryLock) {
        val updated = _items.value.map { item -> if (item.id == id) transform(item) else item }
        _items.value = updated
        writeIndex(updated)
    }

    private fun isInsideRoot(uri: Uri, root: Path): Boolean {
        val rootDocId = runCatching { DocumentsContract.getDocumentId(root.toUri()) }.getOrNull()
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
        if (rootDocId != null && docId != null) {
            return docId == rootDocId || docId.startsWith("$rootDocId/")
        }
        val base = root.toString()
        val value = runCatching { uri.toOkioPath().toString() }.getOrNull() ?: return false
        return value == base || value.startsWith("$base/")
    }

    /**
     * Fast path for imports: SAF moveDocument is a metadata operation within the same
     * provider (no byte copy). Returns false when the provider or cross-storage move
     * is unsupported, so the caller can fall back to copy + delete.
     */
    private fun tryMoveDocument(uri: Uri, target: Path): Boolean = runCatching {
        val docId = DocumentsContract.getDocumentId(uri)
        val slash = docId.lastIndexOf('/')
        if (slash <= 0) return false
        val parentUri = DocumentsContract.buildDocumentUri(uri.authority, docId.substring(0, slash))
        val targetParent = target.parent?.toUri() ?: return false
        val moved = DocumentsContract.moveDocument(appCtx.contentResolver, uri, parentUri, targetParent) ?: return false
        if (DocumentsContract.getDocumentId(moved).substringAfterLast('/') != target.name) {
            DocumentsContract.renameDocument(appCtx.contentResolver, moved, target.name)
        }
        true
    }.onFailure { logcat(it) }.getOrDefault(false)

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
