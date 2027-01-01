package com.hippo.ehviewer.dailycheck

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.net.toUri
import androidx.core.text.parseAsHtml
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ehviewer.core.i18n.R as I18nR
import com.ehviewer.core.util.logcat
import com.ehviewer.core.util.withIOContext
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhEngine
import java.time.Duration
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import moe.tarsin.coroutines.runSuspendCatching
import splitties.init.appCtx

private const val CHANNEL_ID = "DailyCheckNotification"
private const val DAWN_NOTIFICATION_ID = 1
private const val HV_NOTIFICATION_ID = 2
private const val MONSTER_TEXT = "You have encountered a monster!"
private val ANCHOR_REGEX = Regex("""<a\b[^>]*\bhref\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
private val AMP_ENTITY_REGEX = Regex("""&(?:amp|#38|#x26);""", RegexOption.IGNORE_CASE)

internal fun extractHvEncounterUrl(html: String): String? {
    var fallback: String? = null
    for (match in ANCHOR_REGEX.findAll(html)) {
        val rawUrl = match.groupValues[1].replace(AMP_ENTITY_REGEX, "&").trim()
        val lower = rawUrl.lowercase(Locale.ROOT)
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) continue
        val label = match.groupValues[2].replace(HTML_TAG_REGEX, "").trim()
        if (label.contains(MONSTER_TEXT, ignoreCase = true) || lower.contains("hentaiverse")) {
            return rawUrl
        }
        if (fallback == null) fallback = rawUrl
    }
    return fallback
}

class DailyCheckWork(context: Context, workerParams: WorkerParameters) : CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result = withIOContext {
        checkDawn().onFailure {
            return@withIOContext Result.retry()
        }
        Result.success()
    }
}

private fun getDailyCheckWorkRequest(): PeriodicWorkRequest {
    val now = Clock.System.now()
    val timeZone = TimeZone.currentSystemDefault()
    val whenToWork = LocalDateTime(
        now.toLocalDateTime(timeZone).date,
        LocalTime.fromSecondOfDay(Settings.requestNewsTime),
    ).toInstant(timeZone, TransitionHandler.USE_OFFSET_BEFORE)
    val initialDelay = (whenToWork - now).run { if (isNegative()) plus(1.days) else this }
    val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()
    return PeriodicWorkRequestBuilder<DailyCheckWork>(Duration.ofDays(1))
        .setConstraints(constraints)
        .setInitialDelay(initialDelay.inWholeSeconds, TimeUnit.SECONDS)
        .build()
}

private const val WORK_NAME = "DailyCheckWork"

fun updateDailyCheckWork(context: Context) {
    if (Settings.eventRemindersEnabled) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            getDailyCheckWorkRequest(),
        )
    } else {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }
}

val today: Int
    get() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toEpochDays().toInt()

fun newsTimeReached(): Boolean {
    val time = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).time
    return time.toSecondOfDay() >= Settings.requestNewsTime
}

suspend fun checkDawn() = runSuspendCatching {
    if (Settings.hasSignedIn.value && Settings.lastDawnDays != today && Settings.eventRemindersEnabled && newsTimeReached()) {
        EhEngine.getNews(true)?.let {
            Settings.lastDawnDays = today
            showEventNotifications(it)
        }
    }
}.onFailure {
    logcat(WORK_NAME, it)
}

@SuppressLint("MissingPermission")
fun showEventNotifications(html: String) {
    val showDawn = Settings.showDawnInfo.value
    val showHv = Settings.showHvInfo.value
    if (!showDawn && !showHv) return
    val text = html.parseAsHtml().toString().trim()
    if (showHv && text.contains(MONSTER_TEXT, ignoreCase = true)) {
        extractHvEncounterUrl(html)?.let { url ->
            notifyEvent(
                id = HV_NOTIFICATION_ID,
                title = appCtx.getString(I18nR.string.event_hv_title),
                text = appCtx.getString(I18nR.string.event_hv_text),
                url = url,
            )
        }
    }
    if (showDawn) {
        val dawnText = text.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.contains(MONSTER_TEXT, ignoreCase = true) }
            .joinToString("\n")
        if (dawnText.isNotBlank()) {
            val title = if (dawnText.contains("dawn of a new day", ignoreCase = true)) {
                appCtx.getString(I18nR.string.event_dawn_title)
            } else {
                appCtx.getString(I18nR.string.event_other_title)
            }
            notifyEvent(id = DAWN_NOTIFICATION_ID, title = title, text = dawnText, url = null)
        }
    }
}

@SuppressLint("MissingPermission")
private fun notifyEvent(id: Int, title: String, text: String, url: String?) {
    val notificationManager = NotificationManagerCompat.from(appCtx)
    val chan = NotificationChannelCompat
        .Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
        .setName(appCtx.getString(I18nR.string.event_notification_channel))
        .build()
    notificationManager.createNotificationChannel(chan)
    val builder = NotificationCompat.Builder(appCtx, CHANNEL_ID)
        .setAutoCancel(true)
        .setSmallIcon(R.drawable.ic_launcher_monochrome)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
    if (url != null) {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        val pi = PendingIntentCompat.getActivity(appCtx, id, intent, PendingIntent.FLAG_UPDATE_CURRENT, false)
        builder.setContentIntent(pi)
    }
    runCatching {
        notificationManager.notify(id, builder.build())
    }.onFailure {
        logcat(WORK_NAME, it)
    }
}
