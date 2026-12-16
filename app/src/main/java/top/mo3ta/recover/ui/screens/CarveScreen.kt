package top.mo3ta.recover.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import top.mo3ta.recover.ui.RecoveryViewModel
import top.mo3ta.recover.ui.ScanUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CarveScreen(
    viewModel: RecoveryViewModel,
    onBack: () -> Unit,
    onPickImageFile: () -> Unit,
    onOpenResults: () -> Unit,
) {
    val source by viewModel.carveSource.collectAsState()
    val state by viewModel.carveState.collectAsState()
    val running = state is ScanUiState.Running

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Carve disk image") },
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
            Spacer(Modifier.height(4.dp))
            Text(
                "Advanced recovery without root",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Choose a disk-image file (.img, .dd, raw dump) — for example one created on a PC, " +
                    "extracted from a backup, or exported from another tool. Mo3ta-Recover scans it on this device " +
                    "for JPEG, PNG, WebP, WAV, SQLite, MP4, PDF and ZIP signatures and lists every file it can carve out. " +
                    "Nothing is uploaded; large images are streamed, not loaded into memory.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (source == null) {
                        Text("No disk image selected yet.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text(source!!.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (source!!.sizeBytes >= 0) formatSize(source!!.sizeBytes) else "Size unknown",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = onPickImageFile,
                        enabled = !running,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.FolderOpen, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text(if (source == null) "Pick disk image file" else "Pick a different file")
                    }
                }
            }

            when (val current = state) {
                is ScanUiState.Running -> {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(56.dp))
                        Text(current.progress.phase, style = MaterialTheme.typography.titleMedium)
                        OutlinedButton(onClick = { viewModel.cancelCarve() }) {
                            Text("Cancel carving")
                        }
                    }
                }
                is ScanUiState.Done -> {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Carving complete — ${current.found} file(s) found.",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "Open Results and use the “Carved” filter. Recovering a carved file extracts just that segment from the image.",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Button(onClick = onOpenResults, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Filled.Search, contentDescription = null)
                                Spacer(Modifier.size(8.dp))
                                Text("View carved results")
                            }
                        }
                    }
                }
                is ScanUiState.Failed -> {
                    Text("Carving failed: ${current.message}", color = MaterialTheme.colorScheme.error)
                }
                ScanUiState.Cancelled -> {
                    Text("Carving cancelled.", style = MaterialTheme.typography.bodyMedium)
                }
                ScanUiState.Idle -> Unit
            }

            Button(
                onClick = { viewModel.startCarve() },
                enabled = source != null && !running,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Start carving")
            }

            Text(
                "Notes: carving by signature cannot restore file names or folder structure — carved files get generated names. " +
                    "A candidate without its end marker is flagged “possibly truncated”. Keep the source image file in place until you have recovered what you need.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
