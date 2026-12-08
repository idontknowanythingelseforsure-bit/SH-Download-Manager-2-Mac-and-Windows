package com.shdownloadmanager2.video

import android.content.Context
import android.util.Log
import com.shdownloadmanager2.data.InspectedVideo
import com.shdownloadmanager2.data.VideoFormatOption
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class VideoProgress(
    val percent: Float,
    val etaSeconds: Long,
    val statusLine: String
)

object VideoEngine {
    private const val TAG = "VideoEngine"
    private const val PREF_NAME = "shdm_ytdlp_prefs"
    private const val KEY_LAST_UPDATE_MS = "last_update_ms"
    private const val UPDATE_INTERVAL_MS = 12L * 60L * 60L * 1000L

    private val updateLock = Any()
    private val initialized = AtomicBoolean(false)

    @Volatile
    private var updatedThisSession = false

    fun ensureInitialized(context: Context): Boolean {
        if (initialized.get()) return true
        return synchronized(updateLock) {
            if (initialized.get()) return@synchronized true
            runCatching {
                YoutubeDL.getInstance().init(context.applicationContext)
                FFmpeg.getInstance().init(context.applicationContext)
                initialized.set(true)
                true
            }.onFailure {
                Log.e(TAG, "Failed to init YoutubeDL/FFmpeg", it)
            }.getOrDefault(false)
        }
    }

    /**
     * Ensures yt-dlp is updated from bundled 2025.x binary to current release before YouTube requests,
     * preventing YouTube SABR / 403 errors from stale signatures.
     */
    fun ensureUpdatedIfNeeded(context: Context, force: Boolean = false, preferNightly: Boolean = false): String {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val lastMs = prefs.getLong(KEY_LAST_UPDATE_MS, 0L)
        val due = System.currentTimeMillis() - lastMs > UPDATE_INTERVAL_MS
        if (!force && (updatedThisSession || !due)) {
            return "Up to date"
        }

        return synchronized(updateLock) {
            val recheckLast = prefs.getLong(KEY_LAST_UPDATE_MS, 0L)
            val recheckDue = System.currentTimeMillis() - recheckLast > UPDATE_INTERVAL_MS
            if (!force && (updatedThisSession || !recheckDue)) {
                return@synchronized "Up to date"
            }

            var message = "Up to date"
            val channelsToTry = if (preferNightly) {
                listOfNotNull(
                    findChannel("NIGHTLY"),
                    findChannel("STABLE"),
                    null
                )
            } else {
                listOfNotNull(
                    findChannel("STABLE"),
                    findChannel("NIGHTLY"),
                    null
                )
            }

            for (ch in channelsToTry.distinct()) {
                val res = runCatching {
                    if (ch != null) {
                        YoutubeDL.getInstance().updateYoutubeDL(appCtx, ch)
                    } else {
                        YoutubeDL.getInstance().updateYoutubeDL(appCtx)
                    }
                }
                if (res.isSuccess) {
                    val statusName = res.getOrNull()?.name ?: "DONE"
                    prefs.edit().putLong(KEY_LAST_UPDATE_MS, System.currentTimeMillis()).apply()
                    updatedThisSession = true
                    message = "yt-dlp updated ($statusName)"
                    Log.i(TAG, "yt-dlp update succeeded via ${ch?.name ?: "default"}: $statusName")
                    break
                } else {
                    Log.w(TAG, "yt-dlp update attempt (${ch?.name ?: "default"}) failed", res.exceptionOrNull())
                    message = res.exceptionOrNull()?.message ?: "Update failed"
                }
            }
            message
        }
    }

    private fun findChannel(keyword: String): YoutubeDL.UpdateChannel? {
        return runCatching {
            YoutubeDL.UpdateChannel.values().firstOrNull { it.name.contains(keyword, ignoreCase = true) }
        }.getOrNull()
    }

    private fun isYouTubeUrl(url: String): Boolean {
        val low = url.lowercase()
        return low.contains("youtube.com") || low.contains("youtu.be")
    }

