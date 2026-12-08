package com.shdownloadmanager2.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shdownloadmanager2.data.DownloadItem
import com.shdownloadmanager2.data.DownloadRepository
import com.shdownloadmanager2.storage.FileActions
import com.shdownloadmanager2.storage.TargetAppInfo
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenWithChooserSheet(
    item: DownloadItem,
    onDismiss: () -> Unit,
    onPickApp: (TargetAppInfo?) -> Unit
) {
    val context = LocalContext.current
    val apps = remember(item.destPath) {
        FileActions.queryAppsForFile(context, item.destPath, item.mimeType)
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(
                text = "OPEN WITH",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(14.dp))

            if (apps.isNotEmpty()) {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(apps, key = { "${it.packageName}/${it.activityName}" }) { app ->
                        TargetRowCard(
                            title = app.label,
                            subtitle = app.packageName,
                            icon = { Icon(Icons.Rounded.PlayCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                            actionLabel = "Open",
                            onClick = { onPickApp(app) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            OutlinedButton(
                onClick = { onPickApp(null) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.size(8.dp))
                Text("Android System Chooser")
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenFolderChooserSheet(
    item: DownloadItem,
    onDismiss: () -> Unit,
    onPickManager: (TargetAppInfo?) -> Unit,
    onOpenChildFile: (File) -> Unit
) {
    val context = LocalContext.current
    val managers = remember(item.folderPath) {
        FileActions.queryFileManagers(context, item.folderPath)
    }
    val dirFiles = remember(item.folderPath) {
        File(item.folderPath).listFiles()?.sortedByDescending { it.lastModified() }?.take(10) ?: emptyList()
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(
                text = "OPEN FILE LOCATION",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = item.folderPath,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.padding(10.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            if (managers.isNotEmpty()) {
                Text("Choose File Manager", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    managers.take(5).forEach { mgr ->
                        TargetRowCard(
                            title = mgr.label,
                            subtitle = mgr.packageName,
                            icon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.secondary) },
                            actionLabel = "Open",
                            onClick = { onPickManager(mgr) }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            Button(
                onClick = { onPickManager(null) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.size(8.dp))
                Text("Open with System File Manager")
            }

            if (dirFiles.isNotEmpty()) {
                Spacer(modifier = Modifier.height(14.dp))
                Text("Files in this folder", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.height(6.dp))
                dirFiles.take(4).forEach { f ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenChildFile(f) }
                            .padding(vertical = 6.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = f.name,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (f.absolutePath == item.destPath) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${(f.length() / (1024 * 1024)).coerceAtLeast(1)} MB",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun TargetRowCard(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    actionLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        icon()
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(actionLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun AddUrlDialog(
    initialUrl: String = "",
    defaultConnections: Int,
    onDismiss: () -> Unit,
    onStartDirect: (url: String, fileName: String?, connections: Int) -> Unit,
    onInspectVideo: (url: String) -> Unit,
    onInspectTorrent: (magnet: String) -> Unit
) {
    var url by remember { mutableStateOf(initialUrl) }
    var fileName by remember { mutableStateOf("") }
    var connSlider by remember { mutableFloatStateOf(defaultConnections.toFloat()) }

    val trimmed = url.trim()
    val isMagnet = trimmed.startsWith("magnet:", ignoreCase = true) || trimmed.endsWith(".torrent", ignoreCase = true)
    val isVideo = !isMagnet && DownloadRepository.looksLikeVideoPage(trimmed)

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Link, contentDescription = null) },
        title = { Text("Add Download URL") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("HTTP, HTTPS, FTP, YouTube/FB/IG or Magnet") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!isMagnet && !isVideo) {
                    OutlinedTextField(
                        value = fileName,
                        onValueChange = { fileName = it },
                        label = { Text("Custom file name (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Column {
                        Text(
                            text = "Connections: ${connSlider.roundToInt()} parallel chunks",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Slider(
                            value = connSlider,
                            onValueChange = { connSlider = it },
                            valueRange = 1f..16f,
                            steps = 14
                        )
                    }
                } else if (isVideo) {
                    Text(
                        text = "Video page detected — next step lets you choose video & audio quality (video+audio merged into 1 file).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Text(
                        text = "Magnet/Torrent detected — next step lets you choose files inside the torrent.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = trimmed.isNotEmpty(),
                onClick = {
                    when {
                        isMagnet -> onInspectTorrent(trimmed)
                        isVideo -> onInspectVideo(trimmed)
                        else -> onStartDirect(trimmed, fileName.ifBlank { null }, connSlider.roundToInt())
                    }
                }
            ) {
                Text(
                    when {
                        isMagnet -> "Inspect Torrent"
                        isVideo -> "Choose Quality"
                        else -> "Download"
                    }
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
