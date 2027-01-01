/*
 * Copyright 2016 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.hippo.ehviewer

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.StrictMode
import android.widget.Toast
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.content.res.AppCompatResources
import androidx.compose.runtime.Composer
import androidx.compose.runtime.tooling.ComposeStackTraceMode
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.coroutineScope
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.network.ConnectivityChecker
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.serviceLoaderEnabled
import coil3.util.DebugLogger
import com.ehviewer.core.database.SearchDatabase
import com.ehviewer.core.database.roomDb
import com.ehviewer.core.i18n.R as I18nR
import com.ehviewer.core.files.deleteContent
import com.ehviewer.core.ui.util.initSETConnection
import com.ehviewer.core.util.isAtLeastP
import com.ehviewer.core.util.isAtLeastS
import com.ehviewer.core.util.launchIO
import com.ehviewer.core.util.logcat
import com.ehviewer.core.util.withUIContext
import com.hippo.ehviewer.client.ArchiveBotClient
import com.hippo.ehviewer.client.ArchiveBotException
import com.hippo.ehviewer.client.DirectMode
import com.hippo.ehviewer.client.EhTagDatabase
import com.hippo.ehviewer.diagnostics.DiagnosticsRecorder
import com.hippo.ehviewer.coil.AnimatedWebPDecoder
import com.hippo.ehviewer.coil.CropBorderInterceptor
import com.hippo.ehviewer.coil.DetectBorderInterceptor
import com.hippo.ehviewer.coil.DownloadThumbInterceptor
import com.hippo.ehviewer.coil.HardwareBitmapInterceptor
import com.hippo.ehviewer.coil.MapExtraInfoInterceptor
import com.hippo.ehviewer.coil.MergeInterceptor
import com.hippo.ehviewer.coil.QrCodeInterceptor
import com.hippo.ehviewer.dailycheck.checkDawn
import com.hippo.ehviewer.download.DownloadManager
import com.hippo.ehviewer.download.DownloadService
import com.hippo.ehviewer.download.DownloadsFilterMode
import com.hippo.ehviewer.gallery.trimReaderMemory
import com.hippo.ehviewer.jni.trimArchiveCaches
import com.hippo.ehviewer.ktbuilder.diskCache
import com.hippo.ehviewer.ktbuilder.imageLoader
import com.hippo.ehviewer.ktor.Cronet
import com.hippo.ehviewer.ktor.configureClient
import com.hippo.ehviewer.ktor.configureCommon
import com.hippo.ehviewer.ktor.isCronetAvailable
import com.hippo.ehviewer.ui.keepNoMediaFileStatus
import com.hippo.ehviewer.ui.login.reconcileStoredSession
import com.hippo.ehviewer.ui.login.refreshAccountInfo
import com.hippo.ehviewer.ui.screen.detailCache
import com.hippo.ehviewer.ui.tools.dataStateFlow
import com.hippo.ehviewer.util.AppConfig
import com.hippo.ehviewer.util.CrashHandler
import com.hippo.ehviewer.util.FavouriteStatusRouter
import com.hippo.ehviewer.util.FileUtils
import com.hippo.ehviewer.util.OSUtils
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import logcat.LogPriority
import logcat.asLog
import okio.Path.Companion.toOkioPath
import splitties.init.appCtx

private val lifecycle = ProcessLifecycleOwner.get().lifecycle
private val lifecycleScope = lifecycle.coroutineScope

class EhApplication : Application(), SingletonImageLoader.Factory {
    @Volatile
    private var activeImageLoader: ImageLoader? = null

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            lifecycleScope.launch(Dispatchers.IO) {
                activeImageLoader?.memoryCache?.clear()
                trimReaderMemory()
                trimArchiveCaches()
            }
        }
    }

    override fun onCreate() = with(lifecycleScope) {
        initSETConnection()
        // Initialize Settings on first access
        launchIO {
            val mode = Settings.theme.value
            if (!isAtLeastS) {
                withUIContext {
                    AppCompatDelegate.setDefaultNightMode(mode)
                }
            }
            val diagnosticsEnabled = Settings.diagnosticsLog.value
            DiagnosticsRecorder.setEnabled(diagnosticsEnabled)
            if (diagnosticsEnabled) {
                DiagnosticsRecorder.event("Diag") {
                    "app start version=${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) commit=${BuildConfig.COMMIT_SHA} fronting=${Settings.fronting.value} diagnosticsLog=true"
                }
            }
        }
        CrashHandler.install()
        super.onCreate()
        System.loadLibrary("ehviewer")
        // Unblock the splash screen once preferences are warm, without waiting
        // for Room's labelList or any network work.
        launchIO {
            Settings.snapshot()
            initialized = true
        }
        launchIO {
            reconcileStoredSession()
            // The post-login refresh is a one-shot and swallows failures. If it
            // happened before the forum cookie was ready, avatar/displayName
            // stay empty forever (the 404 retry never fires for a null avatar).
            // Self-heal on startup whenever we are signed in but incomplete.
            if (Settings.hasSignedIn.value && (Settings.avatar.value == null || Settings.displayName.value == null)) {
                refreshAccountInfo()
            }
        }
        launchIO { autoArchiveBotCheckIn() }
        launch {
            FavouriteStatusRouter.collect { info ->
                detailCache[info.gid]?.apply {
                    favoriteSlot = info.favoriteSlot
                    favoriteName = info.favoriteName
                    favoriteNote = info.favoriteNote
                }
            }
        }
        launchIO {
            EhTagDatabase.launchUpdate()
            @Suppress("UNUSED_EXPRESSION")
            launch { EhDB }
            launch { dataStateFlow.value }
            launch { OSUtils.totalMemory }
            launch {
                if (DownloadManager.labelList.isNotEmpty() && Settings.downloadFilterMode !in Settings.snapshot()) {
                    Settings.downloadFilterMode.value = DownloadsFilterMode.CUSTOM.flag
                }
                DownloadManager.readMetadataFromLocal()
                if (DownloadManager.recoverStaleDownloads()) {
                    runCatching { DownloadService.startService(DownloadService.ACTION_ATTACH) }
                        .onFailure { logcat(it) }
                }
            }
            launch {
                FileUtils.cleanupDirectory(AppConfig.externalCrashDir)
                FileUtils.cleanupDirectory(AppConfig.externalParseErrorDir)
            }
            launch { cleanupDownload() }
            if (Settings.eventRemindersEnabled) {
                launch { checkDawn() }
            }
        }
        if (BuildConfig.DEBUG) {
            StrictMode.enableDefaults()
            Composer.setDiagnosticStackTraceMode(ComposeStackTraceMode.SourceInformation)
        } else {
            Composer.setDiagnosticStackTraceMode(ComposeStackTraceMode.Auto)
        }
    }

    private suspend fun cleanupDownload() {
        runCatching {
            keepNoMediaFileStatus()
        }.onFailure {
            logcat(it)
        }
        runCatching {
            clearTempDir()
        }.onFailure {
            logcat(it)
        }
    }

    private fun clearTempDir() {
        AppConfig.tempDir.deleteContent()
        AppConfig.externalTempDir?.deleteContent()
    }

    private suspend fun autoArchiveBotCheckIn() {
        if (!Settings.archiveBotAutoCheckIn.value || !ArchiveBotClient.isConfigured()) return
        delay(10_000L)
        if (!Settings.archiveBotAutoCheckIn.value || !ArchiveBotClient.isConfigured()) return
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault()).toString()
        if (Settings.archiveBotLastCheckIn.value == today) return
        val message = try {
            val (gained, current) = ArchiveBotClient.checkIn()
            Settings.archiveBotLastCheckIn.value = today
            if (current != null) {
                appCtx.getString(I18nR.string.archive_bot_checkin_success, gained, current)
            } else {
                appCtx.getString(I18nR.string.archive_bot_checkin_success_no_balance, gained)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ArchiveBotException) {
            if (e.code == 7) {
                Settings.archiveBotLastCheckIn.value = today
                null
            } else {
                appCtx.getString(I18nR.string.archive_bot_checkin_failed, archiveBotErrorMessage(e))
            }
        } catch (e: Throwable) {
            appCtx.getString(I18nR.string.archive_bot_checkin_failed, archiveBotErrorMessage(e))
        }
        if (message != null) {
            withUIContext {
                Toast.makeText(appCtx, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun archiveBotErrorMessage(e: Throwable): String = if (e is ArchiveBotException) {
        when (e.code) {
            1 -> appCtx.getString(I18nR.string.archive_bot_error_param)
            2 -> appCtx.getString(I18nR.string.archive_bot_error_key)
            3 -> appCtx.getString(I18nR.string.archive_bot_error_banned)
            5 -> appCtx.getString(I18nR.string.archive_bot_error_gp)
            6 -> appCtx.getString(I18nR.string.archive_bot_error_parse)
            else -> e.serverMessage ?: appCtx.getString(I18nR.string.archive_bot_error_network)
        }
    } else {
        appCtx.getString(I18nR.string.archive_bot_error_network)
    }

    override fun newImageLoader(context: Context) = context.imageLoader {
        interceptorCoroutineContext(Dispatchers.Default)
        components {
            serviceLoaderEnabled(false)
            add(
                KtorNetworkFetcherFactory(
                    httpClient = { imageKtorClient },
                    connectivityChecker = { ConnectivityChecker.ONLINE },
                ),
            )
            add(MergeInterceptor)
            add(DownloadThumbInterceptor)
            add(HardwareBitmapInterceptor)
            add(CropBorderInterceptor)
            add(DetectBorderInterceptor)
            add(QrCodeInterceptor)
            add(MapExtraInfoInterceptor)
            add(AnimatedWebPDecoder.Factory)
            if (isAtLeastP) {
                add(AnimatedImageDecoder.Factory(false))
            } else {
                add(GifDecoder.Factory())
            }
        }
        diskCache { thumbCache }
        crossfade(300)
        val drawable = AppCompatResources.getDrawable(appCtx, R.drawable.image_failed)
        if (drawable != null) error(drawable.asImage(true))
        if (BuildConfig.DEBUG) {
            logger(DebugLogger())
        } else {
            eventListener(object : EventListener() {
                override fun onError(request: ImageRequest, result: ErrorResult) {
                    logcat("ImageLoader", LogPriority.ERROR) {
                        "🚨 Failed - ${request.data}\n${result.throwable.asLog()}"
                    }
                }
            })
        }
    }.also { activeImageLoader = it }

    companion object {
        @Volatile
        var initialized = false
            private set

        val ktorClient by lazy {
            // Only STANDARD mode may use Cronet: FRONTING injects DNS and TLS
            // hooks, which Cronet/Android HttpEngine does not expose.
            val mode = if (Settings.fronting.value) DirectMode.FRONTING else DirectMode.STANDARD
            val cronet = if (mode == DirectMode.STANDARD && isCronetAvailable && Settings.enableCronet.value) {
                try {
                    HttpClient(Cronet) {
                        engine { configureClient(Settings.enableQuic.value) }
                        configureCommon()
                    }
                } catch (error: Exception) {
                    logcat(error)
                    null
                }
            } else {
                null
            }
            cronet ?: HttpClient(OkHttp) {
                engine { configureClient(mode) }
                configureCommon()
            }
        }

        val noRedirectKtorClient by lazy {
            HttpClient(ktorClient.engine) {
                configureCommon(redirect = false)
            }
        }

        /**
         * Image client sharing the configured OkHttp engine (DNS / TLS fronting /
         * interceptors) but with a generous total timeout. Connect and idle-socket
         * timeouts stay finite so a half-open / blackholed connection fails fast
         * and ImageHostInterceptor can retry ehgt.org on another IP.
         */
        val imageKtorClient by lazy {
            HttpClient(ktorClient.engine) {
                configureCommon(timeoutMillis = 60_000, connectTimeoutMillis = 6_000, socketTimeoutMillis = 15_000)
            }
        }

        val thumbCache by lazy {
            diskCache {
                directory(appCtx.cacheDir.toOkioPath() / "thumb")
                maxSizeBytes(80L * 1024 * 1024)
            }
        }

        val searchDatabase by lazy { roomDb<SearchDatabase>("search_database.db") }
    }
}
