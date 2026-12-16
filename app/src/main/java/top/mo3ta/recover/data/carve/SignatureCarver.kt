package top.mo3ta.recover.data.carve

import top.mo3ta.recover.data.analyze.FileIntegrityAnalyzer
import top.mo3ta.recover.data.model.IntegrityStatus
import java.io.ByteArrayInputStream
import java.io.InputStream

data class CarvedCandidate(
    val mimeType: String,
    val offset: Long,
    val length: Long,
    val integrity: IntegrityStatus,
    val detail: String,
)

/**
 * O(1)-memory streaming signature carver for disk images (`*.img`, `*.dd`, raw dumps).
 *
 * Performance & low-end device guarantees:
 *  - Fixed sliding window (~72 KB on low-RAM devices, ~132 KB on standard devices) regardless
 *    of disk image or candidate file size — zero `GrowableBuffer` allocations, zero OOM risk.
 *  - Single-pass first-byte anchor lookup table skips ~96% of non-header bytes in 1 array read.
 *  - Cooperative cancellation checked on every refill/skip so cancelling stops immediately.
 *
 * Advanced structural carving techniques:
 *  - **JPEG**: marker-segment walker skips APP1/EXIF embedded thumbnails so smartphone photos
 *    are never prematurely truncated at the thumbnail's `FF D9`, then scans entropy data
 *    respecting `FF 00` byte stuffing and `FF D0..D7` restart markers (with fallback for
 *    minimal/synthetic streams).
 *  - **PNG**: chunk-length walker (`IHDR` → ... → `IEND`) avoids false `IEND` matches inside
 *    compressed `IDAT` payloads (with fallback for header-only synthetic streams).
 *  - **GIF87a / GIF89a**: block-aware walker (color tables, extensions, image sub-blocks) to `0x3B`.
 *  - **ISO-BMFF (`ftyp`)**: classifies `image/heic` (HEIC/HEIF/AVIF), `video/quicktime` (MOV),
 *    `audio/mp4` (M4A), and `video/mp4` (MP4) from major brand and walks top-level boxes inline
 *    in O(1) RAM.
 *  - **RIFF (WebP / WAV) & SQLite**: parses header-declared lengths and verifies/skips the full
 *    payload in the stream so truncated containers are flagged and inner bytes aren't re-carved.
 *  - **PDF & ZIP**: O(1)-memory streaming search for `%%EOF` and ZIP EOCD + comment length.
 */
object SignatureCarver {

    const val DEFAULT_MAX_CANDIDATE_BYTES: Long = 128L * 1024 * 1024
    const val MIN_WINDOW_BYTES: Int = 72 * 1024 // >= 65535 + overhead for JPEG marker verification
    const val DEFAULT_WINDOW_BYTES: Int = 128 * 1024

    private const val LOOKBACK_BYTES = 4
    private const val PROGRESS_INTERVAL_BYTES = 256L * 1024

    private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val PDF_SIG = "%PDF-".toByteArray(Charsets.US_ASCII)
    private val ZIP_SIG = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    private val ZIP_EOCD = byteArrayOf(0x50, 0x4B, 0x05, 0x06)
    private val PDF_EOF = "%%EOF".toByteArray(Charsets.US_ASCII)
    private val PNG_IEND = "IEND".toByteArray(Charsets.US_ASCII)
    private val SQLITE_SIG = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    private val GIF87A_SIG = "GIF87a".toByteArray(Charsets.US_ASCII)
    private val GIF89A_SIG = "GIF89a".toByteArray(Charsets.US_ASCII)
    private val RIFF_SIG = "RIFF".toByteArray(Charsets.US_ASCII)
    private val WEBP_TAG = "WEBP".toByteArray(Charsets.US_ASCII)
    private val WAVE_TAG = "WAVE".toByteArray(Charsets.US_ASCII)
    private val FTYP_TAG = "ftyp".toByteArray(Charsets.US_ASCII)

    /** First-byte dispatch table for O(1) skipping of non-signature bytes. */
    private val IS_ANCHOR = BooleanArray(256).apply {
        this[0xFF] = true // JPEG (FF D8 FF)
        this[0x89] = true // PNG
        this['G'.code] = true // GIF87a / GIF89a
        this['%'.code] = true // %PDF-
        this['P'.code] = true // PK.. (ZIP)
        this['R'.code] = true // RIFF (WebP / WAV)
        this['S'.code] = true // SQLite format 3\0
        this['f'.code] = true // ftyp (at +4 of ISO-BMFF box)
    }

    private val HEIC_BRANDS = setOf("heic", "heix", "hevc", "hevx", "mif1", "msf1", "avif", "avis")
    private val ISOBMFF_BOX_TYPES = setOf(
        "ftyp", "moov", "mdat", "free", "skip", "wide", "meta", "uuid",
        "moof", "mfra", "pdin", "styp", "sidx", "prft", "mehd", "pnot", "pict",
    )

