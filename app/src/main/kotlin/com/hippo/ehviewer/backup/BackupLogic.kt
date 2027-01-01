package com.hippo.ehviewer.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val BACKUP_FORMAT = "ehviewer-backup"
internal const val BACKUP_VERSION = 1
internal const val MANIFEST_ENTRY = "manifest.json"
internal const val DATABASE_ENTRY = "data.db"
internal const val SETTINGS_ENTRY = "settings.json"
internal const val SEARCH_HISTORY_ENTRY = "search_history.json"
internal const val ARCHIVE_BOT_ENTRY = "archive_bot.json"
internal const val COMMENTED_GIDS_ENTRY = "commented_gids.json"
internal val ENTRY_NAMES = setOf(
    MANIFEST_ENTRY,
    DATABASE_ENTRY,
    SETTINGS_ENTRY,
    SEARCH_HISTORY_ENTRY,
    ARCHIVE_BOT_ENTRY,
    COMMENTED_GIDS_ENTRY,
)

internal val backupJson = Json {
    prettyPrint = true
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/** Keys that must stay tied to the current device/session and are never restored from settings.json. */
internal val excludedSettingKeys = setOf(
    "has_signed_in",
    "need_sign_in",
    "display_name",
    "avatar",
    "local_library_uri",
    "image_scheme",
    "image_authority",
    "image_path",
    "image_query",
    "image_fragment",
    "archive_passwds",
    "diagnostics_log",
    "save_parse_error_body",
    "last_update_time",
    "clipboard_text_hash_code",
    "app_link_verify_tip",
)

internal fun isBackupSetting(key: String) = key !in excludedSettingKeys && !key.startsWith("archive_bot_")

@Serializable
internal data class BackupManifest(
    val format: String,
    val version: Int,
    val appVersion: String,
    val createdAt: Long,
    val categories: List<String> = emptyList(),
)

internal fun parseManifest(text: String?): BackupManifest {
    val manifestText = text ?: throw IllegalArgumentException("Missing backup manifest")
    val manifest = backupJson.decodeFromString(BackupManifest.serializer(), manifestText)
    require(manifest.format == BACKUP_FORMAT && manifest.version == BACKUP_VERSION) {
        "Unsupported backup format"
    }
    return manifest
}

@Serializable
internal data class SettingsBackup(
    val booleans: Map<String, Boolean> = emptyMap(),
    val ints: Map<String, Int> = emptyMap(),
    val longs: Map<String, Long> = emptyMap(),
    val floats: Map<String, Float> = emptyMap(),
    val doubles: Map<String, Double> = emptyMap(),
    val strings: Map<String, String> = emptyMap(),
    val stringSets: Map<String, List<String>> = emptyMap(),
) {
    fun toRaw(): Map<String, Any> = buildMap {
        putAll(booleans)
        putAll(ints)
        putAll(longs)
        putAll(floats)
        putAll(doubles)
        putAll(strings)
        stringSets.forEach { (key, values) -> put(key, values.toSet()) }
    }

    companion object {
        /** Splits raw DataStore preferences into typed buckets, dropping device/session-bound keys. */
        fun fromRaw(raw: Map<String, Any>): SettingsBackup {
            val booleans = mutableMapOf<String, Boolean>()
            val ints = mutableMapOf<String, Int>()
            val longs = mutableMapOf<String, Long>()
            val floats = mutableMapOf<String, Float>()
            val doubles = mutableMapOf<String, Double>()
            val strings = mutableMapOf<String, String>()
            val stringSets = mutableMapOf<String, List<String>>()
            raw.forEach { (key, value) ->
                if (!isBackupSetting(key)) return@forEach
                when (value) {
                    is Boolean -> booleans[key] = value
                    is Int -> ints[key] = value
                    is Long -> longs[key] = value
                    is Float -> floats[key] = value
                    is Double -> doubles[key] = value
                    is String -> strings[key] = value
                    is Set<*> -> if (value.all { it is String }) {
                        @Suppress("UNCHECKED_CAST")
                        stringSets[key] = (value as Set<String>).toList()
                    }
                }
            }
            return SettingsBackup(booleans, ints, longs, floats, doubles, strings, stringSets)
        }
    }
}

@Serializable
internal data class ArchiveBotBackup(
    val address: String = "https://ehbot-api.ntr.you",
    val apiKey: String = "",
    val autoCheckIn: Boolean = false,
    val lastCheckIn: String = "",
)

@Serializable
internal data class SearchHistoryEntry(
    val query: String,
    val date: Long,
)

@Serializable
internal data class SearchHistoryBackup(
    val entries: List<SearchHistoryEntry> = emptyList(),
)

@Serializable
internal data class CommentedGidsBackup(
    val gids: List<Long> = emptyList(),
)

/**
 * Returns the entries from [entries] that should be inserted into search history
 * when [existing] already holds the current queries. Queries are trimmed, blanks
 * are skipped and duplicates inside the backup are collapsed while keeping the
 * first (newest) occurrence.
 */
internal fun mergeSearchHistory(
    existing: Set<String>,
    entries: List<SearchHistoryEntry>,
): List<SearchHistoryEntry> {
    val seen = existing.toMutableSet()
    val result = mutableListOf<SearchHistoryEntry>()
    for (entry in entries) {
        val query = entry.query.trim()
        if (query.isEmpty() || !seen.add(query)) continue
        result += entry.copy(query = query)
    }
    return result
}
