package top.mo3ta.recover.data.analyze

import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.IntegrityStatus
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.SequenceInputStream

/**
 * Pure-Kotlin integrity analysis: magic-byte detection (incl. HEIC/GIF/WebP/WAV/SQLite),
 * header/extension mismatch detection, O(1)-I/O tail fast-path for seekable files, and
 * zero-allocation streaming end-marker / ISO-BMFF box-walking analysis.
 */
object FileIntegrityAnalyzer {

    data class Analysis(
        val detectedMimeType: String = "",
        val integrity: IntegrityStatus = IntegrityStatus.UNKNOWN,
        val detail: String = "",
        /** Bytes that belong to the real file; anything beyond this is trailing garbage. */
        val effectiveSizeBytes: Long = 0,
    )

    private enum class AppType {
        JPEG, PNG, GIF, WEBP, HEIC, PDF, ZIP, MP4, MP3, WAV, OGG, FLAC, SQLITE, TEXT, UNKNOWN
    }

    const val DEFAULT_MAX_FULL_SCAN_BYTES = 100L * 1024 * 1024
    const val DEFAULT_IO_BUFFER_BYTES = 64 * 1024

    private val HEIC_BRANDS = setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1", "avif", "avis")
    private val ISOBMFF_BOX_TYPES = setOf(
        "ftyp", "moov", "mdat", "free", "skip", "wide", "meta", "uuid",
        "moof", "mfra", "pdin", "styp", "sidx", "prft", "mehd", "pnot", "pict",
    )

    private val JPEG_EOI = byteArrayOf(0xFF.toByte(), 0xD9.toByte())
    private val PNG_IEND = "IEND".toByteArray(Charsets.US_ASCII)
    private val PDF_EOF = "%%EOF".toByteArray(Charsets.US_ASCII)
    private val ZIP_EOCD = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
    private val GIF_TRAILER = byteArrayOf(0x3B)

    /**
     * Fast-path analyzer for seekable files when hashing is NOT needed: inspects [header]
     * (first <=64 bytes) and [tail] (last <=64 KB starting at [tailOffset]).
     *
     * Returns a complete [Analysis] in <1 ms for container formats (WebP/WAV/SQLite) and for
     * JPEG/PNG/PDF/ZIP/GIF files whose end marker lies within the tail. Returns `null` when
     * a full stream pass is required (e.g. MP4/HEIC box walk, or marker missing from tail).
     */
    fun tryFastTailAnalysis(
        header: ByteArray,
        tailOffset: Long,
        tail: ByteArray,
        name: String,
        declaredMime: String,
        sizeBytes: Long,
    ): Analysis? {
        if (sizeBytes <= 0L) return null
        val detected = detectMime(header, name)
        val type = canonicalType(detected, declaredMime, name)
        val mismatch = isMismatch(detected, declaredMime, name)
        val headerUnrecognized = isHeaderUnrecognized(detected, type)

        // Header-declared container lengths need only the first 32 bytes.
        val declaredLength = containerLength(type, header)
        if (declaredLength != null) {
            return buildContainerAnalysis(type, detected, declaredMime, declaredLength, sizeBytes, headerUnrecognized, mismatch)
        }

        // Only delimiter-terminated formats can be resolved from the tail alone.
        if (type !in setOf(AppType.JPEG, AppType.PNG, AppType.PDF, AppType.ZIP, AppType.GIF)) {
            return null
        }
        val (pattern, following) = terminatorPattern(type)
        val relIdx = lastIndexOf(tail, tail.size, pattern)
        if (relIdx < 0) {
            // If we read the entire file in the tail, we already know the marker is absent!
            if (tailOffset == 0L && tail.size.toLong() == sizeBytes) {
                return finalizeTerminatorAnalysis(
                    type = type,
                    detected = detected,
                    mismatch = mismatch,
                    headerUnrecognized = headerUnrecognized,
                    sizeBytes = sizeBytes,
                    found = null,
                )
            }
            // Marker might sit before tailOffset (e.g., >64 KB trailing garbage) -> stream scan.
            return null
        }

        val afterIdx = relIdx + pattern.size
        val availAfter = (tail.size - afterIdx).coerceAtLeast(0)
        val followingBytes = if (following == 0) {
            ByteArray(0)
        } else {
            tail.copyOfRange(afterIdx, afterIdx + minOf(following, availAfter))
        }
        return finalizeTerminatorAnalysis(
            type = type,
            detected = detected,
            mismatch = mismatch,
            headerUnrecognized = headerUnrecognized,
            sizeBytes = sizeBytes,
            found = (tailOffset + relIdx) to followingBytes,
        )
    }