    fun inspectUrl(context: Context, url: String): Result<InspectedVideo> = runCatching {
        ensureUpdatedIfNeeded(context, force = false)

        val clientProfiles = if (isYouTubeUrl(url)) {
            listOf(
                "android,web_safari",
                "android_vr,tv,mweb",
                null
            )
        } else {
            listOf<String?>(null)
        }

        var lastError: Throwable? = null
        for ((idx, playerClient) in clientProfiles.withIndex()) {
            if (idx > 0 && isYouTubeUrl(url)) {
                ensureUpdatedIfNeeded(context, force = true, preferNightly = true)
            }
            val attempt = runCatching {
                val request = YoutubeDLRequest(url).apply {
                    addOption("--dump-single-json")
                    addOption("--no-playlist")
                    addOption("--no-warnings")
                    addOption("--no-update")
                    addOption("--force-ipv4")
                    addOption("--geo-bypass")
                    if (!playerClient.isNullOrBlank()) {
                        addOption("--extractor-args", "youtube:player_client=$playerClient")
                    }
                }
                val response = YoutubeDL.getInstance().execute(request)
                val raw = response.out.trim()
                val jsonLine = raw.lines().lastOrNull { it.trimStart().startsWith("{") }
                    ?: throw IllegalStateException("No video metadata returned for this URL.")
                parseInspectedVideo(url, JSONObject(jsonLine))
            }
            if (attempt.isSuccess) {
                return@runCatching attempt.getOrThrow()
            }
            lastError = attempt.exceptionOrNull()
            Log.w(TAG, "inspectUrl attempt #$idx (client=$playerClient) failed", lastError)
        }
        throw lastError ?: IllegalStateException("Failed to inspect video URL.")
    }

    private fun parseInspectedVideo(url: String, obj: JSONObject): InspectedVideo {
        val entry = if (obj.has("entries") && !obj.isNull("entries")) {
            val arr = obj.getJSONArray("entries")
            if (arr.length() > 0) arr.getJSONObject(0) else obj
        } else {
            obj
        }

        val title = entry.optString("title").ifBlank { "Video Download" }
        val extractor = entry.optString("extractor_key")
            .ifBlank { entry.optString("extractor").ifBlank { "Video" } }
        val uploader = entry.optString("uploader").ifBlank { entry.optString("channel") }
        val duration = entry.optDouble("duration", 0.0).toLong()
        val thumbnail = entry.optString("thumbnail").takeIf { it.isNotBlank() }

        return InspectedVideo(
            url = entry.optString("webpage_url").ifBlank { url },
            title = title,
            extractor = extractor,
            uploader = uploader,
            durationSeconds = duration,
            thumbnailUrl = thumbnail,
            options = buildOptionsFromJson(entry)
        )
    }

