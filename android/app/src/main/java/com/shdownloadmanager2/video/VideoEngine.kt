package com.shdownloadmanager2.video

import android.content.Context
import android.util.Log
import com.shdownloadmanager2.data.InspectedVideo
import com.shdownloadmanager2.data.VideoFormatOption
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class VideoProgress(
    val percent: Float,
    val etaSeconds: Long,
    val statusLine: String
)

object VideoEngine {
    private const val TAG = "VideoEngine"

    fun inspectUrl(url: String): Result<InspectedVideo> = runCatching {
        val request = YoutubeDLRequest(url).apply {
            addOption("--dump-single-json")
            addOption("--no-playlist")
            addOption("--no-warnings")
            addOption("--ignore-errors")
        }
        val response = YoutubeDL.getInstance().execute(request)
        val raw = response.out.trim()
        val jsonLine = raw.lines().lastOrNull { it.trimStart().startsWith("{") }
            ?: throw IllegalStateException("No video metadata returned for this URL.")
        val obj = JSONObject(jsonLine)
        // Playlist/entry wrapper support (e.g. Instagram carousel / Facebook single post)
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

        val options = buildOptionsFromJson(entry)
        InspectedVideo(
            url = entry.optString("webpage_url").ifBlank { url },
            title = title,
            extractor = extractor,
            uploader = uploader,
            durationSeconds = duration,
            thumbnailUrl = thumbnail,
            options = options
        )
    }

    private fun buildOptionsFromJson(entry: JSONObject): List<VideoFormatOption> {
        val formatsArr = entry.optJSONArray("formats")
        val bestByHeight = linkedMapOf<Int, Pair<String, Long>>() // height -> (format_id, total est bytes)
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
                        // Prefer mp4/h264 or larger clear stream per height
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
                val (fid, estBytes) = bestByHeight.getValue(h)
                val qTag = when {
                    h >= 2160 -> "${h}p 4K"
                    h >= 1440 -> "${h}p QHD"
                    h >= 1080 -> "${h}p Full HD"
                    h >= 720 -> "${h}p HD"
                    else -> "${h}p"
                }
                // CRITICAL: Always force merged Video+Audio into ONE playable .mp4 file
                val formatExpr = "$fid+bestaudio[ext=m4a]/$fid+bestaudio/" +
                    "bestvideo[height<=$h]+bestaudio[ext=m4a]/" +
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
            // Standard preset ladder if site only exposes adaptive/playlist streams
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
                formatExpr = "bestaudio/best",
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
                formatExpr = "bestaudio/best",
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
                formatExpr = "bestaudio/best",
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
        processId: String,
        url: String,
        targetPathWithoutExt: String,
        formatExpr: String,
        isAudioOnly: Boolean,
        outputExt: String,
        audioBitrateOpt: String?,
        onProgress: (VideoProgress) -> Unit
    ): Result<String> = runCatching {
        val request = YoutubeDLRequest(url).apply {
            addOption("-f", formatExpr)
            addOption("-o", "$targetPathWithoutExt.%(ext)s")
            addOption("--continue")
            addOption("--no-playlist")
            addOption("--newline")
            addOption("--no-mtime")
            if (isAudioOnly) {
                addOption("-x")
                addOption("--audio-format", outputExt)
                if (!audioBitrateOpt.isNullOrBlank()) {
                    addOption("--audio-quality", audioBitrateOpt)
                }
            } else {
                // Single playable MP4 with video + audio merged by FFmpeg
                addOption("--merge-output-format", "mp4")
                addOption("--remux-video", "mp4")
            }
        }

        YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
            onProgress(VideoProgress(progress, etaInSeconds, line ?: ""))
        }

        val expectedFile = File("$targetPathWithoutExt.$outputExt")
        if (expectedFile.exists()) return@runCatching expectedFile.absolutePath

        // Fallback search in parent directory if yt-dlp chose an alternate container
        val parent = expectedFile.parentFile
        val prefix = File(targetPathWithoutExt).name
        val matched = parent?.listFiles()?.firstOrNull {
            it.isFile && it.name.startsWith(prefix) && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl")
        }
        matched?.absolutePath ?: expectedFile.absolutePath
    }

    fun pauseProcess(processId: String) {
        runCatching {
            YoutubeDL.getInstance().destroyProcessById(processId)
        }.onFailure {
            Log.w(TAG, "destroyProcessById($processId) failed", it)
        }
    }

    fun updateExtractor(context: Context): Result<String> = runCatching {
        val status = YoutubeDL.getInstance().updateYoutubeDL(context)
        String.format(Locale.US, "yt-dlp update result: %s", status?.name ?: "OK")
    }
}
