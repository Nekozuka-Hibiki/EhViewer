package eu.kanade.tachiyomi.ui.reader.setting

import com.ehviewer.core.i18n.R

enum class ReaderNavPosition(val prefValue: Int, val stringRes: Int) {
    BOTTOM(0, R.string.reader_nav_bottom),
    LEFT(1, R.string.reader_nav_left),
    RIGHT(2, R.string.reader_nav_right),
    ;

    val isVertical get() = this != BOTTOM

    companion object {
        fun fromPreference(preference: Int): ReaderNavPosition = entries.find { it.prefValue == preference } ?: BOTTOM
    }
}
