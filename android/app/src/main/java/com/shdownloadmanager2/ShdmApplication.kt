package com.shdownloadmanager2

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.util.Log
import com.shdownloadmanager2.data.DownloadRepository
import com.shdownloadmanager2.native.NativeBridge
import com.shdownloadmanager2.video.VideoEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class ShdmApplication : Application() {

    lateinit var repository: DownloadRepository
        private set

    var ytDlpReady: Boolean = false
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

        ytDlpReady = VideoEngine.ensureInitialized(this)
        repository = DownloadRepository(this)

        // Automatically update yt-dlp in background if stale so YouTube/FB/IG work immediately
        appScope.launch {
            runCatching {
                VideoEngine.ensureUpdatedIfNeeded(this@ShdmApplication, force = false)
            }
        }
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
