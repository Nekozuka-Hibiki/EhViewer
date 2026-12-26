/*
 * Image host routing for ExHentai.
 *
 * s.exhentai.org and ehgt.org serve the same thumbnail/preview paths, but
 * ehgt.org is often faster. Both hosts are now in [frontingDomains], so the
 * switch still goes through the domain-fronting path (SNI = peer IP with the
 * certificate verified against ehgt.org).
 *
 * The URL kept by Coil / the database is NOT changed here: only the outgoing
 * OkHttp request is rewritten, so thumbKey and the memory/disk cache keys
 * stay identical to the previous versions.
 */
package com.hippo.ehviewer.ktor

import com.ehviewer.core.util.logcat
import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response

object ImageHostInterceptor : Interceptor {
    private const val PRIMARY_HOST = "ehgt.org"
    private const val ORIGINAL_HOST = "s.exhentai.org"

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        // s.exhentai.org also hosts the JSON API; never touch it.
        if (request.method != "GET" || url.host != ORIGINAL_HOST || url.encodedPath == "/api.php") {
            return chain.proceed(request)
        }
        if (!ImageHostHealth.usePrimary()) {
            return chain.proceed(request)
        }
        val swapped = request.newBuilder()
            .url(url.newBuilder().host(PRIMARY_HOST).build())
            .build()
        return try {
            val response = chain.proceed(swapped)
            when {
                // This single image is missing on ehgt.org: retry once on
                // s.exhentai.org without tripping the whole-host breaker.
                response.code == 404 || response.code == 410 -> {
                    logcat("ImageHost") { "ehgt ${response.code} for ${url.encodedPath}, retrying s.exhentai.org" }
                    response.close()
                    chain.proceed(request)
                }

                response.isUnhealthy() -> {
                    logcat("ImageHost") { "ehgt unhealthy code=${response.code} type=${response.body?.contentType()} for ${url.encodedPath}, falling back to s.exhentai.org" }
                    response.close()
                    ImageHostHealth.reportFailure()
                    chain.proceed(request)
                }

                else -> {
                    ImageHostHealth.reportSuccess()
                    response
                }
            }
        } catch (e: IOException) {
            // Cancellation is not a host failure; let Coil handle it.
            if (chain.call().isCanceled()) throw e
            // OkHttp automatic retries are disabled; retry the original
            // fronted s.exhentai.org URL once before surfacing the error.
            logcat("ImageHost") { "ehgt IO error for ${url.encodedPath}: ${e.javaClass.simpleName}: ${e.message}, falling back to s.exhentai.org" }
            ImageHostHealth.reportFailure()
            chain.proceed(request)
        }
    }

    private fun Response.isUnhealthy(): Boolean = when {
        code == 403 || code == 429 || code >= 500 -> true
        else -> {
            val contentType = body?.contentType()
            contentType != null && contentType.type == "text" && contentType.subtype == "html"
        }
    }
}

/** Short cooldown switch for the ExHentai image host. */
object ImageHostHealth {
    private const val FAILURE_THRESHOLD = 3
    private const val COOLDOWN_MS = 5 * 60 * 1000L

    private var consecutiveFailures = 0
    private var blockedUntil = 0L

    @Synchronized
    fun usePrimary(): Boolean {
        if (blockedUntil == 0L) return true
        if (System.currentTimeMillis() >= blockedUntil) {
            // Cooldown expired: allow one probe through (half-open).
            logcat("ImageHost") { "ehgt breaker half-open: allowing probe" }
            blockedUntil = 0L
            return true
        }
        return false
    }

    @Synchronized
    fun reportFailure() {
        consecutiveFailures++
        logcat("ImageHost") { "ehgt failure streak=$consecutiveFailures" }
        if (consecutiveFailures >= FAILURE_THRESHOLD) {
            blockedUntil = System.currentTimeMillis() + COOLDOWN_MS
            consecutiveFailures = 0
            logcat("ImageHost") { "ehgt breaker OPEN for ${COOLDOWN_MS / 1000}s; using s.exhentai.org" }
        }
    }

    @Synchronized
    fun reportSuccess() {
        // A stale in-flight success must not close an already-open breaker.
        if (blockedUntil == 0L) {
            if (consecutiveFailures > 0) {
                logcat("ImageHost") { "ehgt recovered after streak=$consecutiveFailures" }
            }
            consecutiveFailures = 0
        }
    }

    @Synchronized
    fun dumpState(): String {
        val remaining = (blockedUntil - System.currentTimeMillis()).coerceAtLeast(0L)
        return "ImageHostHealth.consecutiveFailures=$consecutiveFailures cooldownRemainingMs=$remaining"
    }
}
