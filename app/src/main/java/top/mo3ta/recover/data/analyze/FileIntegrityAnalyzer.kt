package top.mo3ta.recover.data.analyze

import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.IntegrityStatus
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream

/**
 * Pure-Kotlin integrity analysis: magic-byte detection, header/extension
 * mismatch detection and (for bounded file sizes) a streaming search for the
 * format's end marker so trailing garbage can be trimmed on recovery and
 * truncated files can be flagged.
 */
object FileIntegrityAnalyzer {

    data class Analysis(
        val detectedMimeType: String = "",
        val integrity: IntegrityStatus = IntegrityStatus.UNKNOWN,
        val detail: String = "",
        /** Bytes that belong to the real file; anything beyond this is trailing garbage. */
        val effectiveSizeBytes: Long = 0,
    )

    private enum class AppType { JPEG, PNG, GIF, WEBP, PDF, ZIP, MP4, MP3, WAV, OGG, FLAC, SQLITE, TEXT, UNKNOWN }

    private const val MAX_FULL_SCAN_BYTES = 100L * 1024 * 1024

    fun analyzeStream(
        input: InputStream,
        name: String,
        declaredMime: String,
        sizeBytes: Long,
        deepScan: Boolean,
    ): Analysis {
        val header = readUpTo(input, 64)
        val detected = detectMime(header, name)
        val type = canonicalType(detected, declaredMime, name)
        val mismatch = isMismatch(detected, declaredMime, name)
        val headerUnrecognized = detected.isBlank() &&
            type in setOf(AppType.JPEG, AppType.PNG, AppType.GIF, AppType.WEBP, AppType.PDF, AppType.ZIP, AppType.MP4)

        // Formats that declare their exact length in the header need no
        // streaming search: compare the declared length with the actual size.
        val declaredLength = if (deepScan && sizeBytes > 0) containerLength(type, header) else null
        if (declaredLength != null) {
            val containerIntegrity = when {
                headerUnrecognized -> IntegrityStatus.CORRUPT
                mismatch -> IntegrityStatus.HEADER_MISMATCH
                declaredLength == sizeBytes -> IntegrityStatus.OK
                declaredLength in 1 until sizeBytes -> IntegrityStatus.TRAILING_DATA
                else -> IntegrityStatus.TRUNCATED
            }
            val containerDetail = buildString {
                when {
                    headerUnrecognized ->
                        append("File header does not match its type — contents may be corrupt or not a real $type file")
                    mismatch ->
                        append("Contents look like $detected but the file is labelled ${declaredMime.ifBlank { "unknown" }}")
                    declaredLength == sizeBytes ->
                        append("$type length matches the header-declared size")
                    declaredLength in 1 until sizeBytes ->
                        append("Extra ${sizeBytes - declaredLength} byte(s) after the $type payload — recovery trims them")
                    else ->
                        append("File is smaller than its $type header declares — file is likely truncated")
                }
            }
            return Analysis(
                detectedMimeType = detected,
                integrity = containerIntegrity,
                detail = containerDetail,
                effectiveSizeBytes = if (declaredLength in 1..sizeBytes) declaredLength else sizeBytes,
            )
        }

        val fullScanEligible = deepScan &&
            sizeBytes in 1..MAX_FULL_SCAN_BYTES &&
            type in setOf(AppType.JPEG, AppType.PNG, AppType.PDF, AppType.ZIP, AppType.MP4)

        if (!fullScanEligible) {
            return when {
                headerUnrecognized -> Analysis(
                    detectedMimeType = detected,
                    integrity = IntegrityStatus.CORRUPT,
                    detail = "File header does not match its type — contents may be corrupt or not a real $type file",
                    effectiveSizeBytes = sizeBytes,
                )
                mismatch -> Analysis(
                    detectedMimeType = detected,
                    integrity = IntegrityStatus.HEADER_MISMATCH,
                    detail = "Contents look like $detected but the file is labelled ${declaredMime.ifBlank { "unknown" }}",
                    effectiveSizeBytes = sizeBytes,
                )
                else -> Analysis(
                    detectedMimeType = detected,
                    integrity = IntegrityStatus.UNKNOWN,
                    detail = if (detected.isNotBlank()) "Header matches $detected" else "No recognisable header",
                    effectiveSizeBytes = sizeBytes,
                )
            }
        }

        val combined = SequenceInputStream(ByteArrayInputStream(header), input)
        val (baseIntegrity, effective, baseDetail) = when (type) {
            AppType.MP4 -> {
                val end = mp4BoxEnd(combined, sizeBytes)
                when {
                    end == null -> Triple(
                        IntegrityStatus.TRUNCATED,
                        sizeBytes,
                        "MP4 boxes do not parse to the end of file — file is likely truncated",
                    )
                    end == sizeBytes -> Triple(IntegrityStatus.OK, sizeBytes, "MP4 box structure is complete")
                    end < sizeBytes -> Triple(
                        IntegrityStatus.TRAILING_DATA,
                        end,
                        "Extra ${sizeBytes - end} byte(s) after the last MP4 box — recovery trims them",
                    )
                    else -> Triple(IntegrityStatus.TRUNCATED, sizeBytes, "MP4 structure is incomplete")
                }
            }
            else -> {
                val (pattern, following) = terminatorPattern(type)
                val found = findLast(combined, pattern, following)
                if (found == null) {
                    Triple(
                        IntegrityStatus.TRUNCATED,
                        sizeBytes,
                        "No end marker found for $type — file is likely truncated",
                    )
                } else {
                    val end = terminatorEnd(type, found.first, found.second)
                    when {
                        end == null || end > sizeBytes -> Triple(
                            IntegrityStatus.TRUNCATED, sizeBytes,
                            "End marker for $type is incomplete — file is likely truncated",
                        )
                        end == sizeBytes -> Triple(IntegrityStatus.OK, sizeBytes, "$type end marker found at EOF")
                        else -> Triple(
                            IntegrityStatus.TRAILING_DATA, end,
                            "Extra ${sizeBytes - end} byte(s) after the $type end marker — recovery trims them",
                        )
                    }
                }
            }
        }

        val integrity = when {
            headerUnrecognized -> IntegrityStatus.CORRUPT
            mismatch -> IntegrityStatus.HEADER_MISMATCH
            else -> baseIntegrity
        }
        val detail = buildString {
            append(baseDetail)
            if (mismatch) append(" Contents actually look like $detected.")
            if (headerUnrecognized) append(" Header unrecognised for its type.")
        }
        return Analysis(
            detectedMimeType = detected,
            integrity = integrity,
            detail = detail,
            effectiveSizeBytes = effective,
        )
    }

