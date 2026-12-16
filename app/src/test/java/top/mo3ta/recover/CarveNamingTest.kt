package top.mo3ta.recover

import org.junit.Assert.assertEquals
import org.junit.Test
import top.mo3ta.recover.data.carve.CarveNaming

class CarveNamingTest {

    @Test
    fun buildsDeterministicNamesWithExtensionForMime() {
        assertEquals(
            "photo_0001_00001F40.jpg",
            CarveNaming.fileName("photo.jpg", 1, 0x1F40, "image/jpeg"),
        )
        assertEquals(
            "photo_0002_00000000.webp",
            CarveNaming.fileName("photo.jpg", 2, 0, "image/webp"),
        )
        assertEquals(
            "archive_0010_0000ABCD.sqlite",
            CarveNaming.fileName("archive.zip", 10, 0xABCD, "application/vnd.sqlite3"),
        )
    }

    @Test
    fun sanitizesBaseNameAndFallsBack() {
        assertEquals(
            "my_photo_0001_00000000.png",
            CarveNaming.fileName("my photo.png", 1, 0, "image/png"),
        )
        assertEquals(
            "carved_0001_00000000.bin",
            CarveNaming.fileName("", 1, 0, "application/octet-stream"),
        )
    }
}
