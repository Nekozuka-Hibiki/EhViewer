package com.hippo.ehviewer.util

import io.ktor.client.call.body
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.utils.io.charsets.decode
import java.nio.charset.CodingErrorAction
import kotlinx.io.Source

suspend fun HttpResponse.bodyAsUtf8Text(): String {
    val decoder = Charsets.UTF_8.newDecoder().apply {
        onMalformedInput(CodingErrorAction.REPLACE)
        onUnmappableCharacter(CodingErrorAction.REPLACE)
    }
    val input = body<Source>()

    return decoder.decode(input)
}

fun HttpStatusCode.ensureSuccess() {
    if (!isSuccess()) throw HttpStatusException(value, toString())
}

/** Non-2xx response. [message] keeps the old `"404 Not Found"` text. */
class HttpStatusException(val code: Int, message: String) : Exception(message)
