package com.rexmusic.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rexmusic.app.MainActivity
import com.rexmusic.app.R
import com.rexmusic.app.data.update.AppUpdateRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

@HiltWorker
class AppUpdateCheckWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val appUpdateRepository: AppUpdateRepository
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val checked = runCatching {
            appUpdateRepository.checkInBackgroundForNotification()
        }
        return if (checked.isSuccess) Result.success() else Result.retry()
    }

    companion object {
        const val PERIODIC_WORK_NAME = "rexmusic_app_update_periodic_check"
        const val IMMEDIATE_WORK_NAME = "rexmusic_app_update_immediate_check"

        fun schedulePeriodic(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = PeriodicWorkRequestBuilder<AppUpdateCheckWorker>(6, TimeUnit.HOURS)
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    req
                )
            }
        }

        fun enqueueImmediateCheck(context: Context) {
            runCatching {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
                val req = OneTimeWorkRequestBuilder<AppUpdateCheckWorker>()
                    .setConstraints(constraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    IMMEDIATE_WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    req
                )
            }
        }

        fun cancelPeriodic(context: Context) {
            runCatching {
                WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
            }
        }
    }
}

object AppUpdateNotifier {
    const val CHANNEL_ID = "rexmusic_app_updates"
    const val NOTIF_ID_AVAILABLE = 4501
    const val NOTIF_ID_DOWNLOAD = 4502

    const val EXTRA_OPEN_UPDATE_PROMPT = "com.rexmusic.app.EXTRA_OPEN_UPDATE_PROMPT"
    const val EXTRA_START_UPDATE_DOWNLOAD = "com.rexmusic.app.EXTRA_START_UPDATE_DOWNLOAD"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "App Updates",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifies you when a newer version of RexMusic is ready to download and install."
        }
        manager.createNotificationChannel(channel)
    }

    fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun showUpdateAvailableNotification(
        context: Context,
        versionName: String,
        fileSizeLabel: String?,
        releaseNotes: List<String>
    ): Boolean {
        if (!canPostNotifications(context)) return false
        ensureChannel(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = Intent(context, MainActivity::class.java).apply {
            this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_UPDATE_PROMPT, true)
        }
        val openPi = PendingIntent.getActivity(context, NOTIF_ID_AVAILABLE, openIntent, flags)

        val downloadIntent = Intent(context, MainActivity::class.java).apply {
            this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_UPDATE_PROMPT, true)
            putExtra(EXTRA_START_UPDATE_DOWNLOAD, true)
        }
        val downloadPi = PendingIntent.getActivity(context, NOTIF_ID_AVAILABLE + 10, downloadIntent, flags)

        val sizeSuffix = fileSizeLabel?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        val summaryLine = "Tap to download & install v$versionName$sizeSuffix directly in RexMusic."
        val expandedText = buildString {
            append(summaryLine)
            releaseNotes.take(2).forEach { note ->
                append("\n• ").append(note)
            }
        }

        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher_monochrome)
            .setContentTitle("RexMusic v$versionName is available")
            .setContentText(summaryLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(expandedText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openPi)
            .addAction(0, "Download APK", downloadPi)
            .build()

        return runCatching {
            manager.notify(NOTIF_ID_AVAILABLE, notif)
            true
        }.getOrDefault(false)
    }

    fun showDownloadProgress(
        context: Context,
        versionName: String,
        progressPercent: Int,
        indeterminate: Boolean,
        contentText: String
    ) {
        if (!canPostNotifications(context)) return
        ensureChannel(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher_monochrome)
            .setContentTitle("Downloading RexMusic v$versionName")
            .setContentText(contentText)
            .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { manager.notify(NOTIF_ID_DOWNLOAD, notif) }
    }

    fun clearDownloadNotification(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { manager.cancel(NOTIF_ID_DOWNLOAD) }
    }
}
