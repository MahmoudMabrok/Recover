package top.mo3ta.recover.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.data.model.IntegrityStatus
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.data.perf.PerformanceProfile
import top.mo3ta.recover.data.recovery.CarvedPreviewCache
import top.mo3ta.recover.ui.RecoveryUiState
import top.mo3ta.recover.ui.RecoveryViewModel
import top.mo3ta.recover.ui.theme.LocalRecoverColors
import java.io.File

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PreviewScreen(
    viewModel: RecoveryViewModel,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onPickDestination: () -> Unit,
) {
    val file by viewModel.previewFile.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val selection by viewModel.selection.collectAsState()
    val duplicateKeys by viewModel.duplicateKeys.collectAsState()
    val recoveryState by viewModel.recoveryState.collectAsState()

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val colors = LocalRecoverColors.current
    var openError by remember { mutableStateOf<String?>(null) }
    val current = file
    var exifRows by remember(current?.dedupKey) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    val isRecovering = recoveryState is RecoveryUiState.Running

    LaunchedEffect(recoveryState) {
        if (recoveryState is RecoveryUiState.Done || recoveryState is RecoveryUiState.Failed) {
            viewModel.clearRecoveryState()
        }
    }

    LaunchedEffect(current?.dedupKey) {
        exifRows = if (current != null && current.kind == FileKind.IMAGE) {
            withContext(Dispatchers.IO) {
                if (current.source == FileSource.CARVED_IMAGE) {
                    val cached = CarvedPreviewCache.extract(context, current, profile = viewModel.performanceProfile)
                    if (cached != null) readExifFromFile(cached) else emptyList()
                } else {
                    readExif(context, current.uriString)
                }
            }
        } else {
            emptyList()
        }
    }

    val isSelected = current != null && current.dedupKey in selection

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                title = {
                    Text(
                        current?.name ?: "Preview",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (current != null) {
                        IconButton(onClick = { viewModel.toggleSelection(current.dedupKey) }) {
                            Icon(
                                if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                contentDescription = if (isSelected) "Deselect file" else "Select file",
                                tint = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (current != null) {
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
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (settings.destination == null) {
                                Button(
                                    onClick = onPickDestination,
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp),
                                ) {
                                    Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Choose recovery folder")
                                }
                            } else {
                                Button(
                                    onClick = { viewModel.recoverSingle(current) },
                                    enabled = !isRecovering,
                                    shape = MaterialTheme.shapes.medium,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp),
                                ) {
                                    if (isRecovering) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text("Recovering…")
                                    } else {
                                        Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Recover this file")
                                    }
                                }
                            }
                            Text(
                                "Copies safely into your recovery folder — the original is kept untouched.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        if (current == null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                Text("No file selected.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Scaffold
        }

        val isDuplicate = current.dedupKey in duplicateKeys
        val hasIntegrityIssue = current.integrity != IntegrityStatus.UNKNOWN &&
            current.integrity != IntegrityStatus.OK

        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            // Sleek dark media stage for photos/videos
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(290.dp)
                    .clip(MaterialTheme.shapes.large)
                    .background(colors.mediaStage),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    current.source == FileSource.CARVED_IMAGE -> CarvedMediaPreview(current, viewModel.performanceProfile)
                    current.kind == FileKind.IMAGE -> {
                        var failed by remember(current.dedupKey) { mutableStateOf(false) }
                        if (!failed) {
                            val profile = viewModel.performanceProfile
                            val request = remember(current.uriString, profile.previewMaxPx) {
                                boundedImageRequest(
                                    context = context,
                                    data = Uri.parse(current.uriString),
                                    maxPx = profile.previewMaxPx,
                                    allowRgb565 = false,
                                )
                            }
                            AsyncImage(
                                model = request,
                                contentDescription = current.name,
                                contentScale = ContentScale.Fit,
                                onError = { failed = true },
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            PreviewKindFallback(current.kind)
                        }
                    }
                    current.kind == FileKind.VIDEO -> VideoPreview(uriString = current.uriString)
                    else -> PreviewKindFallback(current.kind)
                }

                // Kind pill in corner of media stage
                Surface(
                    color = Color.Black.copy(alpha = 0.6f),
                    contentColor = Color.White,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp),
                ) {
                    Text(
                        text = "${kindLabel(current.kind)} • ${formatSize(current.sizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            Column(
                Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Status & tag pills row
                val showTags = current.status != FileStatus.INDEXED ||
                    isDuplicate ||
                    current.source == FileSource.CARVED_IMAGE ||
                    current.integrity != IntegrityStatus.UNKNOWN
                if (showTags) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (current.source == FileSource.CARVED_IMAGE) {
                            TagPill(
                                text = "Carved from disk image",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        StatusBadge(current.status)
                        if (current.integrity == IntegrityStatus.OK) {
                            TagPill(
                                text = "Integrity OK",
                                containerColor = colors.successContainer,
                                contentColor = colors.onSuccessContainer,
                                icon = Icons.Filled.CheckCircle,
                            )
                        } else {
                            IntegrityBadge(current.integrity)
                        }
                        if (isDuplicate) {
                            TagPill(
                                text = "Duplicate copy",
                                containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                    }
                }

                // Integrity warning callout when issue detected
                if (hasIntegrityIssue) {
                    val isSevere = current.integrity == IntegrityStatus.CORRUPT ||
                        current.integrity == IntegrityStatus.HEADER_MISMATCH
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSevere) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                colors.warningContainer
                            },
                        ),
                        border = BorderStroke(
                            1.dp,
                            if (isSevere) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.3f)
                            } else {
                                colors.warning.copy(alpha = 0.35f)
                            },
                        ),
                    ) {
                        Row(
                            Modifier.padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                Icons.Filled.WarningAmber,
                                contentDescription = null,
                                tint = if (isSevere) MaterialTheme.colorScheme.error else colors.warning,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    integrityLabel(current.integrity),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (isSevere) {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    } else {
                                        colors.onWarningContainer
                                    },
                                )
                                if (current.integrityDetail.isNotBlank()) {
                                    Text(
                                        current.integrityDetail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isSevere) {
                                            MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f)
                                        } else {
                                            colors.onWarningContainer.copy(alpha = 0.9f)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // Side-by-side Open & Share buttons for regular files
                if (current.source != FileSource.CARVED_IMAGE) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                openError = null
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(
                                        Uri.parse(current.uriString),
                                        current.mimeType.ifBlank { "*/*" },
                                    )
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                try {
                                    context.startActivity(intent)
                                } catch (e: ActivityNotFoundException) {
                                    openError = "No app on this device can open this file type."
                                } catch (e: Exception) {
                                    openError = e.message ?: "Could not open file"
                                }
                            },
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open")
                        }

                        OutlinedButton(
                            onClick = {
                                openError = null
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = current.mimeType.ifBlank { "*/*" }
                                    putExtra(Intent.EXTRA_STREAM, Uri.parse(current.uriString))
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                try {
                                    context.startActivity(
                                        Intent.createChooser(share, "Share ${current.name}"),
                                    )
                                } catch (e: Exception) {
                                    openError = e.message ?: "Could not share this file"
                                }
                            },
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Share")
                        }
                    }
                }

                if (openError != null) {
                    Text(
                        openError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                // File details card
                RecoverCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("File details", style = MaterialTheme.typography.titleMedium)
                        DetailRow("Name", current.name)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        DetailRow("Type", "${kindLabel(current.kind)} (${current.mimeType.ifBlank { "unknown" }})")
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        DetailRow("Size", formatSize(current.sizeBytes))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        DetailRow("Modified", formatModifiedDate(current.dateModifiedSec))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        DetailRow("Folder", current.folder.ifBlank { "—" })
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        DetailRow("Status", statusLabel(current.status))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        DetailRow(
                            "Source",
                            when (current.source) {
                                FileSource.MEDIASTORE -> "Media library"
                                FileSource.CARVED_IMAGE -> "Carved from disk image"
                                FileSource.SAF_FOLDER -> "Selected folder"
                            },
                        )
                        if (current.source == FileSource.CARVED_IMAGE) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            DetailRow("Carve offset", "${current.carveOffset} (0x${current.carveOffset.toString(16).uppercase()})")
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            DetailRow("Carved size", formatSize(current.carveLength))
                            Text(
                                "Recover this file to extract its exact byte segment into a normal file you can open.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (current.integrityDetail.isNotBlank()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            DetailRow("Integrity", "${integrityLabel(current.integrity)} — ${current.integrityDetail}")
                        } else if (current.integrity != IntegrityStatus.UNKNOWN) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            DetailRow("Integrity", integrityLabel(current.integrity))
                        }
                        if (current.sha256 != null) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "SHA-256",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        current.sha256,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                        ),
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(current.sha256))
                                        viewModel.showMessage("SHA-256 copied to clipboard.")
                                    },
                                ) {
                                    Icon(
                                        Icons.Filled.ContentCopy,
                                        contentDescription = "Copy SHA-256",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // EXIF metadata card
                if (exifRows.isNotEmpty()) {
                    RecoverCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    Icons.Filled.CameraAlt,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text("Photo metadata (EXIF)", style = MaterialTheme.typography.titleMedium)
                            }
                            exifRows.forEachIndexed { idx, (label, value) ->
                                if (idx > 0) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                    )
                                }
                                DetailRow(label, value)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun PreviewKindFallback(kind: FileKind) {
    Box(
        modifier = Modifier
            .size(88.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            kindIcon(kind),
            contentDescription = kindLabel(kind),
            tint = Color.White,
            modifier = Modifier.size(44.dp),
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.34f),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(0.66f),
        )
    }
}

