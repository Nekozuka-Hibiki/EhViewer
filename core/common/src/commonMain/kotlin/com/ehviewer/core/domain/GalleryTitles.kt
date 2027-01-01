package com.ehviewer.core.domain

/** Preserve the selected title, falling back only when it is null or empty. */
fun selectGalleryTitle(title: String?, japaneseTitle: String?, preferJapanese: Boolean): String {
    val preferred = if (preferJapanese) japaneseTitle else title
    val fallback = if (preferJapanese) title else japaneseTitle
    return (if (preferred.isNullOrEmpty()) fallback else preferred).orEmpty()
}

// Remove (XXX), [XXX], {XXX} bracket noise anywhere in the title.
private val TITLE_BRACKETS = Regex("""\([^)]*\)|\[[^]]*]|\{[^}]*\}""")

// Remove a leading or trailing ~XXX~ decoration.
private val TITLE_TILDE = Regex("""^\s*(?:~[^~]*~\s*)+|(?:\s*~[^~]*~)+\s*$""")

// Remove a trailing chapter marker such as "ch. 1-23".
private val TITLE_TRAILING_CHAPTER = Regex("""(?:\s+ch\.[\s\d-]+)?\s*$""", RegexOption.IGNORE_CASE)

private val MULTI_SPACE = Regex("""\s+""")

/** Strip bracket noise, chapter markers and the "romaji | english" tail for title searching. */
fun cleanSearchTitle(fullTitle: String?): String? {
    val source = fullTitle ?: return null
    val withoutBrackets = TITLE_TILDE.replace(TITLE_BRACKETS.replace(source, " "), "")
    val withoutChapter = TITLE_TRAILING_CHAPTER.replaceFirst(withoutBrackets, "")
    val primary = withoutChapter.substringBeforeLast('|')
    return primary.replace('"', ' ').replace(MULTI_SPACE, " ").trim().ifEmpty { null }
}

/**
 * Keyword for a `title:"..."` search. E-Hentai ignores ASCII alphanumeric terms shorter
 * than 3 characters (East Asian single characters are exempt), so short pure-ASCII
 * titles return null and let callers fall back to another search.
 */
fun extractSimilarTitleKeyword(fullTitle: String?): String? {
    val title = cleanSearchTitle(fullTitle) ?: return null
    if (title.all { it.code < 0x80 } && title.count { it.isLetterOrDigit() } < 3) return null
    return title
}
