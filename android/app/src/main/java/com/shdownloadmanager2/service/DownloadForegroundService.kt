package com.shdownloadmanager2.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.shdownloadmanager2.MainActivity
import com.shdownloadmanager2.ShdmApplication

class DownloadForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_ALL -> {
                (application as? ShdmApplication)?.repository?.pauseAll()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val activeCount = intent?.getIntExtra(EXTRA_ACTIVE_COUNT, 1) ?: 1
                val speedText = intent?.getStringExtra(EXTRA_SPEED_TEXT) ?: "0 B/s"
                val notification = buildNotification(activeCount, speedText)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_STICKY
    }

    private fun buildNotification(activeCount: Int, speedText: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DownloadForegroundService::class.java).apply { action = ACTION_PAUSE_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, ShdmApplication.CHANNEL_DOWNLOADS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("SH Download Manager 2")
            .setContentText("$activeCount active download(s) · $speedText")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent)
            .addAction(android.R.drawable.ic_media_pause, "Pause all", pauseIntent)
            .build()
    }

    companion object {
        const val NOTIFICATION_ID = 2001
        const val ACTION_UPDATE = "com.shdownloadmanager2.service.UPDATE"
        const val ACTION_PAUSE_ALL = "com.shdownloadmanager2.service.PAUSE_ALL"
        const val ACTION_STOP = "com.shdownloadmanager2.service.STOP"
        const val EXTRA_ACTIVE_COUNT = "active_count"
        const val EXTRA_SPEED_TEXT = "speed_text"

        fun sync(context: Context, activeCount: Int, speedText: String) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                if (activeCount > 0) {
                    action = ACTION_UPDATE
                    putExtra(EXTRA_ACTIVE_COUNT, activeCount)
                    putExtra(EXTRA_SPEED_TEXT, speedText)
                } else {
                    action = ACTION_STOP
                }
            }
            if (activeCount > 0) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } else {
                // Only send stop if service may already be running; avoid BackgroundServiceStartNotAllowedException
                runCatching { context.stopService(Intent(context, DownloadForegroundService::class.java)) }
            }
        }
    }
}