    /**
     * Fixed-capacity sliding window over an [InputStream] that preserves [LOOKBACK_BYTES]
     * behind [cursor] so `ftyp` (+4) lookback never misses across buffer refills.
     */
    private class StreamWindow(
        private val input: InputStream,
        windowBytes: Int,
        private val isCancelled: () -> Boolean,
        private val onReadProgress: (Long) -> Unit,
    ) {
        val capacity: Int = maxOf(windowBytes, MIN_WINDOW_BYTES)
        val buf: ByteArray = ByteArray(capacity + LOOKBACK_BYTES + 64)
        var cursor: Int = 0
        var limit: Int = 0
        var bufStartAbs: Long = 0L
        var eof: Boolean = false
        var totalRead: Long = 0L
        private var lastProgressReported: Long = 0L

        val absPos: Long get() = bufStartAbs + cursor
        val available: Int get() = limit - cursor

        fun ensure(minBytes: Int): Boolean {
            if (available >= minBytes) return true
            if (eof) return false
            compact()
            val target = minOf(minBytes, buf.size - cursor)
            while (available < target && !eof) {
                if (isCancelled()) return false
                val space = buf.size - limit
                if (space <= 0) break
                val n = input.read(buf, limit, space)
                if (n < 0) {
                    eof = true
                    break
                }
                if (n > 0) {
                    limit += n
                    totalRead += n
                    if (totalRead - lastProgressReported >= PROGRESS_INTERVAL_BYTES) {
                        lastProgressReported = totalRead
                        onReadProgress(totalRead)
                    }
                }
            }
            return available >= minBytes
        }

        private fun compact() {
            if (cursor <= LOOKBACK_BYTES) return
            val keepFrom = cursor - LOOKBACK_BYTES
            val count = limit - keepFrom
            if (count > 0) {
                System.arraycopy(buf, keepFrom, buf, 0, count)
            }
            bufStartAbs += keepFrom
            cursor = LOOKBACK_BYTES
            limit = count
        }

        fun byteAt(rel: Int): Int = buf[cursor + rel].toInt() and 0xFF

        fun u16BE(rel: Int): Int = (byteAt(rel) shl 8) or byteAt(rel + 1)

        fun u16LE(rel: Int): Int = byteAt(rel) or (byteAt(rel + 1) shl 8)

        fun u32BE(rel: Int): Long =
            (byteAt(rel).toLong() shl 24) or
                (byteAt(rel + 1).toLong() shl 16) or
                (byteAt(rel + 2).toLong() shl 8) or
                byteAt(rel + 3).toLong()

        fun u32LE(rel: Int): Long =
            byteAt(rel).toLong() or
                (byteAt(rel + 1).toLong() shl 8) or
                (byteAt(rel + 2).toLong() shl 16) or
                (byteAt(rel + 3).toLong() shl 24)

        fun u64BE(rel: Int): Long = (u32BE(rel) shl 32) or u32BE(rel + 4)

        fun ascii4(rel: Int): String = String(buf, cursor + rel, 4, Charsets.US_ASCII)

        fun matches(rel: Int, pattern: ByteArray): Boolean {
            val base = cursor + rel
            if (base < 0 || base + pattern.size > limit) return false
            for (i in pattern.indices) {
                if (buf[base + i] != pattern[i]) return false
            }
            return true
        }

        /**
         * Advances by up to [count] bytes. Returns actual bytes advanced (less than [count]
         * only on EOF or cancellation). Uses O(1) memory even for multi-gigabyte skips.
         */
        fun advance(count: Long): Long {
            if (count <= 0L) return 0L
            var remaining = count
            var moved = 0L
            while (remaining > 0L) {
                val avail = available.toLong()
                if (avail > 0L) {
                    val step = minOf(avail, remaining).toInt()
                    cursor += step
                    moved += step
                    remaining -= step
                } else {
                    if (eof || isCancelled()) break
                    if (!ensure(1)) break
                }
            }
            return moved
        }
    }

    /**
     * Carves embedded files from [input] in O(1) memory.
     *
     * @param maxCandidateBytes upper bound on any single carved candidate.
     * @param windowBytes sliding window size (auto-clamped to at least [MIN_WINDOW_BYTES]).
     * @param isCancelled cooperative cancellation check (e.g. `{ !coroutineContext.isActive }`).
     * @param onProgress invoked with `(bytesScannedSoFar, candidatesFoundSoFar)`.
     */
    fun carve(
        input: InputStream,
        maxCandidateBytes: Long = DEFAULT_MAX_CANDIDATE_BYTES,
        windowBytes: Int = DEFAULT_WINDOW_BYTES,
        isCancelled: () -> Boolean = { false },
        onProgress: (scannedBytes: Long, found: Int) -> Unit = { _, _ -> },
    ): List<CarvedCandidate> {
        val candidates = mutableListOf<CarvedCandidate>()
        val win = StreamWindow(
            input = input,
            windowBytes = windowBytes,
            isCancelled = isCancelled,
            onReadProgress = { scanned -> onProgress(scanned, candidates.size) },
        )

        while (!isCancelled()) {
            if (!win.ensure(16)) {
                if (win.available == 0) break
            }
            val foundHeader = scanToNextHeader(win)
            if (foundHeader == null) {
                if (win.eof || isCancelled()) break
                continue
            }

            val candidate = when (foundHeader) {
                HeaderKind.JPEG -> carveJpeg(win, maxCandidateBytes, isCancelled)
                HeaderKind.PNG -> carvePng(win, maxCandidateBytes, isCancelled)
                HeaderKind.GIF -> carveGif(win, maxCandidateBytes, isCancelled)
                HeaderKind.PDF -> carveDelimited(
                    win = win,
                    mime = "application/pdf",
                    minOffset = PDF_SIG.size,
                    terminator = PDF_EOF,
                    extraAfterTerminator = 0,
                    maxCandidateBytes = maxCandidateBytes,
                    isCancelled = isCancelled,
                )
                HeaderKind.ZIP -> carveZip(win, maxCandidateBytes, isCancelled)
                HeaderKind.WEBP -> carveRiff(win, "image/webp", maxCandidateBytes)
                HeaderKind.WAV -> carveRiff(win, "audio/wav", maxCandidateBytes)
                HeaderKind.SQLITE -> carveSqlite(win, maxCandidateBytes)
                HeaderKind.ISOBMFF -> carveIsoBmff(win, maxCandidateBytes, isCancelled)
            }
            candidates += candidate
            onProgress(win.totalRead, candidates.size)
        }

        onProgress(win.totalRead, candidates.size)
        return candidates
    }

