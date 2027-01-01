package com.hippo.ehviewer.local

import com.ehviewer.core.model.BaseGalleryInfo
import com.ehviewer.core.model.GalleryDetail
import com.ehviewer.core.model.GalleryInfo
import com.ehviewer.core.model.PowerStatus
import com.ehviewer.core.model.TagNamespace
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.EhUtils
import com.hippo.ehviewer.client.data.ListUrlBuilder
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.tarsin.coroutines.runSuspendCatching

internal object LocalOnlineMatcher {
    private val GALLERY_URL_REGEX = Regex("""/g/(\d+)/([0-9a-fA-F]+)""")
    private val GALLERY_SHORT_REGEX = Regex("""(?<![0-9a-fA-F])(\d{4,})\s*/\s*([0-9a-fA-F]{8,16})(?![0-9a-fA-F])""")
    private val SQUARE_BRACKETS = Regex("""\[[^\]]*\]""")
    private val ROUND_BRACKETS = Regex("""\(([^)]*)\)""")
    private val RJ_CODE = Regex("""(?i)\bRJ\d{5,8}\b""")
    private val NOISE_REGEX = Regex(
        """(?i)(?<![A-Za-z])(digital|dl\s*site|dl版|uncensored|decensored|high\s*res|highres|full\s*color|complete\s*edition|chinese|english|japanese|spanish|korean|translated|translation|scanlation|web\s*dl)(?![A-Za-z])""" +
            """|中国翻訳|中国語翻訳|英語翻訳|日文翻訳|中文|中國語|中国語|汉化|漢化|英訳|無修正|无修正|無碼|无码|フルカラー|デジタル版?|DL版""",
    )
    private val NOISE_PAREN = Regex(
        """(?i).*(?:c\d{2,3}|comic\s*1|コミケ|例大祭|秋季例大祭|冬季コミケ|夏季コミケ|\d{4}|\d+\s*p|digital|dl版|chinese|english|japanese|漢化|汉化|中文|英訳|rj\d{5,8}).*""",
    )
    private val PAGE_COUNT_REGEX = Regex("""(?i)(?<![A-Za-z0-9])\d{2,4}\s*(?:pages?|p)(?![A-Za-z])""")
    private val EVENT_CODE_REGEX = Regex("""(?<![A-Za-z0-9])C\d{2,3}(?![A-Za-z0-9])""")
    private val WHITESPACE = Regex("""\s+""")

    fun parseGalleryRef(text: String?): Pair<Long, String>? {
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return null
        val match = GALLERY_URL_REGEX.find(value) ?: GALLERY_SHORT_REGEX.find(value) ?: return null
        val gid = match.groupValues.getOrNull(1)?.toLongOrNull() ?: return null
        val token = match.groupValues.getOrNull(2)?.lowercase(Locale.ROOT).orEmpty()
        return if (gid > 0 && token.isNotEmpty()) gid to token else null
    }

    fun cleanQuery(rawTitle: String): String {
        val stem = stripExtension(rawTitle).replace('_', ' ')
        val rj = RJ_CODE.find(stem)?.value?.uppercase(Locale.ROOT)
        var s = stem.replace(SQUARE_BRACKETS, " ")
        s = ROUND_BRACKETS.replace(s) { match ->
            val inner = match.groupValues[1]
            if (NOISE_PAREN.matches(inner)) " " else " $inner "
        }
        s = s.replace(NOISE_REGEX, " ").replace(PAGE_COUNT_REGEX, " ").replace(EVENT_CODE_REGEX, " ")
        s = s.replace(Regex("""[\[\](){}]"""), " ").replace(WHITESPACE, " ").trim()
        if (rj != null && !s.uppercase(Locale.ROOT).contains(rj)) {
            s = "$rj $s".trim()
        }
        val budget = 120
        if (s.length <= budget) return s
        val out = StringBuilder()
        for (token in s.split(' ')) {
            if (token.isBlank()) continue
            if (out.isEmpty()) {
                out.append(token.take(budget))
            } else if (out.length + 1 + token.length <= budget) {
                out.append(' ').append(token)
            } else {
                break
            }
        }
        return out.toString().trim()
    }

