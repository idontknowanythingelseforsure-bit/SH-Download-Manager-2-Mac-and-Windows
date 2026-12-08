package com.shdownloadmanager2.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.shdownloadmanager2.data.DownloadItem
import com.shdownloadmanager2.data.DownloadRepository
import com.shdownloadmanager2.data.DownloadStatus
import com.shdownloadmanager2.data.ThemeMode
import com.shdownloadmanager2.storage.FileActions
import com.shdownloadmanager2.ui.components.AddUrlDialog
import com.shdownloadmanager2.ui.components.OpenFolderChooserSheet
import com.shdownloadmanager2.ui.components.OpenWithChooserSheet
import kotlinx.coroutines.launch

enum class MainTab(val label: String) {
    DOWNLOADS("Downloads"),
    BROWSER("Browser"),
    QUEUES("Queues"),
    SETTINGS("Settings")
}

sealed class OverlayScreen {
    data class Detail(val itemId: String) : OverlayScreen()
    data class VideoQuality(val initialUrl: String) : OverlayScreen()
    data class TorrentAdd(val initialSource: String) : OverlayScreen()
}

data class PendingExternalAction(
    val url: String,
    val isTorrent: Boolean,
    val isVideo: Boolean
)

@Composable
fun MainScreen(
    repository: DownloadRepository,
    externalAction: PendingExternalAction?,
    onConsumeExternalAction: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val downloads by repository.downloads.collectAsState()
    val themeMode by repository.themeMode.collectAsState()
    val defaultConnections by repository.defaultConnections.collectAsState()
    val speedLimitMbps by repository.speedLimitMbps.collectAsState()
    val adBlockEnabled by repository.adBlockEnabled.collectAsState()
    val mergeVideoAudio by repository.mergeVideoAudio.collectAsState()
    val queues by repository.queues.collectAsState()

    var currentTab by remember { mutableStateOf(MainTab.DOWNLOADS) }
    var overlay by remember { mutableStateOf<OverlayScreen?>(null) }
    var browserStartUrl by remember { mutableStateOf<String?>(null) }
    var showAddUrlDialog by remember { mutableStateOf<String?>(null) }
    var openWithTargetItem by remember { mutableStateOf<DownloadItem?>(null) }
    var openFolderTargetItem by remember { mutableStateOf<DownloadItem?>(null) }

    LaunchedEffect(Unit) {
        repository.messages.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(externalAction) {
        val ext = externalAction ?: return@LaunchedEffect
        overlay = when {
            ext.isTorrent -> OverlayScreen.TorrentAdd(ext.url)
            ext.isVideo -> OverlayScreen.VideoQuality(ext.url)
            else -> {
                showAddUrlDialog = ext.url
                null
            }
        }
        onConsumeExternalAction()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            if (overlay == null) {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentTab == MainTab.DOWNLOADS,
                        onClick = { currentTab = MainTab.DOWNLOADS },
                        icon = { Icon(Icons.Rounded.Download, contentDescription = null) },
                        label = { Text(MainTab.DOWNLOADS.label) }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.BROWSER,
                        onClick = { currentTab = MainTab.BROWSER },
                        icon = { Icon(Icons.Rounded.Public, contentDescription = null) },
                        label = { Text(MainTab.BROWSER.label) }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.QUEUES,
                        onClick = { currentTab = MainTab.QUEUES },
                        icon = { Icon(Icons.Rounded.FormatListBulleted, contentDescription = null) },
                        label = { Text(MainTab.QUEUES.label) }
                    )
                    NavigationBarItem(
                        selected = currentTab == MainTab.SETTINGS,
                        onClick = { currentTab = MainTab.SETTINGS },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                        label = { Text(MainTab.SETTINGS.label) }
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val ov = overlay) {
                is OverlayScreen.Detail -> {
                    val item = downloads.firstOrNull { it.id == ov.itemId }
                    if (item == null) {
                        overlay = null
                    } else {
                        DetailScreen(
                            item = item,
                            onBack = { overlay = null },
                            onTogglePause = {
                                if (item.status == DownloadStatus.DOWNLOADING ||
                                    item.status == DownloadStatus.PROBING ||
                                    item.status == DownloadStatus.MUXING
                                ) {
                                    repository.pauseDownload(item.id)
                                } else {
                                    repository.resumeDownload(item.id)
                                }
                            },
                            onAdjustConnections = { count -> repository.setItemConnections(item.id, count) },
                            onOpenWith = { openWithTargetItem = item },
                            onOpenFolder = { openFolderTargetItem = item },
                            onNotify = { repository.notifyMessage(it) }
                        )
                    }
                }

                is OverlayScreen.VideoQuality -> {
                    VideoQualityScreen(
                        initialUrl = ov.initialUrl,
                        onBack = { overlay = null },
                        onInspect = { url -> repository.inspectVideo(url) },
                        onStartVideoDownload = { info, opt ->
                            repository.startVideoDownload(info, opt)
                            overlay = null
                            currentTab = MainTab.DOWNLOADS
                        },
                        onOpenInBrowser = { targetUrl ->
                            browserStartUrl = targetUrl
                            overlay = null
                            currentTab = MainTab.BROWSER
                        }
                    )
                }

                is OverlayScreen.TorrentAdd -> {
                    TorrentAddScreen(
                        initialSource = ov.initialSource,
                        onBack = { overlay = null },
                        onLookup = { src, isFile -> repository.lookupTorrent(src, isFile) },
                        onAddTorrent = { t, indices -> repository.addTorrent(t, indices) }
                    )
                }

                null -> {
                    when (currentTab) {
                        MainTab.DOWNLOADS -> {
                            DownloadsScreen(
                                downloads = downloads,
                                themeMode = themeMode,
                                onToggleTheme = {
                                    val next = if (themeMode == ThemeMode.DARK) ThemeMode.LIGHT else ThemeMode.DARK
                                    repository.setThemeMode(next)
                                },
                                onPauseAll = { repository.pauseAll() },
                                onResumeAll = { repository.resumeAll() },
                                onToggleItemPause = { item ->
                                    if (item.status == DownloadStatus.DOWNLOADING ||
                                        item.status == DownloadStatus.PROBING ||
                                        item.status == DownloadStatus.MUXING
                                    ) {
                                        repository.pauseDownload(item.id)
                                    } else {
                                        repository.resumeDownload(item.id)
                                    }
                                },
                                onOpenDetail = { item -> overlay = OverlayScreen.Detail(item.id) },
                                onOpenWith = { item -> openWithTargetItem = item },
                                onOpenFolder = { item -> openFolderTargetItem = item },
                                onDelete = { item, deleteFiles -> repository.removeDownload(item.id, deleteFiles) },
                                onAddUrlClick = { showAddUrlDialog = "" },
                                onAddVideoClick = { overlay = OverlayScreen.VideoQuality("") },
                                onAddTorrentClick = { overlay = OverlayScreen.TorrentAdd("") }
                            )
                        }

                        MainTab.BROWSER -> {
                            BrowserScreen(
                                initialUrl = browserStartUrl,
                                adBlockEnabled = adBlockEnabled,
                                onToggleAdBlock = { repository.setAdBlockEnabled(it) },
                                onVideoDetectedDownload = { url -> overlay = OverlayScreen.VideoQuality(url) },
                                onDirectFileDownload = { url -> showAddUrlDialog = url },
                                onTorrentDownload = { magnet -> overlay = OverlayScreen.TorrentAdd(magnet) }
                            )
                        }

                        MainTab.QUEUES -> {
                            val activeCount = downloads.count {
                                it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.PROBING
                            }
                            val pausedCount = downloads.count { it.status == DownloadStatus.PAUSED }
                            QueuesScreen(
                                queues = queues,
                                activeCount = activeCount,
                                pausedCount = pausedCount,
                                onUpdateQueue = { repository.updateQueue(it) },
                                onRunNow = { repository.runQueueNow(it) }
                            )
                        }

                        MainTab.SETTINGS -> {
                            SettingsScreen(
                                themeMode = themeMode,
                                defaultConnections = defaultConnections,
                                speedLimitMbps = speedLimitMbps,
                                mergeVideoAudio = mergeVideoAudio,
                                onSetThemeMode = { repository.setThemeMode(it) },
                                onSetConnections = { repository.setDefaultConnections(it) },
                                onSetSpeedLimitMbps = { repository.setSpeedLimitMbps(it) },
                                onSetMergeVideoAudio = { repository.setMergeVideoAudio(it) },
                                onUpdateYtDlp = { repository.updateYtDlp() }
                            )
                        }
                    }
                }
            }
        }
    }

    showAddUrlDialog?.let { prefill ->
        AddUrlDialog(
            initialUrl = prefill,
            defaultConnections = defaultConnections,
            onDismiss = { showAddUrlDialog = null },
            onStartDirect = { url, fileName, conns ->
                showAddUrlDialog = null
                scope.launch {
                    repository.startHttpOrFtpDownload(url, fileName, conns)
                    currentTab = MainTab.DOWNLOADS
                }
            },
            onInspectVideo = { url ->
                showAddUrlDialog = null
                overlay = OverlayScreen.VideoQuality(url)
            },
            onInspectTorrent = { magnet ->
                showAddUrlDialog = null
                overlay = OverlayScreen.TorrentAdd(magnet)
            }
        )
    }

    openWithTargetItem?.let { item ->
        OpenWithChooserSheet(
            item = item,
            onDismiss = { openWithTargetItem = null },
            onPickApp = { target ->
                openWithTargetItem = null
                FileActions.openWithApp(context, item.destPath, item.mimeType, target)
                    .onFailure { repository.notifyMessage(it.message ?: "No app available to open this file") }
            }
        )
    }

    openFolderTargetItem?.let { item ->
        OpenFolderChooserSheet(
            item = item,
            onDismiss = { openFolderTargetItem = null },
            onPickManager = { mgr ->
                openFolderTargetItem = null
                FileActions.openFolderWithManager(context, item.folderPath, mgr)
                    .onFailure { repository.notifyMessage("Saved at: ${item.folderPath}") }
            },
            onOpenChildFile = { file ->
                openFolderTargetItem = null
                FileActions.openWithApp(context, file.absolutePath, FileActions.guessMimeType(file.absolutePath), null)
                    .onFailure { repository.notifyMessage(it.message ?: "Could not open file") }
            }
        )
    }
}
