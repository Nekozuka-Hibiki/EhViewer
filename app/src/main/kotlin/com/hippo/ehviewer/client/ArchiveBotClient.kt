package com.hippo.ehviewer.client

import android.net.Uri
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.Settings
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.content.TextContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class ArchiveBotException(val code: Int, val serverMessage: String? = null) : Exception(serverMessage ?: "code=$code")

/**
 * Direct client for the archive bot HTTP API (ehArBot protocol).
 *
 * It intentionally uses a bare OkHttp engine: system DNS and the original SNI,
 * without EhDns / domain fronting / cookies. The API lives on Cloudflare and
 * is reachable directly.
 */
object ArchiveBotClient {
    const val DEFAULT_ADDRESS = "https://ehbot-api.ntr.you"
    private const val CONNECT_TIMEOUT_MS = 15_000L
    private const val BALANCE_TIMEOUT_MS = 20_000L
    private const val CHECK_IN_TIMEOUT_MS = 20_000L
    private const val RESOLVE_TIMEOUT_MS = 300_000L

    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    private val client by lazy {
        HttpClient(OkHttp) {
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = CONNECT_TIMEOUT_MS
                socketTimeoutMillis = RESOLVE_TIMEOUT_MS
            }
        }
    }

    fun isConfigured(): Boolean = Settings.archiveBotApiKey.value.isNotBlank()

    suspend fun getBalance(): Int {
        val data = request("/balance", emptyMap(), BALANCE_TIMEOUT_MS)
        return data.value("current_GP")?.toIntOrNull() ?: 0
    }

    suspend fun resolve(gid: Long, token: String): String {
        val data = request(
            "/resolve",
            mapOf("gid" to gid, "token" to token),
            RESOLVE_TIMEOUT_MS,
        )
        return data.value("archive_url") ?: throw ArchiveBotException(-1, "Missing archive_url")
    }

    suspend fun checkIn(): Pair<Int, Int?> {
        val data = request("/checkin", emptyMap(), CHECK_IN_TIMEOUT_MS)
        val gained = data.value("get_GP")?.toIntOrNull() ?: 0
        val current = data.value("current_GP")?.toIntOrNull()
        return gained to current
    }

    /**
     * Mirrors JH's post-processing for bot resolve URLs:
     * drop `autostart`, make sure `start=1` is present, and derive the
     * resample archive by changing the final path segment from `/2` to `/3`.
     */
    fun prepareArchiveUrl(url: String, isOriginal: Boolean): String {
        val uri = Uri.parse(url)
        val query = uri.encodedQuery
            ?.split('&')
            ?.filter { it.isNotEmpty() && it != "autostart" && !it.startsWith("autostart=") }
            .orEmpty()
        val hasStart = query.any { it == "start" || it.startsWith("start=") }
        val newQuery = (if (hasStart) query else query + "start=1").joinToString("&")

        val path = uri.encodedPath.orEmpty()
        var newPath = path
        if (!isOriginal) {
            if (path.endsWith("/2")) {
                newPath = path.dropLast(1) + "3"
            } else {
                logcat("ArchiveBot") { "Resolve url without trailing /2 segment, fallback to original: $url" }
            }
        }
        return uri.buildUpon()
            .encodedQuery(newQuery)
            .encodedPath(newPath)
            .build()
            .toString()
    }

    private fun address(): String {
        val raw = Settings.archiveBotAddress.value.trim().ifBlank { DEFAULT_ADDRESS }
        val withScheme = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        return withScheme.trimEnd('/')
    }

    private suspend fun request(path: String, fields: Map<String, Any>, timeoutMs: Long): JsonObject {
        val payload = buildJsonObject {
            put("apikey", Settings.archiveBotApiKey.value.trim())
            fields.forEach { (name, value) ->
                when (value) {
                    is Number -> put(name, value)
                    else -> put(name, value.toString())
                }
            }
        }
        val response = client.post(address() + path) {
            setBody(TextContent(text = payload.toString(), contentType = ContentType.Application.Json))
            timeout { requestTimeoutMillis = timeoutMs }
        }
        val raw = response.bodyAsText()
        val root = try {
            json.parseToJsonElement(raw).jsonObject
        } catch (e: Exception) {
            logcat("ArchiveBot") { "Invalid response for $path (HTTP ${response.status.value}): ${raw.take(300)}" }
            throw ArchiveBotException(-1, "HTTP ${response.status.value}")
        }
        val code = root.value("code")?.toIntOrNull() ?: -1
        val message = root.value("msg")
        if (code != 0) throw ArchiveBotException(code, message)
        return root["data"] as? JsonObject ?: buildJsonObject { }
    }

    private fun JsonObject.value(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
}