    /**
     * Exact payload length declared in the header for container formats that
     * store their size (RIFF-based WebP/WAV and SQLite databases). Returns null
     * when the header is too short or the length is implausible.
     */
    private fun containerLength(type: AppType, header: ByteArray): Long? = when (type) {
        AppType.WEBP, AppType.WAV -> {
            if (header.size < 8) {
                null
            } else {
                val size = (header[4].toLong() and 0xFF) or
                    ((header[5].toLong() and 0xFF) shl 8) or
                    ((header[6].toLong() and 0xFF) shl 16) or
                    ((header[7].toLong() and 0xFF) shl 24)
                (8L + size).takeIf { it >= 8 }
            }
        }
        AppType.SQLITE -> {
            if (header.size < 32) {
                null
            } else {
                val rawPageSize = ((header[16].toInt() and 0xFF) shl 8) or (header[17].toInt() and 0xFF)
                val pageSize = if (rawPageSize == 1) 65536L else rawPageSize.toLong()
                val pageCount = ((header[28].toLong() and 0xFF) shl 24) or
                    ((header[29].toLong() and 0xFF) shl 16) or
                    ((header[30].toLong() and 0xFF) shl 8) or
                    (header[31].toLong() and 0xFF)
                if (pageSize in 512..65536 && pageCount > 0) pageSize * pageCount else null
            }
        }
        else -> null
    }

    // -- Magic-byte detection -------------------------------------------------

    fun detectMime(header: ByteArray, name: String): String {
        fun startsWith(vararg bytes: Int): Boolean {
            if (header.size < bytes.size) return false
            return bytes.indices.all { header[it].toInt() and 0xFF == bytes[it] }
        }
        fun ascii(offset: Int, text: String): Boolean {
            if (header.size < offset + text.length) return false
            return text.indices.all { header[offset + it] == text[it].code.toByte() }
        }
        return when {
            startsWith(0xFF, 0xD8, 0xFF) -> "image/jpeg"
            startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
            ascii(0, "GIF87a") || ascii(0, "GIF89a") -> "image/gif"
            ascii(0, "RIFF") && ascii(8, "WEBP") -> "image/webp"
            ascii(0, "RIFF") && ascii(8, "WAVE") -> "audio/wav"
            ascii(0, "RIFF") && ascii(8, "AVI ") -> "video/avi"
            ascii(0, "%PDF-") -> "application/pdf"
            startsWith(0x50, 0x4B, 0x03, 0x04) || startsWith(0x50, 0x4B, 0x05, 0x06) ||
                startsWith(0x50, 0x4B, 0x07, 0x08) -> "application/zip"
            ascii(4, "ftyp") -> "video/mp4"
            ascii(0, "ID3") || startsWith(0xFF, 0xFB) || startsWith(0xFF, 0xF3) -> "audio/mpeg"
            ascii(0, "OggS") -> "audio/ogg"
            ascii(0, "fLaC") -> "audio/flac"
            ascii(0, "SQLite format 3") -> "application/vnd.sqlite3"
            header.isNotEmpty() && header.all { it.toInt() in 9..126 } -> "text/plain"
            // No magic recognized: return "" (not the extension guess) so callers
            // can distinguish "detected from contents" from "assumed from name".
            else -> ""
        }
    }