    private fun stripExtension(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    private fun extractArtistHint(stem: String): String? {
        val bracket = Regex("""\[([^\]]+)\]""").find(stem)?.groupValues?.get(1) ?: return null
        val head = bracket.substringBefore('(').trim()
        return head.takeIf { it.isNotEmpty() && !it.contains('：') }
    }

    private fun normalizeForCompare(value: String): String =
        value.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private fun similarity(a: String, b: String): Double {
        val na = normalizeForCompare(a)
        val nb = normalizeForCompare(b)
        if (na.isEmpty() || nb.isEmpty()) return 0.0
        if (na == nb) return 1.0
        if (na.length < 2 || nb.length < 2) return 0.0
        val gramsA = na.windowed(2).groupingBy { it }.eachCount()
        val gramsB = nb.windowed(2).groupingBy { it }.eachCount()
        var overlap = 0
        for ((gram, count) in gramsA) overlap += minOf(count, gramsB[gram] ?: 0)
        val dice = 2.0 * overlap / ((na.length - 1) + (nb.length - 1))
        val (shorter, longer) = if (na.length <= nb.length) na to nb else nb to na
        val contained = if (shorter.length >= 4 && longer.contains(shorter)) {
            (shorter.length.toDouble() / longer.length) * 1.02
        } else {
            0.0
        }
        return maxOf(dice, contained).coerceAtMost(1.0)
    }

    private fun candidateLanguage(candidate: BaseGalleryInfo): String? {
        candidate.simpleLanguage?.takeIf { it.isNotBlank() }?.let { return it }
        val tags = candidate.simpleTags ?: return null
        for (tag in tags) {
            val idx = GalleryInfo.S_LANG_TAGS.indexOf(tag)
            if (idx >= 0) return GalleryInfo.S_LANGS[idx]
        }
        return null
    }

    private fun expectedLanguage(item: LocalGallery, stem: String): String? {
        val lower = stem.lowercase(Locale.ROOT)
        return when {
            "chinese" in lower || "中文" in lower || "汉化" in lower || "漢化" in lower || "中国語" in lower -> "ZH"
            "english" in lower || "英訳" in lower -> "EN"
            "spanish" in lower -> "ES"
            "korean" in lower -> "KO"
            else -> item.language?.uppercase(Locale.ROOT)?.takeIf { it in GalleryInfo.S_LANGS }
        }
    }

    private fun candidateArtistTags(candidate: BaseGalleryInfo): List<String> =
        candidate.simpleTags.orEmpty().filter { tag ->
            tag.startsWith("artist:") || tag.startsWith("group:") || tag.startsWith("a:") || tag.startsWith("g:")
        }.map { tag -> normalizeForCompare(tag.substringAfter(':')) }.filter { it.isNotEmpty() }

    private data class Scored(
        val candidate: BaseGalleryInfo,
        val score: Double,
        val titleSim: Double,
    )

    private fun scoreCandidates(item: LocalGallery, candidates: List<BaseGalleryInfo>): List<Scored> {
        val stem = stripExtension(item.relPath.substringAfterLast('/'))
        val cleanedStem = cleanQuery(stem)
        val coreTitle = cleanQuery(stem.substringBefore('(').substringBefore('['))
        val localTitles = listOf(item.title, stem, cleanedStem, coreTitle, item.alternateTitle)
            .filterNotNull().filter { it.isNotBlank() }.distinct()
        val artistHint = extractArtistHint(stem)?.let { normalizeForCompare(it) }.orEmpty()
        val expectedLang = expectedLanguage(item, stem)
        return candidates.distinctBy { it.gid }.map { candidate ->
            val candTitles = listOfNotNull(candidate.title, candidate.titleJpn).filter { it.isNotBlank() }
            val titleSim = if (candTitles.isEmpty()) 0.0 else {
                localTitles.maxOf { local -> candTitles.maxOf { online -> similarity(local, online) } }
            }
            var score = titleSim * 0.68
            if (item.pages > 0 && candidate.pages > 0) {
                val diff = abs(item.pages - candidate.pages).toDouble() / maxOf(item.pages, candidate.pages)
                score += when {
                    diff == 0.0 -> 0.18
                    diff <= 0.03 -> 0.10
                    diff > 0.25 -> -0.15
                    else -> 0.0
                }
            }
            if (artistHint.isNotEmpty()) {
                val candArtists = candidateArtistTags(candidate)
                val artistMatch = candArtists.any { tag ->
                    tag == artistHint || (artistHint.length >= 3 && tag.contains(artistHint)) ||
                        (tag.length >= 3 && artistHint.contains(tag))
                }
                score += if (artistMatch) 0.10 else -0.05
            }
            val candLang = candidateLanguage(candidate)
            if (expectedLang != null && candLang != null) {
                score += if (expectedLang == candLang) 0.08 else -0.08
            }
            Scored(candidate, score, titleSim)
        }.sortedByDescending { it.score }
    }

    suspend fun searchOnline(query: String): List<BaseGalleryInfo> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()
        val url = ListUrlBuilder(
            mode = ListUrlBuilder.MODE_NORMAL,
            category = EhUtils.ALL_CATEGORY,
            keyword = trimmed,
        ).build()
        EhEngine.getGalleryList(url).galleryInfoList.distinctBy { it.gid }
    }

