package com.shdownloadmanager2.data

enum class ThemeMode(val label: String) {
    LIGHT("Light"),
    DARK("Dark"),
    SYSTEM("System")
}

enum class DownloadKind {
    HTTP,
    FTP,
    TORRENT,
    VIDEO_MUXED,
    AUDIO_ONLY
}

enum class DownloadStatus {
    PROBING,
    DOWNLOADING,
    PAUSED,
    CHECKING,
    MUXING,
    FINISHED,
    FAILED
}

data class DownloadItem(
    val id: String,
    val kind: DownloadKind,
    val status: DownloadStatus,
    val title: String,
    val url: String,
    val destPath: String,
    val folderPath: String,
    val totalBytes: Long,
    val downloadedBytes: Long,
    val speedBps: Long,
    val etaSeconds: Long?,
    val resumable: Boolean,
    val connections: Int,
    val activeConnections: Int,
    val error: String?,
    val createdAtMs: Long,
    val torrentHash: String? = null,
    val peersLive: Int = 0,
    val peersSeen: Int = 0,
    val uploadedBytes: Long = 0,
    val formatSpec: String? = null,
    val isAudioOnly: Boolean = false,
    val audioExt: String = "mp4",
    val audioBitrateOpt: String? = null,
    val playerClient: String? = null,
    val useRemoteEjs: Boolean = true,
    val mimeType: String = "application/octet-stream",
    val queueId: String = "main"
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) {
            (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)

    val badgeText: String
        get() {
            val ext = title.substringAfterLast('.', "").uppercase()
            return when {
                ext.length in 2..4 -> ext
                kind == DownloadKind.TORRENT -> "BIT"
                kind == DownloadKind.FTP -> "FTP"
                kind == DownloadKind.VIDEO_MUXED -> "MP4"
                kind == DownloadKind.AUDIO_ONLY -> audioExt.uppercase()
                else -> "FILE"
            }
        }
}

data class VideoFormatOption(
    val id: String,
    val isVideo: Boolean,
    val label: String,
    val subLabel: String,
    val formatExpr: String,
    val outputExt: String,
    val height: Int,
    val estimatedBytes: Long,
    val isAudioOnly: Boolean = false,
    val audioBitrateOpt: String? = null
)

data class InspectedVideo(
    val url: String,
    val title: String,
    val extractor: String,
    val uploader: String,
    val durationSeconds: Long,
    val thumbnailUrl: String?,
    val playerClient: String? = null,
    val useRemoteEjs: Boolean = true,
    val options: List<VideoFormatOption>
)

data class TorrentFileEntry(
    val index: Int,
    val path: String,
    val sizeBytes: Long,
    val selected: Boolean = true
)

data class InspectedTorrent(
    val source: String,
    val torrentPath: String,
    val isFilePath: Boolean,
    val infoHash: String,
    val name: String,
    val totalBytes: Long,
    val files: List<TorrentFileEntry>
)

data class DownloadQueue(
    val id: String,
    val name: String,
    val startHour: Int = 1,
    val startMinute: Int = 0,
    val stopHour: Int = 7,
    val stopMinute: Int = 0,
    val scheduleEnabled: Boolean = false,
    val wifiOnly: Boolean = true,
    val startOnAppOpen: Boolean = true,
    val retryInterrupted: Boolean = true,
    val maxConcurrent: Int = 3,
    val daysMask: List<Boolean> = listOf(true, true, true, true, true, true, true)
)
