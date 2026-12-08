package com.shdownloadmanager2

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import com.shdownloadmanager2.data.DownloadRepository
import com.shdownloadmanager2.storage.FileActions
import com.shdownloadmanager2.ui.screens.MainScreen
import com.shdownloadmanager2.ui.screens.PendingExternalAction
import com.shdownloadmanager2.ui.theme.ShdmTheme

class MainActivity : ComponentActivity() {

    private val externalActionState = mutableStateOf<PendingExternalAction?>(null)

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* Permissions checked cleanly at download/storage time */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestStartupPermissions()
        handleIncomingIntent(intent)

        val app = application as ShdmApplication
        setContent {
            val themeMode by app.repository.themeMode.collectAsState()
            ShdmTheme(themeMode = themeMode) {
                MainScreen(
                    repository = app.repository,
                    externalAction = externalActionState.value,
                    onConsumeExternalAction = { externalActionState.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun requestStartupPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms += Manifest.permission.POST_NOTIFICATIONS
            }
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                perms += Manifest.permission.WRITE_EXTERNAL_STORAGE
            }
        }
        if (perms.isNotEmpty()) {
            requestPermissionLauncher.launch(perms.toTypedArray())
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
                val extractedUrl = Regex("""(https?://\S+|ftp://\S+|magnet:\S+)""", RegexOption.IGNORE_CASE)
                    .find(sharedText)?.value ?: sharedText.trim()
                if (extractedUrl.isNotBlank()) {
                    externalActionState.value = PendingExternalAction(
                        url = extractedUrl,
                        isTorrent = extractedUrl.startsWith("magnet:", true) || extractedUrl.endsWith(".torrent", true),
                        isVideo = DownloadRepository.looksLikeVideoPage(extractedUrl)
                    )
                }
            }

            Intent.ACTION_VIEW -> {
                val data = intent.data ?: return
                if (data.scheme.equals("magnet", ignoreCase = true)) {
                    externalActionState.value = PendingExternalAction(
                        url = data.toString(),
                        isTorrent = true,
                        isVideo = false
                    )
                } else if (data.scheme.equals("content", ignoreCase = true)) {
                    val copied = FileActions.copyUriToTempFile(this, data, "shared.torrent")
                    if (copied != null) {
                        externalActionState.value = PendingExternalAction(
                            url = copied.absolutePath,
                            isTorrent = true,
                            isVideo = false
                        )
                    }
                } else {
                    val url = data.toString()
                    externalActionState.value = PendingExternalAction(
                        url = url,
                        isTorrent = url.endsWith(".torrent", true),
                        isVideo = DownloadRepository.looksLikeVideoPage(url)
                    )
                }
            }
        }
    }
}