    suspend fun findOnlineDetail(item: LocalGallery): GalleryDetail? = withContext(Dispatchers.IO) {
        val stem = stripExtension(item.relPath.substringAfterLast('/'))
        val queries = listOfNotNull(
            item.title.takeIf { it.isNotBlank() && it != stem }?.let { cleanQuery(it) }?.takeIf { it.isNotEmpty() },
            cleanQuery(stem).takeIf { it.isNotEmpty() },
        ).distinct().take(2)
        for (query in queries) {
            val candidates = runSuspendCatching { searchOnline(query) }.getOrDefault(emptyList())
            if (candidates.isEmpty()) {
                logcat("LocalMatch") { "auto query=$query -> no candidates" }
                continue
            }
            val scored = scoreCandidates(item, candidates)
            val best = scored.firstOrNull() ?: continue
            val second = scored.getOrNull(1)
            val confident = best.score >= 0.72 && best.titleSim >= 0.58 &&
                (second == null || best.score - second.score >= 0.12 || best.titleSim >= 0.95)
            logcat("LocalMatch") {
                "auto query=$query candidates=${candidates.size} best=${"%.3f".format(Locale.ROOT, best.score)} " +
                    "titleSim=${"%.3f".format(Locale.ROOT, best.titleSim)} gap=${"%.3f".format(Locale.ROOT, best.score - (second?.score ?: 0.0))} confident=$confident"
            }
            if (confident) {
                val detail = runSuspendCatching {
                    EhEngine.getGalleryDetail(EhUrl.getGalleryDetailUrl(best.candidate.gid, best.candidate.token))
                }.getOrNull()
                if (detail != null) return@withContext detail
                logcat("LocalMatch") { "auto detail fetch failed for gid=${best.candidate.gid}" }
            }
        }
        null
    }

    suspend fun fetchDetail(gid: Long, token: String): GalleryDetail? = withContext(Dispatchers.IO) {
        runSuspendCatching {
            EhEngine.getGalleryDetail(EhUrl.getGalleryDetailUrl(gid, token))
        }.getOrNull()
    }

    fun applyDetail(item: LocalGallery, detail: GalleryDetail, overwriteAll: Boolean): LocalGallery {
        val gid = detail.gid.takeIf { it > 0 } ?: item.gid
        val token = detail.token.ifBlank { item.token }
        if (gid <= 0 || token.isBlank()) return item
        val webUrl = EhUrl.getGalleryDetailUrl(gid, token)

        val artists = mutableListOf<String>()
        val groups = mutableListOf<String>()
        val tags = mutableListOf<String>()
        detail.tagGroups.forEach { group ->
            val ns = group.namespace
            val values = group.tags.filter { (text, power, _) -> power != PowerStatus.Weak && text != "original" }.map { it.text }
            when (ns) {
                TagNamespace.Artist, TagNamespace.Cosplayer -> artists.addAll(values)
                TagNamespace.Group -> groups.addAll(values)
                TagNamespace.Female, TagNamespace.Male, TagNamespace.Mixed -> {
                    val prefix = ns.prefix
                    values.forEach { value -> tags.add(if (prefix != null) "$prefix:$value" else value) }
                }
                TagNamespace.Language, TagNamespace.Reclass, TagNamespace.Temp -> Unit
                else -> tags.addAll(values)
            }
        }
        val newAuthors = (artists + groups).distinct().ifEmpty {
            detail.uploader?.trim()?.takeIf { it.isNotEmpty() }?.let { listOf(it) }.orEmpty()
        }
        val newTags = tags.distinct()
        val newLanguage = detail.simpleLanguage?.takeIf { it.isNotBlank() }
        val newRating = if (detail.rating > 0f) "%.1f".format(Locale.ROOT, detail.rating) else null
        val onlineTitle = detail.title?.takeIf { it.isNotBlank() }
        val onlineJpn = detail.titleJpn?.takeIf { it.isNotBlank() }
        val sameGallery = item.gid == gid && item.token == token

        val title: String
        val alternateTitle: String?
        val authors: List<String>
        val finalTags: List<String>
        val language: String?
        val rating: String?

        if (overwriteAll) {
            title = onlineTitle ?: item.title
            alternateTitle = onlineJpn ?: if (sameGallery) item.alternateTitle else null
            authors = newAuthors.ifEmpty { if (sameGallery) item.authors else emptyList() }
            finalTags = newTags.ifEmpty { if (sameGallery) item.tags else emptyList() }
            language = newLanguage ?: item.language
            rating = newRating ?: if (sameGallery) item.rating else null
        } else {
            val fallbackTitle = stripExtension(item.relPath.substringAfterLast('/'))
            val isFallbackTitle = item.title == fallbackTitle || item.title == cleanQuery(fallbackTitle)
            title = if (isFallbackTitle && onlineTitle != null) onlineTitle else item.title
            alternateTitle = item.alternateTitle ?: onlineJpn
            authors = item.authors.ifEmpty { newAuthors }
            finalTags = item.tags.ifEmpty { newTags }
            language = item.language ?: newLanguage
            rating = item.rating ?: newRating
        }

        return item.copy(
            title = title,
            alternateTitle = alternateTitle,
            authors = authors,
            tags = finalTags,
            language = language,
            rating = rating,
            webUrl = webUrl,
            gid = gid,
            token = token,
            matchedOnline = true,
            matchTried = true,
            unlinked = false,
        )
    }
}
