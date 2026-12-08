package com.shdownloadmanager2.storage

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

data class TargetAppInfo(
    val label: String,
    val packageName: String,
    val activityName: String
)

object FileActions {

    fun defaultBaseDownloadDir(context: Context): File {
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val candidate = File(publicDownloads, "SH Download Manager 2")
        val writable = runCatching {
            candidate.mkdirs()
            val probe = File(candidate, ".shdm_write_test")
            probe.writeText("ok")
            probe.delete()
            true
        }.getOrDefault(false)

        if (writable) return candidate

        val appDownloads = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        return File(appDownloads, "SH Download Manager 2").apply { mkdirs() }
    }

    fun subfolderFor(context: Context, subfolder: String): File {
        return File(defaultBaseDownloadDir(context), subfolder).apply { mkdirs() }
    }

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
    }

    fun guessMimeType(path: String, fallback: String = "*/*"): String {
        val ext = path.substringAfterLast('.', "").lowercase()
        if (ext.isNotEmpty()) {
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
        }
        return when (ext) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            else -> fallback
        }
    }

    fun scanMediaFile(context: Context, filePath: String) {
        val file = File(filePath)
        if (!file.exists()) return
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null)
    }

    fun queryAppsForFile(context: Context, filePath: String, mimeHint: String): List<TargetAppInfo> {
        val file = File(filePath)
        if (!file.exists()) return emptyList()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mime = guessMimeType(filePath, mimeHint)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return queryResolveInfos(context, intent)
    }

    fun openWithApp(
        context: Context,
        filePath: String,
        mimeHint: String,
        target: TargetAppInfo? = null
    ): Result<Unit> = runCatching {
        val file = File(filePath)
        require(file.exists()) { "File not found: $filePath" }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mime = guessMimeType(filePath, mimeHint)
        val baseIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            if (target != null) {
                setClassName(target.packageName, target.activityName)
            }
        }
        val launchIntent = if (target != null) {
            baseIntent
        } else {
            Intent.createChooser(baseIntent, "Open with").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(launchIntent)
    }

    fun queryFileManagers(context: Context, folderPath: String): List<TargetAppInfo> {
        val result = linkedMapOf<String, TargetAppInfo>()
        val candidates = listOf(
            folderViewIntent(folderPath, "vnd.android.document/directory"),
            folderViewIntent(folderPath, "resource/folder"),
            documentsFolderIntent(folderPath)
        )
        for (intent in candidates) {
            for (info in queryResolveInfos(context, intent)) {
                val key = "${info.packageName}/${info.activityName}"
                result.putIfAbsent(key, info)
            }
        }
        return result.values.toList()
    }

    fun openFolderWithManager(
        context: Context,
        folderPath: String,
        target: TargetAppInfo? = null
    ): Result<Unit> = runCatching {
        val dir = File(folderPath).let { if (it.isFile) it.parentFile ?: it else it }
        val dirPath = dir.absolutePath

        if (target != null) {
            val attempts = listOf(
                folderViewIntent(dirPath, "vnd.android.document/directory").apply {
                    setClassName(target.packageName, target.activityName)
                },
                folderViewIntent(dirPath, "resource/folder").apply {
                    setClassName(target.packageName, target.activityName)
                },
                documentsFolderIntent(dirPath).apply {
                    setClassName(target.packageName, target.activityName)
                }
            )
            var opened = false
            var lastErr: Throwable? = null
            for (intent in attempts) {
                try {
                    context.startActivity(intent)
                    opened = true
                    break
                } catch (e: Throwable) {
                    lastErr = e
                }
            }
            if (!opened) {
                throw lastErr ?: ActivityNotFoundException("Could not open $dirPath in ${target.label}")
            }
            return@runCatching
        }

        // System chooser flow across user's installed file managers
        val intent = documentsFolderIntent(dirPath)
        try {
            val chooser = Intent.createChooser(intent, "Open folder with").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (_: Throwable) {
            val fallback = folderViewIntent(dirPath, "resource/folder")
            val chooser = Intent.createChooser(fallback, "Open folder with").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        }
    }

    private fun documentsFolderIntent(folderPath: String): Intent {
        val publicRoot = Environment.getExternalStorageDirectory().absolutePath
        val relPath = folderPath.removePrefix(publicRoot).trimStart('/')
            .ifEmpty { Environment.DIRECTORY_DOWNLOADS }
        val docUri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:$relPath"
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(docUri, "vnd.android.document/directory")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun folderViewIntent(folderPath: String, mime: String): Intent {
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.fromFile(File(folderPath)), mime)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun queryResolveInfos(context: Context, intent: Intent): List<TargetAppInfo> {
        val pm = context.packageManager
        val list: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        return list
            .filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { "${it.activityInfo.packageName}/${it.activityInfo.name}" }
            .map {
                TargetAppInfo(
                    label = it.loadLabel(pm).toString(),
                    packageName = it.activityInfo.packageName,
                    activityName = it.activityInfo.name
                )
            }
    }

    fun copyUriToTempFile(context: Context, uri: Uri, filenameHint: String = "picked.torrent"): File? {
        return runCatching {
            val tempDir = File(context.cacheDir, "torrents").apply { mkdirs() }
            val out = File(tempDir, "${System.currentTimeMillis()}_$filenameHint")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(out).use { output -> input.copyTo(output) }
            } ?: return null
            out
        }.getOrNull()
    }
}
