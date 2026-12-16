package top.mo3ta.recover.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
fun ScanScreen(
    viewModel: RecoveryViewModel,
    onDone: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.scanState.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.startScan()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Scanning") },
                actions = {
                    IconButton(onClick = { viewModel.cancelScan(); onBack() }) {
                        Icon(Icons.Filled.Close, contentDescription = "Cancel scan")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            when (val current = state) {
                is ScanUiState.Running -> {
                    CircularProgressIndicator(Modifier.size(72.dp))
                    Spacer(Modifier.height(24.dp))
                    Text(current.progress.phase, style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${current.progress.found} files found so far",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(16.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(24.dp))
                    OutlinedButton(onClick = { viewModel.cancelScan() }) {
                        Text("Cancel scan")
                    }
                }
                is ScanUiState.Done -> {
                    Icon(
                        Icons.Filled.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(72.dp),
                    )
                    Spacer(Modifier.height(24.dp))
                    Text("Scan complete", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Found ${current.found} file(s). Select the ones you want to recover.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (current.found == 0) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "No files found yet. If you just added or copied files, Android may still be " +
                                "indexing them — wait a few seconds and scan again. Documents in Download " +
                                "are only visible after you add that folder with the Download quick-pick.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    if (current.found == 0) {
                        OutlinedButton(
                            onClick = { viewModel.startScan() },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Search, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text("Scan again")
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
                        Text("View results")
                        Spacer(Modifier.size(8.dp))
                        Icon(Icons.Filled.ArrowForward, contentDescription = null)
                    }
                }
                is ScanUiState.Cancelled -> {
                    Text("Scan cancelled", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to home") }
                }
                is ScanUiState.Failed -> {
                    Icon(
                        Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(72.dp),
                    )
                    Spacer(Modifier.height(24.dp))
                    Text("Scan failed", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(current.message, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back to home") }
                }
                ScanUiState.Idle -> {
                    CircularProgressIndicator(Modifier.size(72.dp))
                    Spacer(Modifier.height(24.dp))
                    Text("Starting scan…", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
