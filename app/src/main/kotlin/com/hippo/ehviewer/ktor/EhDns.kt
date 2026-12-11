package com.hippo.ehviewer.ktor

import com.ehviewer.core.util.isAtLeastQ
import java.net.InetAddress
import okhttp3.AsyncDns
import okhttp3.Dns
import okhttp3.android.AndroidAsyncDns

private val systemDns =
    if (isAtLeastQ) {
        AsyncDns.toDns(AndroidAsyncDns.IPv4, AndroidAsyncDns.IPv6)
    } else {
        Dns.SYSTEM
    }

internal class EhDns(
    private val fallbackDns: Dns = systemDns,
    private val hosts: Map<String, List<InetAddress>> = builtInHosts,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = when {
            hostname == "exhentai.org" ->
                hosts[hostname] ?: fallbackDns.lookup("s.exhentai.org$CLOUDFLARED_SUFFIX")
            hostname in cloudflaredDomains ->
                hosts[hostname] ?: fallbackDns.lookup("$hostname$CLOUDFLARED_SUFFIX")
            hostname in dohSkipDomains ->
                fallbackDns.lookup(hostname)
            else ->
                hosts[hostname] ?: fallbackDns.lookup(hostname)
        }
        return addresses.shuffled()
    }
}