    /** Byte-array convenience used by tests and small images. */
    fun carveBytes(bytes: ByteArray): List<CarvedCandidate> =
        carve(ByteArrayInputStream(bytes))

    /**
     * Box-walk helper for MP4/HEIC/MOV segments. Returns refined length, or null if boxes
     * do not parse cleanly within [segmentBytes].
     */
    fun refineMp4Length(segmentBytes: ByteArray): Long? =
        FileIntegrityAnalyzer.mp4BoxEnd(
            ByteArrayInputStream(segmentBytes),
            segmentBytes.size.toLong(),
        )

    private enum class HeaderKind {
        JPEG, PNG, GIF, PDF, ZIP, WEBP, WAV, SQLITE, ISOBMFF
    }

    /**
     * Advances [win] to the exact start byte of the next valid file header using the
     * single-byte anchor dispatch table. Leaves `win.cursor` at the header's first byte.
     */
    private fun scanToNextHeader(win: StreamWindow): HeaderKind? {
        val buf = win.buf
        while (true) {
            // Keep at least 16 bytes of lookahead before EOF so every header check is safe.
            if (win.available < 16 && !win.eof) {
                win.ensure(16)
            }
            val avail = win.available
            if (avail < 4) {
                win.cursor = win.limit
                return null
            }
            val safeEnd = if (win.eof) win.limit else win.limit - 15
            var i = win.cursor
            while (i < safeEnd) {
                val b = buf[i].toInt() and 0xFF
                if (IS_ANCHOR[b]) {
                    val kind = matchAt(win, i, b)
                    if (kind != null) {
                        win.cursor = if (kind == HeaderKind.ISOBMFF) i - 4 else i
                        return kind
                    }
                }
                i++
            }
            win.cursor = safeEnd
            if (win.eof) {
                return null
            }
            if (!win.ensure(16) && win.available == 0) return null
        }
    }

    private fun matchAt(win: StreamWindow, idx: Int, firstByte: Int): HeaderKind? {
        val buf = win.buf
        val limit = win.limit
        val rem = limit - idx
        return when (firstByte) {
            0xFF -> {
                if (rem >= 4 &&
                    buf[idx + 1] == 0xD8.toByte() &&
                    buf[idx + 2] == 0xFF.toByte() &&
                    isValidJpegFirstMarker(buf[idx + 3].toInt() and 0xFF)
                ) {
                    HeaderKind.JPEG
                } else null
            }
            0x89 -> if (rem >= PNG_SIG.size && matchesRaw(buf, idx, PNG_SIG)) HeaderKind.PNG else null
            'G'.code -> {
                if (rem >= 6 && (matchesRaw(buf, idx, GIF87A_SIG) || matchesRaw(buf, idx, GIF89A_SIG))) {
                    HeaderKind.GIF
                } else null
            }
            '%'.code -> if (rem >= PDF_SIG.size && matchesRaw(buf, idx, PDF_SIG)) HeaderKind.PDF else null
            'P'.code -> if (rem >= ZIP_SIG.size && matchesRaw(buf, idx, ZIP_SIG)) HeaderKind.ZIP else null
            'R'.code -> {
                if (rem >= 12 && matchesRaw(buf, idx, RIFF_SIG)) {
                    when {
                        matchesRaw(buf, idx + 8, WEBP_TAG) -> HeaderKind.WEBP
                        matchesRaw(buf, idx + 8, WAVE_TAG) -> HeaderKind.WAV
                        else -> null
                    }
                } else null
            }
            'S'.code -> if (rem >= SQLITE_SIG.size && matchesRaw(buf, idx, SQLITE_SIG)) HeaderKind.SQLITE else null
            'f'.code -> {
                if (idx >= 4 && rem >= 8 && matchesRaw(buf, idx, FTYP_TAG)) {
                    val boxSize = ((buf[idx - 4].toInt() and 0xFF).toLong() shl 24) or
                        ((buf[idx - 3].toInt() and 0xFF).toLong() shl 16) or
                        ((buf[idx - 2].toInt() and 0xFF).toLong() shl 8) or
                        (buf[idx - 1].toInt() and 0xFF).toLong()
                    if (boxSize in 16L..1_000_000L && isPrintableAscii4(buf, idx + 4)) {
                        HeaderKind.ISOBMFF
                    } else null
                } else null
            }
            else -> null
        }
    }

