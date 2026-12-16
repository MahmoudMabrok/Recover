package top.mo3ta.recover.ui.screens

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as lazyRowItems
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.data.perf.PerformanceProfile
import top.mo3ta.recover.ui.RecoveryUiState
import top.mo3ta.recover.ui.RecoveryViewModel

private enum class ResultFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    DOCUMENTS("Docs"),
    AUDIO("Audio"),
    TRASH("Trash"),
    ORPHANED("Not indexed"),
    CARVED("Carved"),
    DUPLICATES("Duplicates"),
}

private enum class SortOrder(val label: String) {
    DATE_DESC("Newest"),
    DATE_ASC("Oldest"),
    SIZE_DESC("Largest"),
    SIZE_ASC("Smallest"),
    NAME("Name A–Z"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultsScreen(
    viewModel: RecoveryViewModel,
    onBack: () -> Unit,
    onPreview: (ScannedFile) -> Unit,
    onPickDestination: () -> Unit,
    onOpenRecoveryFolder: () -> Unit,
) {
    val files by viewModel.files.collectAsState()
    val selection by viewModel.selection.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val recoveryState by viewModel.recoveryState.collectAsState()
    val duplicateKeys by viewModel.duplicateKeys.collectAsState()

    var query by remember { mutableStateOf("") }
    var debouncedQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ResultFilter.ALL) }
    var sort by remember { mutableStateOf(SortOrder.DATE_DESC) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        if (query.isEmpty()) {
            debouncedQuery = ""
        } else {
            delay(150)
            debouncedQuery = query
        }
    }

    val visible by produceState(
        initialValue = emptyList<ScannedFile>(),
        key1 = files,
        key2 = debouncedQuery,
        key3 = Triple(filter, sort, duplicateKeys),
    ) {
        value = withContext(Dispatchers.Default) {
            val comparator: Comparator<ScannedFile> = when (sort) {
                SortOrder.DATE_DESC -> compareByDescending { it.dateModifiedSec }
                SortOrder.DATE_ASC -> compareBy { it.dateModifiedSec }
                SortOrder.SIZE_DESC -> compareByDescending { it.sizeBytes }
                SortOrder.SIZE_ASC -> compareBy { it.sizeBytes }
                SortOrder.NAME -> compareBy { it.name.lowercase() }
            }
            files.asSequence()
                .filter { file ->
                    val matchesQuery = debouncedQuery.isBlank() ||
                        file.name.contains(debouncedQuery, ignoreCase = true) ||
                        file.folder.contains(debouncedQuery, ignoreCase = true)
                    val matchesFilter = when (filter) {
                        ResultFilter.ALL -> true
                        ResultFilter.PHOTOS -> file.kind == FileKind.IMAGE
                        ResultFilter.VIDEOS -> file.kind == FileKind.VIDEO
                        ResultFilter.DOCUMENTS -> file.kind == FileKind.DOCUMENT
                        ResultFilter.AUDIO -> file.kind == FileKind.AUDIO
                        ResultFilter.TRASH -> file.status == FileStatus.TRASHED
                        ResultFilter.ORPHANED ->
                            file.status == FileStatus.ORPHANED || file.status == FileStatus.HIDDEN
                        ResultFilter.CARVED -> file.source.name == "CARVED_IMAGE"
                        ResultFilter.DUPLICATES -> file.dedupKey in duplicateKeys
                    }
                    matchesQuery && matchesFilter
                }
                .sortedWith(comparator)
                .toList()
        }
    }

    LaunchedEffect(recoveryState) {
        if (recoveryState is RecoveryUiState.Done || recoveryState is RecoveryUiState.Failed) {
            // Message is surfaced by the root Snackbar; reset state after a tick.
            viewModel.clearRecoveryState()
        }
    }

