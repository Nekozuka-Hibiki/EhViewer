/*
 * Direct-connection DNS resolver.
 *
 * Resolution order for a hostname:
 *  1. Hosts in [directDnsDomains] go straight to the system resolver
 *     (captcha / static resources break under fronting).
 *  2. Cloudflare-fronted hosts resolve "<host>.cdn.cloudflare.net" through
 *     the system resolver, so the anycast IPs stay current without hardcoding
 *     (from UjuiUjuMandan). If that fails, fall back to the curated static
 *     table (from SXJ), then to a plain system lookup.
 *  3. Image CDN hosts (ehgt.org) merge the system resolver with the built-in
 *     table, so fresh addresses and static fallbacks are both available.
 *  4. Other hosts use the built-in table if present, else the system resolver.
 *
 * Returned addresses are rotated and addresses that recently failed are
 * skipped, mirroring JHenTai's RoundRobinIpProvider. Failures are recorded by
 * an OkHttp EventListener (see OkhttpExtensions).
 */
package com.hippo.ehviewer.client

import com.ehviewer.core.util.isAtLeastQ
import com.ehviewer.core.util.logcat
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import okhttp3.Dns
import okhttp3.android.AndroidDns

/** System resolver, backed by OkHttp's AndroidDns (Android DnsResolver) on API 29+. */
internal val systemDns: Dns = if (isAtLeastQ) {
    AndroidDns()
} else {
    Dns.SYSTEM
}

/** DNS implementation used by the OkHttp engine when direct connection is on. */
object EhDns : Dns {
    private const val CACHE_TTL_MS = 5 * 60 * 1000L

    private data class Cached(val addresses: List<InetAddress>, val expiresAt: Long)

    private val cache = ConcurrentHashMap<String, Cached>()
    private val inflight = ConcurrentHashMap<String, CompletableFuture<List<InetAddress>>>()

    override fun lookup(hostname: String): List<InetAddress> {
        // Under a VPN, let the tunnel's own resolver handle the name so the
        // traffic stays inside the proxy. Domain fronting would otherwise
        // send a mismatched handshake through the tunnel. Do not cache this
        // path: the same hostname can be resolved differently with/without
        // the tunnel.
        if (VpnDetector.shouldFallback()) {
            logcat("EhDns") { "lookup $hostname: VPN fallback -> systemDns (uncached)" }
            return systemDns.lookup(hostname)
        }

        val now = System.currentTimeMillis()
        val cachedEntry = cache[hostname]?.takeIf { it.expiresAt > now }
        var candidates: List<InetAddress>
        var coalesced = false
        if (cachedEntry == null) {
            val (addresses, shared) = resolveCoalesced(hostname)
            coalesced = shared
            if (addresses.isEmpty()) throw UnknownHostException("No address for $hostname")
            cache[hostname] = Cached(addresses, now + CACHE_TTL_MS)
            candidates = addresses
        } else {
            candidates = cachedEntry.addresses
            if (candidates.isEmpty() || candidates.none { EhIpHealth.isHealthy(it.hostAddress ?: it.hostName ?: "") }) {
                // Every cached address is on cooldown: drop the cache and re-resolve once
                // so a recovered network/DNS answer is picked up immediately.
                logcat("EhDns") { "lookup $hostname: all cached addresses on cooldown, clearing cache and re-resolving" }
                cache.remove(hostname)
                candidates = resolveCoalesced(hostname).first
                if (candidates.isNotEmpty()) {
                    cache[hostname] = Cached(candidates, System.currentTimeMillis() + CACHE_TTL_MS)
                }
            }
        }
        if (candidates.isEmpty()) throw UnknownHostException("No address for $hostname")
        val ordered = EhIpHealth.ordered(candidates) { it.hostAddress ?: it.hostName ?: "" }
        logcat("EhDns") { "lookup $hostname cacheHit=${cachedEntry != null} coalesced=$coalesced -> ${ordered.joinToString { it.hostAddress ?: it.hostName ?: "?" }}" }
        return ordered
    }

