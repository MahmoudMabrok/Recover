package top.mo3ta.recover.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileSource
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.data.model.IntegrityStatus
import top.mo3ta.recover.data.model.ScannedFile
import top.mo3ta.recover.data.perf.PerformanceProfile
import top.mo3ta.recover.data.recovery.CarvedPreviewCache
import top.mo3ta.recover.ui.theme.LocalRecoverColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ResultFilter(val label: String) {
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

fun kindIcon(kind: FileKind): ImageVector = when (kind) {
    FileKind.IMAGE -> Icons.Filled.Image
    FileKind.VIDEO -> Icons.Filled.Videocam
    FileKind.AUDIO -> Icons.Filled.MusicNote
    FileKind.DOCUMENT -> Icons.Filled.Description
    FileKind.OTHER -> Icons.AutoMirrored.Filled.InsertDriveFile
}

fun kindLabel(kind: FileKind): String = when (kind) {
    FileKind.IMAGE -> "Photo"
    FileKind.VIDEO -> "Video"
    FileKind.AUDIO -> "Audio"
    FileKind.DOCUMENT -> "Document"
    FileKind.OTHER -> "File"
}

@Composable
fun kindAccentColor(kind: FileKind): Color = when (kind) {
    FileKind.IMAGE -> MaterialTheme.colorScheme.primary
    FileKind.VIDEO -> MaterialTheme.colorScheme.secondary
    FileKind.AUDIO -> MaterialTheme.colorScheme.tertiary
    FileKind.DOCUMENT -> MaterialTheme.colorScheme.primary
    FileKind.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
}

fun statusLabel(status: FileStatus): String = when (status) {
    FileStatus.INDEXED -> "Indexed"
    FileStatus.TRASHED -> "In trash"
    FileStatus.ORPHANED -> "Not indexed"
    FileStatus.HIDDEN -> "Hidden"
}

fun integrityLabel(status: IntegrityStatus): String = when (status) {
    IntegrityStatus.UNKNOWN -> "Not checked"
    IntegrityStatus.OK -> "Integrity OK"
    IntegrityStatus.TRUNCATED -> "Truncated"
    IntegrityStatus.TRAILING_DATA -> "Trailing data"
    IntegrityStatus.HEADER_MISMATCH -> "Type mismatch"
    IntegrityStatus.CORRUPT -> "Corrupt"
}

@Composable
fun TagPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
) {
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(12.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun StatusBadge(status: FileStatus, modifier: Modifier = Modifier) {
    if (status == FileStatus.INDEXED) return
    val colors = LocalRecoverColors.current
    val (bg, fg) = when (status) {
        FileStatus.TRASHED -> colors.warningContainer to colors.onWarningContainer
        FileStatus.ORPHANED -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        FileStatus.HIDDEN -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
        FileStatus.INDEXED -> return
    }
    TagPill(text = statusLabel(status), containerColor = bg, contentColor = fg, modifier = modifier)
}

@Composable
fun IntegrityBadge(status: IntegrityStatus, modifier: Modifier = Modifier) {
    if (status == IntegrityStatus.UNKNOWN || status == IntegrityStatus.OK) return
    val colors = LocalRecoverColors.current
    val (bg, fg) = when (status) {
        IntegrityStatus.CORRUPT, IntegrityStatus.HEADER_MISMATCH ->
            MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        IntegrityStatus.TRUNCATED, IntegrityStatus.TRAILING_DATA ->
            colors.warningContainer to colors.onWarningContainer
        else -> return
    }
    TagPill(text = integrityLabel(status), containerColor = bg, contentColor = fg, modifier = modifier)
}

@Composable
fun RecoverCard(
    modifier: Modifier = Modifier,
    containerColor: Color = LocalRecoverColors.current.cardContainer,
    borderColor: Color = LocalRecoverColors.current.cardBorder,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        content = content,
    )
}

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (trailing != null) trailing()
    }
}

@Composable
fun EmptyStateView(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (action != null) {
            Spacer(Modifier.height(16.dp))
            action()
        }
    }
}

private val modifiedDateFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat =
        SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
}

private val shortDateFormatter = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat =
        SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault())
}

fun formatModifiedDate(dateModifiedSec: Long): String {
    if (dateModifiedSec <= 0) return "Unknown date"
    return modifiedDateFormatter.get()!!.format(Date(dateModifiedSec * 1000))
}

fun formatShortDate(dateModifiedSec: Long): String {
    if (dateModifiedSec <= 0) return "Unknown"
    return shortDateFormatter.get()!!.format(Date(dateModifiedSec * 1000))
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

fun pluralize(count: Int, singular: String, plural: String = "${singular}s"): String =
    "$count ${if (count == 1) singular else plural}"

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

/** Checks whether any saved SAF folder URI corresponds to a quick-pick path like "primary:DCIM". */
fun isQuickFolderSelected(scanFolders: List<String>, documentPath: String): Boolean {
    val suffix = documentPath.substringAfter(':').trim('/')
    return scanFolders.any { raw ->
        val decoded = Uri.decode(raw)
        if (suffix.isEmpty()) {
            decoded.endsWith("primary:") || decoded.endsWith("primary")
        } else {
            decoded.endsWith("primary:$suffix", ignoreCase = true) ||
                decoded.endsWith("/$suffix", ignoreCase = true)
        }
    }
}

/**
 * Thumbnail for any scanned file (regular or carved): safely falls back to a styled
 * kind icon when an image cannot be decoded (e.g., synthetic/corrupt/truncated JPEGs).
 */
@Composable
fun FileThumbnail(
    file: ScannedFile,
    modifier: Modifier = Modifier,
    iconSize: Dp = 36.dp,
    profile: PerformanceProfile = PerformanceProfile.STANDARD,
) {
    val context = LocalContext.current
    val accent = kindAccentColor(file.kind)
    val placeholderBg = MaterialTheme.colorScheme.surfaceContainer

    Box(
        modifier = modifier.background(placeholderBg),
        contentAlignment = Alignment.Center,
    ) {
        when {
            file.source == FileSource.CARVED_IMAGE -> CarvedThumbnail(
                file = file,
                iconSize = iconSize,
                profile = profile,
                modifier = Modifier.fillMaxSize(),
            )
            file.kind == FileKind.IMAGE -> {
                var failed by remember(file.dedupKey) { mutableStateOf(false) }
                if (!failed) {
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
                        onError = { failed = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    KindFallbackIcon(file.kind, accent, iconSize)
                }
            }
            else -> KindFallbackIcon(file.kind, accent, iconSize)
        }
    }
}

@Composable
private fun KindFallbackIcon(kind: FileKind, tint: Color, iconSize: Dp) {
    Box(
        modifier = Modifier
            .size(iconSize + 18.dp)
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            kindIcon(kind),
            contentDescription = kindLabel(kind),
            tint = tint,
            modifier = Modifier.size(iconSize * 0.78f),
        )
    }
}

/**
 * Thumbnail for a carved entry: extracts the segment to the cache on demand
 * (images only) and falls back to a kind icon for other types.
 */
@Composable
fun CarvedThumbnail(
    file: ScannedFile,
    modifier: Modifier = Modifier,
    iconSize: Dp = 36.dp,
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
            KindFallbackIcon(file.kind, kindAccentColor(file.kind), iconSize)
        }
    }
}
