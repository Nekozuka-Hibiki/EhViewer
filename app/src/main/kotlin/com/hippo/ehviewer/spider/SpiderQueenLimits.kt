package com.hippo.ehviewer.spider

import com.hippo.ehviewer.client.exception.QuotaExceededException

internal val Url509Regex = Regex("https://(?:ehgt\\.org/|exhentai\\.org/im)g/509s?\\.gif")
internal const val FORCE_RETRY = "Force retry"
internal const val EVICTED = "Evicted"
internal const val WORKER_DEBUG_TAG = "SpiderQueenWorker"
internal const val MAX_DEAD_NODE_RETRIES = 4

internal fun check509(url: String) {
    if (Url509Regex.matches(url)) throw QuotaExceededException()
}