    private fun buildOptionsFromJson(entry: JSONObject): List<VideoFormatOption> {
        val formatsArr = entry.optJSONArray("formats")
        val bestByHeight = linkedMapOf<Int, Pair<String, Long>>()
        var bestAudioBytes = 0L

        if (formatsArr != null) {
            for (i in 0 until formatsArr.length()) {
                val f = formatsArr.optJSONObject(i) ?: continue
                val vcodec = f.optString("vcodec", "none")
                val acodec = f.optString("acodec", "none")
                val bytes = f.optLong("filesize", 0L).takeIf { it > 0L }
                    ?: f.optLong("filesize_approx", 0L)

                if (vcodec == "none" && acodec != "none") {
                    if (bytes > bestAudioBytes) bestAudioBytes = bytes
                    continue
                }
                if (vcodec != "none") {
                    val height = f.optInt("height", 0)
                    val fid = f.optString("format_id", "")
                    if (height > 0 && fid.isNotBlank()) {
                        val hasAudioAlready = acodec != "none"
                        val estTotal = if (hasAudioAlready) bytes else (bytes + bestAudioBytes)
                        val ext = f.optString("ext", "")
                        val existing = bestByHeight[height]
                        val scoreBoost = ext == "mp4" || vcodec.startsWith("avc")
                        if (existing == null || (scoreBoost && estTotal > 0L)) {
                            bestByHeight[height] = fid to estTotal
                        }
                    }
                }
            }
        }

        val sortedHeights = bestByHeight.keys.sortedDescending()
        val videoOpts = if (sortedHeights.isNotEmpty()) {
            sortedHeights.map { h ->
                val (_, estBytes) = bestByHeight.getValue(h)
                val qTag = when {
                    h >= 2160 -> "${h}p 4K"
                    h >= 1440 -> "${h}p QHD"
                    h >= 1080 -> "${h}p Full HD"
                    h >= 720 -> "${h}p HD"
                    else -> "${h}p"
                }
                val formatExpr = "bestvideo[height<=$h][ext=mp4]+bestaudio[ext=m4a]/" +
                    "bestvideo[height<=$h]+bestaudio/best[height<=$h]/best"
                VideoFormatOption(
                    id = "v_$h",
                    isVideo = true,
                    label = "$qTag (MP4 — Video + Audio)",
                    subLabel = "Single merged MP4 file · Resumable",
                    formatExpr = formatExpr,
                    outputExt = "mp4",
                    height = h,
                    estimatedBytes = estBytes
                )
            }
        } else {
            listOf(1080, 720, 480, 360).map { h ->
                VideoFormatOption(
                    id = "v_$h",
                    isVideo = true,
                    label = "${h}p (MP4 — Video + Audio)",
                    subLabel = "Best stream up to ${h}p merged with audio",
                    formatExpr = "bestvideo[height<=$h]+bestaudio[ext=m4a]/bestvideo[height<=$h]+bestaudio/best[height<=$h]/best",
                    outputExt = "mp4",
                    height = h,
                    estimatedBytes = 0L
                )
            }
        }

        val audioBase = bestAudioBytes
        val audioOpts = listOf(
            VideoFormatOption(
                id = "a_m4a",
                isVideo = false,
                label = "M4A (AAC High — Best Audio)",
                subLabel = "Original high-bitrate AAC audio track",
                formatExpr = "bestaudio[ext=m4a]/bestaudio/best",
                outputExt = "m4a",
                height = 0,
                estimatedBytes = audioBase,
                isAudioOnly = true,
                audioBitrateOpt = "0"
            ),
            VideoFormatOption(
                id = "a_mp3_320",
                isVideo = false,
                label = "MP3 320 kbps",
                subLabel = "Maximum compatibility MP3 audio",
                formatExpr = "bestaudio[ext=m4a]/bestaudio/best",
                outputExt = "mp3",
                height = 0,
                estimatedBytes = if (audioBase > 0) (audioBase * 1.2).toLong() else 0L,
                isAudioOnly = true,
                audioBitrateOpt = "320K"
            ),
            VideoFormatOption(
                id = "a_mp3_192",
                isVideo = false,
                label = "MP3 192 kbps (Balanced)",
                subLabel = "Great quality & compact size",
                formatExpr = "bestaudio[ext=m4a]/bestaudio/best",
                outputExt = "mp3",
                height = 0,
                estimatedBytes = if (audioBase > 0) (audioBase * 0.85).toLong() else 0L,
                isAudioOnly = true,
                audioBitrateOpt = "192K"
            ),
            VideoFormatOption(
                id = "a_mp3_128",
                isVideo = false,
                label = "MP3 128 kbps",
                subLabel = "Smallest MP3 audio size",
                formatExpr = "bestaudio[ext=m4a]/bestaudio/best",
                outputExt = "mp3",
                height = 0,
                estimatedBytes = if (audioBase > 0) (audioBase * 0.6).toLong() else 0L,
                isAudioOnly = true,
                audioBitrateOpt = "128K"
            )
        )

        return videoOpts + audioOpts
    }