    if (recoveryState is RecoveryUiState.Running) {
        val running = recoveryState as RecoveryUiState.Running
        val fraction = if (running.progress.total > 0) {
            running.progress.done.toFloat() / running.progress.total.toFloat()
        } else {
            0f
        }
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {
                TextButton(onClick = { viewModel.cancelRecovery() }) { Text("Cancel") }
            },
            title = { Text("Recovering files…") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${running.progress.done} of ${running.progress.total}")
                    if (running.progress.currentName.isNotBlank()) {
                        Text(
                            running.progress.currentName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Results (${visible.size})") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (settings.destination != null) {
                        IconButton(onClick = onOpenRecoveryFolder) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = "Open recovery folder")
                        }
                    }
                    if (selection.isNotEmpty()) {
                        TextButton(onClick = { viewModel.clearSelection() }) { Text("Clear") }
                    }
                },
            )
        },
        bottomBar = {
            if (selection.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${selection.size} file(s) selected" +
                                if (settings.destination == null) " — choose a recovery folder to continue" else "",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (settings.destination == null) {
                            Button(onClick = onPickDestination, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Filled.FolderOpen, contentDescription = null)
                                Spacer(Modifier.size(8.dp))
                                Text("Choose recovery folder")
                            }
                        } else {
                            Button(
                                onClick = { viewModel.startRecovery() },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Filled.Restore, contentDescription = null)
                                Spacer(Modifier.size(8.dp))
                                Text("Recover ${selection.size} file(s)")
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Search name or folder…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
            )

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(vertical = 12.dp),
            ) {
                lazyRowItems(ResultFilter.entries.toList()) { item ->
                    FilterChip(
                        selected = filter == item,
                        onClick = { filter = item },
                        label = { Text(item.label) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { viewModel.selectKeys(visible.map { it.dedupKey }) }) {
                    Text("Select visible (${visible.size})")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { viewModel.selectTrashedAndOrphaned() }) {
                        Text("Trash + unindexed")
                    }
                    Box {
                        TextButton(onClick = { sortMenuOpen = true }) {
                            Icon(Icons.Filled.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(sort.label, maxLines = 1)
                        }
                        DropdownMenu(
                            expanded = sortMenuOpen,
                            onDismissRequest = { sortMenuOpen = false },
                        ) {
                            SortOrder.entries.forEach { order ->
                                DropdownMenuItem(
                                    text = { Text(order.label) },
                                    onClick = {
                                        sort = order
                                        sortMenuOpen = false
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (visible.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "No files match. Try a different filter or run a new scan.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(visible, key = { it.dedupKey }, contentType = { it.kind }) { file ->
                        FileGridCard(
                            file = file,
                            selected = file.dedupKey in selection,
                            isDuplicate = file.dedupKey in duplicateKeys,
                            profile = viewModel.performanceProfile,
                            onToggle = { viewModel.toggleSelection(file.dedupKey) },
                            onPreview = { onPreview(file) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileGridCard(
    file: ScannedFile,
    selected: Boolean,
    isDuplicate: Boolean,
    profile: PerformanceProfile,
    onToggle: () -> Unit,
    onPreview: () -> Unit,
) {
    val context = LocalContext.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPreview),
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.4f)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    file.source.name == "CARVED_IMAGE" -> CarvedThumbnail(
                        file = file,
                        profile = profile,
                        modifier = Modifier.fillMaxSize(),
                    )
                    file.kind == FileKind.IMAGE -> {
                        val request = remember(file.uriString, profile.thumbnailMaxPx) {
                            boundedImageRequest(
                                context = context,
                                data = Uri.parse(file.uriString),
                                maxPx = profile.thumbnailMaxPx,
                                allowRgb565 = profile.useRgb565Thumbnails,
                            )
                        }
                        AsyncImage(
                            model = request,
                            contentDescription = file.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    else -> Icon(
                        kindIcon(file.kind),
                        contentDescription = kindLabel(file.kind),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(48.dp),
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                ) {
                    Checkbox(checked = selected, onCheckedChange = { onToggle() })
                }
                if (selected) {
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .background(MaterialTheme.colorScheme.primary, shape = MaterialTheme.shapes.small),
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = "Selected",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .size(20.dp)
                                .padding(2.dp),
                        )
                    }
                }
            }
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${formatSize(file.sizeBytes)} • ${formatModifiedDate(file.dateModifiedSec)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (file.folder.isNotBlank()) {
                    Text(
                        file.folder,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                StatusBadge(file.status)
                if (isDuplicate) {
                    Text(
                        "Duplicate copy",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (file.source.name == "CARVED_IMAGE") {
                    Text(
                        "Carved from disk image @ ${file.carveOffset}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IntegrityBadge(file.integrity)
                if (file.integrityDetail.isNotBlank() &&
                    file.integrity.name != "UNKNOWN" && file.integrity.name != "OK"
                ) {
                    Text(
                        file.integrityDetail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (file.sha256 != null) {
                    Text(
                        "SHA-256 ${file.sha256.take(12)}…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