@Composable
private fun CarvedMediaPreview(file: ScannedFile, profile: PerformanceProfile) {
    val context = LocalContext.current
    var cached by remember(file.dedupKey) { mutableStateOf<File?>(null) }
    var failed by remember(file.dedupKey) { mutableStateOf(false) }
    LaunchedEffect(file.dedupKey) {
        cached = CarvedPreviewCache.extract(context, file, profile = profile)
    }
    val fileRef = cached
    when {
        fileRef != null && file.kind == FileKind.IMAGE && !failed -> {
            val request = remember(fileRef, profile.previewMaxPx) {
                boundedImageRequest(
                    context = context,
                    data = fileRef,
                    maxPx = profile.previewMaxPx,
                    allowRgb565 = false,
                )
            }
            AsyncImage(
                model = request,
                contentDescription = file.name,
                contentScale = ContentScale.Fit,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
        fileRef != null && file.kind == FileKind.VIDEO -> VideoPreview(
            uriString = Uri.fromFile(fileRef).toString(),
        )
        else -> PreviewKindFallback(file.kind)
    }
}

private fun extractExifRows(exif: ExifInterface): List<Pair<String, String>> = buildList {
    fun add(label: String, tag: String) {
        exif.getAttribute(tag)?.takeIf { it.isNotBlank() }?.let { add(label to it) }
    }
    add("Camera make", ExifInterface.TAG_MAKE)
    add("Camera model", ExifInterface.TAG_MODEL)
    add("Taken", ExifInterface.TAG_DATETIME_ORIGINAL)
    add("Aperture", ExifInterface.TAG_F_NUMBER)
    add("Exposure", ExifInterface.TAG_EXPOSURE_TIME)
    add("ISO", ExifInterface.TAG_ISO_SPEED_RATINGS)
    add("Focal length", ExifInterface.TAG_FOCAL_LENGTH)
    val width = exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)
    val height = exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)
    if (width > 0 && height > 0) add("Dimensions" to "$width × $height")
    val latLong = FloatArray(2)
    if (exif.getLatLong(latLong)) {
        add("Location" to "%.5f, %.5f".format(latLong[0], latLong[1]))
    }
}

private suspend fun readExif(context: android.content.Context, uriString: String): List<Pair<String, String>> {
    return try {
        context.contentResolver.openInputStream(Uri.parse(uriString))?.use { stream ->
            extractExifRows(ExifInterface(stream))
        } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }
}

private fun readExifFromFile(file: File): List<Pair<String, String>> {
    return try {
        extractExifRows(ExifInterface(file))
    } catch (e: Exception) {
        emptyList()
    }
}

@Composable
private fun VideoPreview(uriString: String) {
    val context = LocalContext.current
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    AndroidView(
        factory = { ctx ->
            VideoView(ctx).apply {
                setVideoURI(Uri.parse(uriString))
                val controller = android.widget.MediaController(ctx)
                controller.setAnchorView(this)
                setMediaController(controller)
                setOnPreparedListener { it.start() }
            }.also { videoView = it }
        },
        modifier = Modifier.fillMaxSize(),
    )
    DisposableEffect(uriString) {
        onDispose {
            videoView?.stopPlayback()
        }
    }
    @Suppress("UNUSED_EXPRESSION") context
}