    fun analyzeStream(
        input: InputStream,
        name: String,
        declaredMime: String,
        sizeBytes: Long,
        deepScan: Boolean,
        maxFullScanBytes: Long = DEFAULT_MAX_FULL_SCAN_BYTES,
        ioBufferBytes: Int = DEFAULT_IO_BUFFER_BYTES,
    ): Analysis {
        val header = readUpTo(input, 64)
        val detected = detectMime(header, name)
        val type = canonicalType(detected, declaredMime, name)
        val mismatch = isMismatch(detected, declaredMime, name)
        val headerUnrecognized = isHeaderUnrecognized(detected, type)

        // Formats that declare their exact length in the header need no streaming search.
        val declaredLength = if (deepScan && sizeBytes > 0) containerLength(type, header) else null
        if (declaredLength != null) {
            return buildContainerAnalysis(type, detected, declaredMime, declaredLength, sizeBytes, headerUnrecognized, mismatch)
        }

        val fullScanEligible = deepScan &&
            sizeBytes in 1..maxFullScanBytes &&
            type in setOf(AppType.JPEG, AppType.PNG, AppType.GIF, AppType.PDF, AppType.ZIP, AppType.MP4, AppType.HEIC)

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
        return when (type) {
            AppType.MP4, AppType.HEIC -> {
                val end = mp4BoxEnd(combined, sizeBytes)
                val (baseIntegrity, effective, baseDetail) = when {
                    end == null -> Triple(
                        IntegrityStatus.TRUNCATED,
                        sizeBytes,
                        "$type boxes do not parse to the end of file — file is likely truncated",
                    )
                    end == sizeBytes -> Triple(IntegrityStatus.OK, sizeBytes, "$type box structure is complete")
                    end < sizeBytes -> Triple(
                        IntegrityStatus.TRAILING_DATA,
                        end,
                        "Extra ${sizeBytes - end} byte(s) after the last $type box — recovery trims them",
                    )
                    else -> Triple(IntegrityStatus.TRUNCATED, sizeBytes, "$type structure is incomplete")
                }
                composeFinalAnalysis(detected, mismatch, headerUnrecognized, baseIntegrity, effective, baseDetail)
            }
            else -> {
                val (pattern, following) = terminatorPattern(type)
                val found = findLast(combined, pattern, following, ioBufferBytes)
                finalizeTerminatorAnalysis(
                    type = type,
                    detected = detected,
                    mismatch = mismatch,
                    headerUnrecognized = headerUnrecognized,
                    sizeBytes = sizeBytes,
                    found = found,
                )
            }
        }
    }

    private fun isHeaderUnrecognized(detected: String, type: AppType): Boolean =
        detected.isBlank() &&
            type in setOf(
                AppType.JPEG, AppType.PNG, AppType.GIF, AppType.WEBP,
                AppType.HEIC, AppType.PDF, AppType.ZIP, AppType.MP4,
            )

    private fun buildContainerAnalysis(
        type: AppType,
        detected: String,
        declaredMime: String,
        declaredLength: Long,
        sizeBytes: Long,
        headerUnrecognized: Boolean,
        mismatch: Boolean,
    ): Analysis {
        val containerIntegrity = when {
            headerUnrecognized -> IntegrityStatus.CORRUPT
            mismatch -> IntegrityStatus.HEADER_MISMATCH
            declaredLength == sizeBytes -> IntegrityStatus.OK
            declaredLength in 1 until sizeBytes -> IntegrityStatus.TRAILING_DATA
            else -> IntegrityStatus.TRUNCATED
        }
        val containerDetail = when {
            headerUnrecognized ->
                "File header does not match its type — contents may be corrupt or not a real $type file"
            mismatch ->
                "Contents look like $detected but the file is labelled ${declaredMime.ifBlank { "unknown" }}"
            declaredLength == sizeBytes ->
                "$type length matches the header-declared size"
            declaredLength in 1 until sizeBytes ->
                "Extra ${sizeBytes - declaredLength} byte(s) after the $type payload — recovery trims them"
            else ->
                "File is smaller than its $type header declares — file is likely truncated"
        }
        return Analysis(
            detectedMimeType = detected,
            integrity = containerIntegrity,
            detail = containerDetail,
            effectiveSizeBytes = if (declaredLength in 1..sizeBytes) declaredLength else sizeBytes,
        )
    }

