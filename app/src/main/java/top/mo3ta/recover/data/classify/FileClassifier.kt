package top.mo3ta.recover.data.classify

import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileStatus
import java.util.Locale

/** Pure helpers for classifying scan results. Kept Android-free so they are unit-testable. */
object FileClassifier {

    private val documentExtensions = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf",
        "odt", "ods", "odp", "csv", "zip", "rar", "7z", "apk", "epub", "md",
    )

    fun extensionOf(name: String): String =
        name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun isHidden(name: String): Boolean = name.startsWith(".")

    fun kindFromMime(mimeType: String, name: String): FileKind {
        val mime = mimeType.lowercase(Locale.ROOT)
        return when {
            mime.startsWith("image/") -> FileKind.IMAGE
            mime.startsWith("video/") -> FileKind.VIDEO
            mime.startsWith("audio/") -> FileKind.AUDIO
            mime.startsWith("text/") ||
                mime.contains("pdf") || mime.contains("document") ||
                mime.contains("presentation") || mime.contains("spreadsheet") ||
                mime == "application/zip" -> FileKind.DOCUMENT
            extensionOf(name) in documentExtensions -> FileKind.DOCUMENT
            mime.isNotBlank() && mime != "application/octet-stream" -> FileKind.OTHER
            else -> FileKind.OTHER
        }
    }

    fun statusFor(name: String, trashed: Boolean, inMediaStore: Boolean): FileStatus = when {
        trashed -> FileStatus.TRASHED
        isHidden(name) -> FileStatus.HIDDEN
        !inMediaStore -> FileStatus.ORPHANED
        else -> FileStatus.INDEXED
    }

    /** Stable identity across MediaStore URIs and SAF document URIs for the same physical file. */
    fun dedupKey(name: String, sizeBytes: Long, dateModifiedSec: Long): String =
        "${name.lowercase(Locale.ROOT)}|$sizeBytes|$dateModifiedSec"

    /**
     * Returns [name] if unused, otherwise inserts " (1)", " (2)", ... before the extension:
     * `photo.jpg` -> `photo (1).jpg`.
     */
    fun uniqueFileName(name: String, exists: (String) -> Boolean): String {
        if (!exists(name)) return name
        val ext = extensionOf(name)
        val base = if (ext.isEmpty()) name else name.dropLast(ext.length + 1)
        var counter = 1
        while (true) {
            val candidate = if (ext.isEmpty()) "$base ($counter)" else "$base ($counter).$ext"
            if (!exists(candidate)) return candidate
            counter++
        }
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return if (unit == 0) "${bytes} B" else "%.1f %s".format(Locale.ROOT, value, units[unit])
    }
}
