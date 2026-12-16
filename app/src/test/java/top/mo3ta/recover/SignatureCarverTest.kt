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
}
