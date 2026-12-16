package top.mo3ta.recover.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.ui.RecoveryViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: RecoveryViewModel,
    onRequestPermissions: () -> Unit,
    onPickScanFolder: () -> Unit,
    onQuickPickFolder: (String) -> Unit,
    onOpenCarve: () -> Unit,
    onStartScan: () -> Unit,
    onOpenResults: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val hasAccess by viewModel.hasAccess.collectAsState()
    val files by viewModel.files.collectAsState()
    val settings by viewModel.settings.collectAsState()

    val trashedCount = files.count { it.status == FileStatus.TRASHED }
    val orphanedCount = files.count { it.status == FileStatus.ORPHANED || it.status == FileStatus.HIDDEN }
    val totalSize = files.sumOf { it.sizeBytes }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Mo3ta-Recover") },
                actions = {
                    IconButton(onClick = onOpenHistory) {
                        Icon(Icons.Filled.History, contentDescription = "Recovery history")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(Modifier.height(4.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp),
                )
                Spacer(Modifier.size(12.dp))
                Column {
                    Text(
                        "Find & recover lost files",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Photos, videos and documents from trash, unindexed files and selected folders.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (!hasAccess) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Storage access needed", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Mo3ta-Recover reads your media library only on this device to find recoverable files. Nothing is uploaded. " +
                                "You can also grant access to specific folders instead, below.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(onClick = onRequestPermissions, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Search, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text("Allow media access")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatCard(
                    label = "Files found",
                    value = files.size.toString(),
                    modifier = Modifier.weight(1f),
                )
                StatCard(
                    label = "Data",
                    value = formatSize(totalSize),
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatCard(
                    label = "In trash",
                    value = trashedCount.toString(),
                    modifier = Modifier.weight(1f),
                )
                StatCard(
                    label = "Not indexed",
                    value = orphanedCount.toString(),
                    modifier = Modifier.weight(1f),
                )
            }

            Button(
                onClick = onStartScan,
                enabled = hasAccess,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Start scan", style = MaterialTheme.typography.titleMedium)
            }
            if (!hasAccess) {
                Text(
                    "Allow media access (above) or pick a folder below to enable scanning.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedButton(
                onClick = onPickScanFolder,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Filled.FolderOpen, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Add a folder to scan (${settings.scanFolders.size} selected)")
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Advanced: carve a disk image (no root)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Pick a disk-image file (.img/.dd/raw dump) made on a PC or extracted with a backup tool. " +
                            "Mo3ta-Recover carves photos (JPEG/PNG/WebP), audio (WAV), SQLite databases, MP4 videos, PDFs and ZIPs out of it by their signatures. " +
                            "Results appear in the scan list marked “Carved”.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = onOpenCarve, modifier = Modifier.fillMaxWidth()) {
                        Text("Carve a disk image")
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Quick-pick a folder to scan", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(selected = false, onClick = { onQuickPickFolder("primary:DCIM") }, label = { Text("DCIM") })
                    FilterChip(selected = false, onClick = { onQuickPickFolder("primary:Pictures") }, label = { Text("Pictures") })
                    FilterChip(selected = false, onClick = { onQuickPickFolder("primary:Download") }, label = { Text("Download") })
                    FilterChip(selected = false, onClick = { onQuickPickFolder("primary:Movies") }, label = { Text("Movies") })
                    FilterChip(selected = false, onClick = { onQuickPickFolder("primary:") }, label = { Text("Internal storage") })
                }
                Text(
                    "Tip: enable “Include hidden files” in Settings, then scan DCIM to also catch .thumbnails leftovers. " +
                        "PDFs and other documents in Download are only visible after you add that folder (use the Download quick-pick).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (files.isNotEmpty()) {
                OutlinedButton(onClick = onOpenResults, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Search, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text("View last scan results")
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.size(8.dp))
                        Text("Honest limits", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        "Modern Android encrypts storage and may erase truly deleted files quickly (TRIM), so permanently deleted files often cannot be brought back without root. " +
                            "Mo3ta-Recover focuses on what is still recoverable: trash items, files missing from the media index, leftover copies in folders and caches. " +
                            "Recovered files are copied to a folder you choose — originals are never deleted.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(
            Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
