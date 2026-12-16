package top.mo3ta.recover.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.data.perf.PerformanceProfile
import top.mo3ta.recover.ui.RecoveryUiState
import top.mo3ta.recover.ui.RecoveryViewModel
import top.mo3ta.recover.ui.theme.LocalRecoverColors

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
    snackbarHostState: SnackbarHostState,
    initialFilter: ResultFilter = ResultFilter.ALL,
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
    var filter by remember(initialFilter) { mutableStateOf(initialFilter) }
    var sort by remember { mutableStateOf(SortOrder.DATE_DESC) }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var isListView by remember { mutableStateOf(false) }

    LaunchedEffect(query) {
        if (query.isEmpty()) {
            debouncedQuery = ""
        } else {
            delay(150)
            debouncedQuery = query
        }
    }

    val filterRowState = rememberLazyListState()
    LaunchedEffect(initialFilter) {
        val index = ResultFilter.entries.indexOf(initialFilter)
        if (index > 2) {
            filterRowState.animateScrollToItem(index)
        }
    }

    val filterCounts by produceState(
        initialValue = emptyMap<ResultFilter, Int>(),
        key1 = files,
        key2 = duplicateKeys,
    ) {
        value = withContext(Dispatchers.Default) {
            mapOf(
                ResultFilter.ALL to files.size,
                ResultFilter.PHOTOS to files.count { it.kind == FileKind.IMAGE },
                ResultFilter.VIDEOS to files.count { it.kind == FileKind.VIDEO },
                ResultFilter.DOCUMENTS to files.count { it.kind == FileKind.DOCUMENT },
                ResultFilter.AUDIO to files.count { it.kind == FileKind.AUDIO },
                ResultFilter.TRASH to files.count { it.status == FileStatus.TRASHED },
                ResultFilter.ORPHANED to files.count {
                    it.status == FileStatus.ORPHANED || it.status == FileStatus.HIDDEN
                },
                ResultFilter.CARVED to files.count { it.source == FileSource.CARVED_IMAGE },
                ResultFilter.DUPLICATES to files.count { it.dedupKey in duplicateKeys },
            )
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
                        ResultFilter.CARVED -> file.source == FileSource.CARVED_IMAGE
                        ResultFilter.DUPLICATES -> file.dedupKey in duplicateKeys
                    }
                    matchesQuery && matchesFilter
                }
                .sortedWith(comparator)
                .toList()
        }
    }

    val selectedSizeBytes = remember(files, selection) {
        files.asSequence()
            .filter { it.dedupKey in selection }
            .sumOf { it.sizeBytes }
    }

    val allVisibleSelected = visible.isNotEmpty() && visible.all { it.dedupKey in selection }

    LaunchedEffect(recoveryState) {
        if (recoveryState is RecoveryUiState.Done || recoveryState is RecoveryUiState.Failed) {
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
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "${running.progress.done} of ${running.progress.total} copied",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    if (running.progress.currentName.isNotBlank()) {
                        Text(
                            running.progress.currentName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp)),
                    )
                }
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            if (selection.isNotEmpty()) "${selection.size} selected" else "Results",
                            maxLines = 1,
                        )
                        if (selection.isEmpty()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(8.dp),
                            ) {
                                Text(
                                    text = visible.size.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { isListView = !isListView }) {
                        Icon(
                            if (isListView) Icons.Filled.GridView else Icons.AutoMirrored.Filled.ViewList,
                            contentDescription = if (isListView) "Grid view" else "List view",
                        )
                    }
                    if (settings.destination != null) {
                        IconButton(onClick = onOpenRecoveryFolder) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = "Open recovery folder")
                        }
                    }
                    if (selection.isNotEmpty()) {
                        TextButton(onClick = { viewModel.clearSelection() }) {
                            Text("Clear")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selection.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    shadowElevation = 10.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.navigationBarsPadding()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Column(
                            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${pluralize(selection.size, "file")} • ${formatSize(selectedSizeBytes)}",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                if (settings.destination == null) {
                                    Text(
                                        "Pick a destination folder",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (settings.destination == null) {
                                Button(
                                    onClick = onPickDestination,
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp),
                                ) {
                                    Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Choose recovery folder")
                                }
                            } else {
                                Button(
                                    onClick = { viewModel.startRecovery() },
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp),
                                ) {
                                    Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Recover ${pluralize(selection.size, "file")}")
                                }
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
                .padding(padding),
        ) {
            // Rounded search field with clear button
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = MaterialTheme.shapes.medium,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedBorderColor = LocalRecoverColors.current.cardBorder,
                ),
                placeholder = { Text("Search name or folder…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
            )

            // Filter chips with counts
            LazyRow(
                state = filterRowState,
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
            ) {
                items(ResultFilter.entries.toList()) { item ->
                    val count = filterCounts[item] ?: 0
                    val isSelected = filter == item
                    FilterChip(
                        selected = isSelected,
                        onClick = { filter = item },
                        label = {
                            Text(
                                if (count > 0 || item == ResultFilter.ALL) {
                                    "${item.label} ($count)"
                                } else {
                                    item.label
                                },
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                }
            }

            // Clean utility toolbar (Select visible / Trash+unindexed / Sort with active checkmark)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = {
                            if (allVisibleSelected) {
                                viewModel.clearSelection()
                            } else {
                                viewModel.selectKeys(visible.map { it.dedupKey })
                            }
                        },
                        enabled = visible.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            Icons.Filled.SelectAll,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (allVisibleSelected) "Deselect" else "Select (${visible.size})",
                            maxLines = 1,
                        )
                    }
                    val specialCount = (filterCounts[ResultFilter.TRASH] ?: 0) +
                        (filterCounts[ResultFilter.ORPHANED] ?: 0)
                    if (specialCount > 0) {
                        TextButton(
                            onClick = { viewModel.selectTrashedAndOrphaned() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("Trash & unindexed", maxLines = 1)
                        }
                    }
                }

                Box {
                    TextButton(
                        onClick = { sortMenuOpen = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Sort,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(sort.label, maxLines = 1)
                    }
                    DropdownMenu(
                        expanded = sortMenuOpen,
                        onDismissRequest = { sortMenuOpen = false },
                    ) {
                        SortOrder.entries.forEach { order ->
                            val active = sort == order
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        order.label,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (active) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                },
                                trailingIcon = if (active) {
                                    {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                onClick = {
                                    sort = order
                                    sortMenuOpen = false
                                },
                            )
                        }
                    }
                }
            }

            if (visible.isEmpty()) {
                val hasActiveFilter = filter != ResultFilter.ALL || query.isNotBlank()
                EmptyStateView(
                    icon = Icons.Filled.SearchOff,
                    title = if (hasActiveFilter) "No matching files" else "No files scanned yet",
                    subtitle = if (hasActiveFilter) {
                        "Try clearing your search or switching to another category filter."
                    } else {
                        "Run a scan from Home or carve a disk image to discover recoverable files."
                    },
                    modifier = Modifier.fillMaxSize(),
                    action = if (hasActiveFilter) {
                        {
                            OutlinedButton(
                                onClick = {
                                    query = ""
                                    filter = ResultFilter.ALL
                                },
                                shape = MaterialTheme.shapes.medium,
                            ) {
                                Text("Reset filters")
                            }
                        }
                    } else {
                        null
                    },
                )
            } else if (isListView) {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(visible, key = { it.dedupKey }, contentType = { it.kind }) { file ->
                        FileListRow(
                            file = file,
                            selected = file.dedupKey in selection,
                            isDuplicate = file.dedupKey in duplicateKeys,
                            profile = viewModel.performanceProfile,
                            onToggle = { viewModel.toggleSelection(file.dedupKey) },
                            onPreview = { onPreview(file) },
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileGridCard(
    file: ScannedFile,
    selected: Boolean,
    isDuplicate: Boolean,
    profile: PerformanceProfile,
    onToggle: () -> Unit,
    onPreview: () -> Unit,
) {
    val colors = LocalRecoverColors.current
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else colors.cardBorder
    val borderWidth = if (selected) 2.dp else 1.dp

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPreview),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colors.cardContainer),
        border = BorderStroke(borderWidth, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.32f),
            ) {
                FileThumbnail(
                    file = file,
                    modifier = Modifier.fillMaxSize(),
                    iconSize = 36.dp,
                    profile = profile,
                )

                // Subtle selection tint when checked
                if (selected) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                    )
                }

                // High-contrast circular selection toggle
                SelectionCircle(
                    selected = selected,
                    onClick = onToggle,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                )

                // Compact overlay badge for Carved source on the thumbnail
                if (file.source == FileSource.CARVED_IMAGE) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.65f),
                        contentColor = Color.White,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(8.dp),
                    ) {
                        Text(
                            text = "Carved",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            Column(
                Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    file.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${formatSize(file.sizeBytes)} • ${formatShortDate(file.dateModifiedSec)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (file.folder.isNotBlank()) {
                    Text(
                        file.folder,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val hasBadges = file.status != FileStatus.INDEXED ||
                    isDuplicate ||
                    (file.integrity.name != "UNKNOWN" && file.integrity.name != "OK")
                if (hasBadges) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        StatusBadge(file.status)
                        IntegrityBadge(file.integrity)
                        if (isDuplicate) {
                            TagPill(
                                text = "Duplicate",
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FileListRow(
    file: ScannedFile,
    selected: Boolean,
    isDuplicate: Boolean,
    profile: PerformanceProfile,
    onToggle: () -> Unit,
    onPreview: () -> Unit,
) {
    val colors = LocalRecoverColors.current
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else colors.cardBorder
    val borderWidth = if (selected) 2.dp else 1.dp

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPreview),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colors.cardContainer),
        border = BorderStroke(borderWidth, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FileThumbnail(
                file = file,
                iconSize = 26.dp,
                profile = profile,
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(10.dp)),
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    file.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${formatSize(file.sizeBytes)} • ${formatShortDate(file.dateModifiedSec)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (file.folder.isNotBlank()) {
                    Text(
                        file.folder,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val hasBadges = file.status != FileStatus.INDEXED ||
                    isDuplicate ||
                    file.source == FileSource.CARVED_IMAGE ||
                    (file.integrity.name != "UNKNOWN" && file.integrity.name != "OK")
                if (hasBadges) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(top = 2.dp),
                    ) {
                        if (file.source == FileSource.CARVED_IMAGE) {
                            TagPill(
                                text = "Carved",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        StatusBadge(file.status)
                        IntegrityBadge(file.integrity)
                        if (isDuplicate) {
                            TagPill(
                                text = "Duplicate",
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }
            }

            SelectionCircle(selected = selected, onClick = onToggle, onLightSurface = true)
        }
    }
}

@Composable
private fun SelectionCircle(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLightSurface: Boolean = false,
) {
    Box(
        modifier = modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary)
                    .border(1.5.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = "Selected",
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(15.dp),
                )
            }
        } else {
            val fill = if (onLightSurface) Color.Transparent else Color.Black.copy(alpha = 0.36f)
            val stroke = if (onLightSurface) MaterialTheme.colorScheme.outline else Color.White
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(fill)
                    .border(1.8.dp, stroke, CircleShape),
            )
        }
    }
}
