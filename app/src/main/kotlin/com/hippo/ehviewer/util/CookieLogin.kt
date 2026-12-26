package com.hippo.ehviewer.util

data class LoginCookieData(
    val memberId: String,
    val passHash: String,
    val igneous: String?,
)

object CookieLogin {
    fun parse(raw: String): LoginCookieData? {
        val values = mutableMapOf<String, String>()
        raw.lineSequence().forEach { line ->
            var text = line.trim()
            if (text.startsWith("cookie:", ignoreCase = true)) {
                text = text.substringAfter(':').trim()
            }
            if (text.isEmpty()) return@forEach
            text.split(';').forEach { pair ->
                val token = pair.trim()
                if (token.isEmpty()) return@forEach
                val eq = token.indexOf('=')
                val colon = token.indexOf(':')
                val index = when {
                    eq >= 0 && (colon < 0 || eq < colon) -> eq
                    colon >= 0 -> colon
                    else -> -1
                }
                if (index <= 0) return@forEach
                val name = token.substring(0, index).trim().lowercase()
                if (name != "ipb_member_id" && name != "ipb_pass_hash" && name != "igneous") return@forEach
                var value = token.substring(index + 1).trim()
                if (value.length >= 2) {
                    val first = value.first()
                    val last = value.last()
                    if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                        value = value.substring(1, value.length - 1)
                    }
                }
                if (value.isNotEmpty()) values[name] = value
            }
        }
        val memberId = values["ipb_member_id"]?.takeIf { it.isNotBlank() } ?: return null
        val passHash = values["ipb_pass_hash"]?.takeIf { it.isNotBlank() } ?: return null
        return LoginCookieData(memberId, passHash, normalizeIgneous(values["igneous"]))
    }

    fun normalizeIgneous(value: String?): String? {
        val trimmed = value?.trim().orEmpty()
        return trimmed.takeIf {
            it.isNotEmpty() && !it.equals("null", ignoreCase = true) &&
                !it.equals("mystery", ignoreCase = true) && !it.equals("deleted", ignoreCase = true)
        }
    }

    fun format(cookies: List<Pair<String, String?>>): String = cookies.mapNotNull { (name, value) ->
        value?.takeIf { it.isNotBlank() }?.let { "$name=$it" }
    }.joinToString("; ")
}