    private fun isValidJpegFirstMarker(marker: Int): Boolean =
        marker in 0xE0..0xEF || // APP0..APP15 (JFIF, EXIF, ICC, Adobe)
            marker == 0xDB || // DQT
            marker == 0xC0 || marker == 0xC1 || marker == 0xC2 || // SOF0..SOF2
            marker == 0xC4 || // DHT
            marker == 0xDD || // DRI
            marker == 0xFE // COM

    // -- Format carvers (all O(1) memory) -------------------------------------

    /**
     * Advanced JPEG carver: walks verified marker segments (skipping APP1 EXIF thumbnails
     * cleanly by length) until `SOS` (`FF DA`), then scans entropy data ignoring `FF 00`
     * byte stuffing and `FF D0..D7` restart markers until `EOI` (`FF D9`). Falls back to
     * raw `FF D9` scanning if a minimal/synthetic stream lacks standard marker lengths.
     */
    private fun carveJpeg(
        win: StreamWindow,
        maxCandidateBytes: Long,
        isCancelled: () -> Boolean,
    ): CarvedCandidate {
        val startAbs = win.absPos
        win.advance(2) // consume FF D8 (SOI)

        var usedStructuredWalk = false
        var sawSos = false

        markerLoop@ while (!isCancelled()) {
            val consumed = win.absPos - startAbs
            if (consumed > maxCandidateBytes) {
                return CarvedCandidate(
                    mimeType = "image/jpeg",
                    offset = startAbs,
                    length = maxCandidateBytes,
                    integrity = IntegrityStatus.TRUNCATED,
                    detail = "JPEG exceeded $maxCandidateBytes bytes without EOI — truncated",
                )
            }
            if (!win.ensure(4)) break@markerLoop

            // Skip marker prefix 0xFF fill bytes.
            if (win.byteAt(0) != 0xFF) {
                // Not a marker boundary -> fall back to raw EOI scan from here.
                return finishRawJpegScan(win, startAbs, maxCandidateBytes, isCancelled)
            }
            while (win.available >= 2 && win.byteAt(0) == 0xFF && win.byteAt(1) == 0xFF) {
                win.advance(1)
                if (!win.ensure(2)) break@markerLoop
            }
            if (!win.ensure(2)) break@markerLoop
            val marker = win.byteAt(1)

            when {
                marker == 0xD9 -> {
                    // EOI reached cleanly!
                    win.advance(2)
                    val len = win.absPos - startAbs
                    return CarvedCandidate(
                        mimeType = "image/jpeg",
                        offset = startAbs,
                        length = len,
                        integrity = IntegrityStatus.OK,
                        detail = "Carved image/jpeg at offset $startAbs ($len bytes)",
                    )
                }
                marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8 -> {
                    // Standalone / restart / fill marker with no length field.
                    win.advance(2)
                }
                marker == 0xDA -> {
                    // Start of Scan (SOS): skip SOS header, then scan entropy-coded stream.
                    if (!win.ensure(4)) break@markerLoop
                    val segLen = win.u16BE(2)
                    if (segLen < 2 || consumed + 2 + segLen > maxCandidateBytes) {
                        return finishRawJpegScan(win, startAbs, maxCandidateBytes, isCancelled)
                    }
                    win.advance(2L + segLen)
                    sawSos = true
                    usedStructuredWalk = true
                    // Scan entropy-coded bytes until a non-stuffed, non-RST 0xFF marker.
                    while (!isCancelled()) {
                        if (win.absPos - startAbs > maxCandidateBytes) {
                            return CarvedCandidate(
                                mimeType = "image/jpeg",
                                offset = startAbs,
                                length = maxCandidateBytes,
                                integrity = IntegrityStatus.TRUNCATED,
                                detail = "JPEG exceeded $maxCandidateBytes bytes without EOI — truncated",
                            )
                        }
                        if (!win.ensure(2)) break@markerLoop
                        val buf = win.buf
                        val lim = win.limit - 1
                        var i = win.cursor
                        var foundMarker = false
                        while (i < lim) {
                            if (buf[i] == 0xFF.toByte()) {
                                val next = buf[i + 1].toInt() and 0xFF
                                if (next == 0x00 || next in 0xD0..0xD7) {
                                    // Stuffed literal 0xFF or restart marker — stay in entropy stream.
                                    i += 2
                                    continue
                                }
                                if (next == 0xFF) {
                                    i++
                                    continue
                                }
                                win.cursor = i
                                foundMarker = true
                                break
                            }
                            i++
                        }
                        if (foundMarker) {
                            continue@markerLoop
                        }
                        win.cursor = lim
                        if (win.eof) {
                            win.cursor = win.limit
                            break@markerLoop
                        }
                    }
                }
                else -> {
                    // Variable-length segment (APP0..APP15 incl. EXIF, DQT, DHT, SOFn, COM, DRI).
                    if (!win.ensure(4)) break@markerLoop
                    val segLen = win.u16BE(2)
                    val totalSeg = 2 + segLen
                    if (segLen < 2 || consumed + totalSeg > maxCandidateBytes) {
                        return finishRawJpegScan(win, startAbs, maxCandidateBytes, isCancelled)
                    }
                    // Verify the byte right after this segment is another 0xFF marker!
                    // All valid JPEG segments are <= 65,537 bytes and fit inside our window.
                    if (win.ensure(totalSeg + 1) && win.byteAt(totalSeg) == 0xFF) {
                        win.advance(totalSeg.toLong())
                        usedStructuredWalk = true
                    } else if (!usedStructuredWalk && !sawSos) {
                        // Minimal/synthetic JPEG without real segment lengths — fall back cleanly.
                        return finishRawJpegScan(win, startAbs, maxCandidateBytes, isCancelled)
                    } else {
                        return finishRawJpegScan(win, startAbs, maxCandidateBytes, isCancelled)
                    }
                }
            }
        }

        val len = (win.absPos - startAbs).coerceAtMost(maxCandidateBytes)
        return CarvedCandidate(
            mimeType = "image/jpeg",
            offset = startAbs,
            length = len,
            integrity = IntegrityStatus.TRUNCATED,
            detail = "Reached end of disk image while carving image/jpeg — likely truncated",
        )
    }

