package com.hippo.ehviewer.gallery

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.collection.SieveCache
import androidx.collection.mutableIntObjectMapOf
import arrow.fx.coroutines.ExitCase
import arrow.fx.coroutines.bracketCase
import com.ehviewer.core.model.GalleryInfo
import com.ehviewer.core.util.logcat
import com.ehviewer.core.util.withNonCancellableContext
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.image.Image
import com.hippo.ehviewer.image.ImageSource
import com.hippo.ehviewer.util.FileUtils
import com.hippo.ehviewer.util.detectAds
import com.hippo.ehviewer.util.displayString
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.read
import kotlin.concurrent.write
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import moe.tarsin.coroutines.NamedMutex
import moe.tarsin.coroutines.withLock
import okio.Path

private val progressScope = CoroutineScope(Dispatchers.IO)
private const val MAX_CACHE_SIZE = 384 * 1024 * 1024
private const val MIN_CACHE_SIZE = 96 * 1024 * 1024
private val activeLoaders = WeakHashMap<PageLoader, Unit>()

// A page that leaves the screen while still downloading keeps its job for a
// short while, so scrolling past a slow page and coming back finds it ready.
private const val KEEP_ALIVE_MAX = 2
private const val KEEP_ALIVE_DISTANCE = 5
private const val KEEP_ALIVE_TIMEOUT_MS = 60_000L
// Pages just left behind are prefetched too, making back-navigation instant.
private const val LOOK_BACK_PAGES = 2

internal fun trimReaderMemory() {
    val loaders = synchronized(activeLoaders) { activeLoaders.keys.toList() }
    loaders.forEach { it.trimIdleImages() }
}

