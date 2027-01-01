package com.hippo.ehviewer.util

import io.ktor.client.call.body
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.charsets.decode
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.rethrowCloseCauseIfNeeded
import java.io.IOException
import java.nio.charset.CodingErrorAction
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.Source

suspend fun HttpResponse.bodyAsUtf8Text(): String {
    val decoder = Charsets.UTF_8.newDecoder().apply {
        onMalformedInput(CodingErrorAction.REPLACE)
        onUnmappableCharacter(CodingErrorAction.REPLACE)
    }
    val input = body<Source>()

    return decoder.decode(input)
}

/** Reads at most [limit] bytes of the response body and decodes them as UTF-8. */
@OptIn(InternalAPI::class)
suspend fun HttpResponse.bodyAsUtf8Text(limit: Int): String {
    val channel = bodyAsChannel()
    val bytes = ByteArray(limit)
    var total = 0
    while (total < limit) {
        coroutineContext.ensureActive()
        if (!channel.awaitContent()) break
        val read = channel.readAvailable(bytes, total, limit - total)
        if (read < 0) break
        if (read == 0) throw IOException("Response body read made no progress")
        total += read
    }
    channel.rethrowCloseCauseIfNeeded()
    return bytes.decodeToString(0, total)
}

fun HttpStatusCode.ensureSuccess() {
    if (!isSuccess()) throw HttpStatusException(value, toString())
}

/** Non-2xx response. [message] keeps the old `"404 Not Found"` text. */
class HttpStatusException(val code: Int, message: String) : Exception(message)
