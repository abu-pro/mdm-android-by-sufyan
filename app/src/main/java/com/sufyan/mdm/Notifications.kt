package com.sufyan.mdm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat

/** Notification channels and builders for the download service. */
object Notifications {
    const val CHANNEL_PROGRESS = "downloads_progress"
    const val CHANNEL_COMPLETE = "downloads_complete"
    const val PROGRESS_ID = 1001

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROGRESS,
                "Download progress",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Ongoing progress of active downloads" }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_COMPLETE,
                "Download complete",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Shown when a download finishes" }
        )
    }

    private fun openAppIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * The persistent foreground-service notification. [percent] null means the
     * total size is not (fully) known yet and the bar is indeterminate.
     */
    fun progressNotification(
        context: Context,
        activeCount: Int,
        percent: Int?,
        line: String
    ): Notification {
        val title = if (activeCount > 0) {
            "Downloading $activeCount file${if (activeCount == 1) "" else "s"}"
        } else {
            "MDM by Sufyan"
        }
        return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(title)
            .setContentText(line)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openAppIntent(context))
            .setProgress(100, percent ?: 0, percent == null)
            .build()
    }

    fun completionNotification(context: Context, record: DownloadRecord): Notification =
        NotificationCompat.Builder(context, CHANNEL_COMPLETE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle("Download complete")
            .setContentText(record.fileName)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(context))
            .build()

    /** Stable per-download notification id for completion notifications. */
    fun completionId(localId: String): Int = 10_000 + (localId.hashCode() and 0x3FFF)
}
