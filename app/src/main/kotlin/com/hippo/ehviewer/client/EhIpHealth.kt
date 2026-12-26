/*
 * Per-IP health tracking for the direct-connection resolver.
 *
 * Mirrors JHenTai's RoundRobinIpProvider: a host address that fails to
 * connect is put on a short cooldown and skipped by later lookups, so one
 * dead fronting node cannot keep stalling every request. The cooldown is
 * short enough that a recovered node comes back without an app restart.
 */
package com.hippo.ehviewer.client

import com.ehviewer.core.util.logcat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.minutes

private val FAILURE_COOLDOWN = 5.minutes

object EhIpHealth {
    private val failedAt = ConcurrentHashMap<String, Long>()
    private val cursor = AtomicInteger()

    /** True when [ip] is not currently on cooldown. */
    fun isHealthy(ip: String): Boolean {
        val at = failedAt[ip] ?: return true
        if (System.currentTimeMillis() - at >= FAILURE_COOLDOWN.inWholeMilliseconds) {
            failedAt.remove(ip, at)
            return true
        }
        return false
    }

    /** Mark an address as temporarily unusable (connection/TLS/HTTP failure). */
    fun reportFailure(ip: String?) {
        if (ip.isNullOrBlank()) return
        failedAt[ip] = System.currentTimeMillis()
        logcat("EhIpHealth") { "failure $ip -> cooldown ${FAILURE_COOLDOWN.inWholeSeconds}s" }
    }

    /** Clear a previous failure once the address has served a request. */
    fun reportSuccess(ip: String?) {
        if (!ip.isNullOrBlank() && failedAt.remove(ip) != null) {
            logcat("EhIpHealth") { "recovered $ip (cooldown cleared)" }
        }
    }

    fun dumpState(): String {
        val now = System.currentTimeMillis()
        val entries = failedAt.entries.joinToString(",") { (ip, at) ->
            "$ip(${(FAILURE_COOLDOWN.inWholeMilliseconds - (now - at)).coerceAtLeast(0L)}ms)"
        }
        return "EhIpHealth.coolingDown=[$entries]"
    }

    fun prune() {
        val now = System.currentTimeMillis()
        failedAt.entries.removeIf { (_, at) -> now - at >= FAILURE_COOLDOWN.inWholeMilliseconds }
    }

    /**
     * Rotate candidates so a healthy address is tried first and the order is
     * spread across requests. IPv4 addresses always come before IPv6, since
     * devices on broken IPv6 networks otherwise stall on the AAAA addresses
     * first. If every address is on cooldown, fall back to the full list
     * rather than failing the lookup.
     */
    fun <T> ordered(candidates: List<T>, addressOf: (T) -> String): List<T> {
        if (candidates.size <= 1) return candidates
        val healthy = candidates.filter { isHealthy(addressOf(it)) }
        val pool = healthy.ifEmpty { candidates }
        val v4 = pool.filter { ':' !in addressOf(it) }
        val v6 = pool.filter { ':' in addressOf(it) }
        val primary = if (v4.isNotEmpty()) v4 else v6
        val secondary = if (v4.isNotEmpty()) v6 else emptyList()
        val start = (cursor.getAndIncrement() and Int.MAX_VALUE) % primary.size
        val rotated = primary.drop(start) + primary.take(start)
        return rotated + secondary
    }
}
