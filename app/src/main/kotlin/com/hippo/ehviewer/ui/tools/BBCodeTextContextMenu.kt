package com.hippo.ehviewer.ui.tools

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.text.input.ExpandPolicy
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.ehviewer.core.i18n.R
import com.hippo.ehviewer.util.toRangeSet
import moe.tarsin.string

val TextFieldState.annotatedString
    get() = AnnotatedString(text.toString(), textStyles.getSpanStyles(TextRange(0, text.length)))

fun TextFieldState.setAnnotatedString(annotatedString: AnnotatedString) = edit {
    replace(0, length, annotatedString.text)
    annotatedString.spanStyles.forEach { (item, start, end, _) -> addStyle(item, TextRange(start, end), ExpandPolicy.AtEnd) }
    placeCursorAtEnd()
}

inline fun List<AnnotatedString.Range<SpanStyle>>.filterMerged(singleSpan: SpanStyle, predicate: (SpanStyle) -> Boolean) = filter {
    predicate(it.item) && it.start != it.end
}.map { it.start..<it.end }.toRangeSet().map {
    AnnotatedString.Range(singleSpan, it.start, it.endInclusive + 1)
}

fun AnnotatedString.normalizeSpan(): AnnotatedString {
    if (spanStyles.isEmpty()) return this
    val spans = with(spanStyles) {
        val bold = filterMerged(SpanStyle(fontWeight = FontWeight.Bold)) { it.fontWeight == FontWeight.Bold }
        val italic = filterMerged(SpanStyle(fontStyle = FontStyle.Italic)) { it.fontStyle == FontStyle.Italic }
        val underline = filterMerged(SpanStyle(textDecoration = TextDecoration.Underline)) { it.textDecoration == TextDecoration.Underline }
        val linethrough = filterMerged(SpanStyle(textDecoration = TextDecoration.LineThrough)) { it.textDecoration == TextDecoration.LineThrough }
        listOf(bold, italic, underline, linethrough).flatten()
    }
    return AnnotatedString(text, spans)
}

// Overlapped SpanStyle is support through stack based builder
// Does BBCode allow interlaced tags? If not, split interlaced span first?
fun AnnotatedString.toBBCode() = buildString {
    val len = text.length
    fun SpanStyle.push() = when {
        fontWeight == FontWeight.Bold -> append("[b]")
        fontStyle == FontStyle.Italic -> append("[i]")
        textDecoration == TextDecoration.Underline -> append("[u]")
        textDecoration == TextDecoration.LineThrough -> append("[s]")
        else -> this@buildString
    }
    fun SpanStyle.pop() = when {
        fontWeight == FontWeight.Bold -> append("[/b]")
        fontStyle == FontStyle.Italic -> append("[/i]")
        textDecoration == TextDecoration.Underline -> append("[/u]")
        textDecoration == TextDecoration.LineThrough -> append("[/s]")
        else -> this@buildString
    }
    val validSpans = spanStyles
        .filter { it.start in 0 until len && it.end > it.start }
        .map { if (it.end > len) it.copy(end = len) else it }
    val spans = validSpans.groupBy { it.start }
    val stack = ArrayDeque<AnnotatedString.Range<SpanStyle>>()
    val reopen = mutableListOf<AnnotatedString.Range<SpanStyle>>()
    for (current in 0..len) {
        if (stack.any { it.end <= current }) {
            reopen.clear()
            while (stack.isNotEmpty() && stack.any { it.end <= current }) {
                val top = stack.removeLast()
                top.item.pop()
                if (top.end > current) reopen.add(top)
            }
            for (i in reopen.lastIndex downTo 0) {
                val span = reopen[i]
                span.item.push()
                stack.addLast(span)
            }
        }
        if (current == len) break
        spans[current]?.sortedByDescending { it.end }?.forEach {
            it.item.push()
            stack.addLast(it)
        }
        append(text[current])
    }
    while (stack.isNotEmpty()) {
        stack.removeLast().item.pop()
    }
}

context(_: Context)
fun Modifier.addBBCodeTextContextMenuItems(state: TextFieldState): Modifier = appendTextContextMenuComponents {
    if (state.selection.collapsed) return@appendTextContextMenuComponents
    BBCodeFormat.entries.forEach { item ->
        item(key = item, label = string(item.id)) {
            state.edit {
                val range = TextRange(selection.min, selection.max)
                fun restyle(decoration: TextDecoration?) {
                    getSpanStyles(range).forEach { style ->
                        val styleDecoration = style.spanStyle.textDecoration
                        if (decoration != null && (styleDecoration == null || styleDecoration == decoration)) return@forEach
                        val styleRange = style.textRange
                        when {
                            styleRange.start >= range.min && styleRange.end <= range.max -> removeStyle(style)
                            styleRange.start < range.min && styleRange.end > range.max -> {
                                style.textRange = TextRange(styleRange.start, range.min)
                                addStyle(style.spanStyle, TextRange(range.max, styleRange.end), style.expandPolicy)
                            }
                            styleRange.start < range.min -> style.textRange = TextRange(styleRange.start, range.min)
                            else -> style.textRange = TextRange(range.max, styleRange.end)
                        }
                    }
                    if (decoration != null) addStyle(SpanStyle(textDecoration = decoration), range, ExpandPolicy.AtEnd)
                }
                when (item) {
                    BBCodeFormat.Bold -> addStyle(SpanStyle(fontWeight = FontWeight.Bold), range, ExpandPolicy.AtEnd)
                    BBCodeFormat.Italic -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), range, ExpandPolicy.AtEnd)
                    BBCodeFormat.Underline -> restyle(TextDecoration.Underline)
                    BBCodeFormat.Strikethrough -> restyle(TextDecoration.LineThrough)
                    BBCodeFormat.Clear -> restyle(null)
                }
                selection = TextRange(range.max)
            }
            close()
        }
    }
}.filterTextContextMenuComponents {
    when (it.key) {
        TextContextMenuKeys.CutKey,
        TextContextMenuKeys.CopyKey,
        TextContextMenuKeys.PasteKey,
        TextContextMenuKeys.SelectAllKey,
        is BBCodeFormat,
        -> true
        else -> false
    }
}

private enum class BBCodeFormat(@StringRes val id: Int) {
    Bold(R.string.format_bold),
    Italic(R.string.format_italic),
    Underline(R.string.format_underline),
    Strikethrough(R.string.format_strikethrough),
    Clear(R.string.format_plain),
}
