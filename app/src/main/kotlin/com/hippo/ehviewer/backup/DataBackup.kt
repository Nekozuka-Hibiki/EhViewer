package com.hippo.ehviewer.backup

import android.content.Context
import android.net.Uri
import com.ehviewer.core.database.model.Search
import com.hippo.ehviewer.BuildConfig
import com.hippo.ehviewer.CommentedGids
import com.hippo.ehviewer.EhApplication.Companion.searchDatabase
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.Settings
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import okio.Path.Companion.toOkioPath

object DataBackup {
    /** Reads manifest.json only and returns the categories recorded by export. */
    fun availableCategories(context: Context, uri: Uri): Set<DataBackupCategory> {
        var manifestBytes: ByteArray? = null
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Unable to open input")
        input.use { stream ->
            ZipInputStream(BufferedInputStream(stream)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name == MANIFEST_ENTRY) {
                        manifestBytes = zip.readBytes()
                        zip.closeEntry()
                        break
                    }
                    zip.closeEntry()
                }
            }
        }
        val manifest = parseManifest(manifestBytes?.decodeToString())
        val exported = manifest.categories.toSet()
        return DataBackupCategory.entries.filterTo(mutableSetOf()) { it.name in exported }
    }

    suspend fun export(context: Context, uri: Uri, categories: Set<DataBackupCategory>) {
        val databaseCategories = categories.filterTo(mutableSetOf()) { it.isDatabaseCategory }
        val tempDb = if (databaseCategories.isNotEmpty()) {
            File.createTempFile("backup-export-", ".db", context.cacheDir).also { it.delete() }
        } else {
            null
        }
        try {
            if (tempDb != null) {
                EhDB.exportDB(tempDb.toOkioPath(), databaseCategories)
            }
            val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Unable to open output")
            output.use { out ->
                ZipOutputStream(BufferedOutputStream(out)).use { zip ->
                    fun writeText(name: String, text: String) {
                        zip.putNextEntry(ZipEntry(name))
                        zip.write(text.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                    }
                    val manifest = BackupManifest(
                        format = BACKUP_FORMAT,
                        version = BACKUP_VERSION,
                        appVersion = BuildConfig.VERSION_NAME,
                        createdAt = System.currentTimeMillis(),
                        categories = categories.map { it.name }.sorted(),
                    )
                    writeText(MANIFEST_ENTRY, backupJson.encodeToString(BackupManifest.serializer(), manifest))
                    if (tempDb != null) {
                        zip.putNextEntry(ZipEntry(DATABASE_ENTRY))
                        tempDb.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                    if (DataBackupCategory.SETTINGS in categories) {
                        writeText(SETTINGS_ENTRY, backupJson.encodeToString(SettingsBackup.serializer(), captureSettings()))
                    }
                    if (DataBackupCategory.SEARCH_HISTORY in categories) {
                        writeText(
                            SEARCH_HISTORY_ENTRY,
                            backupJson.encodeToString(SearchHistoryBackup.serializer(), captureSearchHistory()),
                        )
                    }
                    if (DataBackupCategory.ARCHIVE_BOT in categories) {
                        writeText(
                            ARCHIVE_BOT_ENTRY,
                            backupJson.encodeToString(ArchiveBotBackup.serializer(), captureArchiveBot()),
                        )
                    }
                    if (DataBackupCategory.COMMENTED_GIDS in categories) {
                        writeText(
                            COMMENTED_GIDS_ENTRY,
                            backupJson.encodeToString(CommentedGidsBackup.serializer(), CommentedGidsBackup(CommentedGids.allGids().toList())),
                        )
                    }
                }
            }
        } finally {
            if (tempDb != null) {
                tempDb.delete()
                File(tempDb.path + "-wal").delete()
                File(tempDb.path + "-shm").delete()
                File(tempDb.path + "-journal").delete()
            }
        }
    }

    suspend fun restore(context: Context, uri: Uri, categories: Set<DataBackupCategory>) {
        val databaseCategories = categories.filterTo(mutableSetOf()) { it.isDatabaseCategory }
        val entries = mutableMapOf<String, ByteArray>()
        var tempDb: File? = null
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Unable to open input")
            input.use { stream ->
                ZipInputStream(BufferedInputStream(stream)).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        if (entry.name == DATABASE_ENTRY) {
                            if (databaseCategories.isNotEmpty()) {
                                tempDb?.let { old ->
                                    old.delete()
                                    File(old.path + "-wal").delete()
                                    File(old.path + "-shm").delete()
                                    File(old.path + "-journal").delete()
                                }
                                val dbTemp = File.createTempFile("backup-import-", ".db", context.cacheDir)
                                tempDb = dbTemp
                                dbTemp.outputStream().use { zip.copyTo(it) }
                            }
                        } else if (entry.name in ENTRY_NAMES) {
                            entries[entry.name] = zip.readBytes()
                        }
                        zip.closeEntry()
                    }
                }
            }
            parseManifest(entries[MANIFEST_ENTRY]?.decodeToString())
            val settingsBackup = if (DataBackupCategory.SETTINGS in categories) {
                entries[SETTINGS_ENTRY]?.let { bytes ->
                    backupJson.decodeFromString(SettingsBackup.serializer(), bytes.decodeToString())
                }
            } else {
                null
            }
            val archiveBotBackup = if (DataBackupCategory.ARCHIVE_BOT in categories) {
                entries[ARCHIVE_BOT_ENTRY]?.let { bytes ->
                    backupJson.decodeFromString(ArchiveBotBackup.serializer(), bytes.decodeToString())
                }
            } else {
                null
            }
            val searchHistoryBackup = if (DataBackupCategory.SEARCH_HISTORY in categories) {
                entries[SEARCH_HISTORY_ENTRY]?.let { bytes ->
                    backupJson.decodeFromString(SearchHistoryBackup.serializer(), bytes.decodeToString())
                }
            } else {
                null
            }
            val commentedGidsBackup = if (DataBackupCategory.COMMENTED_GIDS in categories) {
                entries[COMMENTED_GIDS_ENTRY]?.let { bytes ->
                    backupJson.decodeFromString(CommentedGidsBackup.serializer(), bytes.decodeToString())
                }
            } else {
                null
            }
            if (tempDb != null && databaseCategories.isNotEmpty()) {
                EhDB.importDB(tempDb.toOkioPath(), databaseCategories)
            }
            settingsBackup?.let { restoreSettings(it) }
            archiveBotBackup?.let { restoreArchiveBot(it) }
            searchHistoryBackup?.let { restoreSearchHistory(it) }
            commentedGidsBackup?.let { CommentedGids.merge(it.gids) }
        } finally {
            if (tempDb != null) {
                tempDb.delete()
                File(tempDb.path + "-wal").delete()
                File(tempDb.path + "-shm").delete()
                File(tempDb.path + "-journal").delete()
            }
        }
    }

    private suspend fun captureSettings(): SettingsBackup = SettingsBackup.fromRaw(Settings.rawSnapshot())

    private suspend fun restoreSettings(data: SettingsBackup) {
        Settings.importRaw(data.toRaw()) { key, _ -> isBackupSetting(key) }
    }

    private fun captureArchiveBot() = ArchiveBotBackup(
        address = Settings.archiveBotAddress.value,
        apiKey = Settings.archiveBotApiKey.value,
        autoCheckIn = Settings.archiveBotAutoCheckIn.value,
        lastCheckIn = Settings.archiveBotLastCheckIn.value,
    )

    private suspend fun restoreArchiveBot(data: ArchiveBotBackup) {
        Settings.withMutableSnapshot {
            it[Settings.archiveBotAddress] = data.address
            it[Settings.archiveBotApiKey] = data.apiKey
            it[Settings.archiveBotAutoCheckIn] = data.autoCheckIn
            it[Settings.archiveBotLastCheckIn] = data.lastCheckIn
        }
    }

    private suspend fun captureSearchHistory() = SearchHistoryBackup(
        entries = searchDatabase.searchDao().listAll().map { SearchHistoryEntry(query = it.query, date = it.date) },
    )

    private suspend fun restoreSearchHistory(data: SearchHistoryBackup) {
        val dao = searchDatabase.searchDao()
        val existing = dao.listAll().mapTo(mutableSetOf()) { it.query }
        mergeSearchHistory(existing, data.entries).forEach { entry ->
            dao.insert(Search(date = entry.date, query = entry.query))
        }
    }
}
