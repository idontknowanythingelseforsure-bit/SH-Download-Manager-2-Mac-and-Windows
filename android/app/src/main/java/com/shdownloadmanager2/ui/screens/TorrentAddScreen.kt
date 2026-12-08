package com.shdownloadmanager2.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shdownloadmanager2.data.Formatters
import com.shdownloadmanager2.data.InspectedTorrent
import com.shdownloadmanager2.data.TorrentFileEntry
import com.shdownloadmanager2.storage.FileActions
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TorrentAddScreen(
    initialSource: String = "",
    onBack: () -> Unit,
    onLookup: suspend (source: String, isFilePath: Boolean) -> Result<InspectedTorrent>,
    onAddTorrent: suspend (InspectedTorrent, List<Int>) -> Result<Unit>
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var sourceInput by remember { mutableStateOf(initialSource) }
    var isFileSource by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var inspected by remember { mutableStateOf<InspectedTorrent?>(null) }
    val files = remember { mutableStateListOf<TorrentFileEntry>() }

    fun runLookup(src: String, asFile: Boolean) {
        if (src.isBlank()) return
        loading = true
        errorMsg = null
        scope.launch {
            onLookup(src.trim(), asFile).onSuccess { t ->
                inspected = t
                files.clear()
                files.addAll(t.files)
            }.onFailure { err ->
                errorMsg = err.message ?: "Torrent metadata lookup failed"
            }
            loading = false
        }
    }

    val torrentFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val copied = FileActions.copyUriToTempFile(context, uri, "picked.torrent")
            if (copied != null) {
                sourceInput = copied.absolutePath
                isFileSource = true
                runLookup(copied.absolutePath, true)
            } else {
                errorMsg = "Could not read selected .torrent file"
            }
        }
    }

    LaunchedEffect(initialSource) {
        if (initialSource.isNotBlank() && inspected == null) {
            val looksFile = !initialSource.startsWith("magnet:", ignoreCase = true) && !initialSource.startsWith("http", ignoreCase = true)
            isFileSource = looksFile
            runLookup(initialSource, looksFile)
        }
    }

    val selectedFiles = files.filter { it.selected }
    val selectedBytes = selectedFiles.sumOf { it.sizeBytes }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add torrent", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        bottomBar = {
            val current = inspected
            if (current != null) {
                Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                    Button(
                        enabled = selectedFiles.isNotEmpty() && !loading,
                        onClick = {
                            loading = true
                            scope.launch {
                                val indices = selectedFiles.map { it.index }
                                val res = onAddTorrent(current, indices)
                                loading = false
                                res.onSuccess { onBack() }
                                    .onFailure { errorMsg = it.message ?: "Failed to add torrent" }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Text(
                            "Download ${selectedFiles.size} selected (${Formatters.bytes(selectedBytes)})",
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
                OutlinedTextField(
                    value = sourceInput,
                    onValueChange = {
                        sourceInput = it
                        isFileSource = false
                    },
                    label = { Text("Magnet link or .torrent path") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = { runLookup(sourceInput, isFileSource) },
                        enabled = sourceInput.isNotBlank() && !loading,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Text("Look up")
                    }
                    OutlinedButton(
                        onClick = { torrentFilePicker.launch(arrayOf("application/x-bittorrent", "*/*")) },
                        enabled = !loading,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Text("Open .torrent")
                    }
                }
            }

            if (loading) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator()
                    }
                }
            }

            if (errorMsg != null) {
                item {
                    Surface(color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f), shape = RoundedCornerShape(14.dp)) {
                        Text(errorMsg ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                    }
                }
            }

            val current = inspected
            if (current != null && !loading) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                            .padding(14.dp)
                    ) {
                        Text(current.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "${files.size} files · ${Formatters.bytes(current.totalBytes)} total",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                item {
                    val allSelected = files.isNotEmpty() && files.all { it.selected }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Select all", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "Selected ${selectedFiles.size} files, ${Formatters.bytes(selectedBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = allSelected,
                            onCheckedChange = { checked ->
                                for (i in files.indices) {
                                    files[i] = files[i].copy(selected = checked)
                                }
                            }
                        )
                    }
                }

                itemsIndexed(files) { idx, entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                            .clickable { files[idx] = entry.copy(selected = !entry.selected) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.path, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(Formatters.bytes(entry.sizeBytes), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = entry.selected,
                            onCheckedChange = { checked -> files[idx] = entry.copy(selected = checked) }
                        )
                    }
                }
            }
        }
    }
}
