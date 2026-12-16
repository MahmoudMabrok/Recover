package top.mo3ta.recover.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import top.mo3ta.recover.ui.RecoveryViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: RecoveryViewModel,
    onBack: () -> Unit,
    onPickScanFolder: () -> Unit,
    onPickDestination: () -> Unit,
    onQuickPickFolder: (String) -> Unit = {},
    onOpenRecoveryFolder: () -> Unit = {},
) {
    val settings by viewModel.settings.collectAsState()
    val context = LocalContext.current
    var confirmClear by remember { mutableStateOf(false) }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear scan results?") },
            text = { Text("This deletes the saved scan index only. Your actual files are not touched. Recovery history is kept.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearScanData()
                        confirmClear = false
                    },
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("Scanning", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SettingSwitchRow(
                        title = "Compute file hashes (SHA-256)",
                        subtitle = "Slows the scan but lets you spot exact duplicates.",
                        checked = settings.computeHashes,
                        onCheckedChange = { viewModel.setComputeHashes(it) },
                    )
                    SettingSwitchRow(
                        title = "Deep integrity analysis",
                        subtitle = "Checks magic bytes and end markers: flags truncated/corrupt files, detects type mismatches (renamed files), and trims trailing garbage on recovery. Slower on large libraries.",
                        checked = settings.deepAnalyze,
                        onCheckedChange = { viewModel.setDeepAnalyze(it) },
                    )
                    SettingSwitchRow(
                        title = "Include hidden files",
                        subtitle = "Also scan files and folders whose names start with a dot.",
                        checked = settings.includeHidden,
                        onCheckedChange = { viewModel.setIncludeHidden(it) },
                    )
                }
            }

            Text("Folders to scan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (settings.scanFolders.isEmpty()) {
                        Text(
                            "None selected. The media library is scanned by default; add folders such as DCIM or Download copies to also find unindexed files there.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        settings.scanFolders.forEach { uriString ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    displayTreeName(context, uriString),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { viewModel.removeScanFolder(uriString) }) {
                                    Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove folder")
                                }
                            }
                        }
                    }
                    OutlinedButton(onClick = onPickScanFolder, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Add folder to scan")
                    }
                    androidx.compose.foundation.layout.Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        androidx.compose.material3.FilterChip(
                            selected = false,
                            onClick = { onQuickPickFolder("primary:DCIM") },
                            label = { Text("DCIM") },
                        )
                        androidx.compose.material3.FilterChip(
                            selected = false,
                            onClick = { onQuickPickFolder("primary:Pictures") },
                            label = { Text("Pictures") },
                        )
                        androidx.compose.material3.FilterChip(
                            selected = false,
                            onClick = { onQuickPickFolder("primary:Download") },
                            label = { Text("Download") },
                        )
                    }
                }
            }

            Text("Recovery", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (settings.destination == null) {
                            "No recovery folder chosen yet."
                        } else {
                            "Recovering into: ${displayTreeName(context, settings.destination!!)}/Mo3ta-Recover/"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = onPickDestination, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Restore, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text(if (settings.destination == null) "Choose recovery folder" else "Change recovery folder")
                    }
                    if (settings.destination != null) {
                        OutlinedButton(onClick = onOpenRecoveryFolder, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text("Open recovery folder")
                        }
                        TextButton(onClick = { viewModel.setDestination(null) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Forget recovery folder")
                        }
                    }
                }
            }

            Text("Data", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedButton(onClick = { confirmClear = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.DeleteOutline, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Clear scan results")
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("About Mo3ta-Recover 1.2.0", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Mo3ta-Recover finds photos, videos, audio and documents that are in Android trash (Android 11+), missing from the media index, or left in folders you select. " +
                            "Deep analysis checks file signatures and end markers. Disk-image carving (Home → Carve a disk image) extracts files from a .img/.dd image you provide — no root needed. " +
                            "Direct raw-disk reading still requires a rooted device and is intentionally not included: on stock Android the system blocks it, and this app works for everyone without root.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
