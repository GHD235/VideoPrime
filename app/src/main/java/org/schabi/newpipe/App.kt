package org.schabi.newpipe

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.preference.PreferenceManager
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.imageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.util.DebugLogger
import com.jakewharton.processphoenix.ProcessPhoenix
import io.reactivex.rxjava3.exceptions.CompositeException
import io.reactivex.rxjava3.exceptions.MissingBackpressureException
import io.reactivex.rxjava3.exceptions.OnErrorNotImplementedException
import io.reactivex.rxjava3.exceptions.UndeliverableException
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import io.reactivex.rxjava3.schedulers.Schedulers
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import okhttp3.Dispatcher
import okio.Path.Companion.toOkioPath
import org.acra.ACRA.init
import org.acra.ACRA.isACRASenderServiceProcess
import org.acra.config.CoreConfigurationBuilder
import org.schabi.newpipe.error.ReCaptchaActivity
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor
import org.schabi.newpipe.ktx.hasAssignableCause
import org.schabi.newpipe.settings.NewPipeSettings
import org.schabi.newpipe.util.BridgeStateSaverInitializer
import org.schabi.newpipe.util.DeviceUtils
import org.schabi.newpipe.util.InfoCache
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.ServiceHelper
import org.schabi.newpipe.util.StateSaver
import org.schabi.newpipe.util.image.ImageStrategy
import org.schabi.newpipe.util.image.PreferredImageQuality
import org.schabi.newpipe.util.potoken.PoTokenProviderImpl
import org.schabi.newpipe.videoprime.AutoBackup
import org.schabi.newpipe.videoprime.BestThumbnail
import org.schabi.newpipe.videoprime.InstantPush
import org.schabi.newpipe.videoprime.LastExitReport
import org.schabi.newpipe.videoprime.LiveNotifications
import org.schabi.newpipe.videoprime.StartupSplash
import org.schabi.newpipe.videoprime.UpdateActivity
import org.schabi.newpipe.videoprime.UpdateChecker
import org.schabi.newpipe.videoprime.sync.SyncManager

/*
 * Copyright (C) Hans-Christoph Steiner 2016 <hans@eds.org>
 * App.kt is part of NewPipe.
 *
 * NewPipe is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * NewPipe is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with NewPipe.  If not, see <http://www.gnu.org/licenses/>.
 */
