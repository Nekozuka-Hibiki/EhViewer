package com.hippo.ehviewer.ktor

import java.net.InetAddress
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EhDnsTest {
    @Test
    fun usesBuiltInHostsBeforeFallbackDns() {
        val address = InetAddress.getByAddress("github.com", byteArrayOf(1, 2, 3, 4))
        var fallbackCalled = false
        val dns = EhDns(
            fallbackDns = Dns {
                fallbackCalled = true
                emptyList()
            },
            hosts = mapOf("github.com" to listOf(address)),
        )

        assertEquals(listOf(address), dns.lookup("github.com"))
        assertFalse(fallbackCalled)
    }

    @Test
    fun includesGalleryUploadImageAndExHosts() {
        val expectedHosts = setOf(
            "e-hentai.org",
            "repo.e-hentai.org",
            "forums.e-hentai.org",
            "upld.e-hentai.org",
            "ehgt.org",
            "exhentai.org",
            "upld.exhentai.org",
            "s.exhentai.org",
            "raw.githubusercontent.com",
        )

        assertTrue(builtInHosts.keys.containsAll(expectedHosts))
        assertTrue(expectedHosts.all { builtInHosts.getValue(it).isNotEmpty() })
    }

    @Test
    fun usesCloudflareAliasForConfiguredDomains() {
        var queriedHost: String? = null
        val address = InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4))
        val dns = EhDns(
            fallbackDns = Dns { hostname ->
                queriedHost = hostname
                listOf(address)
            },
            hosts = emptyMap(),
        )

        assertEquals(listOf(address), dns.lookup("e-hentai.org"))
        assertEquals("e-hentai.org$CLOUDFLARED_SUFFIX", queriedHost)
    }

    @Test
    fun usesOriginalHostForDomainsExcludedFromCloudflareResolution() {
        var queriedHost: String? = null
        val address = InetAddress.getByAddress(byteArrayOf(1, 2, 3, 4))
        val dns = EhDns(
            fallbackDns = Dns { hostname ->
                queriedHost = hostname
                listOf(address)
            },
            hosts = emptyMap(),
        )

        assertEquals(listOf(address), dns.lookup("www.gstatic.com"))
        assertEquals("www.gstatic.com", queriedHost)
    }
}
