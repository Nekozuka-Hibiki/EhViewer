/*
 * Image host routing and fallback for ExHentai / E-Hentai thumbnails.
 *
 * s.exhentai.org and ehgt.org serve overlapping thumbnail/preview paths, and
 * both are reached through the app's own domain-fronting path (SNI = peer IP,
 * certificate verified against the original host), so either host can serve
 * as the other's fallback:
 *  - s.exhentai.org URLs try ehgt.org first (unless the breaker is open) and
 *    fall back to s.exhentai.org on 404/410, unhealthy response or IO error;
 *  - native ehgt.org URLs fall back to s.exhentai.org on failure. Each host is
 *    tried once per request: avoiding dead IPs/hosts happens across requests
 *    through EhIpHealth cooldown and ImageHostHealth's breaker.
 *
 * A PC direct/curl test is NOT evidence for these hosts: a PC without domain
 * fronting cannot reproduce the app's path (Steam++ only touches Steam hosts).
 * Judge reachability from the in-app diagnostics log or a real device.
 *
 * The URL kept by Coil / the database is NOT changed here: only the outgoing
 * OkHttp request is rewritten, so thumbKey and the memory/disk cache keys
 * stay identical to the previous versions.
 */
package com.hippo.ehviewer.ktor

import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.client.EhIpHealth
import java.io.IOException
import java.io.InterruptedIOException
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

object ImageHostInterceptor : Interceptor {
    private const val PRIMARY_HOST = "ehgt.org"
    private const val ORIGINAL_HOST = "s.exhentai.org"

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        // Never touch the JSON API or non-image requests.
        if (request.method != "GET" || url.encodedPath == "/api.php") {
            return chain.proceed(request)
        }
        return when (url.host) {
            PRIMARY_HOST -> interceptPrimary(chain, request)
            ORIGINAL_HOST -> interceptOriginal(chain, request)
            else -> chain.proceed(request)
        }
    }

    /** Native ehgt.org URLs (E-Hentai covers/previews). */
    private fun interceptPrimary(chain: Interceptor.Chain, request: Request): Response {
        val url = request.url
        val response = try {
            chain.proceed(request)
        } catch (e: IOException) {
            if (chain.call().isCanceled()) throw e
            logcat("ImageHost") { "ehgt IO error for ${url.encodedPath}: ${e.javaClass.simpleName}: ${e.message}, falling back to $ORIGINAL_HOST" }
            ImageHostHealth.reportFailure()
            takeAcquiredIp(chain.call())?.let { EhIpHealth.reportFailure(it) }
            // Only suspected blackholed connections justify dropping idle sockets.
            if (e is InterruptedIOException) evictIdleConnections()
            return chain.proceed(request.withHost(ORIGINAL_HOST))
        }
        return when {
            response.code == 404 || response.code == 410 -> {
                logcat("ImageHost") { "ehgt ${response.code} for ${url.encodedPath}, falling back to $ORIGINAL_HOST" }
                response.close()
                takeAcquiredIp(chain.call())
                chain.proceed(request.withHost(ORIGINAL_HOST))
            }

            response.isUnhealthy() -> {
                logcat("ImageHost") { "ehgt unhealthy code=${response.code} type=${response.body?.contentType()} for ${url.encodedPath}, falling back to $ORIGINAL_HOST" }
                response.close()
                ImageHostHealth.reportFailure()
                takeAcquiredIp(chain.call())
                chain.proceed(request.withHost(ORIGINAL_HOST))
            }

            else -> {
                ImageHostHealth.reportSuccess()
                response
            }
        }
    }

    /** ExHentai URLs: prefer ehgt.org, fall back to the original s.exhentai.org. */
    private fun interceptOriginal(chain: Interceptor.Chain, request: Request): Response {
        val url = request.url
        if (!ImageHostHealth.usePrimary()) {
            return chain.proceed(request)
        }
        val swapped = request.withHost(PRIMARY_HOST).newBuilder().removeHeader("Cookie").build()
        val response = try {
            chain.proceed(swapped)
        } catch (e: IOException) {
            // Cancellation is not a host failure; let Coil handle it.
            if (chain.call().isCanceled()) throw e
            // OkHttp automatic retries are disabled; try the original fronted
            // s.exhentai.org URL once before surfacing the error.
            logcat("ImageHost") { "ehgt IO error for ${url.encodedPath}: ${e.javaClass.simpleName}: ${e.message}, falling back to $ORIGINAL_HOST" }
            ImageHostHealth.reportFailure()
            takeAcquiredIp(chain.call())?.let { EhIpHealth.reportFailure(it) }
            if (e is InterruptedIOException) evictIdleConnections()
            return chain.proceed(request)
        }
        return when {
            // This single image is missing on ehgt.org: retry once on
            // s.exhentai.org without tripping the whole-host breaker.
            response.code == 404 || response.code == 410 -> {
                logcat("ImageHost") { "ehgt ${response.code} for ${url.encodedPath}, retrying $ORIGINAL_HOST" }
                response.close()
                takeAcquiredIp(chain.call())
                chain.proceed(request)
            }

            response.isUnhealthy() -> {
                logcat("ImageHost") { "ehgt unhealthy code=${response.code} type=${response.body?.contentType()} for ${url.encodedPath}, falling back to $ORIGINAL_HOST" }
                response.close()
                ImageHostHealth.reportFailure()
                takeAcquiredIp(chain.call())
                chain.proceed(request)
            }

            else -> {
                ImageHostHealth.reportSuccess()
                response
            }
        }
    }

    private fun Request.withHost(host: String): Request =
        newBuilder().url(url.newBuilder().host(host).build()).build()

    private fun Response.isUnhealthy(): Boolean = when {
        code == 403 || code == 429 || code >= 500 -> true
        else -> {
            val contentType = body?.contentType()
            contentType != null && (
                (contentType.type == "text" && contentType.subtype == "html") ||
                    // 509.gif / sad panda are served as image/gif with status 200;
                    // thumbnails and covers on these hosts are never GIFs.
                    (contentType.type == "image" && contentType.subtype == "gif")
                )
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
