package com.hippo.ehviewer.ktor

import java.net.InetAddress

internal const val CLOUDFLARED_SUFFIX = ".cdn.cloudflare.net"

internal val cloudflaredDomains = listOf(
    "e-hentai.org",
    "api.e-hentai.org",
    "upload.e-hentai.org",
    "forums.e-hentai.org",
    "repo.e-hentai.org",
    "upld.e-hentai.org",
    "exhentai.org",
    "s.exhentai.org",
    "upld.exhentai.org",
    "gt0.ehgt.org",
    "gt1.ehgt.org",
    "gt2.ehgt.org",
    "gt3.ehgt.org",
    "ul.ehgt.org",
    "testingcf.jsdelivr.net",
)

internal val domainFrontingDomains = listOf(
    "github.com",
    "api.github.com",
    "ehgt.org",
    "gt0.ehgt.org",
    "gt1.ehgt.org",
    "gt2.ehgt.org",
    "gt3.ehgt.org",
    "ul.ehgt.org",
    "e-hentai.org",
    "api.e-hentai.org",
    "forums.e-hentai.org",
    "repo.e-hentai.org",
    "upload.e-hentai.org",
    "upld.e-hentai.org",
    "exhentai.org",
    "s.exhentai.org",
    "upld.exhentai.org",
)

internal val dohSkipDomains = listOf(
    "www.recaptcha.net",
    "www.gstatic.cn",
    "www.gstatic.com",
)

// BEGIN XSJ MANAGED HOST MAPPINGS
// Source project: Ehviewer_CN_SXJ
// Source branch: BiLi_PC_Gamer
// Source commit: d8240f90aa35318dc715c548c25d026881bc925d
internal val builtInHosts: Map<String, List<InetAddress>> = mapOf(
    "e-hentai.org" to listOf(
        "104.20.18.168",
        "104.20.19.168",
        "172.66.132.196",
        "172.66.140.62",
        "172.67.2.238",
    ).map { it.toHostAddress("e-hentai.org") },
    "repo.e-hentai.org" to listOf(
        "104.20.18.168",
        "104.20.19.168",
        "172.67.2.238",
    ).map { it.toHostAddress("repo.e-hentai.org") },
    "forums.e-hentai.org" to listOf(
        "172.66.132.196",
        "172.66.140.62",
    ).map { it.toHostAddress("forums.e-hentai.org") },
    "upld.e-hentai.org" to listOf(
        "89.149.221.236",
        "95.211.208.236",
    ).map { it.toHostAddress("upld.e-hentai.org") },
    "ehgt.org" to listOf(
        "185.132.132.79",
        "62.112.8.152",
        "185.132.132.76",
        "2a00:7c80:0:123::3a85",
        "2a00:7c80:0:12d::38a1",
        "2a00:7c80:0:13b::37a4",
    ).map { it.toHostAddress("ehgt.org") },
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
    ).map { it.toHostAddress("exhentai.org") },
    "upld.exhentai.org" to listOf(
        "178.175.132.22",
        "178.175.129.254",
        "178.175.128.254",
    ).map { it.toHostAddress("upld.exhentai.org") },
    "s.exhentai.org" to listOf(
        "178.175.129.253",
        "178.175.129.254",
        "178.175.128.253",
        "178.175.128.254",
        "178.175.132.21",
        "178.175.132.22",
    ).map { it.toHostAddress("s.exhentai.org") },
    "raw.githubusercontent.com" to listOf(
        "151.101.0.133",
        "151.101.64.133",
        "151.101.128.133",
        "151.101.192.133",
    ).map { it.toHostAddress("raw.githubusercontent.com") },
)
// END XSJ MANAGED HOST MAPPINGS

private fun String.toHostAddress(hostname: String): InetAddress = InetAddress.getByAddress(hostname, InetAddress.getByName(this).address)