abstract class PageLoader(
    val scope: CoroutineScope,
    val info: GalleryInfo?,
    startPage: Int,
    val size: Int,
    val hasAds: Boolean = false,
    private val progressSaver: (suspend (Int) -> Unit)? = null,
) : AutoCloseable {
    var startPage = startPage.coerceIn(0, size - 1)

    private val jobs = mutableIntObjectMapOf<Job>()
    private val mutex = NamedMutex<Int>()
    // Decode (and archive/cache read) runs after download. Scale with the device
    // instead of a fixed cap: fast scrolling and prefetched pages fill in without
    // queueing up, while low-end devices do not decode too many pages at once.
    private val semaphore = Semaphore(Runtime.getRuntime().availableProcessors().coerceIn(2, 8))

    // Pages that left the screen while still downloading: index -> deadline (elapsedRealtime).
    private val keepAlivePages = ConcurrentHashMap<Int, Long>()

    private val cache = SieveCache<Int, Image>(
        // Bound by Java heap (not physical RAM): original-detail bitmaps are large
        // and physical totalMemory/8 easily exceeds what the app heap can hold.
        maxSize = (Runtime.getRuntime().maxMemory() / 3L).toInt().coerceIn(MIN_CACHE_SIZE, MAX_CACHE_SIZE),
        sizeOf = { _, v -> v.allocationSize.toInt() },
        onEntryRemoved = { k, o, n, _ -> if (o.unpin()) n ?: notifyPageWait(k) },
    )

    private suspend fun atomicallyDecodeAndUpdate(index: Int) {
        bracketCase(
            { openSource(index) },
            { src ->
                withNonCancellableContext {
                    notifyPageSucceed(index, Image.decode(src, hasAds && detectAds(index, size)))
                }
            },
            { src, case -> if (case !is ExitCase.Completed) src.close() },
        )
    }

    private val lock = ReentrantReadWriteLock()
    private var closed = false

    val pages = (0 until size).map { Page(it) }

    private val prefetchPageCount = Settings.preloadImage.value

    private val keepAliveBudget: Int
        get() = minOf(KEEP_ALIVE_MAX, (Settings.multiThreadDownload.value - 1).coerceAtLeast(0))

    fun restart() {
        cancelAllKeepAlive()
        lock.write { cache.evictAll() }
        pages.forEach(Page::reset)
    }

    private val prevIndex = AtomicInt(-1)
    private var prevAnchor = -1
    private var forward = true

    init {
        synchronized(activeLoaders) { activeLoaders[this] = Unit }
    }

    internal fun trimIdleImages() = lock.write {
        val current = prevIndex.load()
        val candidates = mutableListOf<Int>()
        cache.forEach { index, image ->
            if (index != current && image.refcnt.load() == 1) candidates += index
        }
        candidates.forEach { cache.remove(it) }
    }

    fun retryPage(index: Int, orgImg: Boolean = false) {
        notifyPageWait(index)
        lock.write { cache.remove(index) }
        onRequest(index, true, orgImg)
    }

    protected abstract fun prefetchPages(pages: List<Int>, bounds: IntRange)

    protected abstract fun onRequest(index: Int, force: Boolean = false, orgImg: Boolean = false)

    fun notifyPageWait(index: Int) {
        releaseKeepAlive(index)
        pages[index].reset()
    }

    /** Called when a displayed image was recycled; only reset if status still points to it. */
    fun notifyPageReleased(index: Int, image: Image) {
        val stillShown = when (val status = pages[index].statusFlow.value) {
            is PageStatus.Ready -> status.image === image
            is PageStatus.Blocked -> status.ad === image
            else -> false
        }
        if (stillShown) notifyPageWait(index) else releaseKeepAlive(index)
    }

    fun notifyPagePercent(index: Int, percent: Float) {
        pages[index].statusFlow.update {
            when (it) {
                is PageStatus.Loading -> it.apply { progress.update { percent } }
                else -> PageStatus.Loading(MutableStateFlow(percent))
            }
        }
    }

    fun notifyPageSucceed(index: Int, image: Image, replaceCache: Boolean = true): Boolean {
        val accepted = lock.write {
            when {
                closed -> false
                replaceCache -> {
                    cache[index] = image
                    pages[index].statusFlow.update { if (image.hasQrCode) PageStatus.Blocked(image) else PageStatus.Ready(image) }
                    true
                }
                cache[index] === image -> {
                    pages[index].statusFlow.update { if (image.hasQrCode) PageStatus.Blocked(image) else PageStatus.Ready(image) }
                    true
                }
                else -> false
            }
        }
        if (!accepted) {
            // Only unpin newly decoded images rejected because the loader closed;
            // cache-hit failures were already evicted and unpinned by SieveCache.
            if (replaceCache) image.unpin()
            return false
        }
        releaseKeepAlive(index)
        return true
    }

    fun notifyPageFailed(index: Int, error: String?, isNodeError: Boolean = false) {
        if (lock.read { closed }) return
        releaseKeepAlive(index)
        pages[index].statusFlow.update { PageStatus.Error(error, isNodeError) }
    }

    override fun close() {
        synchronized(activeLoaders) { activeLoaders.remove(this) }
        lock.write {
            closed = true
            cache.evictAll()
        }
        val pendingJobs = mutableListOf<Job>()
        synchronized(jobs) {
            jobs.forEachValue { pendingJobs.add(it) }
            jobs.clear()
        }
        pendingJobs.forEach { it.cancel() }
        cancelAllKeepAlive()
        info?.run {
            progressScope.launch {
                EhDB.putReadProgress(gid, startPage)
            }
        }
        if (info == null) {
            progressSaver?.let { saver ->
                progressScope.launch {
                    saver(startPage)
                }
            }
        }
    }

    abstract val title: String

    protected abstract fun getImageExtension(index: Int): String?

    fun getImageFilename(index: Int): String? = getImageExtension(index)?.let {
        FileUtils.sanitizeFilename("$title - ${index + 1}.${it.lowercase()}")
    }

    fun request(index: Int, anchor: Int = index) {
        if (lock.read { closed }) return
        if (prevAnchor != anchor) {
            forward = anchor > prevAnchor
            prevAnchor = anchor
        }
        val prefetchRange = if (forward) {
            index + 1..(index + prefetchPageCount).coerceAtMost(size - 1)
        } else {
            index - 1 downTo (index - prefetchPageCount).coerceAtLeast(0)
        }
        // Pages just left behind (opposite the scroll direction) are prefetched
        // as well, so scrolling back to them is instant.
        val lookBackRange = if (forward) {
            (index - LOOK_BACK_PAGES).coerceAtLeast(0) until index
        } else {
            (index + 1)..(index + LOOK_BACK_PAGES).coerceAtMost(size - 1)
        }
        prevIndex.store(index)
        cancelFarKeepAlive(index)
        val image = lock.read { cache[index] }
        if (image == null || !notifyPageSucceed(index, image, false)) {
            releaseKeepAlive(index)
            if (pages[index].status !is PageStatus.Loading) {
                notifyPageWait(index)
            }
            onRequest(index)
        }

        // Prefetch to disk. Failed pages stay failed until the user retries
        // them or re-opens the page: re-queuing them here made a page whose
        // H@H nodes are all dead re-download in a loop on every page change.
        val pagesAbsent = (prefetchRange.toList() + lookBackRange).filter {
            pages[it].status == PageStatus.Queued
        }
        val start = if (prefetchRange.step > 0) prefetchRange.first else prefetchRange.last
        val end = if (prefetchRange.step > 0) prefetchRange.last else prefetchRange.first
        prefetchPages(pagesAbsent, start - 8..end + 8)
    }

    protected open fun onCancelRequest(index: Int) {}

    protected open fun onCancelDetached(index: Int) = onCancelRequest(index)

    /** True while the page's download job is actually running (not queued or finished). */
    protected open fun isDownloading(index: Int): Boolean = false

    fun cancelRequest(index: Int) {
        if (keepAlivePages.containsKey(index)) return
        if (keepAliveBudget > 0 && isDownloading(index)) {
            keepAlive(index)
            return
        }
        val job = synchronized(jobs) { jobs[index] }
        job?.cancel()
        onCancelRequest(index)
    }

    private fun keepAlive(index: Int) {
        while (keepAlivePages.size >= keepAliveBudget) {
            val oldest = keepAlivePages.entries.minByOrNull { it.value }?.key ?: break
            cancelKeepAlive(oldest)
        }
        val deadline = SystemClock.elapsedRealtime() + KEEP_ALIVE_TIMEOUT_MS
        keepAlivePages[index] = deadline
        scope.launch {
            delay(KEEP_ALIVE_TIMEOUT_MS)
            if (keepAlivePages[index] == deadline) cancelKeepAlive(index)
        }
    }

    private fun cancelFarKeepAlive(current: Int) {
        if (keepAlivePages.isEmpty()) return
        keepAlivePages.keys.filter { abs(it - current) > KEEP_ALIVE_DISTANCE }.forEach(::cancelKeepAlive)
    }

    private fun cancelAllKeepAlive() {
        keepAlivePages.keys.toList().forEach(::cancelKeepAlive)
    }

    private fun cancelKeepAlive(index: Int) {
        if (keepAlivePages.remove(index) != null) {
            val job = synchronized(jobs) { jobs[index] }
            job?.cancel()
            onCancelDetached(index)
        }
    }

    private fun releaseKeepAlive(index: Int) {
        if (keepAlivePages.remove(index) != null) {
            onCancelRequest(index)
        }
    }

    /** Small sampled bitmap of a page for the reader thumbnail bar, or null when unsupported. */
    open suspend fun loadThumbnail(index: Int, maxSize: Int): Bitmap? = null

    abstract fun save(index: Int, file: Path): Boolean

    fun notifySourceReady(index: Int) = synchronized(jobs) {
        releaseKeepAlive(index)
        if (jobs[index]?.isActive != true) {
            lateinit var self: Job
            self = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    mutex.withLock(index) {
                        semaphore.withPermit {
                            atomicallyDecodeAndUpdate(index)
                        }
                    }
                } catch (e: Throwable) {
                    if (e is CancellationException) {
                        // Decode cancellation is a lifecycle event (page disposed
                        // or window moved); only requeue if no newer job replaced us.
                        if (synchronized(jobs) { jobs[index] === self }) {
                            notifyPageWait(index)
                        }
                        throw e
                    } else {
                        logcat("PageLoader") { "Decode page $index failed: ${e.javaClass.simpleName}: ${e.message}" }
                        logcat("PageLoader", e)
                        notifyPageFailed(index, e.displayString())
                    }
                } finally {
                    synchronized(jobs) {
                        if (jobs[index] === self) jobs.remove(index)
                    }
                }
            }
            jobs[index] = self
            self.start()
        }
    }

    abstract fun openSource(index: Int): ImageSource
}
