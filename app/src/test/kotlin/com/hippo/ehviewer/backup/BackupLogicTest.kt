package com.hippo.ehviewer.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupLogicTest {
    @Test
    fun excludesDeviceSessionAndArchiveBotKeys() {
        val excluded = listOf(
            "has_signed_in",
            "need_sign_in",
            "display_name",
            "avatar",
            "local_library_uri",
            "image_scheme",
            "archive_passwds",
            "diagnostics_log",
            "save_parse_error_body",
            "last_update_time",
            "clipboard_text_hash_code",
            "app_link_verify_tip",
            "archive_bot_address",
            "archive_bot_api_key",
            "archive_bot_auto_check_in",
        )
        excluded.forEach { key ->
            assertFalse("$key must not be backed up", isBackupSetting(key))
        }
        listOf("theme", "read_cache_size", "fronting", "gallery_site", "local_library_sort").forEach { key ->
            assertTrue("$key should be backed up", isBackupSetting(key))
        }
    }

    @Test
    fun fromRawDropsSensitiveKeysAndKeepsTypes() {
        val backup = SettingsBackup.fromRaw(
            mapOf(
                "theme" to "dark",
                "fronting" to true,
                "read_cache_size" to 5120,
                "last_update_time" to 123L,
                "font_scale" to 1.25f,
                "translation" to 0.5,
                "labels" to setOf("a", "b"),
                "has_signed_in" to true,
                "local_library_uri" to "content://library",
                "archive_bot_api_key" to "secret",
                "archive_passwds" to setOf("pw"),
            ),
        )
        assertEquals(mapOf("theme" to "dark"), backup.strings)
        assertEquals(mapOf("fronting" to true), backup.booleans)
        assertEquals(mapOf("read_cache_size" to 5120), backup.ints)
        assertTrue(backup.longs.isEmpty())
        assertEquals(mapOf("font_scale" to 1.25f), backup.floats)
        assertEquals(mapOf("translation" to 0.5), backup.doubles)
        assertEquals(mapOf("labels" to listOf("a", "b")), backup.stringSets)
    }

    @Test
    fun toRawRestoresTypedValues() {
        val backup = SettingsBackup(
            booleans = mapOf("fronting" to true),
            ints = mapOf("read_cache_size" to 5120),
            longs = mapOf("last_update_time" to 99L),
            floats = mapOf("font_scale" to 1.5f),
            doubles = mapOf("translation" to 0.25),
            strings = mapOf("theme" to "light"),
            stringSets = mapOf("labels" to listOf("x", "y")),
        )
        val raw = backup.toRaw()
        assertEquals(true, raw["fronting"])
        assertEquals(5120, raw["read_cache_size"])
        assertEquals(99L, raw["last_update_time"])
        assertEquals(1.5f, raw["font_scale"])
        assertEquals(0.25, raw["translation"])
        assertEquals("light", raw["theme"])
        assertEquals(setOf("x", "y"), raw["labels"])
    }

    @Test
    fun settingsBackupRoundTripsThroughJson() {
        val backup = SettingsBackup.fromRaw(
            mapOf(
                "fronting" to true,
                "read_cache_size" to 5120,
                "theme" to "light",
                "labels" to setOf("a", "b"),
                "has_signed_in" to true,
            ),
        )
        val text = backupJson.encodeToString(SettingsBackup.serializer(), backup)
        val decoded = backupJson.decodeFromString(SettingsBackup.serializer(), text)
        assertEquals(backup, decoded)
        assertFalse(decoded.toRaw().containsKey("has_signed_in"))
    }

    @Test
    fun manifestRoundTripAndValidation() {
        val manifest = BackupManifest(
            format = BACKUP_FORMAT,
            version = BACKUP_VERSION,
            appVersion = "1.0.0",
            createdAt = 42L,
            categories = listOf("DOWNLOADS", "SETTINGS"),
        )
        val text = backupJson.encodeToString(BackupManifest.serializer(), manifest)
        assertEquals(manifest, parseManifest(text))
    }

    @Test(expected = IllegalArgumentException::class)
    fun missingManifestIsRejected() {
        parseManifest(null)
    }

    @Test(expected = IllegalArgumentException::class)
    fun unsupportedFormatIsRejected() {
        parseManifest("""{"format":"other","version":1,"appVersion":"1","createdAt":1}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun unsupportedVersionIsRejected() {
        parseManifest("""{"format":"ehviewer-backup","version":99,"appVersion":"1","createdAt":1}""")
    }

    @Test
    fun mergeSearchHistoryTrimsSkipsBlanksAndDedupes() {
        val merged = mergeSearchHistory(
            existing = setOf("existing"),
            entries = listOf(
                SearchHistoryEntry("  existing ", 1),
                SearchHistoryEntry("   ", 2),
                SearchHistoryEntry("", 3),
                SearchHistoryEntry(" new query ", 4),
                SearchHistoryEntry("new query", 5),
                SearchHistoryEntry("another", 6),
            ),
        )
        assertEquals(
            listOf(
                SearchHistoryEntry("new query", 4),
                SearchHistoryEntry("another", 6),
            ),
            merged,
        )
    }

    @Test
    fun commentedGidsBackupRoundTripsThroughJson() {
        val data = CommentedGidsBackup(gids = listOf(123456L, 789012L))
        val text = backupJson.encodeToString(CommentedGidsBackup.serializer(), data)
        assertEquals(data, backupJson.decodeFromString(CommentedGidsBackup.serializer(), text))
        assertEquals(CommentedGidsBackup(), backupJson.decodeFromString(CommentedGidsBackup.serializer(), "{}"))
    }
}
