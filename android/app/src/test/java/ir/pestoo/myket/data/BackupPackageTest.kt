package ir.pestoo.myket.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class BackupPackageTest {

    private fun entry(name: String, bytes: ByteArray) =
        BackupPackage.Entry(name, bytes.size.toLong()) { ByteArrayInputStream(bytes) }

    private val blobName =
        "blobs/11111111-2222-3333-4444-555555555555.enc"

    private fun sampleEntries() = listOf(
        entry("keys.json", ByteArray(200) { 1 }),
        entry("meta.enc", ByteArray(120) { 2 }),
        entry(blobName, ByteArray(4096) { it.toByte() }),
    )

    private fun export(entries: List<BackupPackage.Entry>, pass: String): ByteArray {
        val out = ByteArrayOutputStream()
        BackupPackage.export(entries, pass, out, LockMethod.PATTERN.name)
        return out.toByteArray()
    }

    @Test
    fun `round trip restores every entry and the lock method`() {
        val bytes = export(sampleEntries(), "secret-pass")
        val got = LinkedHashMap<String, ByteArray>()
        val method = BackupPackage.import(ByteArrayInputStream(bytes), "secret-pass") { name, stream, length ->
            val buf = ByteArray(length.toInt())
            var off = 0
            while (off < buf.size) {
                val n = stream.read(buf, off, buf.size - off)
                if (n <= 0) break
                off += n
            }
            got[name] = buf
        }
        assertEquals("PATTERN", method)
        assertEquals(listOf("keys.json", "meta.enc", blobName), got.keys.toList())
        assertTrue(got.getValue(blobName).contentEquals(ByteArray(4096) { it.toByte() }))
    }

    @Test(expected = IOException::class)
    fun `wrong passphrase is rejected`() {
        val bytes = export(sampleEntries(), "secret-pass")
        BackupPackage.import(ByteArrayInputStream(bytes), "wrong-pass") { _, _, _ -> }
    }

    @Test(expected = IOException::class)
    fun `tampered ciphertext is rejected`() {
        val bytes = export(sampleEntries(), "secret-pass")
        // Flip one bit near the end of the ciphertext, before the GCM tag.
        bytes[bytes.size - 20] = (bytes[bytes.size - 20].toInt() xor 0x01).toByte()
        BackupPackage.import(ByteArrayInputStream(bytes), "secret-pass") { _, _, _ -> }
    }

    @Test(expected = IOException::class)
    fun `non backup file is refused`() {
        val bytes = export(sampleEntries(), "secret-pass")
        bytes[0] = 'X'.code.toByte()
        BackupPackage.import(ByteArrayInputStream(bytes), "secret-pass") { _, _, _ -> }
    }

    @Test
    fun `entry names are whitelisted and extension is recognised`() {
        assertTrue(BackupPackage.isValidEntryName("keys.json"))
        assertTrue(BackupPackage.isValidEntryName("meta.enc"))
        assertTrue(BackupPackage.isValidEntryName(blobName))
        assertFalse(BackupPackage.isValidEntryName("../keys.json"))
        assertFalse(BackupPackage.isValidEntryName("blobs/not-a-uuid.enc"))
        assertFalse(BackupPackage.isValidEntryName("extra.txt"))
        assertTrue(BackupPackage.isBackup("pestoo-backup-1.pestoo-backup"))
        assertFalse(BackupPackage.isBackup("photo.jpg"))
        assertNotNull(BackupPackage.MIME)
    }

    @Test
    fun `short passphrase is rejected`() {
        val rejected = runCatching {
            export(sampleEntries(), "123")
        }.isFailure
        assertTrue(rejected)
    }
}
