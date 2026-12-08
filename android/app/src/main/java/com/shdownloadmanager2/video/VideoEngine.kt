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

            val res = runCatching {
                YoutubeDL.getInstance().updateYoutubeDL(appCtx)
            }
            if (res.isSuccess) {
                val statusName = res.getOrNull()?.name ?: "DONE"
                prefs.edit().putLong(KEY_LAST_UPDATE_MS, System.currentTimeMillis()).apply()
                updatedThisSession = true
                Log.i(TAG, "yt-dlp update succeeded: $statusName")
                "yt-dlp updated ($statusName)"
            } else {
                val err = res.exceptionOrNull()
                Log.w(TAG, "yt-dlp update attempt failed", err)
                err?.message ?: "Update failed"
            }
        }
    }

    private fun isYouTubeUrl(url: String): Boolean {
        val low = url.lowercase()
        return low.contains("youtube.com") || low.contains("youtu.be")
    }

    private fun isInstagramUrl(url: String): Boolean {
        return url.lowercase().contains("instagram.com")
    }

    private fun instagramEmbedUrl(url: String): String? {
        val match = Regex("""https?://(?:www\.)?instagram\.com/(?:reel|reels|p|tv)/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
            .find(url) ?: return null
        val code = match.groupValues.getOrNull(1) ?: return null
        return "https://www.instagram.com/p/$code/embed/"
    }

    private data class FormatCandidate(
        val formatId: String,
        val hasAudio: Boolean,
        val estTotalBytes: Long,
        val score: Int
    )

    private data class YtProfile(
        val url: String,
        val playerClient: String?,
        val useRemoteEjs: Boolean
    )

    private fun applyCommonOptions(
        context: Context,
        request: YoutubeDLRequest,
        url: String,
        playerClient: String?,
        useRemoteEjs: Boolean
    ) {
        val ytdlpCache = File(context.cacheDir, "ytdlp_cache").apply { mkdirs() }
        request.addOption("--cache-dir", ytdlpCache.absolutePath)
        request.addOption("--no-playlist")
        request.addOption("--no-warnings")
        request.addOption("--no-update")
        request.addOption("--force-ipv4")
        request.addOption("--geo-bypass")
        if (useRemoteEjs && isYouTubeUrl(url)) {
            request.addOption("--remote-components", "ejs:github")
        }
        CookieBridge.exportCookiesFile(context, url)?.let { cookieFile ->
            request.addOption("--cookies", cookieFile.absolutePath)
        }
        if (isInstagramUrl(url) || url.lowercase().contains("facebook.com") || url.lowercase().contains("fb.watch")) {
            request.addOption(
                "--user-agent",
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            )
        }
        if (!playerClient.isNullOrBlank()) {
            request.addOption("--extractor-args", "youtube:player_client=$playerClient")
        }
    }

    fun inspectUrl(context: Context, url: String): Result<InspectedVideo> = runCatching {
        ensureUpdatedIfNeeded(context, force = false)

        val candidates: List<YtProfile> = when {
            isYouTubeUrl(url) -> listOf(
                YtProfile(url, null, useRemoteEjs = true),
                YtProfile(url, "tv,web_safari,android_vr", useRemoteEjs = true),
                YtProfile(url, "android_vr,tv", useRemoteEjs = false),
                YtProfile(url, null, useRemoteEjs = false)
            )
            isInstagramUrl(url) -> listOfNotNull(
                YtProfile(url, null, useRemoteEjs = false),
                instagramEmbedUrl(url)?.let { YtProfile(it, null, useRemoteEjs = false) }
            )
            else -> listOf(YtProfile(url, null, useRemoteEjs = false))
        }

        var bestPartial: InspectedVideo? = null
        var lastError: Throwable? = null
        for ((idx, profile) in candidates.withIndex()) {
            if (idx > 0 && bestPartial == null) {
                ensureUpdatedIfNeeded(context, force = true, preferNightly = true)
            }
            val attempt = runCatching {
                val request = YoutubeDLRequest(profile.url).apply {
                    addOption("--dump-single-json")
                    applyCommonOptions(context, this, profile.url, profile.playerClient, profile.useRemoteEjs)
                }
                val response = YoutubeDL.getInstance().execute(request)
                val raw = response.out.trim()
                val jsonLine = raw.lines().lastOrNull { it.trimStart().startsWith("{") }
                    ?: throw IllegalStateException("No video metadata returned for this URL.")
                parseInspectedVideo(url, JSONObject(jsonLine), profile.playerClient, profile.useRemoteEjs)
            }
            if (attempt.isSuccess) {
                val parsed = attempt.getOrThrow()
                val videoCount = parsed.options.count { it.isVideo }
                if (!isYouTubeUrl(url) || videoCount > 1) {
                    return@runCatching parsed
                }
                // Only 1 resolution (likely 360p without EJS): save as fallback and try next profile
                if (bestPartial == null || videoCount > bestPartial.options.count { it.isVideo }) {
                    bestPartial = parsed
                }
            } else {
                lastError = attempt.exceptionOrNull()
                Log.w(TAG, "inspectUrl attempt #$idx (client=${profile.playerClient}, ejs=${profile.useRemoteEjs}) failed", lastError)
            }
        }
        bestPartial ?: throw IllegalStateException(condenseError(lastError?.message))
    }

    private fun parseInspectedVideo(
        url: String,
        obj: JSONObject,
        playerClient: String?,
        useRemoteEjs: Boolean
    ): InspectedVideo {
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
            playerClient = playerClient,
            useRemoteEjs = useRemoteEjs,
            options = buildOptionsFromJson(entry)
        )
    }

    private fun buildOptionsFromJson(entry: JSONObject): List<VideoFormatOption> {
        val formatsArr = entry.optJSONArray("formats")
        val bestByHeight = linkedMapOf<Int, FormatCandidate>()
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
                        var score = 0
                        if (ext == "mp4") score += 4
                        if (vcodec.startsWith("avc")) score += 3
                        if (hasAudioAlready) score += 2
                        if (estTotal > 0L) score += 1
                        val existing = bestByHeight[height]
                        if (existing == null || score > existing.score) {
                            bestByHeight[height] = FormatCandidate(fid, hasAudioAlready, estTotal, score)
                        }
                    }
                }
            }
        }

        val sortedHeights = bestByHeight.keys.sortedDescending()
        val videoOpts = if (sortedHeights.isNotEmpty()) {
            sortedHeights.map { h ->
                val cand = bestByHeight.getValue(h)
                val qTag = when {
                    h >= 4320 -> "${h}p 8K"
                    h >= 2160 -> "${h}p 4K"
                    h >= 1440 -> "${h}p QHD"
                    h >= 1080 -> "${h}p Full HD"
                    h >= 720 -> "${h}p HD"
                    else -> "${h}p"
                }
                val formatExpr = if (cand.hasAudio) {
                    "${cand.formatId}/bv*[height<=$h][ext=mp4]+ba[ext=m4a]/bv*[height<=$h]+ba/b[height<=$h]/bv*+ba/b"
                } else {
                    "${cand.formatId}+ba[ext=m4a]/${cand.formatId}+ba/bv*[height<=$h][ext=mp4]+ba[ext=m4a]/bv*[height<=$h]+ba/b[height<=$h]/bv*+ba/b"
                }
                VideoFormatOption(
                    id = "v_$h",
                    isVideo = true,
                    label = "$qTag (MP4 — Video + Audio)",
                    subLabel = "Single merged MP4 file · Resumable",
                    formatExpr = formatExpr,
                    outputExt = "mp4",
                    height = h,
                    estimatedBytes = cand.estTotalBytes
                )
            }
        } else {
            listOf(1080, 720, 480, 360).map { h ->
                VideoFormatOption(
                    id = "v_$h",
                    isVideo = true,
                    label = "${h}p (MP4 — Video + Audio)",
                    subLabel = "Best stream up to ${h}p merged with audio",
                    formatExpr = "bv*[height<=$h]+ba[ext=m4a]/bv*[height<=$h]+ba/b[height<=$h]/bv*+ba/b",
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
                formatExpr = "ba[ext=m4a]/ba/b",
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
                formatExpr = "ba/b",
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
                formatExpr = "ba/b",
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
                formatExpr = "ba/b",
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
        preferredClient: String? = null,
        preferredRemoteEjs: Boolean = true,
        onProgress: (VideoProgress) -> Unit
    ): Result<String> = runCatching {
        ensureUpdatedIfNeeded(context, force = false)

        val safeFallbackExpr = if (isAudioOnly) "ba/b" else "bv*+ba/b"
        val strategies: List<Triple<String?, Boolean, String>> = if (isYouTubeUrl(url)) {
            listOf(
                Triple(preferredClient, preferredRemoteEjs, formatExpr),
                Triple(null, true, safeFallbackExpr),
                Triple("tv,web_safari,android_vr", true, safeFallbackExpr),
                Triple("android_vr,tv", false, safeFallbackExpr),
                Triple(null, false, if (isAudioOnly) "b" else "b")
            ).distinct()
        } else {
            listOf(
                Triple(null, false, formatExpr),
                Triple(null, false, safeFallbackExpr)
            )
        }

        var lastErr: Throwable? = null
        for ((idx, strategy) in strategies.withIndex()) {
            val (client, useEjs, expr) = strategy
            if (idx > 0 && isYouTubeUrl(url)) {
                ensureUpdatedIfNeeded(context, force = true, preferNightly = true)
            }
            val attempt = runCatching {
                val request = YoutubeDLRequest(url).apply {
                    addOption("-f", expr)
                    addOption("-o", "$targetPathWithoutExt.%(ext)s")
                    addOption("--continue")
                    addOption("--newline")
                    addOption("--no-mtime")
                    addOption("--retries", "3")
                    applyCommonOptions(context, this, url, client, useEjs)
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
