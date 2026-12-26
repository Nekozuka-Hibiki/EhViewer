package com.hippo.ehviewer.diagnostics

import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.image.GLUtil
import com.hippo.ehviewer.util.AppConfig
import com.hippo.ehviewer.util.CrashHandler
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import logcat.AndroidLogcatLogger
import logcat.LogPriority
import logcat.LogcatLogger

/**
 * Persistent diagnostic recorder, enabled by default while
 * [DiagnosticsPolicy.DEFAULT_ENABLED] is true.
 *
 * Only when enabled it is registered as a [LogcatLogger] and installed, so
 * every existing `logcat(...)` call in the app (DNS/image/reader/parser/archive
 * bot errors and stack traces) is written to rotating files in
 * AppConfig.diagnosticsDir. While disabled, logcat calls return at the
 * library's `isInstalled` check, no writer thread exists and nothing touches
 * disk.
 */
object DiagnosticsRecorder : LogcatLogger {
    private const val CURRENT_FILE = "diagnostics.log"
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val appendLock = Any()
    private val executorLock = Any()

    @Volatile
    private var executor: ExecutorService? = null

    // Mirrored from Settings.diagnosticsLog; avoids a DataStore read for every
    // log line and starts disabled until EhApplication syncs the preference.
    @Volatile
    private var enabled = DiagnosticsPolicy.DEFAULT_ENABLED

    val isEnabled: Boolean
        get() = enabled

    fun setEnabled(value: Boolean) {
        if (value) {
            // `enabled` starts true when DEFAULT_ENABLED is true, so also require the
            // logcat logger to actually be installed before skipping setup.
            if (enabled && LogcatLogger.isInstalled && this in LogcatLogger.loggers) return
            if (this !in LogcatLogger.loggers) LogcatLogger.loggers += this
            if (LogcatLogger.loggers.none { it is AndroidLogcatLogger }) {
                LogcatLogger.loggers += AndroidLogcatLogger(LogPriority.VERBOSE)
            }
            if (!LogcatLogger.isInstalled) LogcatLogger.install()
            enabled = true
        } else {
            val current = synchronized(executorLock) {
                if (!enabled) return
                enabled = false
                executor.also { executor = null }
            }
            if (LogcatLogger.isInstalled) LogcatLogger.uninstall()
            current?.shutdown()
        }
    }

    override fun isLoggable(priority: LogPriority, tag: String): Boolean = enabled && DiagnosticsPolicy.allowsTag(tag)

