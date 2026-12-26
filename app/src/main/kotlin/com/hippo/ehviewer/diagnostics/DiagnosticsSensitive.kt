package com.hippo.ehviewer.diagnostics

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.hippo.ehviewer.client.EhDns
import com.hippo.ehviewer.client.EhIpHealth
import com.hippo.ehviewer.client.VpnDetector
import com.hippo.ehviewer.client.builtInHosts
import com.hippo.ehviewer.client.cloudflaredDomains
import com.hippo.ehviewer.client.directDnsDomains
import com.hippo.ehviewer.client.frontingDomains
import com.hippo.ehviewer.client.imageCdnDomains
import com.hippo.ehviewer.ktor.ImageHostHealth
import splitties.init.appCtx

/**
 * Bold, environment-revealing diagnostics for development builds.
 *
 * Kept in a single file and only invoked when [DiagnosticsPolicy.COLLECT_SENSITIVE]
 * is true, so a public release can drop the call (or delete this file) without
 * touching the recorder plumbing.
 */
object DiagnosticsSensitive {
    fun snapshot(): String = buildString {
        appendLine("======== Sensitive network snapshot ========")
        appendLine(networkState())
        appendLine("vpnActive=${VpnDetector.isVpnActive()}")
        appendLine("frontingDomains=${frontingDomains.joinToString(",")}")
        appendLine("cloudflaredDomains=${cloudflaredDomains.joinToString(",")}")
        appendLine("directDnsDomains=${directDnsDomains.joinToString(",")}")
        appendLine("imageCdnDomains=${imageCdnDomains.joinToString(",")}")
        appendLine("builtInHosts:")
        builtInHosts.forEach { (host, addresses) ->
            appendLine("  $host -> ${addresses.joinToString(",") { it.hostAddress ?: it.hostName ?: "?" }}")
        }
        appendLine(EhDns.dumpState())
        appendLine(EhIpHealth.dumpState())
        appendLine(ImageHostHealth.dumpState())
    }

    private fun networkState(): String = runCatching {
        val cm = appCtx.getSystemService(ConnectivityManager::class.java)
        val network = cm?.activeNetwork
        val caps = cm?.getNetworkCapabilities(network)
        val transports = buildList {
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("wifi")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true) add("cellular")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) add("ethernet")
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) add("vpn")
        }
        val link = cm?.getLinkProperties(network)
        buildString {
            append("network transports=").append(transports)
            append(" validated=").append(caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            append(" interface=").append(link?.interfaceName)
            append(" dnsServers=").append(link?.dnsServers?.joinToString(",") { it.hostAddress ?: "?" })
            append(" proxy=").append(link?.httpProxy)
        }
    }.getOrElse { "network state unavailable: ${it.javaClass.simpleName}: ${it.message}" }
}
