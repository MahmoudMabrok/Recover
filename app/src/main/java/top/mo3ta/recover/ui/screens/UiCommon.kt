package top.mo3ta.recover.ui.screens

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileStatus
import top.mo3ta.recover.data.model.IntegrityStatus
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

fun formatModifiedDate(dateModifiedSec: Long): String {
    if (dateModifiedSec <= 0) return "Unknown date"
    val format = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault())
    return format.format(Date(dateModifiedSec * 1000))
}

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
