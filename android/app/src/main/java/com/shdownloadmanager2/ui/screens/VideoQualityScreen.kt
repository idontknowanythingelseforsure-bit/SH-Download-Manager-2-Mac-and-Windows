package com.shdownloadmanager2.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.shdownloadmanager2.data.Formatters
import com.shdownloadmanager2.data.InspectedVideo
import com.shdownloadmanager2.data.VideoFormatOption
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoQualityScreen(
    initialUrl: String,
    onBack: () -> Unit,
    onInspect: suspend (String) -> Result<InspectedVideo>,
    onStartVideoDownload: (InspectedVideo, VideoFormatOption) -> Unit,
    onOpenInBrowser: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var urlInput by remember { mutableStateOf(initialUrl) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var videoInfo by remember { mutableStateOf<InspectedVideo?>(null) }
    var selectedIdx by remember { mutableIntStateOf(0) }

    fun triggerInspect(target: String) {
        if (target.isBlank()) return
        loading = true
        errorMsg = null
        scope.launch {
            val res = onInspect(target.trim())
            loading = false
            res.onSuccess { info ->
                videoInfo = info
                val prefer1080 = info.options.indexOfFirst { it.isVideo && it.height == 1080 }
                val firstVid = info.options.indexOfFirst { it.isVideo }
                selectedIdx = when {
                    prefer1080 >= 0 -> prefer1080
                    firstVid >= 0 -> firstVid
                    else -> 0
                }
            }.onFailure { err ->
                errorMsg = err.message ?: "Failed to inspect video URL"
            }
        }
    }

    LaunchedEffect(initialUrl) {
        if (initialUrl.isNotBlank() && videoInfo == null) {
            triggerInspect(initialUrl)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Download video from a page", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        bottomBar = {
            val info = videoInfo
            val chosen = info?.options?.getOrNull(selectedIdx)
            if (info != null && chosen != null) {
                Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                    Button(
                        onClick = { onStartVideoDownload(info, chosen) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        val sizePart = if (chosen.estimatedBytes > 0L) " (${Formatters.bytes(chosen.estimatedBytes)})" else ""
                        Text(
                            text = "Download ${chosen.outputExt.uppercase()}$sizePart",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("YouTube, Facebook, Instagram or video link") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { triggerInspect(urlInput) },
                        enabled = !loading && urlInput.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.height(54.dp)
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = "Inspect")
                    }
                }
            }

            if (loading) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator()
                        Text("Inspecting video & audio streams...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            if (errorMsg != null) {
                item {
                    val errText = errorMsg ?: ""
                    val needsAuthHint = errText.contains("login", true) ||
                        errText.contains("cookies", true) ||
                        errText.contains("rate-limit", true) ||
                        urlInput.contains("instagram.com", true) ||
                        urlInput.contains("facebook.com", true)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = errText,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                        if (needsAuthHint && urlInput.isNotBlank()) {
                            OutlinedButton(
                                onClick = { onOpenInBrowser(urlInput.trim()) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("Sign in via Built-in Browser (Shares Cookies)")
                            }
                        }
                    }
                }
            }

            val info = videoInfo
            if (info != null && !loading) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (!info.thumbnailUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = info.thumbnailUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .width(104.dp)
                                    .height(66.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .width(104.dp)
                                    .height(66.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Movie, contentDescription = null)
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(info.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val dur = Formatters.duration(info.durationSeconds)
                            val meta = listOfNotNull(info.extractor.takeIf { it.isNotBlank() }, info.uploader.takeIf { it.isNotBlank() }, dur.takeIf { it.isNotBlank() })
                                .joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Color(0xFF16A34A), modifier = Modifier.size(14.dp))
                                Text("Video + Audio merged into 1 file", style = MaterialTheme.typography.labelSmall, color = Color(0xFF16A34A), fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                val firstAudioIdx = info.options.indexOfFirst { !it.isVideo }
                item {
                    Text(
                        text = "VIDEO QUALITY (MUXED MP4: VIDEO + AUDIO)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                itemsIndexed(info.options) { idx, opt ->
                    if (idx == firstAudioIdx) {
                        Text(
                            text = "AUDIO ONLY",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)
                        )
                    }
                    val selected = idx == selectedIdx
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface)
                            .border(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clickable { selectedIdx = idx }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(opt.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                            val est = if (opt.estimatedBytes > 0L) " · ~${Formatters.bytes(opt.estimatedBytes)}" else ""
                            Text(
                                text = "${opt.outputExt.uppercase()}$est · ${opt.subLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        RadioButton(selected = selected, onClick = { selectedIdx = idx })
                    }
                }
            }
        }
    }
}
