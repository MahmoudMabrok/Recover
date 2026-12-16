package top.mo3ta.recover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.mo3ta.recover.data.carve.SignatureCarver
import top.mo3ta.recover.data.model.IntegrityStatus

class SignatureCarverTest {

    private fun jpeg(payload: String): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) +
            payload.toByteArray() + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

    private fun png(payload: String): ByteArray =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) +
            payload.toByteArray() +
            "IEND".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0, 0, 0)

    @Test
    fun carvesJpegAndPngFromGarbage() {
        val garbage1 = ByteArray(100) { 0xAA.toByte() }
        val jpg = jpeg("hello-jpeg-data")
        val garbage2 = ByteArray(50) { 0xBB.toByte() }
        val png = png("png-data")
        val image = garbage1 + jpg + garbage2 + png + ByteArray(20) { 0xCC.toByte() }

        val carved = SignatureCarver.carveBytes(image)

        assertEquals(2, carved.size)
        assertEquals("image/jpeg", carved[0].mimeType)
        assertEquals(100L, carved[0].offset)
        assertEquals(jpg.size.toLong(), carved[0].length)
        assertEquals(IntegrityStatus.OK, carved[0].integrity)
        assertEquals("image/png", carved[1].mimeType)
        assertEquals((100 + jpg.size + 50).toLong(), carved[1].offset)
        assertEquals(png.size.toLong(), carved[1].length)
    }

    @Test
    fun truncatedJpegAtEofIsFlagged() {
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) +
            "no-end-here".toByteArray()
        val image = ByteArray(10) { 0x00 } + jpg
        val carved = SignatureCarver.carveBytes(image)
        assertEquals(1, carved.size)
        assertEquals(IntegrityStatus.TRUNCATED, carved[0].integrity)
        assertEquals(jpg.size.toLong(), carved[0].length)
    }

    @Test
    fun carvesPdfAndZip() {
        val pdf = "%PDF-1.7\nsome content\n%%EOF".toByteArray()
        // Minimal ZIP: local header bytes + EOCD with zero comment.
        val zipBody = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 9, 9, 9, 9)
        val eocd = byteArrayOf(0x50, 0x4B, 0x05, 0x06) + ByteArray(18) { 0 }
        val zip = zipBody + eocd
        val image = ByteArray(7) { 0x11.toByte() } + pdf + ByteArray(3) { 0x22.toByte() } + zip

        val carved = SignatureCarver.carveBytes(image)
        assertEquals(2, carved.size)
        assertEquals("application/pdf", carved[0].mimeType)
        assertEquals(pdf.size.toLong(), carved[0].length)
        assertEquals("application/zip", carved[1].mimeType)
        assertEquals(zip.size.toLong(), carved[1].length)
    }

    @Test
    fun garbageOnlyYieldsNothing() {
        val carved = SignatureCarver.carveBytes(ByteArray(4096) { (it % 250).toByte() })
        assertTrue(carved.isEmpty())
    }

    private fun riff(formType: String, payload: ByteArray): ByteArray {
        val chunkSize = 4 + payload.size
        return "RIFF".toByteArray() + byteArrayOf(
            (chunkSize and 0xFF).toByte(),
            ((chunkSize shr 8) and 0xFF).toByte(),
            ((chunkSize shr 16) and 0xFF).toByte(),
            ((chunkSize shr 24) and 0xFF).toByte(),
        ) + formType.toByteArray() + payload
    }

    private fun sqlite(pageCount: Int = 1): ByteArray {
        val bytes = ByteArray(512 * pageCount)
        "SQLite format 3\u0000".toByteArray().copyInto(bytes)
        bytes[16] = 0x02 // page size 512
        bytes[17] = 0x00
        bytes[28] = ((pageCount shr 24) and 0xFF).toByte()
        bytes[29] = ((pageCount shr 16) and 0xFF).toByte()
        bytes[30] = ((pageCount shr 8) and 0xFF).toByte()
        bytes[31] = (pageCount and 0xFF).toByte()
        return bytes
    }

    @Test
    fun carvesWebpWavAndSqlite() {
        val webp = riff("WEBP", "webp-data".toByteArray())
        val wav = riff("WAVE", "wav-data".toByteArray())
        val db = sqlite(pageCount = 2)
        val image = ByteArray(20) { 0x11 } + webp +
            ByteArray(10) { 0x22 } + wav +
            ByteArray(10) { 0x33 } + db

        val carved = SignatureCarver.carveBytes(image)

        assertEquals(3, carved.size)
        assertEquals("image/webp", carved[0].mimeType)
        assertEquals(20L, carved[0].offset)
        assertEquals(webp.size.toLong(), carved[0].length)
        assertEquals("audio/wav", carved[1].mimeType)
        assertEquals((20 + webp.size + 10).toLong(), carved[1].offset)
        assertEquals(wav.size.toLong(), carved[1].length)
        assertEquals("application/vnd.sqlite3", carved[2].mimeType)
        assertEquals(db.size.toLong(), carved[2].length)
    }

    @Test
    fun mp4BoxEndRefinement() {
        fun box(type: String, payload: ByteArray): ByteArray {
            val size = payload.size + 8
            return byteArrayOf(
                (size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte(),
            ) + type.toByteArray(Charsets.US_ASCII) + payload
        }
        val mp4 = box("ftyp", "isom0000".toByteArray()) + box("mdat", byteArrayOf(1, 2, 3, 4, 5))
        assertEquals(mp4.size.toLong(), SignatureCarver.refineMp4Length(mp4))
    }

    @Test
    fun jpegWithEmbeddedExifThumbnailIsNotPrematurelyTruncated() {
        // Real smartphone JPEGs embed a smaller JPEG (with its own FF D9!) inside APP1 (EXIF).
        val embeddedThumb = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDB.toByte(), 1, 2) +
            byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        val app1Payload = "Exif\u0000\u0000".toByteArray() + embeddedThumb
        val app1Len = app1Payload.size + 2
        val app1 = byteArrayOf(
            0xFF.toByte(), 0xE1.toByte(),
            (app1Len ushr 8).toByte(), (app1Len and 0xFF).toByte(),
        ) + app1Payload

        // SOS segment + entropy data containing stuffed FF 00 and restart FF D0 before real EOI.
        val sosHeader = byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x04, 0x01, 0x02)
        val entropy = byteArrayOf(
            0x12, 0xFF.toByte(), 0x00, 0x34, // stuffed literal 0xFF
            0xFF.toByte(), 0xD0.toByte(), // RST0 restart marker
            0x56, 0x78,
        )
        val realJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte()) +
            app1 + sosHeader + entropy + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

        val image = ByteArray(40) { 0x55 } + realJpeg + ByteArray(20) { 0x66 }
        val carved = SignatureCarver.carveBytes(image)

        assertEquals(1, carved.size)
        assertEquals("image/jpeg", carved[0].mimeType)
        assertEquals(40L, carved[0].offset)
        assertEquals(realJpeg.size.toLong(), carved[0].length)
        assertEquals(IntegrityStatus.OK, carved[0].integrity)
    }

    @Test
    fun pngChunkWalkerIgnoresIendBytesInsideIdat() {
        fun chunk(type: String, data: ByteArray): ByteArray {
            val len = data.size
            return byteArrayOf(
                (len ushr 24).toByte(), (len ushr 16).toByte(), (len ushr 8).toByte(), len.toByte(),
            ) + type.toByteArray(Charsets.US_ASCII) + data + byteArrayOf(0, 0, 0, 0)
        }
        val pngSig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        // IDAT payload deliberately contains ASCII "IEND" + 4 bytes!
        val fakeIendInsideIdat = "dataIEND1234moredata".toByteArray(Charsets.US_ASCII)
        val realPng = pngSig + chunk("IHDR", ByteArray(13)) + chunk("IDAT", fakeIendInsideIdat) + chunk("IEND", ByteArray(0))
        val image = ByteArray(16) { 0x00 } + realPng + ByteArray(16) { 0x00 }

        val carved = SignatureCarver.carveBytes(image)
        assertEquals(1, carved.size)
        assertEquals("image/png", carved[0].mimeType)
        assertEquals(16L, carved[0].offset)
        assertEquals(realPng.size.toLong(), carved[0].length)
        assertEquals(IntegrityStatus.OK, carved[0].integrity)
    }

    @Test
    fun carvesGifAndClassifiesHeicMovM4aAndMp4Inline() {
        fun box(type: String, payload: ByteArray): ByteArray {
            val size = payload.size + 8
            return byteArrayOf(
                (size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte(),
            ) + type.toByteArray(Charsets.US_ASCII) + payload
        }
        // Minimal GIF89a: 6B header + 7B LSD (no GCT) + 10B Image Descriptor + LZW min + empty sub-block + 0x3B trailer
        val gif = "GIF89a".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(1, 0, 1, 0, 0, 0, 0) + // LSD (packed=0 -> no GCT)
            byteArrayOf(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0) + // Image Descriptor
            byteArrayOf(2, 2, 0x4C, 0x01, 0) + // LZW min code size + 2-byte sub-block + terminator
            byteArrayOf(0x3B) // Trailer

        val heic = box("ftyp", "heic0000heic".toByteArray()) + box("meta", ByteArray(16)) + box("mdat", ByteArray(24))
        val mov = box("ftyp", "qt  0000qt  ".toByteArray()) + box("moov", ByteArray(12))
        val m4a = box("ftyp", "M4A 0000M4A ".toByteArray()) + box("mdat", ByteArray(10))
        val mp4 = box("ftyp", "isom0000isom".toByteArray()) + box("mdat", ByteArray(14))

        val sep = ByteArray(12) { 0x77 }
        val image = sep + gif + sep + heic + sep + mov + sep + m4a + sep + mp4 + sep
        val carved = SignatureCarver.carveBytes(image)

        assertEquals(5, carved.size)
        assertEquals("image/gif", carved[0].mimeType)
        assertEquals(gif.size.toLong(), carved[0].length)
        assertEquals(IntegrityStatus.OK, carved[0].integrity)

        assertEquals("image/heic", carved[1].mimeType)
        assertEquals(heic.size.toLong(), carved[1].length)
        assertEquals(IntegrityStatus.OK, carved[1].integrity)

        assertEquals("video/quicktime", carved[2].mimeType)
        assertEquals(mov.size.toLong(), carved[2].length)
        assertEquals(IntegrityStatus.OK, carved[2].integrity)

        assertEquals("audio/mp4", carved[3].mimeType)
        assertEquals(m4a.size.toLong(), carved[3].length)
        assertEquals(IntegrityStatus.OK, carved[3].integrity)

        assertEquals("video/mp4", carved[4].mimeType)
        assertEquals(mp4.size.toLong(), carved[4].length)
        assertEquals(IntegrityStatus.OK, carved[4].integrity)
    }

    @Test
    fun largeRiffContainerSkipsPayloadAndDetectsTruncation() {
        // Embed a fake JPEG header *inside* a 120 KB WebP payload (> MIN_WINDOW_BYTES).
        // The carver must skip the entire WebP payload and NOT emit a false JPEG inside it!
        val payload = ByteArray(120 * 1024) { 0x22 }
        val fakeJpeg = jpeg("inside-webp")
        fakeJpeg.copyInto(payload, destinationOffset = 80 * 1024)
        val bigWebp = riff("WEBP", payload)
        val trailingPng = png("after-webp")

        val image = ByteArray(64) { 0x11 } + bigWebp + ByteArray(64) { 0x33 } + trailingPng
        val carved = SignatureCarver.carve(
            input = java.io.ByteArrayInputStream(image),
            windowBytes = SignatureCarver.MIN_WINDOW_BYTES,
        )

        assertEquals(2, carved.size)
        assertEquals("image/webp", carved[0].mimeType)
        assertEquals(bigWebp.size.toLong(), carved[0].length)
        assertEquals(IntegrityStatus.OK, carved[0].integrity)
        assertEquals("image/png", carved[1].mimeType)
        assertEquals(trailingPng.size.toLong(), carved[1].length)

        // Truncated WebP at EOF must be flagged TRUNCATED with actual available length.
        val cutWebp = bigWebp.copyOf(50 * 1024)
        val truncCarved = SignatureCarver.carveBytes(cutWebp)
        assertEquals(1, truncCarved.size)
        assertEquals(IntegrityStatus.TRUNCATED, truncCarved[0].integrity)
        assertEquals(cutWebp.size.toLong(), truncCarved[0].length)
    }

    @Test
    fun streamingWindowHandlesBoundaryCrossingsAndCooperativeCancellation() {
        // Place files right across the 72 KB sliding window boundary.
        val beforeBoundary = ByteArray(SignatureCarver.MIN_WINDOW_BYTES - 2) { 0x10 }
        val jpg = jpeg("across-boundary")
        val mid = ByteArray(SignatureCarver.MIN_WINDOW_BYTES) { 0x20 }
        val pdf = "%PDF-1.7\nbody\n%%EOF".toByteArray()
        val image = beforeBoundary + jpg + mid + pdf

        val carved = SignatureCarver.carve(
            input = java.io.ByteArrayInputStream(image),
            windowBytes = SignatureCarver.MIN_WINDOW_BYTES,
        )
        assertEquals(2, carved.size)
        assertEquals("image/jpeg", carved[0].mimeType)
        assertEquals(beforeBoundary.size.toLong(), carved[0].offset)
        assertEquals(jpg.size.toLong(), carved[0].length)
        assertEquals("application/pdf", carved[1].mimeType)
        assertEquals(pdf.size.toLong(), carved[1].length)

        // Cooperative cancellation stops before reading the entire stream.
        var cancelled = false
        val partial = SignatureCarver.carve(
            input = java.io.ByteArrayInputStream(image),
            windowBytes = SignatureCarver.MIN_WINDOW_BYTES,
            isCancelled = { cancelled },
            onProgress = { _, found -> if (found >= 1) cancelled = true },
        )
        assertEquals(1, partial.size)
    }
}
