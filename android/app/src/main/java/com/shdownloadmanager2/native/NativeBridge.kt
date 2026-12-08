package com.shdownloadmanager2.native

import android.content.Context

object NativeBridge {
    init {
        System.loadLibrary("shdm2_android")
    }

    external fun nativeInit(context: Context, dataDir: String): String
    external fun nativeProbeUrl(url: String, headersJson: String): String
    external fun nativeStartDownload(reqJson: String): String
    external fun nativePauseDownload(id: String): String
    external fun nativeResumeDownload(id: String): String
    external fun nativeRemoveDownload(id: String, deleteFiles: Boolean): String
    external fun nativeSetGlobalSpeedLimit(bytesPerSec: Long): String
    external fun nativeSetDownloadConnections(id: String, connections: Int): String
    external fun nativeLookupTorrent(source: String, isFilePath: Boolean): String
    external fun nativeAddTorrent(reqJson: String): String
    external fun nativeGetTorrentDetails(hash: String): String
    external fun nativeGetSnapshot(): String
}
