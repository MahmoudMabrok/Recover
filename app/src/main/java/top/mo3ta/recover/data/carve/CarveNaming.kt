package top.mo3ta.recover.data.carve

import java.util.Locale

/**
 * Pure naming helpers for carved files. Kept separate from [top.mo3ta.recover.data.scan.FileScanner]
 * so the formatting rules are unit-testable on the JVM.
 */
object CarveNaming {

    fun extensionForMime(mime: String): String = when (mime) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        "application/pdf" -> "pdf"
        "application/zip" -> "zip"
        "video/mp4" -> "mp4"
        "video/quicktime" -> "mov"
        "audio/mp4" -> "m4a"
        "audio/wav" -> "wav"
        "application/vnd.sqlite3" -> "sqlite"
        else -> "bin"
    }

    /** e.g. `photo_0001_00001F40.jpg` — index is 1-based, offset is hex. */
    fun fileName(baseName: String, index: Int, offset: Long, mime: String): String {
        val safeBase = baseName
            .substringBeforeLast('.', baseName)
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .ifBlank { "carved" }
        return "%s_%04d_%08X.%s".format(
            Locale.ROOT,
            safeBase,
            index,
            offset,
            extensionForMime(mime),
        )
    }
}
