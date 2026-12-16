package top.mo3ta.recover

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import top.mo3ta.recover.data.carve.SignatureCarver
import top.mo3ta.recover.data.db.Mo3taRecoverDatabase
import top.mo3ta.recover.data.db.ScannedFileEntity

/**
 * On-device checks that exercise Room persistence and the signature carver on
 * real Android runtime classes (the JVM unit tests cover the pure logic).
 */
@RunWith(AndroidJUnit4::class)
class DatabaseInstrumentedTest {

    @Test
    fun insertQueryAndPruneScannedFiles() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, Mo3taRecoverDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.scannedFileDao()
            dao.insertAll(
                listOf(
                    entity("photo.jpg", "image/jpeg", run = 1),
                    entity("notes.pdf", "application/pdf", run = 1),
                    entity("carved_0001.jpg", "image/jpeg", run = -1, status = "ORPHANED"),
                ),
            )
            assertEquals(3, dao.count())
            assertEquals(2, dao.countByStatus("INDEXED"))
            assertEquals(1, dao.maxScanRun())

            // A completed rescan prunes previous-run rows but keeps carved (-1) ones.
            dao.deleteStale(runId = 2)
            assertEquals(1, dao.count())

            val remaining = dao.observeAll().first()
            assertEquals("carved_0001.jpg", remaining.single().name)
        } finally {
            db.close()
        }
    }

    @Test
    fun carvesJpegOnDevice() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) +
            "on-device".toByteArray() +
            byteArrayOf(0xFF.toByte(), 0xD9.toByte())
        val image = ByteArray(32) { 0x00 } + jpeg + ByteArray(8) { 0x11 }
        val carved = SignatureCarver.carveBytes(image)
        assertEquals(1, carved.size)
        assertEquals("image/jpeg", carved.single().mimeType)
        assertEquals(32L, carved.single().offset)
        assertTrue(carved.single().length > 0)
    }

    private fun entity(name: String, mime: String, run: Int, status: String = "INDEXED") = ScannedFileEntity(
        dedupKey = "key-$name",
        name = name,
        mimeType = mime,
        sizeBytes = 1024,
        dateModifiedSec = 1_700_000_000,
        folder = "Download",
        kind = "IMAGE",
        status = status,
        source = "MEDIASTORE",
        uriString = "content://test/$name",
        sha256 = null,
        lastScanRun = run,
    )
}
