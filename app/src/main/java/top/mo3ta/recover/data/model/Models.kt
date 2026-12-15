package top.mo3ta.recover.data.model

enum class FileKind { IMAGE, VIDEO, AUDIO, DOCUMENT, OTHER }

enum class FileStatus { INDEXED, TRASHED, ORPHANED, HIDDEN }

enum class FileSource { MEDIASTORE, SAF_FOLDER, CARVED_IMAGE }

enum class IntegrityStatus { UNKNOWN, OK, TRUNCATED, TRAILING_DATA, HEADER_MISMATCH, CORRUPT }

data class ScannedFile(
    val dedupKey: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val dateModifiedSec: Long,
    val folder: String,
    val kind: FileKind,
    val status: FileStatus,
    val source: FileSource,
    val uriString: String,
    val sha256: String? = null,
    /** MIME type detected from magic bytes during deep analysis ("" if none). */
    val detectedMimeType: String = "",
    val integrity: IntegrityStatus = IntegrityStatus.UNKNOWN,
    val integrityDetail: String = "",
    /** Real file size excluding trailing garbage; recovery copies only this many bytes. */
    val effectiveSizeBytes: Long = sizeBytes,
    /** For CARVED_IMAGE entries: URI of the source disk image file. */
    val carveSourceUri: String? = null,
    val carveOffset: Long = 0,
    val carveLength: Long = 0,
    /** Scan run that produced this row; -1 for carved entries (never pruned by rescan). */
    val lastScanRun: Int = 0,
)

data class RecoveryRecord(
    val id: Long = 0,
    val fileName: String,
    val sizeBytes: Long,
    val recoveredAtMs: Long,
    val success: Boolean,
    val message: String,
)

data class ScanProgress(
    val found: Int = 0,
    val phase: String = "",
)
