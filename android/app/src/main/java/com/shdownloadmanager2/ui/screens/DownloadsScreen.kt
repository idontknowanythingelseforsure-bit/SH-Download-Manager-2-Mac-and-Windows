package com.shdownloadmanager2.ui.screens

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.shdownloadmanager2.R
import com.shdownloadmanager2.data.DownloadItem
import com.shdownloadmanager2.data.DownloadKind
import com.shdownloadmanager2.data.DownloadStatus
import com.shdownloadmanager2.data.Formatters
import com.shdownloadmanager2.data.ThemeMode

private enum class DownloadFilter(val label: String) {
    ALL("All"),
    DOWNLOADING("Downloading"),
    UNFINISHED("Unfinished"),
    FINISHED("Finished")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    downloads: List<DownloadItem>,
    themeMode: ThemeMode,
    onToggleTheme: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onToggleItemPause: (DownloadItem) -> Unit,
    onOpenDetail: (DownloadItem) -> Unit,
    onOpenWith: (DownloadItem) -> Unit,
    onOpenFolder: (DownloadItem) -> Unit,
    onDelete: (DownloadItem, Boolean) -> Unit,
    onAddUrlClick: () -> Unit,
    onAddVideoClick: () -> Unit,
    onAddTorrentClick: () -> Unit
) {
    var filter by remember { mutableStateOf(DownloadFilter.ALL) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showAddSheet by remember { mutableStateOf(false) }

    val activeItems = downloads.filter {
        it.status == DownloadStatus.DOWNLOADING ||
            it.status == DownloadStatus.PROBING ||
            it.status == DownloadStatus.MUXING
    }
    val pausedCount = downloads.count { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED }
    val finishedCount = downloads.count { it.status == DownloadStatus.FINISHED }
    val totalSpeed = activeItems.sumOf { it.speedBps }
    val totalDone = downloads.sumOf { it.downloadedBytes }
    val totalSize = downloads.sumOf { it.totalBytes }
    val anyActive = activeItems.isNotEmpty()

    val filtered = remember(downloads, filter, searchQuery) {
        downloads.filter { d ->
            val matchFilter = when (filter) {
                DownloadFilter.ALL -> true
                DownloadFilter.DOWNLOADING -> d.status == DownloadStatus.DOWNLOADING || d.status == DownloadStatus.PROBING || d.status == DownloadStatus.MUXING
                DownloadFilter.UNFINISHED -> d.status != DownloadStatus.FINISHED
                DownloadFilter.FINISHED -> d.status == DownloadStatus.FINISHED
            }
            val matchSearch = searchQuery.isBlank() || d.title.contains(searchQuery, ignoreCase = true)
            matchFilter && matchSearch
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(18.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "New Download")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Top App Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .size(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Downloads",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = {
                    searchOpen = !searchOpen
                    if (!searchOpen) searchQuery = ""
                }) {
                    Icon(
                        imageVector = if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = "Search"
                    )
                }
                IconButton(onClick = onToggleTheme) {
                    Icon(
                        imageVector = if (themeMode == ThemeMode.DARK) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        contentDescription = "Switch Theme"
                    )
                }
            }

            if (searchOpen) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search downloads...") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp, top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                // Hero Transfer Rate Card
                item {
                    val heroGradient = Brush.linearGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.secondaryContainer,
                            MaterialTheme.colorScheme.surface
                        )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(heroGradient)
                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(24.dp))
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = "Transfer rate",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = Formatters.speed(totalSpeed),
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            OutlinedButton(
                                onClick = { if (anyActive) onPauseAll() else onResumeAll() },
                                shape = CircleShape
                            ) {
                                Text(if (anyActive) "Pause all" else "Resume all", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        val aggFraction = if (totalSize > 0L) (totalDone.toFloat() / totalSize.toFloat()).coerceIn(0f, 1f) else 0f
                        LinearProgressIndicator(
                            progress = { aggFraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "${activeItems.size} downloading · $pausedCount paused · ${Formatters.bytes(totalDone)} of ${Formatters.bytes(totalSize)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Filter Chips Row
                item {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val counts = mapOf(
                            DownloadFilter.ALL to downloads.size,
                            DownloadFilter.DOWNLOADING to activeItems.size,
                            DownloadFilter.UNFINISHED to (downloads.size - finishedCount),
                            DownloadFilter.FINISHED to finishedCount
                        )
                        items(DownloadFilter.entries) { f ->
                            val selected = filter == f
                            FilterChip(
                                selected = selected,
                                onClick = { filter = f },
                                leadingIcon = if (selected) {
                                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                                label = { Text("${f.label} (${counts[f] ?: 0})", fontWeight = FontWeight.SemiBold) },
                                shape = RoundedCornerShape(12.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary
                                )
                            )
                        }
                    }
                }

                if (filtered.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "No downloads yet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Tap + to add a URL, YouTube/FB/IG video, or Torrent.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(filtered, key = { it.id }) { item ->
                        DownloadCardRow(
                            item = item,
                            onClick = { onOpenDetail(item) },
                            onTogglePause = { onToggleItemPause(item) },
                            onOpenWith = { onOpenWith(item) },
                            onOpenFolder = { onOpenFolder(item) },
                            onDelete = { deleteFiles -> onDelete(item, deleteFiles) }
                        )
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        ModalBottomSheet(onDismissRequest = { showAddSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("New Download", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                AddOptionTile(
                    title = "Add HTTP / FTP URL",
                    subtitle = "Multi-connection accelerated & resumable",
                    icon = Icons.Rounded.Link,
                    tint = MaterialTheme.colorScheme.primary
                ) {
                    showAddSheet = false
                    onAddUrlClick()
                }
                AddOptionTile(
                    title = "Download Video (YouTube / FB / IG)",
                    subtitle = "Choose quality · Video+Audio merged into 1 MP4 or Audio only",
                    icon = Icons.Rounded.VideoLibrary,
                    tint = Color(0xFF16A34A)
                ) {
                    showAddSheet = false
                    onAddVideoClick()
                }
                AddOptionTile(
                    title = "Add Torrent / Magnet link",
                    subtitle = "Open magnet link or .torrent file and pick files",
                    icon = Icons.Rounded.Download,
                    tint = Color(0xFF7C3AED)
                ) {
                    showAddSheet = false
                    onAddTorrentClick()
                }
                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun AddOptionTile(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = tint)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DownloadCardRow(
    item: DownloadItem,
    onClick: () -> Unit,
    onTogglePause: () -> Unit,
    onOpenWith: () -> Unit,
    onOpenFolder: () -> Unit,
    onDelete: (Boolean) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    val (badgeBg, badgeFg) = when (item.kind) {
        DownloadKind.VIDEO_MUXED -> Color(0xFFDCFCE7) to Color(0xFF15803D)
        DownloadKind.AUDIO_ONLY -> Color(0xFFFCE7F3) to Color(0xFFBE185D)
        DownloadKind.TORRENT -> Color(0xFFEDE9FE) to Color(0xFF6D28D9)
        DownloadKind.FTP -> Color(0xFFCFFAFE) to Color(0xFF0E7490)
        DownloadKind.HTTP -> Color(0xFFE0F2FE) to Color(0xFF0369A1)
    }

    val isFinished = item.status == DownloadStatus.FINISHED
    val isActive = item.status == DownloadStatus.DOWNLOADING ||
        item.status == DownloadStatus.PROBING ||
        item.status == DownloadStatus.MUXING

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = item.badgeText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = badgeFg
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val sub = when (item.status) {
                    DownloadStatus.FINISHED -> "Complete · ${Formatters.bytes(item.totalBytes)}"
                    DownloadStatus.MUXING -> "Merging video + audio with FFmpeg..."
                    DownloadStatus.FAILED -> "Failed · ${item.error ?: "Tap to retry"}"
                    DownloadStatus.PAUSED -> "Paused · ${item.progressPercent}% · ${Formatters.bytes(item.downloadedBytes)} / ${Formatters.bytes(item.totalBytes)}"
                    else -> "${item.progressPercent}% · ${Formatters.bytes(item.downloadedBytes)} / ${Formatters.bytes(item.totalBytes)}"
                }
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.status == DownloadStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isFinished) {
                IconButton(onClick = onOpenWith, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Open with", tint = MaterialTheme.colorScheme.primary)
                }
                IconButton(onClick = onOpenFolder, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = "Open file location", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.size(36.dp)
                ) {
                    IconButton(onClick = onTogglePause) {
                        Icon(
                            imageVector = if (isActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isActive) "Pause" else "Resume",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "More")
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    if (isFinished) {
                        DropdownMenuItem(
                            text = { Text("Open with...") },
                            leadingIcon = { Icon(Icons.Rounded.PlayArrow, contentDescription = null) },
                            onClick = { menuExpanded = false; onOpenWith() }
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text(if (isActive) "Pause" else "Resume") },
                            leadingIcon = { Icon(if (isActive) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = null) },
                            onClick = { menuExpanded = false; onTogglePause() }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Open file location") },
                        leadingIcon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
                        onClick = { menuExpanded = false; onOpenFolder() }
                    )
                    DropdownMenuItem(
                        text = { Text("Remove from list") },
                        leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                        onClick = { menuExpanded = false; onDelete(false) }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete file & entry") },
                        leadingIcon = { Icon(Icons.Rounded.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menuExpanded = false; onDelete(true) }
                    )
                }
            }
        }

        if (!isFinished) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(
                    progress = { item.progressFraction },
                    modifier = Modifier
                        .weight(1f)
                        .height(5.dp)
                        .clip(CircleShape),
                    color = if (item.status == DownloadStatus.PAUSED) Color(0xFFF59E0B) else MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (isActive) "${Formatters.speed(item.speedBps)} · ${Formatters.eta(item.etaSeconds)}" else item.status.name.lowercase().replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
