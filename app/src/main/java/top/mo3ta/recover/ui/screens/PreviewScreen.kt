package top.mo3ta.recover.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.data.perf.PerformanceProfile
import top.mo3ta.recover.data.recovery.CarvedPreviewCache
import top.mo3ta.recover.ui.RecoveryViewModel
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PreviewScreen(
    viewModel: RecoveryViewModel,
    onBack: () -> Unit,
    onPickDestination: () -> Unit,
) {
    val file by viewModel.previewFile.collectAsState()
    val settings by viewModel.settings.collectAsState()
    val selection by viewModel.selection.collectAsState()
    val context = LocalContext.current
    var openError by remember { mutableStateOf<String?>(null) }
    val current = file
    var exifRows by remember(current?.dedupKey) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(current?.dedupKey) {
        exifRows = if (current != null &&
            current.kind == FileKind.IMAGE &&
            current.source.name != "CARVED_IMAGE"
        ) {
            withContext(Dispatchers.IO) { readExif(context, current.uriString) }
        } else {
            emptyList()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(file?.name ?: "Preview", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        if (current == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("No file selected.")
            }
            return@Scaffold
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    current.source.name == "CARVED_IMAGE" -> CarvedMediaPreview(current, viewModel.performanceProfile)
                    current.kind == FileKind.IMAGE -> {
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
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    current.kind == FileKind.VIDEO -> VideoPreview(uriString = current.uriString)
                    else -> Icon(
                        kindIcon(current.kind),
                        contentDescription = kindLabel(current.kind),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(96.dp),
                    )
                }
            }

            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        DetailRow("Name", current.name)
                        DetailRow("Type", "${kindLabel(current.kind)} (${current.mimeType.ifBlank { "unknown" }})")
                        DetailRow("Size", formatSize(current.sizeBytes))
                        DetailRow("Modified", formatModifiedDate(current.dateModifiedSec))
                        DetailRow("Folder", current.folder.ifBlank { "—" })
                        DetailRow("Status", statusLabel(current.status))
                        DetailRow(
                            "Source",
                            when (current.source.name) {
                                "MEDIASTORE" -> "Media library"
                                "CARVED_IMAGE" -> "Carved from disk image"
                                else -> "Selected folder"
                            },
                        )
                        if (current.source.name == "CARVED_IMAGE") {
                            DetailRow("Carve offset", current.carveOffset.toString())
                            DetailRow("Carved size", formatSize(current.carveLength))
                            Text(
                                "This file was carved out of a disk image. Recover it to save the carved segment as a normal file you can open.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (current.integrityDetail.isNotBlank()) {
                            DetailRow("Integrity", "${integrityLabel(current.integrity)} — ${current.integrityDetail}")
                        } else if (current.integrity.name != "UNKNOWN") {
                            DetailRow("Integrity", integrityLabel(current.integrity))
                        }
                        if (current.sha256 != null) {
                            DetailRow("SHA-256", current.sha256)
                        }
                    }
                }

                if (exifRows.isNotEmpty()) {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                "Photo metadata (EXIF)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            )
                            exifRows.forEach { (label, value) -> DetailRow(label, value) }
                        }
                    }
                }

                if (openError != null) {
                    Text(openError!!, color = MaterialTheme.colorScheme.error)
                }

                if (current.source.name != "CARVED_IMAGE") {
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
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.OpenInNew, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Open in another app")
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
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Share file")
                    }
                }

                val isSelected = current.dedupKey in selection
                if (settings.destination == null) {
                    Button(onClick = onPickDestination, modifier = Modifier.fillMaxWidth()) {
                        Text("Choose recovery folder")
                    }
                } else {
                    Button(
                        onClick = { viewModel.recoverSingle(current) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Restore, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text(if (isSelected) "Recover this file" else "Select & recover this file")
                    }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "Recovery copies the file; the original is kept.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.35f),
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.65f))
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
        else -> Icon(
            kindIcon(file.kind),
            contentDescription = kindLabel(file.kind),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(96.dp),
        )
    }
}

private suspend fun readExif(context: android.content.Context, uriString: String): List<Pair<String, String>> {
    return try {
        context.contentResolver.openInputStream(Uri.parse(uriString))?.use { stream ->
            val exif = ExifInterface(stream)
            buildList {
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
        } ?: emptyList()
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
    // Keep reference to context for potential future error handling.
    @Suppress("UNUSED_EXPRESSION") context
}
