package com.hippo.ehviewer.client

import arrow.core.memoize
import com.ehviewer.core.database.model.Filter
import com.ehviewer.core.database.model.FilterMode
import com.ehviewer.core.model.GalleryInfo
import com.hippo.ehviewer.EhDB
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val compiledRegex = { pattern: String -> runCatching { Regex(pattern) }.getOrNull() }.memoize()

object EhFilter : CoroutineScope {
    override val coroutineContext = Dispatchers.IO.limitedParallelism(1)
    private val mutex = Mutex()

    @Volatile
    private var cachedFilters: List<Filter>? = null

    suspend fun getFilters(): List<Filter> = cachedFilters ?: mutex.withLock {
        cachedFilters ?: EhDB.getAllFilter().toList().also { cachedFilters = it }
    }

    suspend fun reload() = mutex.withLock {
        cachedFilters = EhDB.getAllFilter().toList()
    }

    fun compileCommentRegex(pattern: String): Regex? = runCatching { Regex(pattern) }.getOrNull()

    private suspend inline fun anyActive(mode: FilterMode, predicate: (Filter) -> Boolean) = getFilters().any { it.mode == mode && it.enable && predicate(it) }
    private fun <R> Filter.launchOps(
        callback: (suspend (R) -> Unit)? = null,
        ops: suspend Filter.() -> R,
    ) = launch { ops().let { callback?.invoke(it) } }
    fun Filter.remember(callback: (suspend (Boolean) -> Unit)? = null) = launchOps(callback) {
        mutex.withLock {
            val current = cachedFilters ?: EhDB.getAllFilter().toList()
            EhDB.addFilter(this).also { added ->
                cachedFilters = if (added) current + this else current
            }
        }
    }
    fun Filter.trigger(callback: (suspend (Unit) -> Unit)? = null) = launchOps(callback) {
        mutex.withLock {
            enable = !enable
            EhDB.updateFilter(this)
        }
    }
    fun Filter.forget(callback: (suspend (Unit) -> Unit)? = null) = launchOps(callback) {
        mutex.withLock {
            val current = cachedFilters ?: EhDB.getAllFilter().toList()
            EhDB.deleteFilter(this)
            cachedFilters = current.filterNot { it === this || (id != null && it.id == id) }
        }
    }

    private fun spiltTag(tag: String) = tag.run {
        val index = indexOf(':')
        if (index < 0) null to this else substring(0, index) to substring(index + 1)
    }

    private fun matchTag(tag: String, filter: String): Boolean {
        val (tagNamespace, tagName) = spiltTag(tag)
        val (filterNamespace, filterName) = spiltTag(filter)
        return if (null != tagNamespace && null != filterNamespace && tagNamespace != filterNamespace) {
            false
        } else {
            tagName == filterName
        }
    }

    private fun matchTagNamespace(tag: String, filter: String): Boolean {
        val (nameSpace, _) = spiltTag(tag)
        return nameSpace == filter
    }

    suspend fun needTags() = getFilters().any { it.enable && (it.mode == FilterMode.TAG || it.mode == FilterMode.TAG_NAMESPACE) }
    suspend fun filterTitle(info: GalleryInfo) = anyActive(FilterMode.TITLE) { info.title.orEmpty().contains(it.text, true) }
    suspend fun filterUploader(info: GalleryInfo) = anyActive(FilterMode.UPLOADER) { it.text == info.uploader }
    suspend fun filterTag(info: GalleryInfo) = info.simpleTags?.any { tag -> anyActive(FilterMode.TAG) { matchTag(tag, it.text.lowercase()) } } == true
    suspend fun filterTagNamespace(info: GalleryInfo) = info.simpleTags?.any { tag -> anyActive(FilterMode.TAG_NAMESPACE) { matchTagNamespace(tag, it.text.lowercase()) } } == true
    suspend fun filterGid(info: GalleryInfo) = anyActive(FilterMode.GID) { it.text.trim() == info.gid.toString() }
    suspend fun filterCommenter(commenter: String) = anyActive(FilterMode.COMMENTER) { it.text == commenter }
    suspend fun filterComment(comment: String) = anyActive(FilterMode.COMMENT) { compiledRegex(it.text)?.containsMatchIn(comment) == true }
}
