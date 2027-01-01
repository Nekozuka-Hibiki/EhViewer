package com.hippo.ehviewer.ktor

import com.ehviewer.core.util.isAtLeastQ
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.client.DirectMode
import com.hippo.ehviewer.client.EhDns
import com.hippo.ehviewer.client.EhIpHealth
import com.hippo.ehviewer.client.installFrontingSsl
import io.ktor.client.engine.okhttp.OkHttpConfig
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.EventListener
import okhttp3.Protocol
import okhttp3.android.AndroidDns

/**
 * Shared pool for the single OkHttp engine. Exposed through
 * [evictIdleConnections] so a retry can avoid a half-dead pooled connection
 * without touching connections that are still in use.
 */
private val ehConnectionPool = ConnectionPool(64, 5, TimeUnit.MINUTES)

/** Close idle pooled connections so the next attempt opens a fresh socket. */
fun evictIdleConnections() {
    ehConnectionPool.evictAll()
}

private val acquiredIps = ConcurrentHashMap<Call, String>()

/** Remove and return the last acquired IP for [call] before retrying another host. */
internal fun takeAcquiredIp(call: Call): String? = acquiredIps.remove(call)

/**
 * Configure the OkHttp engine for the selected direct-connection mode.
 *
 * - STANDARD: upstream behaviour (system DNS via OkHttp AndroidDns on API 29+).
 * - FRONTING: built-in hosts + Cloudflare CNAME fronting, SNI replaced by IP.
 */
fun OkHttpConfig.configureClient(mode: DirectMode = DirectMode.FRONTING) {
    config {
        retryOnConnectionFailure(false)
        // The default dispatcher only allows 5 concurrent calls per host.
        // The detail page requests ~40 thumbnails at once from one host, so
        // allow a whole batch in flight; both hosts support HTTP/2, which
        // multiplexes them over few connections.
        dispatcher(
            Dispatcher().apply {
                maxRequests = 128
                maxRequestsPerHost = 40
            },
        )
        connectionPool(ehConnectionPool)
        when (mode) {
            DirectMode.STANDARD -> {
                if (isAtLeastQ) {
                    dns(AndroidDns())
                }
            }

            DirectMode.FRONTING -> {
                dns(EhDns)
                proxy(Proxy.NO_PROXY)
                installFrontingSsl()
                // ExHentai thumbnails: ehgt.org first (still fronted),
                // s.exhentai.org as per-image and circuit-breaker fallback.
                addInterceptor(ImageHostInterceptor)
                // Feed connection outcomes back to the resolver so a dead
                // fronting IP is skipped for a few minutes on later requests.
                eventListener(object : EventListener() {
                    // OkHttp 5.x API: connectFailed carries the exact IP that
                    // was tried; connectionAcquired means the IP worked.
                    override fun connectFailed(
                        call: Call,
                        inetSocketAddress: InetSocketAddress,
                        proxy: Proxy,
                        protocol: Protocol?,
                        ioe: IOException,
                    ) {
                        acquiredIps.remove(call)
                        logcat("EhNet") {
                            "connectFailed host=${call.request().url.host} path=${call.request().url.encodedPath} ip=${inetSocketAddress.address?.hostAddress}:${inetSocketAddress.port} proxy=$proxy protocol=$protocol error=${ioe.javaClass.simpleName}: ${ioe.message}"
                        }
                        // OkHttp 5's fast fallback races routes and cancels the
                        // losers, and Coil cancels requests that scroll off
                        // screen. Both surface here as "Socket closed"/"Canceled"
                        // and say nothing about the address itself, so they must
                        // not put a healthy IP on cooldown.
                        if (call.isCanceled() || ioe.isCancellation()) return
                        EhIpHealth.reportFailure(inetSocketAddress.address?.hostAddress)
                    }

                    override fun connectionAcquired(call: Call, connection: Connection) {
                        val ip = connection.route().socketAddress.address?.hostAddress
                        logcat("EhNet") {
                            "connected host=${call.request().url.host} ip=$ip"
                        }
                        if (ip != null) acquiredIps[call] = ip
                        EhIpHealth.reportSuccess(ip)
                    }

                    override fun callEnd(call: Call) {
                        acquiredIps.remove(call)
                    }

                    override fun callFailed(call: Call, ioe: IOException) {
                        val ip = acquiredIps.remove(call) ?: return
                        if (call.isCanceled() || ioe.isCancellation()) return
                        // Post-connect failures (read timeouts, blackholed streams,
                        // aborted sockets) never hit connectFailed; cool them down too
                        // so a retry picks a different address.
                        logcat("EhNet") { "callFailed host=${call.request().url.host} ip=$ip error=${ioe.javaClass.simpleName}: ${ioe.message}" }
                        EhIpHealth.reportFailure(ip)
                    }
                })
            }
        }
    }
}

/**
 * OkHttp reports an in-flight connect that was aborted by the caller (or by
 * fast fallback) as a plain [java.net.SocketException]. Genuine connect errors
 * (refused, unreachable, timeout, TLS) carry different messages and still count
 * as IP failures.
 */
private fun IOException.isCancellation(): Boolean = when (val message = message) {
    null -> false
    "Socket closed", "Socket is closed" -> true
    else -> message.equals("Canceled", ignoreCase = true)
}
