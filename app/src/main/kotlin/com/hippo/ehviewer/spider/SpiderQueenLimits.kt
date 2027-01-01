package com.hippo.ehviewer.spider

import com.hippo.ehviewer.client.exception.FatalException
import com.hippo.ehviewer.client.exception.InsufficientGpException
import com.hippo.ehviewer.client.exception.PeakHoursGpException
import com.hippo.ehviewer.client.exception.QuotaExceededException

internal val Url509Regex = Regex("https://(?:ehgt\\.org/|exhentai\\.org/im)g/509s?\\.gif")
internal const val FORCE_RETRY = "Force retry"
internal const val EVICTED = "Evicted"
internal const val PROMOTED = "Promoted to priority"
internal const val PRIORITY_PARALLELISM = 2
internal const val WORKER_DEBUG_TAG = "SpiderQueenWorker"
internal const val MAX_DEAD_NODE_RETRIES = 4

internal fun check509(url: String) {
    if (Url509Regex.matches(url)) throw QuotaExceededException()
}

/**
 * E-Hentai answers an image request with an HTML error page when GP or the
 * image quota runs out. Match the known pages so downloads pause with a clear
 * message instead of retrying every page as a hijacked link.
 */
internal fun matchFatalImageErrorPage(body: String): FatalException? = when {
    "Downloading original files of this gallery during peak hours requires GP, and you do not have enough." in body -> PeakHoursGpException()
    "Downloading original files of this gallery requires GP, and you do not have enough." in body -> InsufficientGpException()
    "You have reached the image limit, and do not have sufficient GP to buy a download quota." in body -> QuotaExceededException()
    else -> null
}
