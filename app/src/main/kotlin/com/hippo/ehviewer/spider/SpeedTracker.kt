package com.hippo.ehviewer.spider

import androidx.collection.MutableObjectIntMap
import androidx.collection.mutableObjectIntMapOf
import arrow.fx.coroutines.fixedRate
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.executeSafely
import com.hippo.ehviewer.ktor.reset
import com.hippo.ehviewer.util.LowSpeedException
import com.hippo.ehviewer.util.ensureSuccess
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.onDownload
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.HttpStatement
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException

class SpeedTracker(val window: Duration = 1.seconds) {
    private val mutex = Mutex()
    private val received = mutableObjectIntMapOf<Instant>()
    private var start: Instant? = null

    suspend fun reset() = mutex.withLock {
        received.clear()
        start = null
    }

    suspend fun track(bytes: Int) = Clock.System.now().let { now ->
        mutex.withLock {
            start = start ?: now
            received[now] = bytes
        }
    }

    fun speedFlow(sample: Duration = 1.seconds) = fixedRate(sample).mapNotNull {
        mutex.withLock {
            start?.let { start ->
                val now = Clock.System.now()
                val passed = now - start
                val window = passed.coerceIn(10.milliseconds, window)
                val cutoff = now - window
                received.removeIf { time, _ -> time < cutoff }
                (received.fold(0) { total, _, v -> total + v } / (window / 1.seconds)).toLong()
            }
        }
    }
}

private typealias OnTimeout = (IOException) -> Unit

suspend inline fun <R> timeoutBySpeed(
    url: String,
    crossinline request: suspend (HttpRequestBuilder.() -> Unit) -> HttpStatement,
    crossinline l: suspend (Long, Long, Int) -> Unit,
    crossinline f: suspend (HttpResponse) -> R,
    noinline t: OnTimeout = { throw it },
    watchdogTimeoutMillis: Long = 10_000,
) = coroutineScope {
    val onTimeout = AtomicReference<OnTimeout?>(t).let { { e: IOException -> it.exchange(null)?.invoke(e) } }
    val watchdog = launch {
        val timeout = watchdogTimeoutMillis.milliseconds
        delay(timeout)
        onTimeout(HttpRequestTimeoutException(url, timeout.inWholeMilliseconds))
    }
    val tracker = SpeedTracker(2.seconds)
    val reported = AtomicLong(0)
    val received = AtomicLong(0)
    val contentLength = AtomicLong(-1L)
    var lastReport = TimeSource.Monotonic.markNow()
    try {
        request {
            onDownload { done, total ->
                val delta = (done - received.getAndSet(done)).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                val totalBytes = total ?: -1L
                contentLength.set(totalBytes)
                if (done == total) tracker.reset() else tracker.track(delta)
                if (done == total || lastReport.elapsedNow() >= 100.milliseconds) {
                    l(totalBytes, done, (done - reported.getAndSet(done)).coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
                    lastReport = TimeSource.Monotonic.markNow()
                }
            }
            timeout {
                reset()
                connectTimeoutMillis = Settings.imageConnectTimeout.value.toLong()
                socketTimeoutMillis = 15_000
            }
        }.executeSafely { resp ->
            watchdog.cancel()
            resp.status.ensureSuccess()
            val speedWatchdog = launch {
                val timeoutSpeed = speedLevelToSpeed(Settings.timeoutSpeed.value) * 1024L
                if (timeoutSpeed > 0) {
                    // Start the window at the response headers: a node that
                    // sends headers and then stops sending body bytes used to
                    // slip past the speed check (no sample existed yet) and
                    // only ended at the 30s socket timeout.
                    tracker.track(0)
                    // A single slow sample is often just a bursty H@H node
                    // warming up; only give up after the speed stays low for
                    // two consecutive samples (about two seconds).
                    var slowSamples = 0
                    // A slow node that keeps delivering body bytes is allowed
                    // to finish when the rest fits this budget; failing and
                    // retrying only cycles through the same few H@H nodes.
                    val remainingBudgetSeconds = 30L
                    tracker.speedFlow().collect { speed ->
                        val body = received.get()
                        val total = contentLength.get()
                        // No body yet or stalled mid-body: keep the strict
                        // threshold check (speed 0 fails at once). Slow but
                        // progressing: judge by the estimated remaining time
                        // instead of the instantaneous 2s window, which used
                        // to kill nodes hovering just under the threshold.
                        val keepGoing = if (body > 0 && speed > 0 && total > 0) {
                            (total - body).coerceAtLeast(0) / speed <= remainingBudgetSeconds
                        } else {
                            speed >= timeoutSpeed
                        }
                        if (keepGoing) {
                            slowSamples = 0
                        } else {
                            slowSamples++
                            if (slowSamples >= 2) onTimeout(LowSpeedException(url, speed))
                        }
                    }
                }
            }
            try {
                f(resp).also {
                    val bytes = received.get()
                    val delta = (bytes - reported.getAndSet(bytes)).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
                    if (delta > 0) l(contentLength.get(), bytes, delta)
                }
            } finally {
                speedWatchdog.cancel()
            }
        }
    } finally {
        watchdog.cancel()
    }
}

const val MIN_SPEED_LEVEL = 0

fun speedLevelToSpeed(level: Int) = if (level == MIN_SPEED_LEVEL) 0 else 2f.pow(level + 1).roundToInt()

inline fun <T, R> MutableObjectIntMap<T>.fold(initial: R, operation: (acc: R, T, Int) -> R): R {
    var accumulator = initial
    forEach { key, value -> accumulator = operation(accumulator, key, value) }
    return accumulator
}
