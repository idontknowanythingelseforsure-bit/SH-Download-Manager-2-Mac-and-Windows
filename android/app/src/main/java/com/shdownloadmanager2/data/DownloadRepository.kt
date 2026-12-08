package com.shdownloadmanager2.data

import android.content.Context
import android.util.Log
import com.shdownloadmanager2.native.NativeBridge
import com.shdownloadmanager2.service.DownloadForegroundService
import com.shdownloadmanager2.storage.FileActions
import com.shdownloadmanager2.video.VideoEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class DownloadRepository(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("shdm_prefs", Context.MODE_PRIVATE)

    private val _downloads = MutableStateFlow<List<DownloadItem>>(emptyList())
    val downloads: StateFlow<List<DownloadItem>> = _downloads.asStateFlow()

    private val _themeMode = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString("theme_mode", ThemeMode.SYSTEM.name)!!) }
            .getOrDefault(ThemeMode.SYSTEM)
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _defaultConnections = MutableStateFlow(prefs.getInt("default_connections", 8))
    val defaultConnections: StateFlow<Int> = _defaultConnections.asStateFlow()

    private val _speedLimitMbps = MutableStateFlow(prefs.getInt("speed_limit_mbps", 0))
    val speedLimitMbps: StateFlow<Int> = _speedLimitMbps.asStateFlow()

    private val _adBlockEnabled = MutableStateFlow(prefs.getBoolean("ad_block", true))
    val adBlockEnabled: StateFlow<Boolean> = _adBlockEnabled.asStateFlow()

    private val _mergeVideoAudio = MutableStateFlow(prefs.getBoolean("merge_video_audio", true))
    val mergeVideoAudio: StateFlow<Boolean> = _mergeVideoAudio.asStateFlow()

    private val _queues = MutableStateFlow(loadQueues())
    val queues: StateFlow<List<DownloadQueue>> = _queues.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val videoItems = ConcurrentHashMap<String, DownloadItem>()
    private val rustItemsCache = ConcurrentHashMap<String, DownloadItem>()
    private val activeVideoJobs = ConcurrentHashMap<String, Job>()
    private var lastSnapshotError: String? = null

    init {
        loadSavedVideoItems()
        val limit = _speedLimitMbps.value
        if (limit > 0) {
            runCatching { NativeBridge.nativeSetGlobalSpeedLimit(limit.toLong() * 1024L * 1024L) }
        }
        startPollingLoop()
    }

    private fun startPollingLoop() {
        scope.launch {
            while (isActive) {
                refreshMergedDownloads()
                delay(700L)
            }
        }
    }

    private fun refreshMergedDownloads() {
        val snapRes = runCatching { NativeBridge.nativeGetSnapshot() }
        val rawJson = snapRes.getOrNull()
        val snapErr = snapRes.exceptionOrNull()?.message
        if (rawJson != null) {
            val root = runCatching { JSONObject(rawJson) }.getOrNull()
            if (root != null && root.optBoolean("ok", false)) {
                lastSnapshotError = null
                val parsed = parseRustSnapshot(root)
                rustItemsCache.clear()
                parsed.forEach { rustItemsCache[it.id] = it }
            } else {
                val err = root?.optString("error")?.takeIf { it.isNotBlank() } ?: "Snapshot error"
                if (err != lastSnapshotError) {
                    lastSnapshotError = err
                    Log.w(TAG, "Rust snapshot failed: $err")
                    _messages.tryEmit(err)
                }
            }
        } else if (!snapErr.isNullOrBlank() && snapErr != lastSnapshotError) {
            lastSnapshotError = snapErr
            Log.w(TAG, "NativeBridge.nativeGetSnapshot threw: $snapErr")
            _messages.tryEmit(snapErr)
        }

        val merged = (rustItemsCache.values + videoItems.values)
            .sortedByDescending { it.createdAtMs }
        _downloads.value = merged

        val active = merged.filter {
            it.status == DownloadStatus.DOWNLOADING ||
                it.status == DownloadStatus.PROBING ||
                it.status == DownloadStatus.MUXING
        }
        val totalSpeed = active.sumOf { it.speedBps }
        DownloadForegroundService.sync(context, active.size, Formatters.speed(totalSpeed))
    }

    private fun parseRustSnapshot(root: JSONObject): List<DownloadItem> {
        val arr = root.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<DownloadItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            runCatching { parseRustItem(o) }
                .onSuccess { out += it }
                .onFailure { Log.w(TAG, "Skipping malformed download record #$i", it) }
        }
        return out
    }

    private fun parseRustItem(o: JSONObject): DownloadItem {
        val url = o.optString("url")
        val rawKind = o.optString("kind")
        val kind = when {
            rawKind == "torrent" -> DownloadKind.TORRENT
            url.startsWith("ftp://", ignoreCase = true) || url.startsWith("ftps://", ignoreCase = true) -> DownloadKind.FTP
            else -> DownloadKind.HTTP
        }
        val status = when (o.optString("status")) {
            "probing" -> DownloadStatus.PROBING
            "downloading" -> DownloadStatus.DOWNLOADING
            "paused" -> DownloadStatus.PAUSED
            "checking" -> DownloadStatus.CHECKING
            "finished" -> DownloadStatus.FINISHED
            "failed" -> DownloadStatus.FAILED
            else -> DownloadStatus.PAUSED
        }
        val destPath = o.optString("destPath")
        val folderPath = o.optString("folderPath")
            .ifBlank { File(destPath).parentFile?.absolutePath ?: FileActions.defaultBaseDownloadDir(context).absolutePath }
        return DownloadItem(
            id = o.optString("id"),
            kind = kind,
            status = status,
            title = o.optString("title").ifBlank { "Download" },
            url = url,
            destPath = destPath,
            folderPath = folderPath,
            totalBytes = if (o.isNull("totalBytes")) 0L else o.optLong("totalBytes", 0L),
            downloadedBytes = o.optLong("downloadedBytes", 0L),
            speedBps = o.optLong("speedBps", 0L),
            etaSeconds = if (o.isNull("etaSeconds")) null else o.optLong("etaSeconds"),
            resumable = o.optBoolean("resumable", true),
            connections = o.optInt("connections", _defaultConnections.value),
            activeConnections = o.optInt("activeConnections", 0),
            error = if (o.isNull("error")) null else o.optString("error"),
            createdAtMs = o.optLong("createdAtMs", 0L),
            torrentHash = if (o.isNull("torrentHash")) null else o.optString("torrentHash"),
            peersLive = o.optInt("peersLive", 0),
            peersSeen = o.optInt("peersSeen", 0),
            uploadedBytes = o.optLong("uploadedBytes", 0L),
            mimeType = FileActions.guessMimeType(destPath)
        )
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        prefs.edit().putString("theme_mode", mode.name).apply()
    }

    fun setDefaultConnections(count: Int) {
        val clamped = count.coerceIn(1, 16)
        _defaultConnections.value = clamped
        prefs.edit().putInt("default_connections", clamped).apply()
    }

    fun setSpeedLimitMbps(mbps: Int) {
        val clamped = mbps.coerceAtLeast(0)
        _speedLimitMbps.value = clamped
        prefs.edit().putInt("speed_limit_mbps", clamped).apply()
        val bps = if (clamped == 0) 0L else clamped.toLong() * 1024L * 1024L
        scope.launch {
            runCatching { NativeBridge.nativeSetGlobalSpeedLimit(bps) }
        }
    }

    fun setAdBlockEnabled(enabled: Boolean) {
        _adBlockEnabled.value = enabled
        prefs.edit().putBoolean("ad_block", enabled).apply()
    }

    fun setMergeVideoAudio(enabled: Boolean) {
        _mergeVideoAudio.value = enabled
        prefs.edit().putBoolean("merge_video_audio", enabled).apply()
    }

    suspend fun startHttpOrFtpDownload(
        url: String,
        fileName: String? = null,
        connections: Int = _defaultConnections.value
    ): Result<String> = withContext(Dispatchers.IO) {
        val destDir = FileActions.subfolderFor(context, "Files").absolutePath
        val payload = JSONObject().apply {
            put("url", url.trim())
            put("destDir", destDir)
            if (!fileName.isNullOrBlank()) put("fileName", fileName.trim())
            put("connections", connections.coerceIn(1, 16))
        }
        val respRaw = NativeBridge.nativeStartDownload(payload.toString())
        val resp = JSONObject(respRaw)
        if (resp.optBoolean("ok", false)) {
            resp.optJSONObject("item")?.let {
                runCatching { parseRustItem(it) }.getOrNull()?.let { parsed ->
                    rustItemsCache[parsed.id] = parsed
                }
            }
            refreshMergedDownloads()
            _messages.tryEmit("Download started")
            Result.success(resp.optString("id"))
        } else {
            val err = resp.optString("error", "Failed to start download")
            _messages.tryEmit(err)
            Result.failure(IllegalStateException(err))
        }
    }

    suspend fun inspectVideo(url: String): Result<InspectedVideo> = withContext(Dispatchers.IO) {
        VideoEngine.inspectUrl(context, url.trim())
    }

    fun startVideoDownload(video: InspectedVideo, option: VideoFormatOption) {
        val sub = if (option.isAudioOnly) "Music" else "Videos"
        val folder = FileActions.subfolderFor(context, sub)
        val safeTitle = VideoEngine.sanitizeFilename(video.title)
        val qTag = if (option.isAudioOnly) {
            option.outputExt.uppercase() + (option.audioBitrateOpt?.let { "_$it" } ?: "")
        } else {
            "${option.height}p"
        }
        val baseNoExt = File(folder, "${safeTitle}_$qTag").absolutePath
        val expectedPath = "$baseNoExt.${option.outputExt}"
        val id = "vid_${UUID.randomUUID().toString().take(8)}"

        val item = DownloadItem(
            id = id,
            kind = if (option.isAudioOnly) DownloadKind.AUDIO_ONLY else DownloadKind.VIDEO_MUXED,
            status = DownloadStatus.DOWNLOADING,
            title = "${safeTitle}_$qTag.${option.outputExt}",
            url = video.url,
            destPath = expectedPath,
            folderPath = folder.absolutePath,
            totalBytes = option.estimatedBytes,
            downloadedBytes = 0L,
            speedBps = 0L,
            etaSeconds = null,
            resumable = true,
            connections = 4,
            activeConnections = 1,
            error = null,
            createdAtMs = System.currentTimeMillis(),
            formatSpec = option.formatExpr,
            isAudioOnly = option.isAudioOnly,
            audioExt = option.outputExt,
            audioBitrateOpt = option.audioBitrateOpt,
            playerClient = video.playerClient,
            useRemoteEjs = video.useRemoteEjs,
            mimeType = FileActions.guessMimeType(expectedPath)
        )
        videoItems[id] = item
        saveVideoItems()
        refreshMergedDownloads()
        launchVideoWorker(item, baseNoExt, option.audioBitrateOpt)
        _messages.tryEmit("Started ${option.label}")
    }

    private fun launchVideoWorker(item: DownloadItem, targetNoExt: String, audioBitrateOpt: String?) {
        activeVideoJobs[item.id]?.cancel()
        val job = scope.launch {
            var lastBytes = item.downloadedBytes
            var lastTick = System.currentTimeMillis()
            val res = VideoEngine.executeDownload(
                context = context,
                processId = item.id,
                url = item.url,
                targetPathWithoutExt = targetNoExt,
                formatExpr = item.formatSpec ?: "bv*+ba/b",
                isAudioOnly = item.isAudioOnly,
                outputExt = item.audioExt,
                audioBitrateOpt = audioBitrateOpt,
                preferredClient = item.playerClient,
                preferredRemoteEjs = item.useRemoteEjs
            ) { vp ->
                val cur = videoItems[item.id] ?: return@executeDownload
                if (cur.status == DownloadStatus.PAUSED) return@executeDownload
                val now = System.currentTimeMillis()
                val pct = vp.percent.coerceIn(0f, 100f)
                val partFile = File("$targetNoExt.${cur.audioExt}.part")
                val diskBytes = if (partFile.exists()) {
                    partFile.length()
                } else if (cur.totalBytes > 0L) {
                    (cur.totalBytes * (pct / 100f)).toLong()
                } else {
                    0L
                }
                val dt = ((now - lastTick) / 1000.0).coerceAtLeast(0.4)
                val speed = if (diskBytes > lastBytes) ((diskBytes - lastBytes) / dt).toLong() else cur.speedBps
                if (now - lastTick >= 800L) {
                    lastBytes = diskBytes
                    lastTick = now
                }
                val isMuxing = vp.statusLine.contains("Merger", true) ||
                    vp.statusLine.contains("ExtractAudio", true) ||
                    pct >= 99.5f
                val computedTotal = if (partFile.exists() && pct > 2f && diskBytes > 0L) {
                    (diskBytes / (pct / 100f)).toLong()
                } else {
                    cur.totalBytes
                }
                videoItems[item.id] = cur.copy(
                    status = if (isMuxing) DownloadStatus.MUXING else DownloadStatus.DOWNLOADING,
                    totalBytes = computedTotal,
                    downloadedBytes = diskBytes,
                    speedBps = speed.coerceAtLeast(0L),
                    etaSeconds = if (vp.etaSeconds > 0) vp.etaSeconds else null,
                    error = null
                )
            }

            val latest = videoItems[item.id] ?: return@launch
            if (latest.status == DownloadStatus.PAUSED) {
                saveVideoItems()
                refreshMergedDownloads()
                return@launch
            }

            res.onSuccess { finalPath ->
                val finalFile = File(finalPath)
                val actualSize = if (finalFile.exists()) finalFile.length() else latest.totalBytes
                FileActions.scanMediaFile(context, finalPath)
                videoItems[item.id] = latest.copy(
                    status = DownloadStatus.FINISHED,
                    destPath = finalPath,
                    folderPath = finalFile.parentFile?.absolutePath ?: latest.folderPath,
                    title = finalFile.name,
                    totalBytes = actualSize,
                    downloadedBytes = actualSize,
                    speedBps = 0L,
                    etaSeconds = 0L,
                    error = null,
                    mimeType = FileActions.guessMimeType(finalPath)
                )
                saveVideoItems()
                refreshMergedDownloads()
                _messages.tryEmit("Completed: ${finalFile.name}")
            }.onFailure { err ->
                val currentAfter = videoItems[item.id] ?: return@onFailure
                if (currentAfter.status != DownloadStatus.PAUSED) {
                    val conciseErr = VideoEngine.condenseError(err.message)
                    videoItems[item.id] = currentAfter.copy(
                        status = DownloadStatus.FAILED,
                        speedBps = 0L,
                        error = conciseErr
                    )
                    saveVideoItems()
                    refreshMergedDownloads()
                    _messages.tryEmit("Failed: $conciseErr")
                }
            }
        }
        activeVideoJobs[item.id] = job
    }

    fun pauseDownload(id: String) {
        val vItem = videoItems[id]
        if (vItem != null) {
            videoItems[id] = vItem.copy(status = DownloadStatus.PAUSED, speedBps = 0L)
            VideoEngine.pauseProcess(id)
            activeVideoJobs.remove(id)?.cancel()
            saveVideoItems()
            refreshMergedDownloads()
            _messages.tryEmit("Paused (resumable)")
            return
        }
        scope.launch {
            runCatching { NativeBridge.nativePauseDownload(id) }
            refreshMergedDownloads()
        }
    }

    fun resumeDownload(id: String) {
        val vItem = videoItems[id]
        if (vItem != null) {
            val baseNoExt = File(vItem.folderPath, File(vItem.destPath).nameWithoutExtension).absolutePath
            val resumed = vItem.copy(status = DownloadStatus.DOWNLOADING, error = null)
            videoItems[id] = resumed
            saveVideoItems()
            refreshMergedDownloads()
            launchVideoWorker(resumed, baseNoExt, vItem.audioBitrateOpt)
            _messages.tryEmit("Resumed video download")
            return
        }
        scope.launch {
            runCatching { NativeBridge.nativeResumeDownload(id) }
            refreshMergedDownloads()
        }
    }

    fun pauseAll() {
        val snapshot = _downloads.value
        snapshot.filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.PROBING }
            .forEach { pauseDownload(it.id) }
    }

    fun resumeAll() {
        val snapshot = _downloads.value
        snapshot.filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
            .forEach { resumeDownload(it.id) }
    }

    fun removeDownload(id: String, deleteFiles: Boolean) {
        val vItem = videoItems.remove(id)
        if (vItem != null) {
            VideoEngine.pauseProcess(id)
            activeVideoJobs.remove(id)?.cancel()
            if (deleteFiles) {
                runCatching {
                    File(vItem.destPath).delete()
                    File("${vItem.destPath}.part").delete()
                }
            }
            saveVideoItems()
            refreshMergedDownloads()
            return
        }
        scope.launch {
            runCatching { NativeBridge.nativeRemoveDownload(id, deleteFiles) }
            refreshMergedDownloads()
        }
    }

    fun setItemConnections(id: String, connections: Int) {
        val clamped = connections.coerceIn(1, 16)
        val vItem = videoItems[id]
        if (vItem != null) {
            videoItems[id] = vItem.copy(connections = clamped)
            saveVideoItems()
            refreshMergedDownloads()
            return
        }
        scope.launch {
            runCatching { NativeBridge.nativeSetDownloadConnections(id, clamped) }
            refreshMergedDownloads()
        }
    }

    suspend fun lookupTorrent(source: String, isFilePath: Boolean): Result<InspectedTorrent> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = source.trim()
            var effectiveSource = trimmed
            var effectiveIsFile = isFilePath
            if (!isFilePath && (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true))) {
                val cacheDir = File(context.cacheDir, "torrents").apply { mkdirs() }
                val tmpFile = File(cacheDir, "remote_${System.currentTimeMillis()}.torrent")
                java.net.URL(trimmed).openStream().use { input ->
                    tmpFile.outputStream().use { output -> input.copyTo(output) }
                }
                effectiveSource = tmpFile.absolutePath
                effectiveIsFile = true
            }

            val raw = NativeBridge.nativeLookupTorrent(effectiveSource, effectiveIsFile)
            val root = JSONObject(raw)
            if (!root.optBoolean("ok", false)) {
                throw IllegalStateException(root.optString("error", "Torrent lookup failed"))
            }
            val filesArr = root.optJSONArray("files") ?: JSONArray()
            val files = ArrayList<TorrentFileEntry>(filesArr.length())
            for (i in 0 until filesArr.length()) {
                val f = filesArr.getJSONObject(i)
                files += TorrentFileEntry(
                    index = f.optInt("index", i),
                    path = f.optString("path"),
                    sizeBytes = f.optLong("size", 0L),
                    selected = true
                )
            }
            val resolvedTorrentPath = root.optString("torrentPath").ifBlank { effectiveSource }
            InspectedTorrent(
                source = trimmed,
                torrentPath = resolvedTorrentPath,
                isFilePath = effectiveIsFile,
                infoHash = root.optString("infoHash"),
                name = root.optString("name").ifBlank { "Torrent" },
                totalBytes = root.optLong("totalSize", 0L),
                files = files
            )
        }
    }

    suspend fun addTorrent(
        torrent: InspectedTorrent,
        selectedIndices: List<Int>
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val destDir = FileActions.subfolderFor(context, "Torrents").absolutePath
            val req = JSONObject().apply {
                put("torrentPath", torrent.torrentPath)
                put("destDir", destDir)
                put("selectedIndices", JSONArray(selectedIndices))
                put("paused", false)
            }
            val raw = NativeBridge.nativeAddTorrent(req.toString())
            val root = JSONObject(raw)
            if (!root.optBoolean("ok", false)) {
                throw IllegalStateException(root.optString("error", "Failed to add torrent"))
            }
            root.optJSONObject("item")?.let {
                runCatching { parseRustItem(it) }.getOrNull()?.let { parsed ->
                    rustItemsCache[parsed.id] = parsed
                }
            }
            refreshMergedDownloads()
            _messages.tryEmit("Torrent added: ${torrent.name}")
            Unit
        }
    }

    fun updateQueue(updated: DownloadQueue) {
        val next = _queues.value.map { if (it.id == updated.id) updated else it }
        _queues.value = next
        saveQueues(next)
    }

    fun runQueueNow(queueId: String) {
        resumeAll()
        _messages.tryEmit("Started queue transfers")
    }

    fun notifyMessage(msg: String) {
        _messages.tryEmit(msg)
    }

    suspend fun updateYtDlp(): String = withContext(Dispatchers.IO) {
        val res = VideoEngine.updateExtractor(context)
        val msg = res.getOrElse { it.message ?: "Update failed" }
        _messages.tryEmit(msg)
        msg
    }

    private fun saveVideoItems() {
        runCatching {
            val arr = JSONArray()
            videoItems.values.forEach { item ->
                val obj = JSONObject().apply {
                    put("id", item.id)
                    put("kind", item.kind.name)
                    put(
                        "status",
                        if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.MUXING) {
                            DownloadStatus.PAUSED.name
                        } else {
                            item.status.name
                        }
                    )
                    put("title", item.title)
                    put("url", item.url)
                    put("destPath", item.destPath)
                    put("folderPath", item.folderPath)
                    put("totalBytes", item.totalBytes)
                    put("downloadedBytes", item.downloadedBytes)
                    put("createdAtMs", item.createdAtMs)
                    put("formatSpec", item.formatSpec ?: "")
                    put("isAudioOnly", item.isAudioOnly)
                    put("audioExt", item.audioExt)
                    put("audioBitrateOpt", item.audioBitrateOpt ?: "")
                    put("playerClient", item.playerClient ?: "")
                    put("useRemoteEjs", item.useRemoteEjs)
                    put("mimeType", item.mimeType)
                    put("error", item.error ?: "")
                }
                arr.put(obj)
            }
            prefs.edit().putString("video_items", arr.toString()).apply()
        }
    }

    private fun loadSavedVideoItems() {
        val raw = prefs.getString("video_items", null) ?: return
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                val destPath = o.optString("destPath")
                val status = runCatching { DownloadStatus.valueOf(o.optString("status")) }
                    .getOrDefault(DownloadStatus.PAUSED)
                val kind = runCatching { DownloadKind.valueOf(o.optString("kind")) }
                    .getOrDefault(DownloadKind.VIDEO_MUXED)
                videoItems[id] = DownloadItem(
                    id = id,
                    kind = kind,
                    status = status,
                    title = o.optString("title"),
                    url = o.optString("url"),
                    destPath = destPath,
                    folderPath = o.optString("folderPath"),
                    totalBytes = o.optLong("totalBytes", 0L),
                    downloadedBytes = o.optLong("downloadedBytes", 0L),
                    speedBps = 0L,
                    etaSeconds = null,
                    resumable = true,
                    connections = 4,
                    activeConnections = 0,
                    error = o.optString("error").takeIf { it.isNotBlank() },
                    createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis()),
                    formatSpec = o.optString("formatSpec").takeIf { it.isNotBlank() },
                    isAudioOnly = o.optBoolean("isAudioOnly", false),
                    audioExt = o.optString("audioExt", "mp4"),
                    audioBitrateOpt = o.optString("audioBitrateOpt").takeIf { it.isNotBlank() },
                    playerClient = o.optString("playerClient").takeIf { it.isNotBlank() },
                    useRemoteEjs = o.optBoolean("useRemoteEjs", true),
                    mimeType = o.optString("mimeType", FileActions.guessMimeType(destPath))
                )
            }
        }
    }

    private fun saveQueues(list: List<DownloadQueue>) {
        val arr = JSONArray()
        list.forEach { q ->
            arr.put(JSONObject().apply {
                put("id", q.id)
                put("name", q.name)
                put("startHour", q.startHour)
                put("startMinute", q.startMinute)
                put("stopHour", q.stopHour)
                put("stopMinute", q.stopMinute)
                put("scheduleEnabled", q.scheduleEnabled)
                put("wifiOnly", q.wifiOnly)
                put("startOnAppOpen", q.startOnAppOpen)
                put("retryInterrupted", q.retryInterrupted)
                put("maxConcurrent", q.maxConcurrent)
                put("daysMask", JSONArray(q.daysMask))
            })
        }
        prefs.edit().putString("queues_json", arr.toString()).apply()
    }

    private fun loadQueues(): List<DownloadQueue> {
        val raw = prefs.getString("queues_json", null)
        if (!raw.isNullOrBlank()) {
            val parsed = runCatching {
                val arr = JSONArray(raw)
                val out = ArrayList<DownloadQueue>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val daysArr = o.optJSONArray("daysMask")
                    val days = if (daysArr != null && daysArr.length() == 7) {
                        List(7) { idx -> daysArr.optBoolean(idx, true) }
                    } else List(7) { true }
                    out += DownloadQueue(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        startHour = o.optInt("startHour", 1),
                        startMinute = o.optInt("startMinute", 0),
                        stopHour = o.optInt("stopHour", 7),
                        stopMinute = o.optInt("stopMinute", 0),
                        scheduleEnabled = o.optBoolean("scheduleEnabled", false),
                        wifiOnly = o.optBoolean("wifiOnly", true),
                        startOnAppOpen = o.optBoolean("startOnAppOpen", true),
                        retryInterrupted = o.optBoolean("retryInterrupted", true),
                        maxConcurrent = o.optInt("maxConcurrent", 3),
                        daysMask = days
                    )
                }
                out
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
        }
        return listOf(
            DownloadQueue(id = "main", name = "Main download queue", scheduleEnabled = false),
            DownloadQueue(id = "night", name = "Nighttime large files", startHour = 2, stopHour = 6, scheduleEnabled = true)
        )
    }

    companion object {
        private const val TAG = "DownloadRepository"
        val VIDEO_HOST_HINTS = listOf(
            "youtube.com", "youtu.be", "m.youtube.com",
            "facebook.com", "fb.watch", "m.facebook.com",
            "instagram.com", "tiktok.com", "vimeo.com", "x.com", "twitter.com",
            "twitch.tv", "dailymotion.com", "reddit.com"
        )

        fun looksLikeVideoPage(url: String): Boolean {
            val low = url.lowercase()
            return VIDEO_HOST_HINTS.any { low.contains(it) }
        }
    }
}
