package com.rexmusic.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.rexmusic.app.audio.devices.AudioDeviceManager
import com.rexmusic.app.service.AppUpdateCheckWorker
import com.rexmusic.app.widget.RexWidgetUpdateCoordinator
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import javax.inject.Inject

@HiltAndroidApp
class RexMusicApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var audioDeviceManager: AudioDeviceManager

    @Inject
    lateinit var widgetUpdateCoordinator: RexWidgetUpdateCoordinator

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        installCrashBreadcrumbHandler()
        runCatching { audioDeviceManager.startMonitoring() }
        runCatching { widgetUpdateCoordinator.start() }
        runCatching { AppUpdateCheckWorker.schedulePeriodic(this) }
    }

    private fun installCrashBreadcrumbHandler() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val stackLines = sw.toString().lineSequence().take(28).joinToString("\n")
                val safeMsg = (throwable.message ?: "").take(240)
                val body = buildString {
                    appendLine("ts=${System.currentTimeMillis()}")
                    appendLine("version=${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    appendLine("thread=${thread.name}")
                    appendLine("exception=${throwable.javaClass.name}: $safeMsg")
                    appendLine(stackLines)
                }.take(4096)
                File(filesDir, "last_crash.txt").writeText(body)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }
}