    private fun extensionMime(ext: String): String = when (ext) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp4", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "avi" -> "video/avi"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg", "oga" -> "audio/ogg"
        "flac" -> "audio/flac"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "txt", "md" -> "text/plain"
        "csv" -> "text/csv"
        "sqlite", "db" -> "application/vnd.sqlite3"
        else -> ""
    }

    private fun canonicalType(detected: String, declared: String, name: String): AppType =
        when (detected.ifBlank { declared }.substringBefore(";").trim().lowercase()) {
            "image/jpeg" -> AppType.JPEG
            "image/png" -> AppType.PNG
            "image/gif" -> AppType.GIF
            "image/webp" -> AppType.WEBP
            "application/pdf" -> AppType.PDF
            "application/zip" -> AppType.ZIP
            "video/mp4", "video/quicktime", "video/x-m4v" -> AppType.MP4
            "audio/mpeg" -> AppType.MP3
            "audio/wav", "audio/x-wav" -> AppType.WAV
            "audio/ogg" -> AppType.OGG
            "audio/flac" -> AppType.FLAC
            "application/vnd.sqlite3" -> AppType.SQLITE
            "text/plain", "text/csv" -> AppType.TEXT
            else -> when (FileClassifier.extensionOf(name)) {
                "jpg", "jpeg" -> AppType.JPEG
                "png" -> AppType.PNG
                "pdf" -> AppType.PDF
                "zip", "docx", "xlsx", "pptx", "apk", "jar", "odt", "ods", "odp" -> AppType.ZIP
                "mp4", "mov", "m4v" -> AppType.MP4
                else -> AppType.UNKNOWN
            }
        }

    private val zipContainerExtensions = setOf(
        "docx", "xlsx", "pptx", "apk", "jar", "odt", "ods", "odp", "epub",
    )

    private fun isMismatch(detected: String, declared: String, name: String): Boolean {
        if (detected.isBlank()) return false
        val declaredClean = declared.substringBefore(";").trim().lowercase()
        if (declaredClean.isBlank() || declaredClean == "application/octet-stream") return false
        if (detected.equals(declaredClean, ignoreCase = true)) return false
        // ZIP magic is expected inside Office/OpenDocument/APK containers.
        if (detected == "application/zip" &&
            FileClassifier.extensionOf(name) in zipContainerExtensions
        ) return false
        if (detected == "text/plain" && declaredClean.startsWith("text/")) return false
        if (detected == "application/zip" && declaredClean == "application/x-zip-compressed") return false
        return true
    }

    // -- End-marker search ----------------------------------------------------

    private fun terminatorPattern(type: AppType): Pair<ByteArray, Int> = when (type) {
        AppType.JPEG -> byteArrayOf(0xFF.toByte(), 0xD9.toByte()) to 0
        AppType.PNG -> "IEND".toByteArray(Charsets.US_ASCII) to 4
        AppType.PDF -> "%%EOF".toByteArray(Charsets.US_ASCII) to 0
        AppType.ZIP -> byteArrayOf(0x50, 0x4B, 0x05, 0x06) to 18 // rest of EOCD record
        else -> byteArrayOf(0xFF.toByte(), 0xD9.toByte()) to 0
    }

    private fun terminatorEnd(type: AppType, patternPos: Long, following: ByteArray): Long? = when (type) {
        AppType.JPEG -> patternPos + 2
        AppType.PNG -> if (following.size >= 4) patternPos + 8 else null
        AppType.PDF -> patternPos + 5
        AppType.ZIP -> {
            if (following.size < 18) {
                null
            } else {
                val commentLen = (following[16].toInt() and 0xFF) or ((following[17].toInt() and 0xFF) shl 8)
                patternPos + 22 + commentLen
            }
        }
        else -> null
    }

    /**
     * Streaming search for the last occurrence of [pattern]; also captures up
     * to [following] bytes after it (needed for PNG CRC / ZIP comment length).
     */
    fun findLast(input: InputStream, pattern: ByteArray, following: Int): Pair<Long, ByteArray>? {
        var lastPos = -1L
        var lastFollowing = ByteArray(0)
        var capturingPos = -1L
        var capturingNeeded = 0
        val capturingBuf = mutableListOf<Byte>()
        var tail = ByteArray(0)
        var segmentStart = 0L
        val buffer = ByteArray(64 * 1024)

        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            val segment = buffer.copyOf(read)

            if (capturingNeeded > 0) {
                val take = minOf(capturingNeeded.toLong(), segment.size.toLong()).toInt()
                for (i in 0 until take) capturingBuf.add(segment[i])
                capturingNeeded -= take
                if (capturingNeeded == 0) {
                    lastFollowing = capturingBuf.toByteArray()
                    capturingPos = -1
                    capturingBuf.clear()
                }
            }

            val combined = tail + segment
            val combinedStart = segmentStart - tail.size
            var idx = indexOf(combined, pattern, 0)
            while (idx >= 0) {
                lastPos = combinedStart + idx
                val afterIdx = idx + pattern.size
                val available = combined.size - afterIdx
                capturingBuf.clear()
                if (available >= following) {
                    lastFollowing = combined.copyOfRange(afterIdx, afterIdx + following)
                    capturingPos = -1
                    capturingNeeded = 0
                } else {
                    for (i in afterIdx until combined.size) capturingBuf.add(combined[i])
                    capturingPos = lastPos
                    capturingNeeded = following - capturingBuf.size
                    lastFollowing = ByteArray(0)
                }
                idx = indexOf(combined, pattern, idx + 1)
            }

            val keep = (pattern.size - 1).coerceAtLeast(0)
            tail = if (keep == 0) ByteArray(0) else combined.takeLast(keep).toByteArray()
            segmentStart += segment.size
        }

        if (lastPos < 0) return null
        val followingBytes = if (capturingPos >= 0) capturingBuf.toByteArray() else lastFollowing
        return lastPos to followingBytes
    }

    /**
     * Walks top-level MP4 boxes. Returns the offset just past the last complete
     * box (== total size for a healthy file), or null when a box is truncated
     * or structurally invalid.
     */
    fun mp4BoxEnd(input: InputStream, available: Long): Long? {
        var pos = 0L
        var boxes = 0
        while (pos < available) {
            val header = readUpTo(input, 8)
            if (header.isEmpty()) break
            if (header.size < 8) return if (boxes > 0) pos else null
            val size32 = ((header[0].toInt() and 0xFF).toLong() shl 24) or
                ((header[1].toInt() and 0xFF).toLong() shl 16) or
                ((header[2].toInt() and 0xFF).toLong() shl 8) or
                (header[3].toInt() and 0xFF).toLong()
            var headerLen = 8L
            var boxSize = size32
            if (size32 == 1L) {
                val ext = readUpTo(input, 8)
                if (ext.size < 8) return null
                boxSize = ext.fold(0L) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF).toLong() }
                headerLen = 16L
            } else if (size32 == 0L) {
                // Box extends to EOF.
                val remaining = available - pos - 8
                if (remaining < 0) return null
                return if (skipFully(input, remaining) == remaining) available else null
            }
            if (boxSize < headerLen) return null
            val payload = boxSize - headerLen
            if (skipFully(input, payload) < payload) return null
            pos += boxSize
            boxes++
        }
        return if (pos == available && boxes > 0) pos else null
    }

    internal fun indexOf(haystack: ByteArray, needle: ByteArray, fromIndex: Int): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        val start = fromIndex.coerceIn(0, haystack.size)
        outer@ for (i in start..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    internal fun readUpTo(input: InputStream, max: Int): ByteArray {
        if (max <= 0) return ByteArray(0)
        val buf = ByteArray(max)
        var read = 0
        while (read < max) {
            val n = input.read(buf, read, max - read)
            if (n <= 0) break
            read += n
        }
        return if (read == max) buf else buf.copyOf(read)
    }

    internal fun skipFully(input: InputStream, count: Long): Long {
        var remaining = count
        var skipped = 0L
        while (remaining > 0) {
            val n = input.skip(remaining)
            if (n > 0) {
                skipped += n
                remaining -= n
            } else {
                val read = input.read()
                if (read < 0) break
                skipped++
                remaining--
            }
        }
        return skipped
    }
}
