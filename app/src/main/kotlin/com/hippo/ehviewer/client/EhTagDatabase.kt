/*
 * Copyright 2019 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.hippo.ehviewer.client

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import arrow.core.Either
import com.ehviewer.core.files.metadataOrNull
import com.ehviewer.core.files.write
import com.ehviewer.core.model.TagNamespace
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.EhApplication.Companion.ktorClient
import com.hippo.ehviewer.R
import com.hippo.ehviewer.util.AppConfig
import com.hippo.ehviewer.util.bodyAsUtf8Text
import com.hippo.ehviewer.util.ensureSuccess
import com.hippo.ehviewer.util.utf8
import io.ktor.client.request.prepareGet
import java.text.Normalizer
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.writeString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.io.encodeToSink
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import moe.tarsin.coroutines.runSuspendCatching
import splitties.init.appCtx

@Serializable
internal data class TagEntry(
    val name: String,
    val hint: String,
    val hintLower: String,
    val introSearch: String = "",
)

private val PARA_WRAP = Regex("^<p>(.+?)</p>$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val IMG_TAG = Regex("<img.*?>", RegexOption.IGNORE_CASE)
private val ABBR_TAG = Regex("<abbr title=\"(\\w+:)?([^\"]+)\" ns=\"(\\w+)\">", RegexOption.IGNORE_CASE)
private val MEDIA_TAG = Regex("<(img|a).*?>", RegexOption.IGNORE_CASE)
private val FORMAT_TAG = Regex("</?(p|strong|em|abbr)>", RegexOption.IGNORE_CASE)

private fun stripEmoji(text: String): String {
    if (text.none { it.code >= 0x2000 }) return text
    return buildString(text.length) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val emoji = cp == 0xFE0F || cp == 0x200D || cp == 0x20E3 ||
                cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF || cp in 0x1F1E6..0x1F1FF
            if (!emoji) appendCodePoint(cp)
        }
    }
}

private fun cleanTagHint(name: String): String {
    val unwrapped = name.replace(PARA_WRAP, "$1").trim()
    val cleaned = stripEmoji(unwrapped.replace(IMG_TAG, "")).trim()
    return cleaned.ifEmpty { unwrapped }
}

private fun cleanHtml(text: String): String = text
    .replace(ABBR_TAG) { "(${it.groupValues[3]}:${it.groupValues[2]})" }
    .replace(MEDIA_TAG, "")
    .replace(FORMAT_TAG, "")
    .trim()

private fun buildIntroSearch(intro: String, links: String): String = buildString {
    if (intro.isNotBlank()) append('\u0000').append(cleanHtml(intro).lowercase())
    if (links.isNotBlank()) append('\u0000').append(cleanHtml(links).lowercase())
}

// Namespace weights from EhSyringe src/plugin/suggest/index.ts.
private val NS_SCORE = mapOf(
    "o" to 10f,
    "loc" to 9f,
    "f" to 9f,
    "m" to 8.5f,
    "x" to 8f,
    "l" to 2f,
    "a" to 2.5f,
    "cos" to 2.4f,
    "g" to 2.2f,
    "p" to 3.3f,
    "c" to 2.8f,
    "r" to 1f,
    // Rows hold namespace names; keep suggesting them as "ns:" prefixes.
    "n" to 10f,
)

private val NS_ALIASES = mapOf(
    "r" to "r", "reclass" to "r",
    "l" to "l", "language" to "l", "lang" to "l",
    "loc" to "loc", "location" to "loc",
    "o" to "o", "other" to "o",
    "p" to "p", "parody" to "p", "series" to "p",
    "c" to "c", "char" to "c", "character" to "c",
    "cos" to "cos", "coser" to "cos", "cosplayer" to "cos",
    "g" to "g", "group" to "g", "creator" to "g", "circle" to "g",
    "a" to "a", "artist" to "a",
    "m" to "m", "male" to "m",
    "f" to "f", "female" to "f",
    "x" to "x", "mixed" to "x",
)

object EhTagDatabase : CoroutineScope {
    override val coroutineContext = Dispatchers.IO + Job()
    private const val NAMESPACE_PREFIX = "n"
    private const val MAX_SUGGESTIONS = 50
    private val PREFIXES = arrayOf(
        "-",
        "~",
        "tag:",
        "weak:",
    )
    private lateinit var tagGroups: Map<String, Map<String, TagEntry>>
    private val updateLock = Mutex()
    var initialized by mutableStateOf(false)

    fun getTranslation(prefix: String? = NAMESPACE_PREFIX, tag: String?): String? = tagGroups[prefix]?.get(tag)?.name?.trim()?.ifEmpty { null }

    data class Tag(val tag: String, val hint: String?, val score: Float)

    private data class ScoredTag(
        val groupPrefix: String,
        val key: String,
        val entry: TagEntry,
        val score: Double,
    )

    private fun scoreOf(key: String, entry: TagEntry, term: String, ns: Float, translate: Boolean): Double {
        var score = 0.0
        val factor = ns * (term.length + 1)
        val keyIdx = key.indexOf(term)
        if (keyIdx >= 0) {
            score += factor / key.length * if (keyIdx == 0) 2.0 else 1.0
        }
        if (translate) {
            val nameIdx = entry.hintLower.indexOf(term)
            if (nameIdx >= 0) {
                score += factor / entry.hintLower.length * if (nameIdx == 0) 2.0 else 1.0
            }
            if (entry.introSearch.isNotEmpty()) {
                val introIdx = entry.introSearch.indexOf(term)
                if (introIdx >= 0) {
                    score += factor / entry.introSearch.length * 0.5
                }
            }
        }
        return score
    }

    context(_: Context)
    fun suggestion(rawKeyword: String, expectTranslate: Boolean): List<Tag> {
        val keyword = PREFIXES.fold(rawKeyword) { kwd, pfx -> kwd.removePrefix(pfx) }
        if (!initialized || keyword.isEmpty()) return emptyList()
        val translate = expectTranslate && translatable
        val prefix = rawKeyword.dropLast(keyword.length)
        var term = Normalizer.normalize(keyword.lowercase(), Normalizer.Form.NFC)
        var groupFilter: String? = null
        val colon = term.indexOf(':')
        if (colon >= 1) {
            NS_ALIASES[term.substring(0, colon)]?.let { ns ->
                groupFilter = ns
                term = term.substring(colon + 1)
            }
        }
        if (term.startsWith("\"")) term = term.substring(1)
        val terms = buildList {
            add(term)
            if (!isAscii(term)) {
                add(toCN(term))
                addAll(toJP(term))
            }
        }.distinct()
        val filter = groupFilter
        val groups: Sequence<Pair<String, Map<String, TagEntry>>> = if (filter != null) {
            sequenceOf(filter to tagGroups[filter].orEmpty())
        } else {
            tagGroups.asSequence().map { it.key to it.value }
        }
        val matches = ArrayList<ScoredTag>()
        for ((groupPrefix, groupTags) in groups) {
            val ns = NS_SCORE[groupPrefix] ?: 1f
            for ((key, entry) in groupTags) {
                var score = 0.0
                for (t in terms) {
                    score = scoreOf(key, entry, t, ns, translate)
                    if (score > 0.0) break
                }
                if (score > 0.0) matches += ScoredTag(groupPrefix, key, entry, score)
            }
        }
        return matches.sortedByDescending { it.score }.take(MAX_SUGGESTIONS).map { match ->
            val fullTag = if (match.groupPrefix == NAMESPACE_PREFIX) {
                "$prefix${match.key}:"
            } else {
                "$prefix${match.groupPrefix}:${match.key}"
            }
            Tag(fullTag, if (translate) match.entry.hint else null, match.score.toFloat())
        }
    }

    private fun metadata(context: Context): Array<String> = context.resources.getStringArray(R.array.tag_translation_metadata)

    context(ctx: Context)
    val translatable
        get() = ctx.resources.getBoolean(R.bool.tag_translatable)

    private suspend fun fetch(url: String) = ktorClient.prepareGet(url).executeSafely {
        it.status.ensureSuccess()
        it.bodyAsUtf8Text()
    }

    fun launchUpdate() = launch {
        updateLock.withLock {
            runSuspendCatching {
                atomicallyUpdate()
            }.onFailure {
                logcat(it)
            }
        }
    }

    private suspend fun atomicallyUpdate() {
        val (sha1Name, sha1Url, dataName, dataUrl) = metadata(appCtx)
        val workdir = AppConfig.tagTranslationsDir
        val sha1File = workdir / sha1Name
        val dataFile = workdir / dataName

        if (!initialized) {
            Either.catch {
                tagGroups = dataFile.utf8().parseAs<Map<String, Map<String, TagEntry>>>()
                initialized = true

                // Perform only one automatic update (on app startup) per day
                val lastModified = Instant.fromEpochMilliseconds(dataFile.metadataOrNull()?.lastModifiedAtMillis ?: 0L)
                if (Clock.System.now() - lastModified < 1.days) return
            }.onLeft {
                logcat(it)
            }
        }

        val currentSha1 = if (initialized) {
            Either.catch { sha1File.utf8() }.getOrNull()
        } else {
            null
        }
        val newSha1 = fetch(sha1Url)
        if (newSha1 == currentSha1) return

        val rawData = fetch(dataUrl)
        // Upstream JSON schema changes must not crash the caller; keep old tagGroups.
        Either.catch {
            val entries = json.parseToJsonElement(rawData).jsonObject["data"]?.jsonArray ?: error("Missing data array")
            entries.associate { e ->
                val data = e.jsonObject
                val namespace = data["namespace"]?.jsonPrimitive?.content ?: error("Missing namespace")
                val isRows = namespace == "rows"
                val prefix = if (isRows) NAMESPACE_PREFIX else TagNamespace.from(namespace)?.prefix ?: error("Unknown namespace $namespace")
                val tags = data["data"]?.jsonObject?.mapValues { (key, value) ->
                    val obj = value.jsonObject
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: key
                    val hint = cleanTagHint(name)
                    val introSearch = if (isRows) {
                        ""
                    } else {
                        buildIntroSearch(
                            obj["intro"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            obj["links"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        )
                    }
                    TagEntry(name, hint, hint.lowercase(), introSearch)
                } ?: error("Missing tag data")
                prefix to tags
            }
        }.onLeft {
            logcat(it)
        }.map { parsed ->
            tagGroups = parsed
            initialized = true
            sha1File.write { writeString(newSha1) }
            dataFile.write { json.encodeToSink(parsed, this) }
        }
    }
}
