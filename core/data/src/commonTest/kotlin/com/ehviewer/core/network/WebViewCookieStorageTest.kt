package com.ehviewer.core.network

import io.ktor.http.Cookie
import io.ktor.http.Url
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class WebViewCookieStorageTest {
    private val gallery = Url("https://e-hentai.org/")
    private val forum = Url("https://forums.e-hentai.org/index.php")

    @Test
    fun writesAndClearWaitForCompletionEvenWhenWriterIsCancelled() = runBlocking {
        val manager = FakeCookieManager()
        val storage = WebViewCookieStorage(manager)
        val write = launch(start = CoroutineStart.UNDISPATCHED) {
            storage.addCookie(gallery, Cookie("sample", "value", domain = gallery.host, path = "/"))
        }
        val writeCallback = manager.pending.await()
        assertFalse(write.isCompleted)
        manager.pending = CompletableDeferred()
        write.cancel()
        val clear = launch(start = CoroutineStart.UNDISPATCHED) { storage.removeAllCookies() }
        assertFalse(manager.pending.isCompleted)
        writeCallback(true)
        write.join()
        val clearCallback = manager.pending.await()
        assertFalse(clear.isCompleted)
        assertFalse(manager.flushed)
        clearCallback(false)
        clear.join()
        assertTrue(manager.flushed)
        assertTrue(write.isCancelled)
    }

    @Test
    fun stagedFailureRollsBackAndNeverClearsAnExistingIdentity() = runBlocking {
        val manager = FakeCookieManager()
        val storage = WebViewCookieStorage(manager)
        val staged = LoginCookies()
        staged.addCookie(forum, Cookie("ipb_member_id", "fixture", domain = gallery.host))
        staged.addCookie(forum, Cookie("ipb_pass_hash", "fixture", domain = gallery.host))
        val install = async(start = CoroutineStart.UNDISPATCHED) {
            assertFailsWith<IllegalStateException> { storage.installLoginCookies(staged) }
        }
        for (success in listOf(true, false, true, true)) {
            val callback = manager.pending.await()
            manager.pending = CompletableDeferred()
            callback(success)
        }
        install.await()
        assertEquals(IdentityCookies.Missing, storage.identityCookies())
        manager.cookies["ipb_member_id"] = "existing"
        assertEquals(IdentityCookies.Incomplete, storage.identityCookies())
        assertFailsWith<IllegalStateException> { storage.installLoginCookies(staged) }
        assertFalse(manager.pending.isCompleted)
        assertTrue(manager.cookies.containsKey("ipb_member_id"))
        Unit
    }

    @Test
    fun igneousIsOnlyInstalledOnExHentai() = runBlocking {
        val ex = Url("https://exhentai.org/")
        // Per-host tracking verifies igneous is only written to exhentai.org.
        val hostManager = HostCookieManager()
        val hostStorage = WebViewCookieStorage(hostManager)
        hostStorage.installIdentityCookies("12345", "abcdef", "secret-igneous")
        assertEquals("12345", hostManager.cookiesByHost[gallery.host]?.get("ipb_member_id"))
        assertEquals("abcdef", hostManager.cookiesByHost[gallery.host]?.get("ipb_pass_hash"))
        assertEquals(null, hostManager.cookiesByHost[gallery.host]?.get("igneous"))
        assertEquals("12345", hostManager.cookiesByHost[forum.host]?.get("ipb_member_id"))
        assertEquals("abcdef", hostManager.cookiesByHost[forum.host]?.get("ipb_pass_hash"))
        assertEquals(null, hostManager.cookiesByHost[forum.host]?.get("igneous"))
        assertEquals("12345", hostManager.cookiesByHost[ex.host]?.get("ipb_member_id"))
        assertEquals("abcdef", hostManager.cookiesByHost[ex.host]?.get("ipb_pass_hash"))
        assertEquals("secret-igneous", hostManager.cookiesByHost[ex.host]?.get("igneous"))

        val loginManager = HostCookieManager()
        val loginStorage = WebViewCookieStorage(loginManager)
        val stagedWithIgneous = LoginCookies()
        stagedWithIgneous.addCookie(gallery, Cookie("ipb_member_id", "12345", domain = gallery.host))
        stagedWithIgneous.addCookie(gallery, Cookie("ipb_pass_hash", "abcdef", domain = gallery.host))
        stagedWithIgneous.addCookie(gallery, Cookie("igneous", "leak-attempt", domain = gallery.host))
        stagedWithIgneous.addCookie(forum, Cookie("igneous", "leak-attempt-forum", domain = forum.host))
        loginStorage.installLoginCookies(stagedWithIgneous)
        assertEquals(null, loginManager.cookiesByHost[gallery.host]?.get("igneous"))
        assertEquals(null, loginManager.cookiesByHost[forum.host]?.get("igneous"))
        assertEquals("12345", loginManager.cookiesByHost[gallery.host]?.get("ipb_member_id"))
    }

    @Test
    fun cancelledCallbackWaitIgnoresLateCompletion() = runBlocking {
        lateinit var complete: (Boolean) -> Unit
        val waiter = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitCookieCallback { complete = it }
            error("Cancelled callback resumed the caller")
        }
        waiter.cancelAndJoin()
        complete(true)
    }

    private class HostCookieManager : CookieManager {
        val cookiesByHost = mutableMapOf<String, MutableMap<String, String>>()

        override fun getCookies(url: Url): Map<String, String> = cookiesByHost[url.host]?.toMap().orEmpty()

        override suspend fun setCookie(url: Url, cookie: Cookie) {
            val map = cookiesByHost.getOrPut(url.host) { mutableMapOf() }
            if (cookie.maxAge == 0) map.remove(cookie.name) else map[cookie.name] = cookie.value
        }

        override suspend fun removeAllCookies() {
            cookiesByHost.clear()
        }

        override fun flush() {}
    }

    private class FakeCookieManager : CookieManager {
        val cookies = mutableMapOf<String, String>()
        var pending = CompletableDeferred<(Boolean) -> Unit>()
        var flushed = false

        override fun getCookies(url: Url): Map<String, String> = cookies.toMap()

        override suspend fun setCookie(url: Url, cookie: Cookie) {
            check(awaitCookieCallback { pending.complete(it) })
            if (cookie.maxAge == 0) cookies.remove(cookie.name) else cookies[cookie.name] = cookie.value
        }

        override suspend fun removeAllCookies() {
            awaitCookieCallback { pending.complete(it) }
            cookies.clear()
        }

        override fun flush() {
            flushed = true
        }
    }
}
