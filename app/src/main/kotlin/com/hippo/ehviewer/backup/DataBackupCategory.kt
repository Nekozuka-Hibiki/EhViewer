package com.hippo.ehviewer.backup

import androidx.annotation.StringRes
import com.ehviewer.core.i18n.R

/** Data categories that can be selectively exported from or imported into backup archives. */
enum class DataBackupCategory(@StringRes val titleRes: Int) {
    DOWNLOADS(R.string.backup_category_downloads),
    HISTORY(R.string.backup_category_history),
    LOCAL_FAVORITES(R.string.backup_category_local_favorites),
    PROGRESS(R.string.backup_category_progress),
    QUICK_SEARCH(R.string.backup_category_quick_search),
    FILTER(R.string.backup_category_filter),
    SETTINGS(R.string.backup_category_settings),
    SEARCH_HISTORY(R.string.backup_category_search_history),
    ARCHIVE_BOT(R.string.backup_category_archive_bot),
    COMMENTED_GIDS(R.string.backup_category_commented_gids),
    ;

    val isDatabaseCategory: Boolean
        get() = this in DATABASE_CATEGORIES

    companion object {
        val DATABASE_CATEGORIES = setOf(DOWNLOADS, HISTORY, LOCAL_FAVORITES, PROGRESS, QUICK_SEARCH, FILTER)
    }
}
