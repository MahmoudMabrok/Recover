package top.mo3ta.recover

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import top.mo3ta.recover.data.classify.FileClassifier
import top.mo3ta.recover.data.model.FileKind
import top.mo3ta.recover.data.model.FileStatus

class FileClassifierTest {

    @Test
    fun kindFromMime_imageVideoAudio() {
        assertEquals(FileKind.IMAGE, FileClassifier.kindFromMime("image/jpeg", "a.jpg"))
        assertEquals(FileKind.VIDEO, FileClassifier.kindFromMime("video/mp4", "a.mp4"))
        assertEquals(FileKind.AUDIO, FileClassifier.kindFromMime("audio/mpeg", "a.mp3"))
    }

    @Test
    fun kindFromMime_documentsByMimeAndExtension() {
        assertEquals(FileKind.DOCUMENT, FileClassifier.kindFromMime("application/pdf", "a.pdf"))
        assertEquals(FileKind.DOCUMENT, FileClassifier.kindFromMime("", "report.docx"))
        assertEquals(FileKind.DOCUMENT, FileClassifier.kindFromMime("application/zip", "backup.zip"))
    }

    @Test
    fun status_trashWinsOverOthers() {
        assertEquals(
            FileStatus.TRASHED,
            FileClassifier.statusFor(".hidden.jpg", trashed = true, inMediaStore = true),
        )
    }

    @Test
    fun status_hiddenOrphanIndexed() {
        assertEquals(FileStatus.HIDDEN, FileClassifier.statusFor(".thumb.jpg", false, true))
        assertEquals(FileStatus.ORPHANED, FileClassifier.statusFor("lost.jpg", false, false))
        assertEquals(FileStatus.INDEXED, FileClassifier.statusFor("ok.jpg", false, true))
    }

    @Test
    fun dedupKey_isStableAcrossSources() {
        val a = FileClassifier.dedupKey("Photo.JPG", 1024, 1700000000)
        val b = FileClassifier.dedupKey("photo.jpg", 1024, 1700000000)
        assertEquals(a, b)
    }

    @Test
    fun uniqueFileName_addsCounterBeforeExtension() {
        val existing = setOf("photo.jpg", "photo (1).jpg")
        assertEquals("photo (2).jpg", FileClassifier.uniqueFileName("photo.jpg") { it in existing })
        assertEquals("fresh.jpg", FileClassifier.uniqueFileName("fresh.jpg") { it in existing })
        assertEquals("README (1)", FileClassifier.uniqueFileName("README") { it == "README" })
    }

    @Test
    fun formatSize_scalesUnits() {
        assertEquals("512 B", FileClassifier.formatSize(512))
        assertTrue(FileClassifier.formatSize(1536).startsWith("1.5"))
        assertEquals("0 B", FileClassifier.formatSize(0))
    }
}
