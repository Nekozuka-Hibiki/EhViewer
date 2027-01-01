/*
 * VPN-aware bypass for direct-connection injections.
 *
 * When a VPN is active, domain fronting (custom DNS + SNI rewrite) can
 * interfere with the proxy: the server sees a TLS handshake that no longer
 * matches the hostname, which can break login cookies such as `igneous`.
 * SXJ handles this by disabling SNI rewriting under VPN; this module applies
 * the same idea to domain fronting, dynamically, without rebuilding the HTTP
 * client when the VPN is toggled.
 *
 * Android can only report that a VPN *interface* is active. It cannot tell
 * whether this app's traffic actually traverses it (split tunnelling and
 * per-app exclusions are invisible); the fallback is always enabled so a VPN
 * is never disturbed by the fronting hooks.
 */
package com.hippo.ehviewer.client

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.ehviewer.core.util.logcat
import splitties.init.appCtx

object VpnDetector {
    private val connectivityManager: ConnectivityManager? by lazy {
        runCatching { appCtx.getSystemService(ConnectivityManager::class.java) }.getOrNull()
    }

    @Volatile
    private var lastLoggedVpn: Boolean? = null

    fun isVpnActive(): Boolean {
        val active = runCatching {
            val cm = connectivityManager ?: return@runCatching false
            val network = cm.activeNetwork ?: return@runCatching false
            val capabilities = cm.getNetworkCapabilities(network)
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }.getOrDefault(false)
        if (lastLoggedVpn != active) {
            lastLoggedVpn = active
            logcat("Vpn") { "vpn active=$active (direct-connection fallback=${active})" }
        }
        return active
    }

    /** True when direct-connection injections should step aside for the VPN. */
    fun shouldFallback(): Boolean = isVpnActive()
}
