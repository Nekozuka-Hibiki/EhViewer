package com.hippo.ehviewer.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CookieLoginTest {
    @Test
    fun parsesCookieHeaderWithExtraFields() {
        val data = CookieLogin.parse(
            "Cookie: foo=bar; ipb_member_id=123456; ipb_pass_hash=0123456789abcdef0123456789abcdef; igneous=abcDEF123; cf_clearance=xyz",
        )
        assertNotNull(data)
        assertEquals("123456", data!!.memberId)
        assertEquals("0123456789abcdef0123456789abcdef", data.passHash)
        assertEquals("abcDEF123", data.igneous)
    }

    @Test
    fun parsesMultilineColonFormatFromAccountDialog() {
        val data = CookieLogin.parse(
            "ipb_member_id: 42\nipb_pass_hash: 0123456789abcdef0123456789abcdef\nigneous: token-value",
        )
        assertNotNull(data)
        assertEquals("42", data!!.memberId)
        assertEquals("0123456789abcdef0123456789abcdef", data.passHash)
        assertEquals("token-value", data.igneous)
    }

    @Test
    fun rejectsMissingIdentityFields() {
        assertNull(CookieLogin.parse("foo=bar"))
        assertNull(CookieLogin.parse("ipb_member_id=42"))
        assertNull(CookieLogin.parse("ipb_pass_hash=0123456789abcdef0123456789abcdef"))
        assertNull(CookieLogin.parse(""))
    }

    @Test
    fun normalizesPlaceholderIgneous() {
        assertNull(CookieLogin.normalizeIgneous(null))
        assertNull(CookieLogin.normalizeIgneous("mystery"))
        assertNull(CookieLogin.normalizeIgneous("deleted"))
        assertNull(CookieLogin.normalizeIgneous("null"))
        assertNull(CookieLogin.normalizeIgneous("  "))
        assertEquals("abc", CookieLogin.normalizeIgneous(" abc "))
    }

    @Test
    fun formatRoundTripsThroughParser() {
        val text = CookieLogin.format(
            listOf("ipb_member_id" to "7", "ipb_pass_hash" to "hash", "igneous" to null),
        )
        assertEquals("ipb_member_id=7; ipb_pass_hash=hash", text)
        val parsed = CookieLogin.parse(text)
        assertNotNull(parsed)
        assertEquals("7", parsed!!.memberId)
        assertEquals("hash", parsed.passHash)
        assertNull(parsed.igneous)
    }
}