open class App :
    Application(),
    SingletonImageLoader.Factory {
    var isFirstRun = false
        private set
    var notificationsRequested = false
        private set

    fun setNotificationsRequested() {
        notificationsRequested = true
    }

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        // PulsePlay: idle background threads of RxJava end after 10 s instead of 60 (a burst of
        // work left dozens of them waiting for a minute). Only how long an idle one waits: as
        // many run at once as before. Read once, before RxJava's schedulers are first used.
        System.setProperty(RX_IO_KEEP_ALIVE_PROPERTY, RX_IO_KEEP_ALIVE_SECONDS)
        initACRA()
    }

    override fun onCreate() {
        super.onCreate()

        instance = this

        if (ProcessPhoenix.isPhoenixProcess(this)) {
            Log.i(TAG, "This is a phoenix process! Aborting initialization of App[onCreate]")
            return
        }
        // PulsePlay: the TV shows the start screen also when the app comes back to the front
        StartupSplash.watchReturns(this)

        // check if the last used preference version is set
        // to determine whether this is the first app run
        val lastUsedPrefVersion =
            PreferenceManager
                .getDefaultSharedPreferences(this)
                .getInt(getString(R.string.last_used_preferences_version), -1)
        isFirstRun = lastUsedPrefVersion == -1

        // Initialize settings first because other initializations can use its values
        NewPipeSettings.initSettings(this)

        NewPipe.init(
            getDownloader(),
            Localization.getPreferredLocalization(this),
            Localization.getPreferredContentCountry(this)
        )
        Localization.initPrettyTime(Localization.resolvePrettyTime())

        BridgeStateSaverInitializer.init(this)
        StateSaver.init(this)
        initNotificationChannels()
        // VideoPrime: instant notifications (Firebase is only set up; it is used once turned on)
        InstantPush.initialize(this)
        // PulsePlay: the phone, tablet and TV stay the same (only when this device is linked)
        SyncManager.start(this)
        // PulsePlay: on a TV what is not needed to draw the first screen waits a few seconds (its
        // weak processor is busy opening the app)
        val app = this
        val later = if (DeviceUtils.isTv(this)) TV_STARTUP_DELAY_SECONDS else 0L
        Schedulers.io().scheduleDirect({ InstantPush.syncInBackground(app) }, later, TimeUnit.SECONDS)
        // PulsePlay: a new version is also looked for when the app opens (at most every 3 hours),
        // not only by the background check, which a device without channels may never run
        Schedulers.io().scheduleDirect({ runCatching { UpdateChecker.checkIfDue(app) } }, later, TimeUnit.SECONDS)
        // if the app stopped responding last time, what it was doing
        Schedulers.io().scheduleDirect({ LastExitReport.check(app) }, later, TimeUnit.SECONDS)
        // PulsePlay: an update APK already installed does not stay in the cache
        Schedulers.io().scheduleDirect(
            { runCatching { UpdateActivity.deleteOldDownloads(app) } },
            later,
            TimeUnit.SECONDS
        )
        // PulsePlay: the weekly backup, well after the app has opened
        Schedulers.io().scheduleDirect(
            { runCatching { AutoBackup.runIfDue(app) } },
            later + BACKUP_DELAY_SECONDS,
            TimeUnit.SECONDS
        )

        // Initialize image loader
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        ImageStrategy.setPreferredImageQuality(
            PreferredImageQuality.fromPreferenceKey(
                this,
                prefs.getString(
                    getString(R.string.image_quality_key),
                    getString(R.string.image_quality_default)
                )
            )
        )

        configureRxJavaErrorHandler()

        YoutubeStreamExtractor.setPoTokenProvider(PoTokenProviderImpl)
    }

    /**
     * PulsePlay: gives memory back when Android asks for it. Leaving the app's screens, the
     * images kept in memory go down to half (coming back, the ones on screen are drawn again from
     * the disk cache, not downloaded); when memory runs low they go entirely, and in the background
     * (where the app may be closed) so do the videos, channels and lists kept in memory (they
     * are asked again when opened). What is playing is not touched.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val images = runCatching { imageLoader.memoryCache }.getOrNull()
        @Suppress("DEPRECATION") // the RUNNING_* levels still arrive before Android 14
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> {
                images?.clear()
                InfoCache.getInstance().clearCache()
            }

            // while it is in use (maybe playing): the images go, but the next songs' info stays
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                images?.clear()
                InfoCache.getInstance().trimCache()
            }

            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> {
                images?.let { it.trimToSize(it.maxSize / 2) }
                InfoCache.getInstance().trimCache()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        super.onLowMemory()
        onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
    }

    override fun newImageLoader(context: Context): ImageLoader = ImageLoader
        .Builder(this)
        .logger(if (BuildConfig.DEBUG) DebugLogger() else null)
        // PulsePlay: always full colour (ARGB_8888): NewPipe used RGB_565 on "low RAM" devices,
        // which bands gradients and dark covers. The memory goes down by other means: images are
        // decoded at the size of the view that shows them (Coil's default for views and Compose)
        // and the cache in memory is an eighth of the app's memory (Coil's default is a quarter);
        // the disk cache below stays as big as it was, so a cover thrown out of memory comes
        // back quickly
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(this, IMAGE_MEMORY_PERCENT)
                .build()
        }
        .crossfade(true)
        // PulsePlay: Coil keeps 2 % of the free space (as little as 10 MB on a TV with a full
        // memory): covers were thrown away and downloaded again on every visit. Same folder as
        // before, so what is already saved is kept.
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDir.resolve("coil3_disk_cache").toOkioPath())
                .maxSizePercent(IMAGE_DISK_PERCENT)
                .minimumMaxSizeBytes(IMAGE_DISK_MIN_BYTES)
                .maximumMaxSizeBytes(IMAGE_DISK_MAX_BYTES)
                .build()
        }
        .apply { if (BuildConfig.DEBUG) eventListenerFactory(BestThumbnail.debugTimings()) }
        // PulsePlay: a TV's processor is weak; decoding many covers at once took it from the
        // remote's focus and the menus went in jerks
        .apply { if (DeviceUtils.isTv(this@App)) decoderCoroutineContext(Dispatchers.IO.limitedParallelism(2)) }
        .components {
            // VideoPrime: covers and avatars always in their biggest size
            add(BestThumbnail.CoilInterceptor(this@App))
            // images come from few hosts (i.ytimg.com...): OkHttp lets only 5 requests per host
            // run at once and a screen full of covers waited in line
            val imageClient = DownloaderImpl.getInstance().client.newBuilder()
                .dispatcher(
                    Dispatcher().apply {
                        maxRequests = IMAGE_MAX_REQUESTS
                        maxRequestsPerHost = IMAGE_MAX_REQUESTS_PER_HOST
                    }
                )
                .build()
            add(OkHttpNetworkFetcherFactory(callFactory = imageClient))
        }.build()

    protected open fun getDownloader(): Downloader {
        val downloader = DownloaderImpl.init(null)
        setCookiesToDownloader(downloader)
        return downloader
    }

    protected fun setCookiesToDownloader(downloader: DownloaderImpl) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val key = getString(R.string.recaptcha_cookies_key)
        downloader.setCookie(ReCaptchaActivity.RECAPTCHA_COOKIES_KEY, prefs.getString(key, null))
        downloader.updateYoutubeRestrictedModeCookies(this)
    }

    private fun configureRxJavaErrorHandler() {
        // https://github.com/ReactiveX/RxJava/wiki/What's-different-in-2.0#error-handling
        RxJavaPlugins.setErrorHandler(
            object : Consumer<Throwable> {
                override fun accept(throwable: Throwable) {
                    Log.e(TAG, "RxJavaPlugins.ErrorHandler called with -> : throwable = [${throwable.javaClass.getName()}]")

                    // As UndeliverableException is a wrapper,
                    // get the cause of it to get the "real" exception
                    val actualThrowable = (throwable as? UndeliverableException)?.cause ?: throwable

                    val errors = (actualThrowable as? CompositeException)?.exceptions ?: listOf(actualThrowable)

                    for (error in errors) {
                        if (isThrowableIgnored(error)) {
                            return
                        }
                        if (isThrowableCritical(error)) {
                            reportException(error)
                            return
                        }
                    }

                    // Out-of-lifecycle exceptions should only be reported if a debug user wishes so,
                    // When exception is not reported, log it
                    if (isDisposedRxExceptionsReported()) {
                        reportException(actualThrowable)
                    } else {
                        Log.e(TAG, "RxJavaPlugin: Undeliverable Exception received: ", actualThrowable)
                    }
                }

                fun isThrowableIgnored(throwable: Throwable): Boolean {
                    // Don't crash the application over a simple network problem
                    return throwable // network api cancellation
                        .hasAssignableCause(
                            IOException::class.java,
                            SocketException::class.java, // blocking code disposed
                            InterruptedException::class.java,
                            InterruptedIOException::class.java
                        )
                }

                fun isThrowableCritical(throwable: Throwable): Boolean {
                    // Though these exceptions cannot be ignored
                    return throwable
                        .hasAssignableCause(
                            // bug in app
                            NullPointerException::class.java,
                            IllegalArgumentException::class.java,
                            OnErrorNotImplementedException::class.java,
                            MissingBackpressureException::class.java,
                            // bug in operator
                            IllegalStateException::class.java
                        )
                }

                fun reportException(throwable: Throwable) {
                    // Throw uncaught exception that will trigger the report system
                    Thread
                        .currentThread()
                        .uncaughtExceptionHandler
                        .uncaughtException(Thread.currentThread(), throwable)
                }
            }
        )
    }

    /**
     * Called in [.attachBaseContext] after calling the `super` method.
     * Should be overridden if MultiDex is enabled, since it has to be initialized before ACRA.
     */
    protected fun initACRA() {
        if (isACRASenderServiceProcess()) {
            return
        }

        val acraConfig =
            CoreConfigurationBuilder()
                .withBuildConfigClass(BuildConfig::class.java)
        init(this, acraConfig)
    }

    private fun initNotificationChannels() {
        // Keep the importance below DEFAULT to avoid making noise on every notification update for
        // the main and update channels
        val mainChannel =
            NotificationChannelCompat
                .Builder(
                    getString(R.string.notification_channel_id),
                    NotificationManagerCompat.IMPORTANCE_LOW
                ).setName(getString(R.string.notification_channel_name))
                .setDescription(getString(R.string.notification_channel_description))
                .setShowBadge(false)
                .build()
        val appUpdateChannel =
            NotificationChannelCompat
                .Builder(
                    getString(R.string.app_update_notification_channel_id),
                    NotificationManagerCompat.IMPORTANCE_LOW
                ).setName(getString(R.string.app_update_notification_channel_name))
                .setDescription(getString(R.string.app_update_notification_channel_description))
                .setShowBadge(false)
                .build()
        val hashChannel =
            NotificationChannelCompat
                .Builder(
                    getString(R.string.hash_channel_id),
                    NotificationManagerCompat.IMPORTANCE_HIGH
                ).setName(getString(R.string.hash_channel_name))
                .setDescription(getString(R.string.hash_channel_description))
                .setShowBadge(false)
                .build()
        val errorReportChannel =
            NotificationChannelCompat
                .Builder(
                    getString(R.string.error_report_channel_id),
                    NotificationManagerCompat.IMPORTANCE_LOW
                ).setName(getString(R.string.error_report_channel_name))
                .setDescription(getString(R.string.error_report_channel_description))
                .setShowBadge(false)
                .build()
        val newStreamChannel =
            NotificationChannelCompat
                .Builder(
                    getString(R.string.streams_notification_channel_id),
                    // VideoPrime: a new video pops up on the screen (the old NewPipe channel
                    // only made a sound; a channel's importance cannot be raised, so it is new)
                    NotificationManagerCompat.IMPORTANCE_HIGH
                ).setName(getString(R.string.streams_notification_channel_name))
                .setDescription(getString(R.string.streams_notification_channel_description))
                .build()

        // VideoPrime: a channel going live pops up, like the Twitch app does
        val liveChannel =
            NotificationChannelCompat
                .Builder(
                    LiveNotifications.CHANNEL_ID,
                    NotificationManagerCompat.IMPORTANCE_HIGH
                ).setName(getString(R.string.videoprime_live_channel_name))
                .setDescription(getString(R.string.videoprime_live_channel_description))
                .build()

        val channels = listOf(
            mainChannel,
            appUpdateChannel,
            hashChannel,
            errorReportChannel,
            newStreamChannel,
            liveChannel
        )

        NotificationManagerCompat.from(this).createNotificationChannelsCompat(channels)
        NotificationManagerCompat.from(this)
            .deleteNotificationChannel(getString(R.string.old_streams_notification_channel_id))
        // PulsePlay: the player, downloads, updates and errors no longer count in the number on
        // the app icon (only new videos and lives do). A channel's badge setting cannot change
        // once created, so they have new ids and the old ones go.
        OLD_CHANNEL_IDS.forEach {
            runCatching { NotificationManagerCompat.from(this).deleteNotificationChannel(it) }
        }
    }

    protected open fun isDisposedRxExceptionsReported(): Boolean = false

    companion object {
        const val PACKAGE_NAME: String = BuildConfig.APPLICATION_ID
        private val OLD_CHANNEL_IDS =
            listOf("newpipe", "newpipeAppUpdate", "newpipeHash", "newpipeErrorReport")
        private val TAG = App::class.java.toString()

        // VideoPrime: parallel image downloads (covers of a whole screen at once)
        private const val IMAGE_MAX_REQUESTS = 64
        private const val IMAGE_MAX_REQUESTS_PER_HOST = 16
        private const val IMAGE_DISK_PERCENT = 0.05
        private const val IMAGE_MEMORY_PERCENT = 0.125
        private const val RX_IO_KEEP_ALIVE_PROPERTY = "rx3.io-keep-alive-time"
        private const val RX_IO_KEEP_ALIVE_SECONDS = "10"
        private const val IMAGE_DISK_MIN_BYTES = 64L * 1024 * 1024
        private const val IMAGE_DISK_MAX_BYTES = 400L * 1024 * 1024

        /** PulsePlay: on a TV, work not needed for the first screen starts this much later. */
        const val TV_STARTUP_DELAY_SECONDS = 10L

        private const val BACKUP_DELAY_SECONDS = 30L

        @JvmStatic
        lateinit var instance: App
            private set
    }
}
