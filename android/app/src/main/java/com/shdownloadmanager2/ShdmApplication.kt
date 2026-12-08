package com.shdownloadmanager2

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.util.Log
import com.shdownloadmanager2.data.DownloadRepository
import com.shdownloadmanager2.native.NativeBridge
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import java.io.File

class ShdmApplication : Application() {

    lateinit var repository: DownloadRepository
        private set

    var ytDlpReady: Boolean = false
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()

        val dataDir = File(filesDir, "shdm_core").apply { mkdirs() }
        val initResult = runCatching {
            NativeBridge.nativeInit(this, dataDir.absolutePath)
        }.onFailure {
            Log.e(TAG, "NativeBridge.nativeInit failed", it)
        }.getOrNull()
        Log.i(TAG, "Rust core init: $initResult")

        try {
            YoutubeDL.getInstance().init(this)
            FFmpeg.getInstance().init(this)
            ytDlpReady = true
            Log.i(TAG, "YoutubeDL & FFmpeg initialized")
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize YoutubeDL / FFmpeg", t)
        }

        repository = DownloadRepository(this)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_DOWNLOADS,
                "Active Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows background download progress for files, torrents, and videos"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val TAG = "ShdmApplication"
        const val CHANNEL_DOWNLOADS = "shdm_downloads"
    }
}
