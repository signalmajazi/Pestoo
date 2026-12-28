package ir.pestoo.myket.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Models23Test {

    private fun file(
        id: String,
        name: String,
        mime: String,
        size: Long,
        deletedAt: Long? = null,
    ) = VaultFile(
        id = id,
        name = name,
        folderId = null,
        mime = mime,
        size = size,
        createdAt = 1L,
        modifiedAt = 1L,
        deletedAt = deletedAt,
    )

    @Test
    fun `sanitizeFileName strips path separators and control characters`() {
        assertEquals("a_b_c", sanitizeFileName("a/b\\c"))
        assertEquals("name", sanitizeFileName("  name\u0007  "))
        assertTrue(sanitizeFileName("x".repeat(200)).length == 120)
    }

    @Test
    fun `keepOriginalExtension fills in the old extension when the user omits it`() {
        assertEquals("سفر شمال.jpg", keepOriginalExtension("سفر.jpg", "سفر شمال"))
        assertEquals("trip.png", keepOriginalExtension("photo.jpg", "trip.png"))
        assertEquals("plain", keepOriginalExtension("noext", "plain"))
        assertEquals("", keepOriginalExtension("a.jpg", "   "))
    }

    @Test
    fun `storageByKind sums active files by detected kind and skips trash`() {
        val files = listOf(
            file("1", "a.jpg", "image/jpeg", 100L),
            file("2", "b.png", "image/png", 50L),
            file("3", "c.mp4", "video/mp4", 300L),
            file("4", "d.zip", "application/octet-stream", 20L),
            file("5", "e.txt", "text/plain", 10L),
            file("6", "f.jpg", "image/jpeg", 999L, deletedAt = 5L),
        )
        val totals = storageByKind(files)
        assertEquals(150L, totals[FileKind.IMAGE])
        assertEquals(300L, totals[FileKind.VIDEO])
        assertEquals(20L, totals[FileKind.ARCHIVE])
        assertEquals(10L, totals[FileKind.DOCUMENT])
        assertFalse(totals.containsKey(FileKind.AUDIO))
        assertFalse(totals.containsKey(FileKind.OTHER))
    }

    @Test
    fun `color tag count covers the seven palette entries`() {
        assertEquals(7, COLOR_TAG_COUNT)
    }
}
