package com.hippo.ehviewer.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import com.ehviewer.core.i18n.R
import com.ehviewer.core.util.launch
import com.ehviewer.core.util.logcat
import com.hippo.ehviewer.EhApplication.Companion.searchDatabase
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.asMutableState
import com.hippo.ehviewer.diagnostics.DiagnosticsRecorder
import com.hippo.ehviewer.ui.Screen
import com.hippo.ehviewer.ui.isAuthenticationSupported
import com.hippo.ehviewer.ui.main.NavigationIcon
import com.hippo.ehviewer.ui.tools.awaitConfirmationOrCancel
import com.hippo.ehviewer.util.AppConfig
import com.hippo.ehviewer.util.CrashHandler
import com.hippo.ehviewer.util.ReadableTime
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.delay
import moe.tarsin.launchSnackbar

@Destination<RootGraph>
@Composable
fun AnimatedVisibilityScope.PrivacyScreen(navigator: DestinationsNavigator) = Screen(navigator) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.settings_privacy)) },
                navigationIcon = { NavigationIcon() },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .verticalScroll(rememberScrollState())
                .padding(paddingValues),
        ) {
            SettingsSection(stringResource(id = R.string.settings_section_app_lock))
            val security = Settings.security.asMutableState()
            SwitchPreference(
                title = stringResource(id = R.string.settings_privacy_require_unlock),
                state = security,
                enabled = isAuthenticationSupported(),
            )
            AnimatedVisibility(visible = security.value) {
                val securityDelay = Settings.securityDelay.asMutableState()
                val summary = if (securityDelay.value == 0) {
                    stringResource(id = R.string.settings_privacy_require_unlock_delay_summary_immediately)
                } else {
                    stringResource(id = R.string.settings_privacy_require_unlock_delay_summary, securityDelay.value)
                }
                IntSliderPreference(
                    maxValue = 30,
                    title = stringResource(id = R.string.settings_privacy_require_unlock_delay),
                    summary = summary,
                    state = securityDelay,
                    enabled = isAuthenticationSupported(),
                )
            }
            SettingsSection(stringResource(id = R.string.settings_section_privacy_protection))
            SwitchPreference(
                title = stringResource(id = R.string.settings_privacy_secure),
                summary = stringResource(id = R.string.settings_privacy_secure_summary),
                state = Settings.enabledSecurity.asMutableState(),
            )
            SettingsSection(stringResource(id = R.string.settings_section_data_cleanup))
            val searchHistoryCleared = stringResource(id = R.string.search_history_cleared)
            Preference(
                title = stringResource(id = R.string.clear_search_history),
                summary = stringResource(id = R.string.clear_search_history_summary),
            ) {
                launch {
                    awaitConfirmationOrCancel(
                        confirmText = R.string.clear_all,
                        title = R.string.clear_search_history_confirm,
                    )
                    searchDatabase.searchDao().clear()
                    launchSnackbar(searchHistoryCleared)
                }
            }
            SettingsSection(stringResource(id = R.string.settings_section_debug_logs))
            val diagnosticsLogState = Settings.diagnosticsLog.asMutableState()
            val diagnosticsLogWithSync = remember(diagnosticsLogState) {
                object : MutableState<Boolean> {
                    override var value: Boolean
                        get() = diagnosticsLogState.value
                        set(newValue) {
                            diagnosticsLogState.value = newValue
                            DiagnosticsRecorder.setEnabled(newValue)
                        }

                    override fun component1(): Boolean = diagnosticsLogState.component1()

                    override fun component2(): (Boolean) -> Unit = { newValue ->
                        this.value = newValue
                    }
                }
            }
            SwitchPreference(
                title = stringResource(id = R.string.settings_advanced_debug_log),
                summary = stringResource(id = R.string.settings_advanced_debug_log_summary),
                state = diagnosticsLogWithSync,
            )
            SwitchPreference(
                title = stringResource(id = R.string.settings_advanced_save_parse_error_body),
                summary = stringResource(id = R.string.settings_advanced_save_parse_error_body_summary),
                state = Settings.saveParseErrorBody.asMutableState(),
            )
            val dumpLogError = stringResource(id = R.string.settings_advanced_dump_logcat_failed)
            val dumpLogDone = stringResource(id = R.string.settings_advanced_dump_logcat_to)
            var exportResult by remember { mutableStateOf<Boolean?>(null) }
            LauncherPreference(
                title = stringResource(id = R.string.settings_advanced_dump_logcat),
                summary = stringResource(id = R.string.settings_advanced_dump_logcat_summary),
                contract = ActivityResultContracts.CreateDocument("application/zip"),
                key = "log-" + ReadableTime.getFilenamableTime() + ".zip",
                work = { uri ->
                    exportResult = null
                    uri?.run {
                        runCatching { dumplog(this) }
                            .onSuccess { exportResult = true }
                            .onFailure {
                                exportResult = false
                                logcat(it)
                            }
                    }
                },
                onDone = {
                    val result = exportResult
                    if (result != null) {
                        launch {
                            // Wait for the progress dialog to dismiss so the snackbar
                            // is not dimmed behind it.
                            delay(100)
                            launchSnackbar(if (result) dumpLogDone else dumpLogError)
                        }
                    }
                },
            )
        }
    }
}

context(ctx: Context)
private fun dumplog(uri: Uri): Unit = with(ctx) {
    DiagnosticsRecorder.mark("EXPORT")
    DiagnosticsRecorder.flush()
    val outputStream = contentResolver.openOutputStream(uri)
        ?: throw IOException("Failed to open log output stream")
    outputStream.use { stream ->
        val entries = ArrayList<Pair<String, File>>()
        AppConfig.externalParseErrorDir?.listFiles()?.forEach { file ->
            if (file.isFile && !file.extension.equals("hprof", ignoreCase = true)) {
                entries += "parse-error/${file.name}" to file
            }
        }
        AppConfig.externalCrashDir?.listFiles()?.forEach { file ->
            if (file.isFile && !file.extension.equals("hprof", ignoreCase = true)) {
                entries += "crash/${file.name}" to file
            }
        }
        ZipOutputStream(stream).use { zipOs ->
            entries.forEach { (entryName, file) ->
                val entry = ZipEntry(entryName)
                zipOs.putNextEntry(entry)
                file.inputStream().use { it.copyTo(zipOs) }
            }
            val snapshotEntry = ZipEntry("diagnostics-info.txt")
            zipOs.putNextEntry(snapshotEntry)
            zipOs.write(DiagnosticsRecorder.buildSnapshot().toByteArray())
            DiagnosticsRecorder.snapshotLogFiles().forEach { (name, bytes) ->
                zipOs.putNextEntry(ZipEntry("diagnostics/$name"))
                zipOs.write(bytes)
            }
            val logcatEntry = ZipEntry("logcat-" + ReadableTime.getFilenamableTime() + ".txt")
            zipOs.putNextEntry(logcatEntry)
            CrashHandler.collectInfo(zipOs.writer())
            val process = ProcessBuilder("logcat", "-d").redirectErrorStream(true).start()
            try {
                process.inputStream.use { it.copyTo(zipOs) }
            } finally {
                runCatching { process.outputStream.close() }
                runCatching { process.errorStream.close() }
                val finished = runCatching { process.waitFor(5, TimeUnit.SECONDS) }.getOrDefault(false)
                if (!finished) process.destroyForcibly()
            }
        }
    }
}