    private fun finalizeTerminatorAnalysis(
        type: AppType,
        detected: String,
        mismatch: Boolean,
        headerUnrecognized: Boolean,
        sizeBytes: Long,
        found: Pair<Long, ByteArray>?,
    ): Analysis {
        val (baseIntegrity, effective, baseDetail) = if (found == null) {
            Triple(
                IntegrityStatus.TRUNCATED,
                sizeBytes,
                "No end marker found for $type — file is likely truncated",
            )
        } else {
            val end = terminatorEnd(type, found.first, found.second)
            when {
                end == null || end > sizeBytes -> Triple(
                    IntegrityStatus.TRUNCATED,
                    sizeBytes,
                    "End marker for $type is incomplete — file is likely truncated",
                )
                end == sizeBytes -> Triple(IntegrityStatus.OK, sizeBytes, "$type end marker found at EOF")
                else -> Triple(
                    IntegrityStatus.TRAILING_DATA,
                    end,
                    "Extra ${sizeBytes - end} byte(s) after the $type end marker — recovery trims them",
                )
            }
        }
        return composeFinalAnalysis(detected, mismatch, headerUnrecognized, baseIntegrity, effective, baseDetail)
    }

    private fun composeFinalAnalysis(
        detected: String,
        mismatch: Boolean,
        headerUnrecognized: Boolean,
        baseIntegrity: IntegrityStatus,
        effective: Long,
        baseDetail: String,
    ): Analysis {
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
            for (i in bytes.indices) {
                if ((header[i].toInt() and 0xFF) != bytes[i]) return false
            }
            return true
        }
        fun ascii(offset: Int, text: String): Boolean {
            if (header.size < offset + text.length) return false
            for (i in text.indices) {
                if (header[offset + i] != text[i].code.toByte()) return false
            }
            return true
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
            ascii(4, "ftyp") -> classifyFtypMime(header)
            ascii(0, "ID3") || startsWith(0xFF, 0xFB) || startsWith(0xFF, 0xF3) -> "audio/mpeg"
            ascii(0, "OggS") -> "audio/ogg"
            ascii(0, "fLaC") -> "audio/flac"
            ascii(0, "SQLite format 3") -> "application/vnd.sqlite3"
            header.isNotEmpty() && isPlainAsciiText(header) -> "text/plain"
            else -> ""
        }
    }

    private fun classifyFtypMime(header: ByteArray): String {
        if (header.size < 12) return "video/mp4"
        val brand = String(header, 8, 4, Charsets.US_ASCII)
        return when {
            brand in HEIC_BRANDS -> "image/heic"
            brand == "qt  " -> "video/quicktime"
            brand == "M4A " || brand == "M4B " -> "audio/mp4"
            else -> "video/mp4"
        }
    }

    private fun isPlainAsciiText(header: ByteArray): Boolean {
        for (b in header) {
            if (b.toInt() !in 9..126) return false
        }
        return true
    }

    private fun canonicalType(detected: String, declared: String, name: String): AppType =
        when (detected.ifBlank { declared }.substringBefore(";").trim().lowercase()) {
            "image/jpeg" -> AppType.JPEG
            "image/png" -> AppType.PNG
            "image/gif" -> AppType.GIF
            "image/webp" -> AppType.WEBP
            "image/heic", "image/heif", "image/avif" -> AppType.HEIC
            "application/pdf" -> AppType.PDF
            "application/zip" -> AppType.ZIP
            "video/mp4", "video/quicktime", "video/x-m4v", "audio/mp4" -> AppType.MP4
            "audio/mpeg" -> AppType.MP3
            "audio/wav", "audio/x-wav" -> AppType.WAV
            "audio/ogg" -> AppType.OGG
            "audio/flac" -> AppType.FLAC
            "application/vnd.sqlite3" -> AppType.SQLITE
            "text/plain", "text/csv" -> AppType.TEXT
            else -> when (FileClassifier.extensionOf(name)) {
                "jpg", "jpeg" -> AppType.JPEG
                "png" -> AppType.PNG
                "gif" -> AppType.GIF
                "heic", "heif", "avif" -> AppType.HEIC
                "pdf" -> AppType.PDF
                "zip", "docx", "xlsx", "pptx", "apk", "jar", "odt", "ods", "odp" -> AppType.ZIP
                "mp4", "mov", "m4v", "m4a" -> AppType.MP4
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
        if (detected == "application/zip" &&
            FileClassifier.extensionOf(name) in zipContainerExtensions
        ) return false
        if (detected == "image/heic" &&
            (declaredClean == "image/heif" || declaredClean == "image/avif")
        ) return false
        if (detected == "text/plain" && declaredClean.startsWith("text/")) return false
        if (detected == "application/zip" && declaredClean == "application/x-zip-compressed") return false
        return true
    }

    // -- End-marker search (zero per-chunk allocation) ------------------------

    private fun terminatorPattern(type: AppType): Pair<ByteArray, Int> = when (type) {
        AppType.JPEG -> JPEG_EOI to 0
        AppType.PNG -> PNG_IEND to 4
        AppType.GIF -> GIF_TRAILER to 0
        AppType.PDF -> PDF_EOF to 0
        AppType.ZIP -> ZIP_EOCD to 18 // rest of EOCD record
        else -> JPEG_EOI to 0
    }

    private fun terminatorEnd(type: AppType, patternPos: Long, following: ByteArray): Long? = when (type) {
        AppType.JPEG -> patternPos + 2
        AppType.PNG -> if (following.size >= 4) patternPos + 8 else null
        AppType.GIF -> patternPos + 1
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
     * Zero-allocation streaming search for the last occurrence of [pattern]; also captures
     * up to [following] bytes after it (needed for PNG CRC / ZIP comment length).
     *
     * Uses a single sliding buffer and scans each chunk right-to-left (`lastIndexOf`) so
     * healthy files locate their end marker with minimal comparisons and zero GC churn.
     */
    fun findLast(
        input: InputStream,
        pattern: ByteArray,
        following: Int,
        bufferBytes: Int = DEFAULT_IO_BUFFER_BYTES,
    ): Pair<Long, ByteArray>? {
        val overlap = (pattern.size - 1).coerceAtLeast(0)
        val chunkCap = bufferBytes.coerceAtLeast(4096)
        val buf = ByteArray(overlap + chunkCap)
        val captured = if (following > 0) ByteArray(following) else ByteArray(0)
        var capturedLen = 0
        var lastPos = -1L
        var capturingNeeded = 0
        var carry = 0
        var segmentStart = 0L

        while (true) {
            val read = input.read(buf, carry, chunkCap)
            if (read <= 0) break
            val totalLen = carry + read
            val combinedStart = segmentStart - carry

            // Finish capturing trailing bytes from a match near the end of the previous chunk.
            if (capturingNeeded > 0) {
                val take = minOf(capturingNeeded, read)
                System.arraycopy(buf, carry, captured, capturedLen, take)
                capturedLen += take
                capturingNeeded -= take
            }

            // Scan right-to-left: the rightmost hit in this window supersedes all earlier hits!
            val idx = lastIndexOf(buf, totalLen, pattern)
            if (idx >= 0) {
                lastPos = combinedStart + idx
                if (following > 0) {
                    val afterIdx = idx + pattern.size
                    val avail = totalLen - afterIdx
                    val take = minOf(following, avail)
                    if (take > 0) {
                        System.arraycopy(buf, afterIdx, captured, 0, take)
                    }
                    capturedLen = take
                    capturingNeeded = following - take
                }
            }

            // Keep only the final `overlap` bytes at the start of `buf` for cross-boundary matches.
            val nextCarry = minOf(overlap, totalLen)
            if (nextCarry > 0) {
                System.arraycopy(buf, totalLen - nextCarry, buf, 0, nextCarry)
            }
            carry = nextCarry
            segmentStart += read
        }

        if (lastPos < 0L) return null
        val followingBytes = when {
            following == 0 -> ByteArray(0)
            capturedLen == following -> captured
            else -> captured.copyOf(capturedLen)
        }
        return lastPos to followingBytes
    }

    /**
     * Walks top-level ISO-BMFF (MP4/HEIC/MOV) boxes. Returns:
     *  - `available` when healthy boxes reach EOF,
     *  - `pos < available` when >=2 valid boxes are followed by non-box trailing garbage,
     *  - `null` when a box is truncated or structurally invalid.
     */
    fun mp4BoxEnd(input: InputStream, available: Long): Long? {
        var pos = 0L
        var boxes = 0
        val header = ByteArray(8)
        val ext = ByteArray(8)
        while (pos < available) {
            val read = readExactInto(input, header, 8)
            if (read == 0) break
            if (read < 8) return if (boxes >= 2) pos else null
            val size32 = ((header[0].toInt() and 0xFF).toLong() shl 24) or
                ((header[1].toInt() and 0xFF).toLong() shl 16) or
                ((header[2].toInt() and 0xFF).toLong() shl 8) or
                (header[3].toInt() and 0xFF).toLong()
            val boxType = String(header, 4, 4, Charsets.US_ASCII)
            if (boxes >= 2 && boxType !in ISOBMFF_BOX_TYPES) {
                // Valid ISO-BMFF container followed by trailing garbage -> trim at `pos`.
                return pos
            }
            var headerLen = 8L
            var boxSize = size32
            if (size32 == 1L) {
                if (readExactInto(input, ext, 8) < 8) return null
                var s64 = 0L
                for (i in 0 until 8) {
                    s64 = (s64 shl 8) or (ext[i].toInt() and 0xFF).toLong()
                }
                boxSize = s64
                headerLen = 16L
            } else if (size32 == 0L) {
                val remaining = available - pos - 8L
                if (remaining < 0L) return null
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
        val first = needle[0]
        val max = haystack.size - needle.size
        var i = start
        while (i <= max) {
            if (haystack[i] == first) {
                var j = 1
                while (j < needle.size && haystack[i + j] == needle[j]) j++
                if (j == needle.size) return i
            }
            i++
        }
        return -1
    }

    internal fun lastIndexOf(haystack: ByteArray, length: Int, needle: ByteArray): Int {
        if (needle.isEmpty() || length < needle.size) return -1
        val first = needle[0]
        var i = length - needle.size
        while (i >= 0) {
            if (haystack[i] == first) {
                var j = 1
                while (j < needle.size && haystack[i + j] == needle[j]) j++
                if (j == needle.size) return i
            }
            i--
        }
        return -1
    }

    internal fun readUpTo(input: InputStream, max: Int): ByteArray {
        if (max <= 0) return ByteArray(0)
        val buf = ByteArray(max)
        val read = readExactInto(input, buf, max)
        return if (read == max) buf else buf.copyOf(read)
    }

    private fun readExactInto(input: InputStream, dest: ByteArray, len: Int): Int {
        var read = 0
        while (read < len) {
            val n = input.read(dest, read, len - read)
            if (n <= 0) break
            read += n
        }
        return read
    }

    internal fun skipFully(input: InputStream, count: Long): Long {
        var remaining = count
        var skipped = 0L
        var drainBuf: ByteArray? = null
        while (remaining > 0L) {
            val n = input.skip(remaining)
            if (n > 0L) {
                skipped += n
                remaining -= n
            } else {
                // Fall back to chunked read (not 1-byte input.read()!) when skip returns 0.
                val buf = drainBuf ?: ByteArray(minOf(remaining, 16L * 1024L).toInt()).also { drainBuf = it }
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val read = input.read(buf, 0, toRead)
                if (read <= 0) break
                skipped += read
                remaining -= read
            }
        }
        return skipped
    }
}