    /**
     * Coalesce concurrent cold lookups for the same hostname into one resolver
     * call; otherwise a burst of image requests all miss the cache at once.
     */
    private fun resolveCoalesced(hostname: String): Pair<List<InetAddress>, Boolean> {
        val future = CompletableFuture<List<InetAddress>>()
        val existing = inflight.putIfAbsent(hostname, future)
        if (existing != null) {
            val addresses = try {
                existing.get()
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw UnknownHostException("DNS lookup interrupted for $hostname").apply { initCause(e) }
            }
            return addresses to true
        }
        return try {
            val addresses = resolveCandidates(hostname)
            future.complete(addresses)
            addresses to false
        } catch (e: Throwable) {
            future.completeExceptionally(e)
            throw e
        } finally {
            inflight.remove(hostname, future)
        }
    }

    private fun resolveCandidates(hostname: String): List<InetAddress> {
        val route = when {
            hostname in directDnsDomains -> "directDns"
            hostname in cloudflaredDomains -> "cloudflareCname"
            hostname in imageCdnDomains -> "imageCdn"
            hostname in builtInHosts -> "builtInHosts"
            else -> "systemDns"
        }
        val result = try {
            when (route) {
                "directDns" -> systemDns.lookup(hostname)

                // Prefer the rotating Cloudflare CNAME (aging-resistant); only fall
                // back to the static table when the CNAME cannot be resolved.
                "cloudflareCname" -> resolveFronted(hostname)

                // Image CDN: fresh system DNS first, curated static IPs appended.
                "imageCdn" -> resolveImageCdn(hostname)

                "builtInHosts" -> builtInHosts[hostname] ?: systemDns.lookup(hostname)
                else -> systemDns.lookup(hostname)
            }
        } catch (e: Exception) {
            logcat("EhDns") { "resolve $hostname route=$route FAILED: ${e.javaClass.simpleName}: ${e.message}" }
            throw e
        }
        logcat("EhDns") { "resolve $hostname route=$route -> ${result.joinToString { it.hostAddress ?: it.hostName ?: "?" }}" }
        return result
    }

    /** Resolve the Cloudflare CNAME fronting target through the system resolver. */
    private fun resolveFronted(hostname: String): List<InetAddress> = runCatching {
        systemDns.lookup("$hostname$CLOUDFLARE_SUFFIX")
    }.getOrElse { error ->
        logcat("EhDns") { "fronted CNAME lookup failed for $hostname: ${error.javaClass.simpleName}: ${error.message}" }
        // CNAME failed: try the curated static IPs, then the plain system lookup.
        builtInHosts[hostname]?.takeIf { it.isNotEmpty() }
            ?: runCatching { systemDns.lookup(hostname) }
                .getOrElse { throw UnknownHostException("Failed to resolve $hostname: ${it.message}") }
    }

    /**
     * Merge system DNS with the built-in table so a poisoned or stale system
     * answer still leaves static candidates to rotate through, and an aged
     * static table still benefits from fresh DNS addresses.
     */
    private fun resolveImageCdn(hostname: String): List<InetAddress> {
        val system = runCatching { systemDns.lookup(hostname) }.onFailure {
            logcat("EhDns") { "imageCdn $hostname system lookup failed: ${it.javaClass.simpleName}: ${it.message}" }
        }.getOrDefault(emptyList())
        val static = builtInHosts[hostname].orEmpty()
        val merged = (system + static).distinctBy { it.hostAddress ?: it.hostName ?: "" }
        logcat("EhDns") { "imageCdn $hostname system=${system.size} static=${static.size} merged=${merged.size}" }
        return merged
    }

    fun dumpState(): String {
        val now = System.currentTimeMillis()
        return buildString {
            appendLine("EhDns.cache=${cache.size}")
            cache.forEach { (host, cached) ->
                val addrs = cached.addresses.joinToString(",") { it.hostAddress ?: it.hostName ?: "?" }
                appendLine("  $host -> [$addrs] ttl=${cached.expiresAt - now}ms")
            }
        }.trimEnd()
    }
}
