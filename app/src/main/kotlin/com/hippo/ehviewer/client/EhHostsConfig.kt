/*
 * Built-in hosts table for direct connection (domain fronting).
 *
 * Data sources, merged and curated:
 *  - EhViewer_CN_SXJ (app/src/main/java/com/hippo/ehviewer/client/EhHosts.java)
 *  - UjuiUjuMandan EhViewer (patches/0001-anti-dpi.patch, builtInHosts)
 *
 * Only gallery/image hosts relevant to EhViewer are kept. Stale GitHub API
 * entries from the old patch are intentionally dropped: they were only used
 * by the legacy auto-updater, which no longer needs direct access here.
 *
 * NOTE: These addresses age. Verify reachability before release; the DNS
 * resolver falls back to normal resolution when a host is not listed here.
 */
package com.hippo.ehviewer.client

import java.net.InetAddress

/** Cloudflare CNAME suffix used as the fronting target for E-Hentai hosts. */
const val CLOUDFLARE_SUFFIX = ".cdn.cloudflare.net"

/**
 * Hosts that are fronted through Cloudflare CNAME records.
 *
 * For these hosts [EhDns] resolves "<host>.cdn.cloudflare.net" through the
 * system resolver, so we do not need to hardcode Cloudflare's anycast IPs,
 * which rotate over time. The built-in table below is used only as a fallback.
 *
 * NOTE: exhentai.org is deliberately NOT in this set. Cloudflare answers
 * "exhentai.org.cdn.cloudflare.net" with anycast IPs that host no exhentai
 * site, so a fronted handshake there fails with HANDSHAKE_FAILURE_ON_CLIENT_HELLO.
 * It must use the curated origin IPs from [builtInHosts] instead (the same
 * addresses that "s.exhentai.org.cdn.cloudflare.net" resolves to).
 */
val cloudflaredDomains = setOf(
    "e-hentai.org",
    "api.e-hentai.org",
    "forums.e-hentai.org",
    "s.exhentai.org",
)

/**
 * Hosts whose TLS SNI is replaced by the concrete peer IP during the
 * handshake, in order to bypass SNI-based blocking (domain fronting).
 *
 * H@H image nodes are still excluded: they are not in this set and use the
 * system resolver directly. [ehgt.org] is special: some networks reset every
 * TLS ClientHello that carries SNI "ehgt.org" (even though TCP connects), but
 * its nginx default virtual host presents a certificate valid for ehgt.org
 * when SNI is the peer IP. So ehgt.org can use the same fronting path as
 * s.exhentai.org instead of a direct connection.
 *
 * raw.githubusercontent.com serves the tag translation database; it is not
 * E-Hentai but is DNS-poisoned / SNI-blocked on some networks, and GitHub's
 * IPs present a certificate covering *.githubusercontent.com when SNI is the
 * peer IP, so it shares the fronting path (static IPs only, no Cloudflare
 * CNAME).
 *
 * upld.e-hentai.org serves image-search uploads (image_lookup.php). It is an
 * origin host (not Cloudflare anycast), so it only uses the static table.
 */
val frontingDomains = setOf(
    "e-hentai.org",
    "api.e-hentai.org",
    "forums.e-hentai.org",
    "exhentai.org",
    "s.exhentai.org",
    "ehgt.org",
    "raw.githubusercontent.com",
    "upld.e-hentai.org",
)

/** True when [host] is a fronted domain or a subdomain of one. */
fun String.isFronted(): Boolean =
    this in frontingDomains || frontingDomains.any { endsWith(".$it") }

/**
 * Hosts that must bypass the fronting DNS path entirely (captcha / static
 * resources where a fronted IP would break the connection).
 */
val directDnsDomains = setOf(
    "www.recaptcha.net",
    "www.gstatic.com",
    "www.gstatic.cn",
)

/**
 * Image CDN hosts whose DNS answer is merged with [builtInHosts]: system DNS
 * gives fresh addresses, the static table stays as a backup if the DNS answer
 * is poisoned or changes. Kept separate from [cloudflaredDomains] because
 * there is no Cloudflare CNAME to follow.
 */
val imageCdnDomains = setOf("ehgt.org")