    fun sanitizeFilename(raw: String, maxLen: Int = 96): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), " ").trim()
        return cleaned.ifBlank { "video" }.take(maxLen).trim()
    }

    fun executeDownload(
        context: Context,
        processId: String,
        url: String,
        targetPathWithoutExt: String,
        formatExpr: String,
        isAudioOnly: Boolean,
        outputExt: String,
        audioBitrateOpt: String?,
        onProgress: (VideoProgress) -> Unit
    ): Result<String> = runCatching {
        ensureUpdatedIfNeeded(context, force = false)

        val strategies: List<Pair<String?, String>> = if (isYouTubeUrl(url)) {
            listOf(
                "android,web_safari" to formatExpr,
                "android_vr,tv,mweb" to formatExpr,
                "android" to if (isAudioOnly) "bestaudio/best" else "bestvideo+bestaudio/best"
            )
        } else {
            listOf(null to formatExpr)
        }

        var lastErr: Throwable? = null
        for ((idx, strategy) in strategies.withIndex()) {
            val (client, expr) = strategy
            if (idx > 0 && isYouTubeUrl(url)) {
                // Force a fresh yt-dlp update (nightly fallback) before retrying after 403/failure
                ensureUpdatedIfNeeded(context, force = true, preferNightly = true)
            }
            val attempt = runCatching {
                val request = YoutubeDLRequest(url).apply {
                    addOption("-f", expr)
                    addOption("-o", "$targetPathWithoutExt.%(ext)s")
                    addOption("--continue")
                    addOption("--no-playlist")
                    addOption("--newline")
                    addOption("--no-mtime")
                    addOption("--no-update")
                    addOption("--force-ipv4")
                    addOption("--geo-bypass")
                    addOption("--retries", "3")
                    if (!client.isNullOrBlank()) {
                        addOption("--extractor-args", "youtube:player_client=$client")
                    }
                    if (isAudioOnly) {
                        addOption("-x")
                        addOption("--audio-format", outputExt)
                        if (!audioBitrateOpt.isNullOrBlank()) {
                            addOption("--audio-quality", audioBitrateOpt)
                        }
                    } else {
                        addOption("--merge-output-format", "mp4")
                        addOption("--remux-video", "mp4")
                    }
                }

                YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
                    onProgress(VideoProgress(progress, etaInSeconds, line ?: ""))
                }

                val expectedFile = File("$targetPathWithoutExt.$outputExt")
                if (expectedFile.exists()) return@runCatching expectedFile.absolutePath

                val parent = expectedFile.parentFile
                val prefix = File(targetPathWithoutExt).name
                val matched = parent?.listFiles()?.firstOrNull {
                    it.isFile && it.name.startsWith(prefix) && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl")
                }
                matched?.absolutePath ?: expectedFile.absolutePath
            }

            if (attempt.isSuccess) {
                return@runCatching attempt.getOrThrow()
            }
            val err = attempt.exceptionOrNull()
            lastErr = err
            if (err is InterruptedException) break
            Log.w(TAG, "executeDownload attempt #$idx (client=$client) failed", err)
        }
        throw IllegalStateException(condenseError(lastErr?.message))
    }

    fun condenseError(raw: String?): String {
        if (raw.isNullOrBlank()) return "Video download failed"
        val errLine = raw.lines()
            .map { it.trim() }
            .lastOrNull { it.startsWith("ERROR:", ignoreCase = true) }
        if (!errLine.isNullOrBlank()) {
            return errLine.removePrefix("ERROR:").trim()
        }
        return raw.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("WARNING:") && !it.startsWith("To suppress") && !it.startsWith("Run \"yt-dlp") && !it.startsWith("It is strongly") }
            .lastOrNull()
            ?: raw.take(180)
    }

    fun pauseProcess(processId: String) {
        runCatching {
            YoutubeDL.getInstance().destroyProcessById(processId)
        }.onFailure {
            Log.w(TAG, "destroyProcessById($processId) failed", it)
        }
    }

    fun updateExtractor(context: Context): Result<String> = runCatching {
        ensureUpdatedIfNeeded(context, force = true, preferNightly = true)
    }
}