    private fun finishRawJpegScan(
        win: StreamWindow,
        startAbs: Long,
        maxCandidateBytes: Long,
        isCancelled: () -> Boolean,
    ): CarvedCandidate {
        // Ensure we don't match within the 3-byte SOI header.
        val already = win.absPos - startAbs
        if (already < 3) win.advance(3 - already)

        while (!isCancelled()) {
            val consumed = win.absPos - startAbs
            if (consumed > maxCandidateBytes) {
                return CarvedCandidate(
                    mimeType = "image/jpeg",
                    offset = startAbs,
                    length = maxCandidateBytes,
                    integrity = IntegrityStatus.TRUNCATED,
                    detail = "Candidate exceeded $maxCandidateBytes bytes without EOI — truncated",
                )
            }
            if (!win.ensure(2)) break
            val buf = win.buf
            val lim = win.limit - 1
            var i = win.cursor
            while (i < lim) {
                if (buf[i] == 0xFF.toByte() && buf[i + 1] == 0xD9.toByte()) {
                    win.cursor = i + 2
                    val len = win.absPos - startAbs
                    return CarvedCandidate(
                        mimeType = "image/jpeg",
                        offset = startAbs,
                        length = len,
                        integrity = IntegrityStatus.OK,
                        detail = "Carved image/jpeg at offset $startAbs ($len bytes)",
                    )
                }
                i++
            }
            win.cursor = lim
            if (win.eof) {
                win.cursor = win.limit
                break
            }
        }

        val len = (win.absPos - startAbs).coerceAtMost(maxCandidateBytes)
        return CarvedCandidate(
            mimeType = "image/jpeg",
            offset = startAbs,
            length = len,
            integrity = IntegrityStatus.TRUNCATED,
            detail = "Reached end of disk image while carving image/jpeg — likely truncated",
        )
    }

    /**
     * Advanced PNG carver: walks PNG chunk structure (`IHDR` → ... → `IEND`) in O(1) RAM
     * to avoid false `IEND` matches inside compressed `IDAT` streams. Falls back to streaming
     * `"IEND" + 4-byte CRC` search for minimal/synthetic test images.
     */
    private fun carvePng(
        win: StreamWindow,
        maxCandidateBytes: Long,
        isCancelled: () -> Boolean,
    ): CarvedCandidate {
        val startAbs = win.absPos
        win.advance(PNG_SIG.size.toLong())

        if (win.ensure(8) && win.ascii4(4) == "IHDR") {
            val ihdrLen = win.u32BE(0)
            if (ihdrLen == 13L) {
                while (!isCancelled()) {
                    val consumed = win.absPos - startAbs
                    if (consumed > maxCandidateBytes) {
                        return CarvedCandidate(
                            mimeType = "image/png",
                            offset = startAbs,
                            length = maxCandidateBytes,
                            integrity = IntegrityStatus.TRUNCATED,
                            detail = "PNG exceeded $maxCandidateBytes bytes without IEND — truncated",
                        )
                    }
                    if (!win.ensure(8)) break
                    val chunkLen = win.u32BE(0)
                    if (!isAsciiLetters4(win.buf, win.cursor + 4) ||
                        chunkLen > maxCandidateBytes - consumed - 12L
                    ) {
                        break
                    }
                    val isIend = win.matches(4, PNG_IEND)
                    val totalChunk = 8L + chunkLen + 4L // len(4) + type(4) + data + crc(4)
                    val moved = win.advance(totalChunk)
                    if (moved < totalChunk) break
                    if (isIend) {
                        val len = win.absPos - startAbs
                        return CarvedCandidate(
                            mimeType = "image/png",
                            offset = startAbs,
                            length = len,
                            integrity = IntegrityStatus.OK,
                            detail = "Carved image/png at offset $startAbs ($len bytes)",
                        )
                    }
                }
                val len = (win.absPos - startAbs).coerceAtMost(maxCandidateBytes)
                return CarvedCandidate(
                    mimeType = "image/png",
                    offset = startAbs,
                    length = len,
                    integrity = IntegrityStatus.TRUNCATED,
                    detail = "PNG ended before IEND chunk — likely truncated",
                )
            }
        }

        // Fallback for non-chunked/synthetic streams (stream search for "IEND" + 4-byte CRC).
        return carveDelimitedAfterStart(
            win = win,
            startAbs = startAbs,
            mime = "image/png",
            terminator = PNG_IEND,
            extraAfterTerminator = 4,
            maxCandidateBytes = maxCandidateBytes,
            isCancelled = isCancelled,
        )
    }

