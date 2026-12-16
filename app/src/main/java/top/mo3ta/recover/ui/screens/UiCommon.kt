package top.mo3ta.recover.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.data.model.IntegrityStatus
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.data.perf.PerformanceProfile
import top.mo3ta.recover.data.recovery.CarvedPreviewCache
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun kindIcon(kind: FileKind): ImageVector = when (kind) {
    FileKind.IMAGE -> Icons.Filled.Image
    FileKind.VIDEO -> Icons.Filled.Videocam
    FileKind.AUDIO -> Icons.Filled.MusicNote
    FileKind.DOCUMENT -> Icons.Filled.Description
    FileKind.OTHER -> Icons.Filled.InsertDriveFile
}

fun kindLabel(kind: FileKind): String = when (kind) {
    FileKind.IMAGE -> "Photo"
    FileKind.VIDEO -> "Video"
    FileKind.AUDIO -> "Audio"
    FileKind.DOCUMENT -> "Document"
    FileKind.OTHER -> "File"
}

fun statusLabel(status: FileStatus): String = when (status) {
    FileStatus.INDEXED -> "Indexed"
    FileStatus.TRASHED -> "In trash"
    FileStatus.ORPHANED -> "Not indexed"
    FileStatus.HIDDEN -> "Hidden"
}

@Composable
fun StatusBadge(status: FileStatus) {
    if (status == FileStatus.INDEXED) return
    AssistChip(
        onClick = {},
        label = { Text(statusLabel(status), modifier = Modifier.padding(0.dp)) },
    )
}

private val modifiedDateFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat =
        SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
}

fun formatModifiedDate(dateModifiedSec: Long): String {
    if (dateModifiedSec <= 0) return "Unknown date"
    return modifiedDateFormatter.get()!!.format(Date(dateModifiedSec * 1000))
}

/**
 * Builds a downsampled Coil [ImageRequest] bounded to [maxPx] so high-megapixel camera photos
 * never decode at full resolution into grid tiles or low-RAM heaps.
 */
fun boundedImageRequest(
    context: Context,
    data: Any,
    maxPx: Int,
    allowRgb565: Boolean,
): ImageRequest = ImageRequest.Builder(context)
    .data(data)
    .size(maxPx, maxPx)
    .precision(Precision.INEXACT)
    .allowRgb565(allowRgb565)
    .crossfade(false)
    .build()

fun formatSize(bytes: Long): String = FileClassifier.formatSize(bytes)

fun displayTreeName(context: Context, uriString: String): String {
    val uri = Uri.parse(uriString)
    val doc = try {
        DocumentFile.fromTreeUri(context, uri)
    } catch (e: Exception) {
        null
    }
    val name = doc?.name
    if (!name.isNullOrBlank()) return name
    val decoded = Uri.decode(uri.toString())
    return decoded.substringAfterLast('/').substringAfterLast(':').ifBlank { uriString }
}

fun integrityLabel(status: IntegrityStatus): String = when (status) {
    IntegrityStatus.UNKNOWN -> "Integrity not checked"
    IntegrityStatus.OK -> "Integrity OK"
    IntegrityStatus.TRUNCATED -> "Possibly truncated"
    IntegrityStatus.TRAILING_DATA -> "Extra trailing data"
    IntegrityStatus.HEADER_MISMATCH -> "Type mismatch"
    IntegrityStatus.CORRUPT -> "Possibly corrupt"
}

@Composable
fun IntegrityBadge(status: IntegrityStatus) {
    if (status == IntegrityStatus.UNKNOWN || status == IntegrityStatus.OK) return
    AssistChip(onClick = {}, label = { Text(integrityLabel(status)) })
}

/**
 * Thumbnail for a carved entry: extracts the segment to the cache on demand
 * (images only) and falls back to a kind icon for other types.
 */
@Composable
fun CarvedThumbnail(
    file: ScannedFile,
    modifier: Modifier = Modifier,
    profile: PerformanceProfile = PerformanceProfile.STANDARD,
) {
    val context = LocalContext.current
    var model by remember(file.dedupKey) { mutableStateOf<Any?>(null) }
    var failed by remember(file.dedupKey) { mutableStateOf(false) }
    LaunchedEffect(file.dedupKey) {
        if (file.kind == FileKind.IMAGE) {
            model = CarvedPreviewCache.extract(
                context = context,
                file = file,
                maxExtractBytes = profile.maxGridThumbnailExtractBytes,
                profile = profile,
            )
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        val current = model
        if (current != null && file.kind == FileKind.IMAGE && !failed) {
            val request = remember(current, profile.thumbnailMaxPx) {
                boundedImageRequest(
                    context = context,
                    data = current,
                    maxPx = profile.thumbnailMaxPx,
                    allowRgb565 = profile.useRgb565Thumbnails,
                )
            }
            AsyncImage(
                model = request,
                contentDescription = file.name,
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                kindIcon(file.kind),
                contentDescription = kindLabel(file.kind),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(48.dp),
            )
        }
    }
}