    override fun log(priority: LogPriority, tag: String, message: String) {
        if (!enabled || !DiagnosticsPolicy.allowsTag(tag)) return
        val time = synchronized(timeFormat) { timeFormat.format(Date()) }
        val thread = Thread.currentThread().name
        val line = "$time ${priority.name.first()}/$thread $tag: $message\n"
        val current = synchronized(executorLock) {
            if (!enabled) return
            executor ?: Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "diagnostics-logger").apply { isDaemon = true }
            }.also { executor = it }
        }
        runCatching { current.execute { appendNow(line) } }
    }

    fun event(tag: String, message: () -> String) {
        if (!isLoggable(LogPriority.INFO, tag)) return
        log(LogPriority.INFO, tag, message())
    }

    /** A visible separator for grouping log lines around a test action. */
    fun mark(label: String) {
        event("Diag") { "---- MARK: $label ----" }
    }

    fun flush() {
        val current = synchronized(executorLock) { executor } ?: return
        runCatching { current.submit {}.get(2, TimeUnit.SECONDS) }
    }

    fun recordCrash(thread: Thread, throwable: Throwable) {
        if (!enabled) return
        runCatching {
            val trace = StringWriter().also { writer ->
                throwable.printStackTrace(PrintWriter(writer))
            }.toString()
            val time = synchronized(timeFormat) { timeFormat.format(Date()) }
            val line = "$time E/${thread.name} Crash: uncaught exception on ${thread.name}\n$trace\n"
            synchronized(appendLock) { appendNowLocked(line) }
            flush()
        }
    }

    fun diagnosticsFiles(): List<File> = AppConfig.diagnosticsDir.listFiles()
        ?.filter { it.isFile }
        ?.sortedBy { it.name }
        .orEmpty()

    /**
     * Copies every diagnostic file while holding [appendLock], so an export
     * never sees a half-written entry or a rotation in progress. The returned
     * snapshot is taken with the lock held and can be zipped afterwards.
     */
    fun snapshotLogFiles(): List<Pair<String, ByteArray>> = synchronized(appendLock) {
        diagnosticsFiles().mapNotNull { file ->
            runCatching { file.name to file.readBytes() }.getOrNull()
        }
    }

    fun buildSnapshot(): String = buildString {
        appendLine("======== Diagnostics snapshot ========")
        appendLine("Time=${synchronized(timeFormat) { timeFormat.format(Date()) }}")
        appendLine(CrashHandler.collectInfoText())
        appendLine("======== Runtime flags ========")
        appendLine("diagnosticsLog=${Settings.diagnosticsLog.value}")
        appendLine("saveParseErrorBody=${Settings.saveParseErrorBody.value}")
        appendLine("fronting=${Settings.fronting.value}")
        appendLine("enableCronet=${Settings.enableCronet.value}")
        appendLine("enableQuic=${Settings.enableQuic.value}")
        appendLine("desktopSite=${Settings.desktopSite.value}")
        appendLine("multiThreadDownload=${Settings.multiThreadDownload.value}")
        appendLine("preloadImage=${Settings.preloadImage.value}")
        appendLine("downloadDelay=${Settings.downloadDelay.value}")
        appendLine("imageWatchdogTimeout=${Settings.imageWatchdogTimeout.value}")
        appendLine("imageConnectTimeout=${Settings.imageConnectTimeout.value}")
        appendLine("timeoutSpeed=${Settings.timeoutSpeed.value}")
        appendLine("readerNavPosition=${Settings.readerNavPosition.value}")
        appendLine("readerNavHeight=${Settings.readerNavHeight.value}")
        appendLine("hardwareBitmapThreshold=${Settings.hardwareBitmapThreshold.value}")
        appendLine("deviceTextureLimit=${GLUtil.deviceTextureLimit} safeHardwareEdge=${GLUtil.safeHardwareEdge}")
        appendLine("previewAutoComplete=${Settings.previewAutoComplete.value}")
        appendLine("showJpnTitle=${Settings.showJpnTitle.value}")
        appendLine("listThumbSize=${Settings.listThumbSize.value}")
        appendLine("localLibraryGroupView=${Settings.localLibraryGroupView.value}")
        appendLine("localLibraryAutoMatch=${Settings.localLibraryAutoMatch.value}")
        appendLine("autoPageTurningInterval=${Settings.autoPageTurningInterval.value}")
        appendLine("longPressToZoom=${Settings.longPressToZoom.value}")
        appendLine("archiveBotKey=${if (Settings.archiveBotApiKey.value.isBlank()) "<unset>" else "<set>"}")
        appendLine("======== Diagnostics files ========")
        diagnosticsFiles().forEach { appendLine("${it.name} size=${it.length()}") }
        if (DiagnosticsPolicy.COLLECT_SENSITIVE) {
            appendLine()
            append(DiagnosticsSensitive.snapshot())
        }
    }

    private fun appendNow(line: String) {
        synchronized(appendLock) { appendNowLocked(line) }
    }

    private fun appendNowLocked(line: String) {
        val entry = DiagnosticsPolicy.truncateLogEntry(line)
        val dir = AppConfig.diagnosticsDir
        val current = File(dir, CURRENT_FILE)
        val incoming = entry.toByteArray().size
        if (current.exists() && current.length() + incoming > DiagnosticsPolicy.MAX_LOG_BYTES) {
            rotate(dir)
        }
        current.appendText(entry)
    }

    private fun rotate(dir: File) {
        for (index in DiagnosticsPolicy.MAX_BACKUP_FILES downTo 2) {
            val dst = File(dir, "diagnostics.$index.log")
            val src = File(dir, "diagnostics.${index - 1}.log")
            if (src.exists()) {
                dst.delete()
                src.renameTo(dst)
            }
        }
        val first = File(dir, "diagnostics.1.log")
        val current = File(dir, CURRENT_FILE)
        if (first.exists()) first.delete()
        if (current.exists()) current.renameTo(first)
    }
}