    /** Block-aware GIF87a / GIF89a carver (skips color tables, extensions, image sub-blocks to 0x3B). */
    private fun carveGif(
        win: StreamWindow,
        maxCandidateBytes: Long,
        isCancelled: () -> Boolean,
    ): CarvedCandidate {
        val startAbs = win.absPos
        if (!win.ensure(13)) {
            val len = win.advance(win.available.toLong())
            return CarvedCandidate(
                mimeType = "image/gif",
                offset = startAbs,
                length = len,
                integrity = IntegrityStatus.TRUNCATED,
                detail = "GIF header incomplete — truncated",
            )
        }
        val packed = win.byteAt(10)
        val hasGct = (packed and 0x80) != 0
        val gctBytes = if (hasGct) 3L * (1 shl ((packed and 0x07) + 1)) else 0L
        if (win.advance(13L + gctBytes) < 13L + gctBytes) {
            val len = win.absPos - startAbs
            return CarvedCandidate(
                mimeType = "image/gif",
                offset = startAbs,
                length = len,
                integrity = IntegrityStatus.TRUNCATED,
                detail = "GIF truncated inside Global Color Table",
            )
        }

        while (!isCancelled()) {
            val consumed = win.absPos - startAbs
            if (consumed > maxCandidateBytes) {
                return CarvedCandidate(
                    mimeType = "image/gif",
                    offset = startAbs,
                    length = maxCandidateBytes,
                    integrity = IntegrityStatus.TRUNCATED,
                    detail = "GIF exceeded $maxCandidateBytes bytes without trailer — truncated",
                )
            }
            if (!win.ensure(1)) break
            when (val block = win.byteAt(0)) {
                0x3B -> {
                    // GIF trailer byte!
                    win.advance(1)
                    val len = win.absPos - startAbs
                    return CarvedCandidate(
                        mimeType = "image/gif",
                        offset = startAbs,
                        length = len,
                        integrity = IntegrityStatus.OK,
                        detail = "Carved image/gif at offset $startAbs ($len bytes)",
                    )
                }
                0x21 -> {
                    // Extension introducer: 0x21 + label + sub-blocks
                    if (win.advance(2) < 2) break
                    if (!skipGifSubBlocks(win, startAbs, maxCandidateBytes, isCancelled)) break
                }
                0x2C -> {
                    // Image descriptor: 10 bytes + optional Local Color Table + 1 byte LZW min code size + sub-blocks
                    if (!win.ensure(10)) break
                    val imgPacked = win.byteAt(9)
                    val hasLct = (imgPacked and 0x80) != 0
                    val lctBytes = if (hasLct) 3L * (1 shl ((imgPacked and 0x07) + 1)) else 0L
                    val skip = 10L + lctBytes + 1L
                    if (win.advance(skip) < skip) break
                    if (!skipGifSubBlocks(win, startAbs, maxCandidateBytes, isCancelled)) break
                }
                0x00 -> win.advance(1) // occasional zero padding between blocks
                else -> {
                    // Unexpected block introducer — stop here as truncated.
                    break
                }
            }
        }

        val len = (win.absPos - startAbs).coerceAtMost(maxCandidateBytes)
        return CarvedCandidate(
            mimeType = "image/gif",
            offset = startAbs,
            length = len,
            integrity = IntegrityStatus.TRUNCATED,
            detail = "GIF ended without 0x3B trailer — likely truncated",
        )
    }

    private fun skipGifSubBlocks(
        win: StreamWindow,
        startAbs: Long,
        maxCandidateBytes: Long,
        isCancelled: () -> Boolean,
    ): Boolean {
        while (!isCancelled()) {
            if (win.absPos - startAbs > maxCandidateBytes) return false
            if (!win.ensure(1)) return false
            val subLen = win.byteAt(0)
            win.advance(1)
            if (subLen == 0) return true
            if (win.advance(subLen.toLong()) < subLen.toLong()) return false
        }
        return false
    }

    /** Header-declared RIFF container carver (WebP / WAV) with full-length verification & skip. */
    private fun carveRiff(
        win: StreamWindow,
        mime: String,
        maxCandidateBytes: Long,
    ): CarvedCandidate {
        val startAbs = win.absPos
        val chunkSize = win.u32LE(4)
        val declaredTotal = 8L + chunkSize
        if (declaredTotal !in 12L..maxCandidateBytes) {
            win.advance(4) // invalid size — skip past RIFF magic
            return CarvedCandidate(
                mimeType = mime,
                offset = startAbs,
                length = 12L,
                integrity = IntegrityStatus.TRUNCATED,
                detail = "RIFF header declared implausible size ($declaredTotal bytes)",
            )
        }
        val moved = win.advance(declaredTotal)
        return if (moved == declaredTotal) {
            CarvedCandidate(
                mimeType = mime,
                offset = startAbs,
                length = declaredTotal,
                integrity = IntegrityStatus.OK,
                detail = "Carved $mime at offset $startAbs ($declaredTotal bytes)",
            )
        } else {
            CarvedCandidate(
                mimeType = mime,
                offset = startAbs,
                length = moved,
                integrity = IntegrityStatus.TRUNCATED,
                detail = "Reached EOF at $moved of $declaredTotal declared bytes — truncated",
            )
        }
    }

