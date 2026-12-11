package com.hippo.ehviewer.ktor

import java.net.InetAddress

internal const val CLOUDFLARED_SUFFIX = ".cdn.cloudflare.net"

internal val cloudflaredDomains = listOf(
    "e-hentai.org",
    "api.e-hentai.org",
    "upload.e-hentai.org",
    "forums.e-hentai.org",
    "exhentai.org",
    "s.exhentai.org",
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
    "exhentai.org",
    "s.exhentai.org",
)

internal val dohSkipDomains = listOf(
    "www.recaptcha.net",
    "www.gstatic.cn",
    "www.gstatic.com",
)

internal val builtInHosts: Map<String, List<InetAddress>> = mapOf(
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
    "api.github.com" to listOf(
        "140.82.114.5",
        "140.82.114.6",
        "140.82.116.5",
        "140.82.116.6",
        "20.200.245.245",
        "20.201.28.148",
        "20.205.243.168",
        "20.26.156.210",
        "20.27.177.116",
        "20.87.245.6",
        "4.237.22.34",
    ).map { it.toHostAddress("api.github.com") },
    "github.com" to listOf(
        "140.82.113.4",
        "140.82.114.3",
        "140.82.116.4",
        "20.200.245.247",
        "20.201.28.151",
        "20.205.243.166",
        "20.26.156.215",
        "20.27.177.113",
        "20.87.245.0",
        "4.237.22.38",
    ).map { it.toHostAddress("github.com") },
    "raw.githubusercontent.com" to listOf(
        "185.199.108.133",
        "185.199.109.133",
        "185.199.110.133",
        "185.199.111.133",
    ).map { it.toHostAddress("raw.githubusercontent.com") },
)

private fun String.toHostAddress(hostname: String): InetAddress =
    InetAddress.getByAddress(hostname, InetAddress.getByName(this).address)
