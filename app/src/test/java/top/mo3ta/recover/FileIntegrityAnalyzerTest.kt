package top.mo3ta.recover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.mo3ta.recover.data.analyze.FileIntegrityAnalyzer
import top.mo3ta.recover.data.model.IntegrityStatus
import java.io.ByteArrayInputStream

class FileIntegrityAnalyzerTest {

    private fun analyze(bytes: ByteArray, name: String, mime: String, deep: Boolean = true) =
        FileIntegrityAnalyzer.analyzeStream(
            ByteArrayInputStream(bytes), name, mime, bytes.size.toLong(), deep,
        )

    private fun jpegBytes(trailing: ByteArray = byteArrayOf()): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3) +
            byteArrayOf(0xFF.toByte(), 0xD9.toByte()) + trailing

    @Test
    fun jpeg_okWhenEndsAtEoi() {
        val bytes = jpegBytes()
        val result = analyze(bytes, "a.jpg", "image/jpeg")
        assertEquals(IntegrityStatus.OK, result.integrity)
        assertEquals(bytes.size.toLong(), result.effectiveSizeBytes)
        assertEquals("image/jpeg", result.detectedMimeType)
    }

    @Test
    fun jpeg_trailingDataTrimmed() {
        val core = jpegBytes()
        val bytes = core + "GARBAGE".toByteArray()
        val result = analyze(bytes, "a.jpg", "image/jpeg")
        assertEquals(IntegrityStatus.TRAILING_DATA, result.integrity)
        assertEquals(core.size.toLong(), result.effectiveSizeBytes)
    }

    @Test
    fun jpeg_truncatedWithoutEoi() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
        val result = analyze(bytes, "a.jpg", "image/jpeg")
        assertEquals(IntegrityStatus.TRUNCATED, result.integrity)
    }

    @Test
    fun png_mismatchWhenJpegBytesNamedPng() {
        val result = analyze(jpegBytes(), "a.png", "image/png")
        assertEquals("image/jpeg", result.detectedMimeType)
        assertTrue(
            result.integrity == IntegrityStatus.HEADER_MISMATCH ||
                result.integrity == IntegrityStatus.TRAILING_DATA ||
                result.integrity == IntegrityStatus.OK,
        )
        // Deep analysis still locates the JPEG EOI so recovery can trim correctly.
        assertEquals(jpegBytes().size.toLong(), result.effectiveSizeBytes)
    }

    @Test
    fun png_okWithIend() {
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val iend = "IEND".toByteArray(Charsets.US_ASCII) + byteArrayOf(1, 2, 3, 4)
        val bytes = sig + byteArrayOf(9, 9, 9) + iend
        val result = analyze(bytes, "a.png", "image/png")
        assertEquals(IntegrityStatus.OK, result.integrity)
        assertEquals(bytes.size.toLong(), result.effectiveSizeBytes)
    }

    @Test
    fun corruptWhenHeaderRandomForJpeg() {
        val bytes = ByteArray(64) { (it * 37 % 251).toByte() }
        // Ensure no accidental JPEG/PNG magic at start.
        bytes[0] = 0x01; bytes[1] = 0x02; bytes[2] = 0x03
        val result = analyze(bytes, "a.jpg", "image/jpeg", deep = false)
        assertEquals(IntegrityStatus.CORRUPT, result.integrity)
    }

    @Test
    fun mp4_boxWalkCompleteAndTruncated() {
        fun box(type: String, payload: ByteArray): ByteArray {
            val size = payload.size + 8
            return byteArrayOf(
                (size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte(),
            ) + type.toByteArray(Charsets.US_ASCII) + payload
        }
        val complete = box("ftyp", "isom0000".toByteArray()) +
            box("free", byteArrayOf(1, 2)) +
            box("mdat", byteArrayOf(3, 4, 5, 6, 7))
        val ok = analyze(complete, "a.mp4", "video/mp4")
        assertEquals(IntegrityStatus.OK, ok.integrity)
        // Declared mdat payload longer than actual bytes -> truncated.
        val truncated = box("ftyp", "isom0000".toByteArray()) +
            byteArrayOf(0, 0, 0, 100) + "mdat".toByteArray(Charsets.US_ASCII) + byteArrayOf(1, 2)
        val bad = analyze(truncated, "a.mp4", "video/mp4")
        assertEquals(IntegrityStatus.TRUNCATED, bad.integrity)
    }

    @Test
    fun pdf_trailingAfterEof() {
        val core = "%PDF-1.4\nhello\n%%EOF".toByteArray()
        val result = analyze(core + "JUNKJUNK".toByteArray(), "a.pdf", "application/pdf")
        assertEquals(IntegrityStatus.TRAILING_DATA, result.integrity)
        assertEquals(core.size.toLong(), result.effectiveSizeBytes)
    }

    private fun riff(formType: String, payload: ByteArray): ByteArray {
        val chunkSize = 4 + payload.size
        val sizeBytes = byteArrayOf(
            (chunkSize and 0xFF).toByte(),
            ((chunkSize shr 8) and 0xFF).toByte(),
            ((chunkSize shr 16) and 0xFF).toByte(),
            ((chunkSize shr 24) and 0xFF).toByte(),
        )
        return "RIFF".toByteArray() + sizeBytes + formType.toByteArray() + payload
    }

    @Test
    fun webp_lengthComesFromRiffHeader() {
        val core = riff("WEBP", byteArrayOf(1, 2, 3, 4))
        val ok = analyze(core, "a.webp", "image/webp")
        assertEquals(IntegrityStatus.OK, ok.integrity)
        assertEquals(core.size.toLong(), ok.effectiveSizeBytes)

        val trailing = analyze(core + "JUNK".toByteArray(), "a.webp", "image/webp")
        assertEquals(IntegrityStatus.TRAILING_DATA, trailing.integrity)
        assertEquals(core.size.toLong(), trailing.effectiveSizeBytes)
    }

    @Test
    fun wav_lengthComesFromRiffHeader() {
        val core = riff("WAVE", byteArrayOf(9, 9, 9))
        val ok = analyze(core, "a.wav", "audio/wav")
        assertEquals(IntegrityStatus.OK, ok.integrity)
        assertEquals(core.size.toLong(), ok.effectiveSizeBytes)
    }

    @Test
    fun sqlite_lengthComesFromPageHeader() {
        val bytes = ByteArray(512)
        "SQLite format 3\u0000".toByteArray().copyInto(bytes)
        bytes[16] = 0x02 // page size 0x0200 = 512
        bytes[17] = 0x00
        bytes[31] = 0x01 // page count 1
        val result = analyze(bytes, "a.sqlite", "application/vnd.sqlite3")
        assertEquals(IntegrityStatus.OK, result.integrity)
        assertEquals(512L, result.effectiveSizeBytes)

        val truncated = analyze(bytes.copyOf(256), "a.sqlite", "application/vnd.sqlite3")
        assertEquals(IntegrityStatus.TRUNCATED, truncated.integrity)
    }

    @Test
    fun detectMime_magicWinsOverExtension() {
        val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals("image/jpeg", FileIntegrityAnalyzer.detectMime(jpegHeader, "photo.png"))
        val mp4Header = byteArrayOf(0, 0, 0, 24) + "ftypisom".toByteArray(Charsets.US_ASCII)
        assertEquals("video/mp4", FileIntegrityAnalyzer.detectMime(mp4Header, "movie.bin"))
        val heicHeader = byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray(Charsets.US_ASCII)
        assertEquals("image/heic", FileIntegrityAnalyzer.detectMime(heicHeader, "photo.heic"))
    }

    @Test
    fun fastTailAnalysis_resolvesHealthyAndTrailingWithoutFullStream() {
        val core = jpegBytes()
        val healthy = ByteArray(100 * 1024) { 0x42 }
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()).copyInto(healthy, 0)
        byteArrayOf(0xFF.toByte(), 0xD9.toByte()).copyInto(healthy, healthy.size - 2)

        val tailStart = healthy.size - 8192
        val tail = healthy.copyOfRange(tailStart, healthy.size)
        val fastOk = FileIntegrityAnalyzer.tryFastTailAnalysis(
            header = healthy.copyOf(64),
            tailOffset = tailStart.toLong(),
            tail = tail,
            name = "big.jpg",
            declaredMime = "image/jpeg",
            sizeBytes = healthy.size.toLong(),
        )
        assertEquals(IntegrityStatus.OK, fastOk?.integrity)
        assertEquals(healthy.size.toLong(), fastOk?.effectiveSizeBytes)

        val withGarbage = core + "JUNK!".toByteArray()
        val fastTrailing = FileIntegrityAnalyzer.tryFastTailAnalysis(
            header = withGarbage.copyOf(minOf(64, withGarbage.size)),
            tailOffset = 0L,
            tail = withGarbage,
            name = "a.jpg",
            declaredMime = "image/jpeg",
            sizeBytes = withGarbage.size.toLong(),
        )
        assertEquals(IntegrityStatus.TRAILING_DATA, fastTrailing?.integrity)
        assertEquals(core.size.toLong(), fastTrailing?.effectiveSizeBytes)
    }

    @Test
    fun findLast_handlesPatternAndFollowingAcrossChunkBoundary() {
        // Use smallest 4096-byte sliding chunk and split "IEND" + 4-byte CRC across the boundary.
        val prefix = ByteArray(4094) { 0x11 }
        val iend = "IEND".toByteArray(Charsets.US_ASCII)
        val crc = byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte())
        val stream = ByteArrayInputStream(prefix + iend + crc)

        val found = FileIntegrityAnalyzer.findLast(stream, iend, following = 4, bufferBytes = 4096)
        assertEquals(4094L, found?.first)
        assertTrue(crc.contentEquals(found?.second))
    }

    @Test
    fun mp4_trailingGarbageIsDetectedAndTrimmed() {
        fun box(type: String, payload: ByteArray): ByteArray {
            val size = payload.size + 8
            return byteArrayOf(
                (size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte(),
            ) + type.toByteArray(Charsets.US_ASCII) + payload
        }
        val clean = box("ftyp", "isom0000".toByteArray()) + box("mdat", byteArrayOf(1, 2, 3, 4))
        val withGarbage = clean + "TRAILING_JUNK_BYTES".toByteArray()
        val result = analyze(withGarbage, "clip.mp4", "video/mp4")
        assertEquals(IntegrityStatus.TRAILING_DATA, result.integrity)
        assertEquals(clean.size.toLong(), result.effectiveSizeBytes)
    }
}