    /** Header-declared SQLite database carver (pageSize * pageCount) with full skip verification. */
    private fun carveSqlite(
        win: StreamWindow,
        maxCandidateBytes: Long,
    ): CarvedCandidate {
        val startAbs = win.absPos
        if (!win.ensure(32)) {
            val len = win.advance(win.available.toLong())
            return CarvedCandidate(
                mimeType = "application/vnd.sqlite3",
                offset = startAbs,
                length = len,
                integrity = IntegrityStatus.TRUNCATED,
                detail = "SQLite header shorter than 32 bytes — truncated",
            )
        }
        val rawPageSize = win.u16BE(16)
        val pageSize = if (rawPageSize == 1) 65536L else rawPageSize.toLong()
        val pageCount = win.u32BE(28)
        val validPageSize = pageSize in 512L..65536L && (pageSize and (pageSize - 1L)) == 0L
        val declaredTotal = if (validPageSize && pageCount > 0L) pageSize * pageCount else -1L
        if (declaredTotal !in 512L..maxCandidateBytes) {
            win.advance(SQLITE_SIG.size.toLong())
            return CarvedCandidate(
                mimeType = "application/vnd.sqlite3",
                offset = startAbs,
                length = SQLITE_SIG.size.toLong(),
                integrity = IntegrityStatus.TRUNCATED,
                detail = "SQLite header has invalid page geometry",
            )
        }
        val moved = win.advance(declaredTotal)
        return if (moved == declaredTotal) {
            CarvedCandidate(
                mimeType = "application/vnd.sqlite3",
                offset = startAbs,
                length = declaredTotal,
                integrity = IntegrityStatus.OK,
                detail = "Carved application/vnd.sqlite3 at offset $startAbs ($declaredTotal bytes)",
            )
        } else {
            CarvedCandidate(
                mimeType = "application/vnd.sqlite3",
                offset = startAbs,
                length = moved,
                integrity = IntegrityStatus.TRUNCATED,
                detail = "SQLite ended at $moved of $declaredTotal declared bytes — truncated",
            )
        }
    }

    /**
     * Single-pass ISO-BMFF carver: inspects `ftyp` major brand to classify HEIC/HEIF, MOV,
     * M4A, or MP4, and walks top-level atoms (`ftyp`, `moov`, `mdat`, `meta`, `free`, ...)
     * directly in O(1) RAM.
     */
    private fun carveIsoBmff(
        win: StreamWindow,
        maxCandidateBytes: Long,
        isCancelled: () -> Boolean,
    ): CarvedCandidate {
        val startAbs = win.absPos
        val mime = if (win.ensure(12)) {
            when (val brand = win.ascii4(8)) {
                in HEIC_BRANDS -> "image/heic"
                "qt  " -> "video/quicktime"
                "M4A ", "M4B " -> "audio/mp4"
                else -> if (brand.startsWith("he") || brand == "avif") "image/heic" else "video/mp4"
            }
        } else {
            "video/mp4"
        }

        var boxes = 0
        var truncated = false
        while (!isCancelled()) {
            val consumed = win.absPos - startAbs
            if (consumed >= maxCandidateBytes) {
                truncated = true
                break
            }
            if (!win.ensure(8)) {
                if (boxes == 0) truncated = true
                break
            }
            val size32 = win.u32BE(0)
            val boxType = win.ascii4(4)
            if (boxType !in ISOBMFF_BOX_TYPES) {
                // Reached end of ISO-BMFF container (next bytes are garbage or another file).
                break
            }
            var headerLen = 8L
            var boxSize = size32
            if (size32 == 1L) {
                if (!win.ensure(16)) {
                    truncated = true
                    break
                }
                boxSize = win.u64BE(8)
                headerLen = 16L
            } else if (size32 == 0L) {
                // Box extends to EOF (capped at maxCandidateBytes).
                val maxRem = maxCandidateBytes - consumed
                win.advance(maxRem)
                boxes++
                break
            }
            if (boxSize < headerLen || consumed + boxSize > maxCandidateBytes) {
                truncated = true
                if (boxes == 0) win.advance(headerLen)
                break
            }
            val moved = win.advance(boxSize)
            if (moved < boxSize) {
                truncated = true
                break
            }
            boxes++
        }

        val totalLen = win.absPos - startAbs
        return if (!truncated && boxes >= 2) {
            CarvedCandidate(
                mimeType = mime,
                offset = startAbs,
                length = totalLen,
                integrity = IntegrityStatus.OK,
                detail = "Carved $mime ($boxes boxes, $totalLen bytes)",
            )
        } else {
            CarvedCandidate(
                mimeType = mime,
                offset = startAbs,
                length = totalLen.coerceAtLeast(8L),
                integrity = IntegrityStatus.TRUNCATED,
                detail = "$mime at offset $startAbs may be truncated ($totalLen bytes)",
            )
        }
    }

