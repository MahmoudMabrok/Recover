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
 * Streaming signature carver for disk images (`*.img`, `*.dd`, raw dumps, …).
 * Works entirely on a file the user picks — no root needed. It scans for
 * JPEG/PNG/PDF/ZIP/WebP/WAV/SQLite starts and ends each candidate at its format
 * end marker; MP4 candidates (found via the `ftyp` box) end at the next
 * candidate or EOF and can be refined afterwards by box-walking (see
 * [refineMp4Length]).
 */
object SignatureCarver {

    /**
     * @param startBack bytes between the pattern's first byte and the real file
     *   start (e.g. `ftyp` sits 4 bytes into an MP4 box, `WEBP` 8 bytes into a
     *   RIFF container).
     */
    private enum class Sig(
        val pattern: ByteArray,
        val mime: String,
        val startBack: Int = 0,
    ) {
        JPEG(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()), "image/jpeg"),
        PNG(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A), "image/png"),
        PDF("%PDF-".toByteArray(Charsets.US_ASCII), "application/pdf"),
        ZIP(byteArrayOf(0x50, 0x4B, 0x03, 0x04), "application/zip"),
        MP4("ftyp".toByteArray(Charsets.US_ASCII), "video/mp4", startBack = 4),
        WEBP("WEBP".toByteArray(Charsets.US_ASCII), "image/webp", startBack = 8),
        WAV("WAVE".toByteArray(Charsets.US_ASCII), "audio/wav", startBack = 8),
        SQLITE("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII), "application/vnd.sqlite3"),
    }

    private class GrowableBuffer {
        private var buf = ByteArray(64 * 1024)
        var size: Int = 0
            private set

        fun append(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
            val needed = size + length
            if (needed > buf.size) {
                var cap = buf.size
                while (cap < needed) cap *= 2
                buf = buf.copyOf(cap)
            }
            System.arraycopy(bytes, offset, buf, size, length)
            size += length
        }

        fun find(pattern: ByteArray, fromIndex: Int): Int {
            if (pattern.isEmpty() || size < pattern.size) return -1
            outer@ for (i in fromIndex.coerceAtLeast(0)..size - pattern.size) {
                for (j in pattern.indices) {
                    if (buf[i + j] != pattern[j]) continue@outer
                }
                return i
            }
            return -1
        }

        fun byteAt(index: Int): Int = buf[index].toInt() and 0xFF

        fun slice(from: Int, to: Int = size): ByteArray = buf.copyOfRange(from, to)
    }

    private data class Segment(val bytes: ByteArray, val absStart: Long)

    /**
     * @param onProgress invoked with (bytesScannedSoFar, candidatesFoundSoFar).
     */
    fun carve(
        input: InputStream,
        maxCandidateBytes: Long = DEFAULT_MAX_CANDIDATE_BYTES,
        onProgress: (scannedBytes: Long, found: Int) -> Unit = { _, _ -> },
    ): List<CarvedCandidate> {
        val candidates = mutableListOf<CarvedCandidate>()
        var pending: Segment? = null
        var scannedRead = 0L
        var sourceEof = false
        val readBuffer = ByteArray(256 * 1024)

        fun nextSegment(): Segment? {
            pending?.let {
                pending = null
                return it
            }
            while (!sourceEof) {
                val read = input.read(readBuffer)
                if (read < 0) {
                    sourceEof = true
                    return null
                }
                if (read == 0) continue
                val segment = Segment(readBuffer.copyOf(read), scannedRead)
                scannedRead += read
                onProgress(scannedRead, candidates.size)
                return segment
            }
            return null
        }

        var tail = ByteArray(0)
        var tailStart = 0L

        searchLoop@ while (true) {
            val segment = nextSegment()
            if (segment == null) break@searchLoop
            if (tail.isEmpty()) tailStart = segment.absStart
            val combined = tail + segment.bytes
            val combinedStart = tailStart

            val hit = findEarliest(combined)
            if (hit == null) {
                val keep = minOf(32, combined.size)
                tail = combined.copyOfRange(combined.size - keep, combined.size)
                tailStart = combinedStart + combined.size - keep
                continue@searchLoop
            }

            val (sig, startIndex) = hit
            val startAbs = combinedStart + startIndex
            val candidate = GrowableBuffer()
            candidate.append(combined, startIndex, combined.size - startIndex)
            var searchFrom = 0

            collectLoop@ while (true) {
                val endRel = terminatorEnd(candidate, sig, searchFrom, maxCandidateBytes)
                if (endRel != null && endRel >= 0) {
                    candidates += CarvedCandidate(
                        mimeType = sig.mime,
                        offset = startAbs,
                        length = endRel.toLong(),
                        integrity = IntegrityStatus.OK,
                        detail = "Carved ${sig.mime} at offset $startAbs (${endRel} bytes)",
                    )
                    if (candidate.size > endRel) {
                        pending = Segment(
                            candidate.slice(endRel),
                            startAbs + endRel,
                        )
                    }
                    break@collectLoop
                }
                if (sig == Sig.MP4) {
                    val nextHit = findEarliestInBuffer(candidate, fromIndex = maxOf(8, searchFrom))
                    if (nextHit != null) {
                        val (nextSig, nextStart) = nextHit
                        if (nextSig != sig && nextStart in 8 until candidate.size) {
                            candidates += CarvedCandidate(
                                mimeType = sig.mime,
                                offset = startAbs,
                                length = nextStart.toLong(),
                                integrity = IntegrityStatus.TRUNCATED,
                                detail = "MP4 at offset $startAbs ends where the next file starts — may be truncated",
                            )
                            pending = Segment(
                                candidate.slice(nextStart),
                                startAbs + nextStart,
                            )
                            break@collectLoop
                        }
                    }
                }
                if (candidate.size.toLong() > maxCandidateBytes) {
                    val keep = maxCandidateBytes.toInt()
                    candidates += CarvedCandidate(
                        mimeType = sig.mime,
                        offset = startAbs,
                        length = keep.toLong(),
                        integrity = IntegrityStatus.TRUNCATED,
                        detail = "Candidate exceeded ${keep} bytes without an end marker — truncated",
                    )
                    pending = Segment(
                        candidate.slice(keep),
                        startAbs + keep,
                    )
                    break@collectLoop
                }

                searchFrom = maxOf(0, candidate.size - 64)
                val next = nextSegment()
                if (next == null) {
                    if (candidate.size > 0) {
                        candidates += CarvedCandidate(
                            mimeType = sig.mime,
                            offset = startAbs,
                            length = candidate.size.toLong(),
                            integrity = IntegrityStatus.TRUNCATED,
                            detail = "Reached end of disk image while carving ${sig.mime} — likely truncated",
                        )
                    }
                    break@collectLoop
                }
                candidate.append(next.bytes)
            }
            tail = ByteArray(0)
        }

        onProgress(scannedRead, candidates.size)
        return candidates
    }

    /** Byte-array convenience used by tests and small images. */
    fun carveBytes(bytes: ByteArray): List<CarvedCandidate> =
        carve(ByteArrayInputStream(bytes))

    /**
     * Second pass for MP4 candidates: box-walk from the candidate start to
     * compute the true end. Returns refined length, or null if the boxes do
     * not parse cleanly within [availableBytes].
     */
    fun refineMp4Length(segmentBytes: ByteArray): Long? =
        FileIntegrityAnalyzer.mp4BoxEnd(
            ByteArrayInputStream(segmentBytes),
            segmentBytes.size.toLong(),
        )

    /** Returns the end offset (relative to candidate start) or null = need more data. */
    private fun terminatorEnd(
        buffer: GrowableBuffer,
        sig: Sig,
        fromIndex: Int,
        maxCandidateBytes: Long,
    ): Int? {
        return when (sig) {
            Sig.JPEG -> {
                val idx = buffer.find(byteArrayOf(0xFF.toByte(), 0xD9.toByte()), maxOf(fromIndex, 3))
                if (idx >= 0) idx + 2 else null
            }
            Sig.PNG -> {
                val idx = buffer.find("IEND".toByteArray(Charsets.US_ASCII), fromIndex)
                if (idx >= 0 && idx + 8 <= buffer.size) idx + 8 else null
            }
            Sig.PDF -> {
                val idx = buffer.find("%%EOF".toByteArray(Charsets.US_ASCII), fromIndex)
                if (idx >= 0) idx + 5 else null
            }
            Sig.ZIP -> {
                val idx = buffer.find(byteArrayOf(0x50, 0x4B, 0x05, 0x06), fromIndex)
                if (idx < 0 || idx + 22 > buffer.size) {
                    null
                } else {
                    val commentLen = buffer.byteAt(idx + 20) or (buffer.byteAt(idx + 21) shl 8)
                    val end = idx + 22 + commentLen
                    if (end <= buffer.size) end else null
                }
            }
            Sig.MP4 -> null // handled via next-signature / EOF
            Sig.WEBP, Sig.WAV -> {
                if (buffer.size < 8) {
                    null
                } else {
                    // RIFF chunk size is little-endian at bytes 4..8 and excludes
                    // the 8-byte "RIFF"+size header.
                    val size = buffer.byteAt(4) or
                        (buffer.byteAt(5) shl 8) or
                        (buffer.byteAt(6) shl 16) or
                        (buffer.byteAt(7) shl 24)
                    val total = 8L + (size.toLong() and 0xFFFFFFFFL)
                    if (total in 8..maxCandidateBytes) total.toInt() else null
                }
            }
            Sig.SQLITE -> {
                if (buffer.size < 32) {
                    null
                } else {
                    // Big-endian page size (bytes 16-17, 1 means 65536) and
                    // page count (bytes 28-31) give the exact database size.
                    val rawPageSize = (buffer.byteAt(16) shl 8) or buffer.byteAt(17)
                    val pageSize = if (rawPageSize == 1) 65536 else rawPageSize
                    val pageCount = (buffer.byteAt(28).toLong() shl 24) or
                        (buffer.byteAt(29).toLong() shl 16) or
                        (buffer.byteAt(30).toLong() shl 8) or
                        buffer.byteAt(31).toLong()
                    val total = pageSize.toLong() * pageCount
                    if (total in 512..maxCandidateBytes) total.toInt() else null
                }
            }
        }
    }

    private fun findEarliest(bytes: ByteArray): Pair<Sig, Int>? {
        var best: Pair<Sig, Int>? = null
        for (sig in Sig.entries) {
            var from = 0
            while (true) {
                val idx = FileIntegrityAnalyzer.indexOf(bytes, sig.pattern, from)
                if (idx < 0) break
                val start = idx - sig.startBack
                if (start >= 0 && isValidStart(bytes, sig, idx)) {
                    if (best == null || start < best.second) best = sig to start
                    break
                }
                from = idx + 1
            }
        }
        return best
    }

    private fun findEarliestInBuffer(buffer: GrowableBuffer, fromIndex: Int): Pair<Sig, Int>? {
        var best: Pair<Sig, Int>? = null
        for (sig in Sig.entries) {
            var from = fromIndex
            while (true) {
                val idx = buffer.find(sig.pattern, from)
                if (idx < 0) break
                val start = idx - sig.startBack
                if (start >= 0 && isValidStart(buffer, sig, idx)) {
                    if (best == null || start < best.second) best = sig to start
                    break
                }
                from = idx + 1
            }
        }
        return best
    }

    /** Validates bytes preceding a pattern (MP4 box size, RIFF magic, …). */
    private fun isValidStart(bytes: ByteArray, sig: Sig, idx: Int): Boolean = when (sig) {
        Sig.MP4 -> {
            if (idx < 4) {
                false
            } else {
                val size = ((bytes[idx - 4].toInt() and 0xFF) shl 24) or
                    ((bytes[idx - 3].toInt() and 0xFF) shl 16) or
                    ((bytes[idx - 2].toInt() and 0xFF) shl 8) or
                    (bytes[idx - 1].toInt() and 0xFF)
                size in 8..1_000_000
            }
        }
        Sig.WEBP, Sig.WAV -> hasRiffMagicAt(bytes, idx - 8)
        else -> true
    }

    private fun isValidStart(buffer: GrowableBuffer, sig: Sig, idx: Int): Boolean = when (sig) {
        Sig.MP4 -> {
            if (idx < 4) {
                false
            } else {
                val size = (buffer.byteAt(idx - 4) shl 24) or
                    (buffer.byteAt(idx - 3) shl 16) or
                    (buffer.byteAt(idx - 2) shl 8) or
                    buffer.byteAt(idx - 1)
                size in 8..1_000_000
            }
        }
        Sig.WEBP, Sig.WAV -> hasRiffMagicAt(buffer, idx - 8)
        else -> true
    }

    private fun hasRiffMagicAt(bytes: ByteArray, start: Int): Boolean {
        if (start < 0 || start + 4 > bytes.size) return false
        return bytes[start] == 'R'.code.toByte() &&
            bytes[start + 1] == 'I'.code.toByte() &&
            bytes[start + 2] == 'F'.code.toByte() &&
            bytes[start + 3] == 'F'.code.toByte()
    }

    private fun hasRiffMagicAt(buffer: GrowableBuffer, start: Int): Boolean {
        if (start < 0 || start + 4 > buffer.size) return false
        return buffer.byteAt(start) == 'R'.code &&
            buffer.byteAt(start + 1) == 'I'.code &&
            buffer.byteAt(start + 2) == 'F'.code &&
            buffer.byteAt(start + 3) == 'F'.code
    }

    const val DEFAULT_MAX_CANDIDATE_BYTES: Long = 128L * 1024 * 1024
}
