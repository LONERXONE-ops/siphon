package com.lonerxone.siphon.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.lonerxone.siphon.R
import com.lonerxone.siphon.data.db.entity.DownloadItem
import com.lonerxone.siphon.ui.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NotificationHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val notificationManager =
        context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    companion object {
        const val CHANNEL_DOWNLOADS = "siphon_active_downloads"
        const val CHANNEL_WAITLIST = "siphon_waitlist_alerts"
        const val GROUP_DOWNLOADS = "com.lonerxone.siphon.DOWNLOADS_GROUP"
        const val DOWNLOAD_NOTIFICATION_ID = 1001
        const val WAITLIST_NOTIFICATION_ID = 1002

        fun progressNotificationId(downloadId: String): Int =
            1100 + (downloadId.hashCode() and 0x3FF)
    }

    init {
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val downloadChannel = NotificationChannel(
                CHANNEL_DOWNLOADS,
                context.getString(R.string.channel_downloads),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.channel_downloads_desc)
                setShowBadge(false)
            }

            val waitlistChannel = NotificationChannel(
                CHANNEL_WAITLIST,
                context.getString(R.string.channel_waitlist),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.channel_waitlist_desc)
            }

            notificationManager.createNotificationChannel(downloadChannel)
            notificationManager.createNotificationChannel(waitlistChannel)
        }
    }

    fun buildForegroundSummaryNotification(activeCount: Int): Notification {
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val label = if (activeCount <= 1) "SIPHON downloading" else "$activeCount downloads running"
        return NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(label)
            .setContentText("Tap to open SIPHON")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP_DOWNLOADS)
            .setGroupSummary(true)
            .build()
    }

    fun updateForegroundSummary(activeCount: Int) {
        notificationManager.notify(
            DOWNLOAD_NOTIFICATION_ID,
            buildForegroundSummaryNotification(activeCount)
        )
    }

    fun buildDownloadProgressNotification(
        item: DownloadItem,
        speedFormatted: String,
        etaFormatted: String
    ): Notification {
        val baseCode = progressNotificationId(item.id) * 4
        val contentIntent = PendingIntent.getActivity(
            context,
            baseCode,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = PendingIntent.getService(
            context,
            baseCode + 1,
            Intent(context, DownloadService::class.java).apply {
                action = DownloadService.ACTION_PAUSE
                putExtra(DownloadService.EXTRA_DOWNLOAD_ID, item.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cancelIntent = PendingIntent.getService(
            context,
            baseCode + 2,
            Intent(context, DownloadService::class.java).apply {
                action = DownloadService.ACTION_CANCEL
                putExtra(DownloadService.EXTRA_DOWNLOAD_ID, item.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val progressInt = item.progress.toInt().coerceIn(0, 100)
        val contentText = listOf(speedFormatted.trim(), etaFormatted.trim())
            .filter { it.isNotEmpty() }
            .joinToString(" · ")

        val extras = android.os.Bundle().apply {
            putString("siphon_download_id", item.id)
        }

        return NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(item.title)
            .setContentText(contentText)
            .setContentIntent(contentIntent)
            .setProgress(100, progressInt, progressInt == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setGroup(GROUP_DOWNLOADS)
            .addExtras(extras)
            .addAction(
                android.R.drawable.ic_media_pause,
                context.getString(R.string.action_pause),
                pauseIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.action_cancel),
                cancelIntent
            )
            .build()
    }

    fun showWaitlistCompletedNotification(count: Int, totalBytesFormatted: String) {
        val contentIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_WAITLIST)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Downloads Completed")
            .setContentText("$count downloads done, $totalBytesFormatted saved")
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(WAITLIST_NOTIFICATION_ID, notification)
    }

    fun showDownloadCompletedNotification(item: DownloadItem, sizeFormatted: String) {
        val contentIntent = PendingIntent.getActivity(
            context,
            item.id.hashCode(),
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_WAITLIST)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(item.title)
            .setContentText("Saved ($sizeFormatted)")
            .setContentIntent(contentIntent)
            .setAutoCancel(true)

        val finalUri = item.finalUri
        if (!finalUri.isNullOrBlank()) {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(
                    android.net.Uri.parse(finalUri),
                    com.lonerxone.siphon.ui.components.guessMimeType(context, finalUri, item.title)
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val openPending = PendingIntent.getActivity(
                context,
                item.id.hashCode() + 1,
                viewIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_menu_view, "Open", openPending)
        }

        notificationManager.notify(WAITLIST_NOTIFICATION_ID + (item.id.hashCode() and 0xFF), builder.build())
    }

    fun showPausedNotification(item: DownloadItem) {
        val resumeIntent = PendingIntent.getService(
            context,
            item.id.hashCode() + 2,
            Intent(context, DownloadService::class.java).apply {
                action = DownloadService.ACTION_RESUME
                putExtra(DownloadService.EXTRA_DOWNLOAD_ID, item.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getService(
            context,
            item.id.hashCode() + 3,
            Intent(context, DownloadService::class.java).apply {
                action = DownloadService.ACTION_CANCEL
                putExtra(DownloadService.EXTRA_DOWNLOAD_ID, item.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_WAITLIST)
            .setSmallIcon(android.R.drawable.ic_media_pause)
            .setContentTitle(item.title)
            .setContentText("Paused at ${item.progress.toInt()}%")
            .addAction(android.R.drawable.ic_media_play, context.getString(R.string.action_resume), resumeIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, context.getString(R.string.action_cancel), cancelIntent)
            .setAutoCancel(true)
            .build()

        notificationManager.notify(WAITLIST_NOTIFICATION_ID + 300 + (item.id.hashCode() and 0xFF), notification)
    }

    fun updateProgressNotification(item: DownloadItem, speedFormatted: String, etaFormatted: String) {
        val notification = buildDownloadProgressNotification(item, speedFormatted, etaFormatted)
        notificationManager.notify(progressNotificationId(item.id), notification)
    }

    fun cancelProgressNotification(downloadId: String) {
        notificationManager.cancel(progressNotificationId(downloadId))
    }

    fun cancelDownloadNotification() {
        notificationManager.cancel(DOWNLOAD_NOTIFICATION_ID)
    }
}