    /** O(1)-memory ZIP carver: scans forward for EOCD (`PK 05 06`) + variable-length comment. */
    private fun carveZip(
        win: StreamWindow,
        maxCandidateBytes: Long,
        isCancelled: () -> Boolean,
    ): CarvedCandidate {
        val startAbs = win.absPos
        win.advance(ZIP_SIG.size.toLong())
        val first = ZIP_EOCD[0]

        while (!isCancelled()) {
            val consumed = win.absPos - startAbs
            if (consumed > maxCandidateBytes) {
                return CarvedCandidate(
                    mimeType = "application/zip",
                    offset = startAbs,
                    length = maxCandidateBytes,
                    integrity = IntegrityStatus.TRUNCATED,
                    detail = "ZIP exceeded $maxCandidateBytes bytes without EOCD — truncated",
                )
            }
            if (!win.ensure(22)) break
            val buf = win.buf
            val safeEnd = win.limit - 21
            var i = win.cursor
            while (i < safeEnd) {
                if (buf[i] == first && matchesRaw(buf, i, ZIP_EOCD)) {
                    win.cursor = i
                    val commentLen = win.u16LE(20)
                    val eocdTotal = 22 + commentLen
                    if (win.ensure(eocdTotal)) {
                        win.advance(eocdTotal.toLong())
                        val len = win.absPos - startAbs
                        return CarvedCandidate(
                            mimeType = "application/zip",
                            offset = startAbs,
                            length = len,
                            integrity = IntegrityStatus.OK,
                            detail = "Carved application/zip at offset $startAbs ($len bytes)",
                        )
                    } else {
                        win.advance(win.available.toLong())
                        val len = win.absPos - startAbs
                        return CarvedCandidate(
                            mimeType = "application/zip",
                            offset = startAbs,
                            length = len,
                            integrity = IntegrityStatus.TRUNCATED,
                            detail = "ZIP EOCD comment truncated at EOF",
                        )
                    }
                }
                i++
            }
            win.cursor = safeEnd
            if (win.eof) {
                win.cursor = win.limit
                break
            }
        }

        val len = (win.absPos - startAbs).coerceAtMost(maxCandidateBytes)
        return CarvedCandidate(
            mimeType = "application/zip",
            offset = startAbs,
            length = len,
            integrity = IntegrityStatus.TRUNCATED,
            detail = "Reached end of disk image while carving application/zip — likely truncated",
        )
    }

    private fun carveDelimited(
        win: StreamWindow,
        mime: String,
        minOffset: Int,
        terminator: ByteArray,
        extraAfterTerminator: Int,
        maxCandidateBytes: Long,
        isCancelled: () -> Boolean,
    ): CarvedCandidate {
        val startAbs = win.absPos
        win.advance(minOffset.toLong())
        return carveDelimitedAfterStart(
            win = win,
            startAbs = startAbs,
            mime = mime,
            terminator = terminator,
            extraAfterTerminator = extraAfterTerminator,
            maxCandidateBytes = maxCandidateBytes,
            isCancelled = isCancelled,
        )
    }

    private fun carveDelimitedAfterStart(
        win: StreamWindow,
        startAbs: Long,
        mime: String,
        terminator: ByteArray,
        extraAfterTerminator: Int,
        maxCandidateBytes: Long,
        isCancelled: () -> Boolean,
    ): CarvedCandidate {
        val need = terminator.size + extraAfterTerminator
        val first = terminator[0]

        while (!isCancelled()) {
            val consumed = win.absPos - startAbs
            if (consumed > maxCandidateBytes) {
                return CarvedCandidate(
                    mimeType = mime,
                    offset = startAbs,
                    length = maxCandidateBytes,
                    integrity = IntegrityStatus.TRUNCATED,
                    detail = "Candidate exceeded $maxCandidateBytes bytes without end marker — truncated",
                )
            }
            if (!win.ensure(need)) break
            val buf = win.buf
            val safeEnd = win.limit - need + 1
            var i = win.cursor
            while (i < safeEnd) {
                if (buf[i] == first && matchesRaw(buf, i, terminator)) {
                    win.cursor = i + need
                    val len = win.absPos - startAbs
                    return CarvedCandidate(
                        mimeType = mime,
                        offset = startAbs,
                        length = len,
                        integrity = IntegrityStatus.OK,
                        detail = "Carved $mime at offset $startAbs ($len bytes)",
                    )
                }
                i++
            }
            win.cursor = safeEnd
            if (win.eof) {
                win.cursor = win.limit
                break
            }
        }

        val len = (win.absPos - startAbs).coerceAtMost(maxCandidateBytes)
        return CarvedCandidate(
            mimeType = mime,
            offset = startAbs,
            length = len,
            integrity = IntegrityStatus.TRUNCATED,
            detail = "Reached end of disk image while carving $mime — likely truncated",
        )
    }

    private fun matchesRaw(buf: ByteArray, offset: Int, pattern: ByteArray): Boolean {
        for (i in pattern.indices) {
            if (buf[offset + i] != pattern[i]) return false
        }
        return true
    }

    private fun isPrintableAscii4(buf: ByteArray, offset: Int): Boolean {
        for (i in 0 until 4) {
            val c = buf[offset + i].toInt() and 0xFF
            if (c !in 0x20..0x7E) return false
        }
        return true
    }

    private fun isAsciiLetters4(buf: ByteArray, offset: Int): Boolean {
        for (i in 0 until 4) {
            val c = buf[offset + i].toInt() and 0xFF
            val isLetter = (c in 'A'.code..'Z'.code) || (c in 'a'.code..'z'.code)
            if (!isLetter) return false
        }
        return true
    }
}
