package com.hippo.ehviewer.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EhIpHealthTest {
    @Test
    fun failureCoolsDownAndSuccessRecovers() {
        val ip = "203.0.113.10"
        EhIpHealth.reportSuccess(ip)
        assertTrue(EhIpHealth.isHealthy(ip))
        EhIpHealth.reportFailure(ip)
        assertFalse(EhIpHealth.isHealthy(ip))
        EhIpHealth.reportSuccess(ip)
        assertTrue(EhIpHealth.isHealthy(ip))
    }

    @Test
    fun blankAddressesAreIgnored() {
        EhIpHealth.reportFailure(null)
        EhIpHealth.reportFailure(" ")
        EhIpHealth.reportSuccess(null)
        assertTrue(EhIpHealth.isHealthy(" "))
        assertTrue(EhIpHealth.isHealthy("203.0.113.11"))
    }

    @Test
    fun orderedSkipsCoolingDownAddressAndKeepsIpv4First() {
        val bad = "203.0.113.21"
        val good = "203.0.113.22"
        val v6 = "2001:db8::21"
        EhIpHealth.reportSuccess(bad)
        EhIpHealth.reportSuccess(good)
        EhIpHealth.reportSuccess(v6)
        EhIpHealth.reportFailure(bad)
        try {
            val ordered = EhIpHealth.ordered(listOf(bad, v6, good)) { it }
            assertEquals(listOf(good, v6), ordered)
        } finally {
            EhIpHealth.reportSuccess(bad)
            EhIpHealth.reportSuccess(v6)
        }
    }

    @Test
    fun orderedFallsBackToAllAddressesWhenEverythingIsCoolingDown() {
        val v4a = "203.0.113.31"
        val v4b = "203.0.113.32"
        val v6 = "2001:db8::31"
        EhIpHealth.reportFailure(v4a)
        EhIpHealth.reportFailure(v4b)
        EhIpHealth.reportFailure(v6)
        try {
            val ordered = EhIpHealth.ordered(listOf(v6, v4a, v4b)) { it }
            assertEquals(3, ordered.size)
            assertEquals(setOf(v4a, v4b, v6), ordered.toSet())
            assertTrue(ordered.take(2).all { ':' !in it })
            assertEquals(v6, ordered.last())
        } finally {
            EhIpHealth.reportSuccess(v4a)
            EhIpHealth.reportSuccess(v4b)
            EhIpHealth.reportSuccess(v6)
        }
    }

    @Test
    fun orderedSpreadsHealthyIpv4StartAcrossCalls() {
        val ips = listOf("203.0.113.41", "203.0.113.42", "203.0.113.43")
        ips.forEach { EhIpHealth.reportSuccess(it) }
        val first = EhIpHealth.ordered(ips) { it }
        val second = EhIpHealth.ordered(ips) { it }
        assertEquals(ips.toSet(), first.toSet())
        assertEquals(ips.toSet(), second.toSet())
        assertNotEquals(first.first(), second.first())
    }

    @Test
    fun singleCandidateIsReturnedAsIs() {
        val only = listOf("203.0.113.51")
        assertEquals(only, EhIpHealth.ordered(only) { it })
        val empty = emptyList<String>()
        assertEquals(empty, EhIpHealth.ordered(empty) { it })
    }
}
