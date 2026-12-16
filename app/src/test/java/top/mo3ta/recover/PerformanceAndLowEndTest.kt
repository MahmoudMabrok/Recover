package top.mo3ta.recover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.mo3ta.recover.data.analyze.FileIntegrityAnalyzer
import top.mo3ta.recover.data.carve.CarveNaming
import top.mo3ta.recover.data.io.HashingInputStream
import top.mo3ta.recover.data.model.IntegrityStatus
import top.mo3ta.recover.data.perf.PerformanceProfile
import top.mo3ta.recover.data.recovery.CarvedPreviewCache
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest

class PerformanceAndLowEndTest {

    @Test
    fun performanceProfile_adaptsForLowEndDevices() {
        val goDevice = PerformanceProfile.forSpecs(isLowRamFlag = true, memoryClassMb = 128, maxHeapMb = 192)
        assertTrue(goDevice.isLowEnd)
        assertTrue(goDevice.useRgb565Thumbnails)
        assertTrue(goDevice.ioBufferBytes < PerformanceProfile.STANDARD.ioBufferBytes)
        assertTrue(goDevice.carveWindowBytes < PerformanceProfile.STANDARD.carveWindowBytes)
        assertTrue(goDevice.maxPreviewCacheBytes < PerformanceProfile.STANDARD.maxPreviewCacheBytes)
        assertTrue(goDevice.coilMemoryCachePercent < PerformanceProfile.STANDARD.coilMemoryCachePercent)

        val lowHeapDevice = PerformanceProfile.forSpecs(isLowRamFlag = false, memoryClassMb = 192, maxHeapMb = 256)
        assertTrue(lowHeapDevice.isLowEnd)

        val standardDevice = PerformanceProfile.forSpecs(isLowRamFlag = false, memoryClassMb = 384, maxHeapMb = 512)
        assertFalse(standardDevice.isLowEnd)
        assertFalse(standardDevice.useRgb565Thumbnails)
    }

    @Test
    fun hashingInputStream_matchesFullDigestDuringSinglePassAnalysisAndSkip() {
        // Build an MP4 where mp4BoxEnd calls skip() on the payload — HashingInputStream must still
        // hash every skipped byte accurately so fused analysis + SHA-256 matches standalone SHA-256.
        fun box(type: String, payload: ByteArray): ByteArray {
            val size = payload.size + 8
            return byteArrayOf(
                (size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte(),
            ) + type.toByteArray(Charsets.US_ASCII) + payload
        }
        val mp4 = box("ftyp", "isom0000".toByteArray()) +
            box("mdat", ByteArray(40 * 1024) { (it * 31).toByte() })

        val expectedHash = HashingInputStream.bytesToHex(
            MessageDigest.getInstance("SHA-256").digest(mp4),
        )

        val hashing = HashingInputStream(ByteArrayInputStream(mp4))
        val analysis = FileIntegrityAnalyzer.analyzeStream(
            input = hashing,
            name = "video.mp4",
            declaredMime = "video/mp4",
            sizeBytes = mp4.size.toLong(),
            deepScan = true,
        )
        hashing.drainRemaining(ByteArray(4096))

        assertEquals(IntegrityStatus.OK, analysis.integrity)
        assertEquals(expectedHash, hashing.hexDigest())
    }

    @Test
    fun carvedPreviewCache_evictsOldestFilesToStayUnderBudget() {
        val tmpDir = File.createTempFile("carved-lru-", "").apply {
            delete()
            mkdirs()
        }
        try {
            val f1 = File(tmpDir, "old.jpg").apply { writeBytes(ByteArray(1000)); setLastModified(1_000L) }
            val f2 = File(tmpDir, "mid.jpg").apply { writeBytes(ByteArray(1000)); setLastModified(2_000L) }
            val f3 = File(tmpDir, "new.jpg").apply { writeBytes(ByteArray(1000)); setLastModified(3_000L) }

            CarvedPreviewCache.evictLru(tmpDir, maxBytes = 1500L, keep = f3)

            assertFalse(f1.exists())
            assertFalse(f2.exists())
            assertTrue(f3.exists())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun carveNaming_supportsNewFormats() {
        assertEquals("img_0001_00000010.heic", CarveNaming.fileName("img.dd", 1, 0x10, "image/heic"))
        assertEquals("img_0002_00000020.gif", CarveNaming.fileName("img.dd", 2, 0x20, "image/gif"))
        assertEquals("img_0003_00000030.mov", CarveNaming.fileName("img.dd", 3, 0x30, "video/quicktime"))
        assertEquals("img_0004_00000040.m4a", CarveNaming.fileName("img.dd", 4, 0x40, "audio/mp4"))
    }
}