private typealias RawHosts = Map<String, List<String>>

/** Static address table. Values are kept as strings and parsed lazily. */
private val rawHosts: RawHosts = mapOf(
    // E-Hentai main site (Cloudflare fronting IPs, curated from SXJ).
    "e-hentai.org" to listOf(
        "104.20.18.168",
        "104.20.19.168",
        "172.66.132.196",
        "172.66.140.62",
        "172.67.2.238",
    ),
    "forums.e-hentai.org" to listOf(
        "172.66.132.196",
        "172.66.140.62",
    ),
    // E-Hentai API origins (from "<host>.cdn.cloudflare.net" 2026-12; with SNI
    // set to the peer IP they present a *.e-hentai.org cert).
    "api.e-hentai.org" to listOf(
        "212.7.200.104",
        "212.7.202.51",
        "95.211.79.44",
        "89.149.222.80",
        "37.48.92.161",
        "37.48.81.204",
        "5.79.104.110",
    ),
    // Image host (SXJ table; A/AAAA confirmed against system DNS 2026-12).
    "ehgt.org" to listOf(
        "185.132.132.79",
        "62.112.8.152",
        "185.132.132.76",
        "2a00:7c80:0:2db::af8e",
        "2a00:7c80:0:2c0::ce3d",
        "2a00:7c80:0:2dc::9ff4",
    ),
    // GitHub raw (tag translation database; A records confirmed 2026-12).
    "raw.githubusercontent.com" to listOf(
        "185.199.108.133",
        "185.199.109.133",
        "185.199.110.133",
        "185.199.111.133",
    ),
    // Image search upload host (A records confirmed 2026-12; cert SAN is
    // *.e-hentai.org when SNI is the peer IP).
    "upld.e-hentai.org" to listOf(
        "95.211.142.153",
        "85.17.247.144",
    ),
    // ExHentai (shared by both legacy projects; verify freshness).
    "exhentai.org" to listOf(
        "178.175.128.251",
        "178.175.128.252",
        "178.175.128.253",
        "178.175.128.254",
        "178.175.129.251",
        "178.175.129.252",
        "178.175.129.253",
        "178.175.129.254",
        "178.175.132.19",
        "178.175.132.20",
        "178.175.132.21",
        "178.175.132.22",
    ),
    "s.exhentai.org" to listOf(
        "178.175.129.253",
        "178.175.129.254",
        "178.175.128.253",
        "178.175.128.254",
        "178.175.132.21",
        "178.175.132.22",
    ),
)

/**
 * Parsed built-in hosts. Each InetAddress is bound to its hostname so that
 * OkHttp keeps validating the certificate against the original host even
 * though the socket is connected to a fronted IP.
 */
val builtInHosts: Map<String, List<InetAddress>> = rawHosts.mapValues { entry ->
    val host = entry.key
    entry.value.mapNotNull { ip ->
        runCatching {
            val bytes = parseIpLiteral(ip)
            if (bytes != null) InetAddress.getByAddress(host, bytes) else null
        }.getOrNull()
    }
}.filterValues { it.isNotEmpty() }

/** Parse an IPv4 or IPv6 literal into its raw bytes, without any DNS lookup. */
private fun parseIpLiteral(ip: String): ByteArray? {
    val v4 = parseIpv4(ip)
    if (v4 != null) return v4
    return parseIpv6(ip)
}

private fun parseIpv4(ip: String): ByteArray? {
    val parts = ip.split('.')
    if (parts.size != 4) return null
    val out = ByteArray(4)
    for (i in 0..3) {
        val part = parts[i]
        if (part.isEmpty() || part.length > 3) return null
        val value = part.toIntOrNull() ?: return null
        if (value < 0 || value > 255) return null
        out[i] = value.toByte()
    }
    return out
}

private fun parseIpv6(ip: String): ByteArray? {
    // Delegate to the JDK literal parser, but via numeric parsing only:
    // InetAddress.getByName on a literal performs no DNS query.
    if (':' !in ip) return null
    return runCatching {
        val addr = InetAddress.getByName(ip)
        if (addr.address.size == 16) addr.address else null
    }.getOrNull()
}
