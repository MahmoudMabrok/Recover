package top.mo3ta.recover.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import top.mo3ta.recover.ui.RecoveryViewModel
import top.mo3ta.recover.ui.theme.LocalRecoverColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    viewModel: RecoveryViewModel,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onOpenRecoveryFolder: () -> Unit = {},
) {
    val history by viewModel.history.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val colors = LocalRecoverColors.current

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = { Text("Recovery history") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (settings.destination != null) {
                        IconButton(onClick = onOpenRecoveryFolder) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = "Open recovery folder")
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (history.isEmpty()) {
            EmptyStateView(
                icon = Icons.Filled.History,
                title = "No recoveries yet",
                subtitle = "Recovered files and their verification status will appear here.",
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            )
        } else {
            val successCount = history.count { it.success }
            val failedCount = history.size - successCount
            val totalRecoveredBytes = history.filter { it.success }.sumOf { it.sizeBytes }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item(key = "summary_header") {
                    RecoverCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            HistoryMetric(
                                value = successCount.toString(),
                                label = "Recovered",
                                highlight = true,
                            )
                            HistoryMetric(
                                value = formatSize(totalRecoveredBytes),
                                label = "Total size",
                                highlight = false,
                            )
                            if (failedCount > 0) {
                                HistoryMetric(
                                    value = failedCount.toString(),
                                    label = "Failed",
                                    highlight = false,
                                    isError = true,
                                )
                            }
                        }
                    }
                }

                items(history, key = { it.id }) { record ->
                    val isVerified = record.success &&
                        record.message.contains("verified", ignoreCase = true)
                    RecoverCard(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (record.success) {
                                            colors.successContainer
                                        } else {
                                            MaterialTheme.colorScheme.errorContainer
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    if (record.success) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                                    contentDescription = if (record.success) "Success" else "Failed",
                                    tint = if (record.success) colors.success else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp),
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    record.fileName.ifBlank { record.message },
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${formatSize(record.sizeBytes)} • ${formatRecordDate(record.recoveredAtMs)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    record.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (isVerified) {
                                    Spacer(Modifier.size(2.dp))
                                    TagPill(
                                        text = "Verified copy",
                                        containerColor = colors.successContainer,
                                        contentColor = colors.onSuccessContainer,
                                        icon = Icons.Filled.Verified,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryMetric(
    value: String,
    label: String,
    highlight: Boolean,
    isError: Boolean = false,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = when {
                isError -> MaterialTheme.colorScheme.error
                highlight -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val historyDateFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat =
        SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
}

private fun formatRecordDate(ms: Long): String {
    return historyDateFormatter.get()!!.format(Date(ms))
}
