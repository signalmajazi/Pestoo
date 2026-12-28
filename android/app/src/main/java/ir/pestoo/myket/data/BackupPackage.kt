package ir.pestoo.myket.data

import ir.pestoo.myket.crypto.Crypto
import ir.pestoo.myket.crypto.DecryptingInputStream
import ir.pestoo.myket.crypto.EncryptingOutputStream
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher

/**
 * Whole-vault backup as one encrypted file.
 *
 * Unlike the single-file `.pestoo` package, a backup carries the vault's own
 * already-encrypted pieces byte for byte: the wrapped key envelope, the
 * encrypted metadata and every encrypted blob. Nothing is decrypted while the
 * backup is written, so exporting 10 GB of media never touches the plaintext.
 * The whole archive is then sealed with a passphrase the user picks, so it can
 * sit in a cloud folder or on a USB stick.
 *
 * Pipeline:
 *
 *   (keys.json + meta.enc + blobs/*.enc) ──gzip──► ──AES-256-GCM──► one file
 *
 * File layout:
 *   "PESTOOBAK1"    10 bytes, magic + format version
 *   headerLength    4 bytes, big-endian
 *   header          JSON: salt, iterations
 *   iv              12 bytes
 *   ciphertext      AES-256-GCM of gzip(payload), tag last
 *
 * Payload:
 *   int   entryCount
 *   repeated entryCount times:
 *     int    nameLength
 *     bytes  name (UTF-8, only keys.json, meta.enc or blobs/<uuid>.enc)
 *     long   contentLength
 *     bytes  content
 *
 * Restoring puts the vault back exactly as it was — same files, folders, tags
 * and lock method — and the user then unlocks it with the passcode that was
 * active when the backup was made.
 */
object BackupPackage {

    private val MAGIC = "PESTOOBAK1".toByteArray(Charsets.US_ASCII)
    private val AAD = "pestoo:v1:backup".toByteArray()
    private const val MAX_HEADER = 64 * 1024
    private const val MAX_NAME = 128
    private const val MAX_ENTRIES = 500_000
    private const val MAX_SMALL_ENTRY = 64L * 1024 * 1024
    private const val BUFFER_SIZE = 64 * 1024

    const val EXTENSION = "pestoo-backup"
    const val MIME = "application/x-pestoo-backup"

    /** Entry names the restore accepts; anything else is refused. */
    private val NAME_PATTERN =
        Regex("^(keys\\.json|meta\\.enc|blobs/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.enc)$")

    fun isBackup(name: String?): Boolean =
        name != null && name.endsWith(".$EXTENSION", ignoreCase = true)

    /** One encrypted vault file going into the backup. */
    class Entry(
        val name: String,
        val length: Long,
        val open: () -> InputStream,
    )

    fun isValidEntryName(name: String): Boolean = name.matches(NAME_PATTERN)

    /** Bounds the size of a small entry so a crafted archive cannot exhaust memory. */
    private fun maxEntryLength(name: String): Long =
        if (name.startsWith("blobs/")) Long.MAX_VALUE else MAX_SMALL_ENTRY

    /**
     * Writes an encrypted backup. [entries] lists the encrypted files to copy
     * verbatim; [passphrase] seals the whole archive.
     */
    fun export(
        entries: List<Entry>,
        passphrase: String,
        out: OutputStream,
        lockMethod: String = LockMethod.PIN.name,
    ) {
        require(passphrase.length >= 6) { "PASSPHRASE_TOO_SHORT" }
        val salt = Crypto.randomBytes(Crypto.SALT_BYTES)
        val key = Crypto.deriveKey(passphrase, salt)
        try {
            val header = JSONObject().apply {
                put("salt", Base64.getEncoder().encodeToString(salt))
                put("iterations", Crypto.ITERATIONS)
                put("version", 1)
                // The lock method (PIN or pattern) is a UI choice kept outside
                // the vault's keys file, so it travels in the header to make a
                // restore on a new phone show the right unlock screen.
                put("method", lockMethod)
            }.toString().toByteArray(Charsets.UTF_8)

            out.write(MAGIC)
            out.write(intToBytes(header.size))
            out.write(header)
            val iv = Crypto.randomBytes(Crypto.IV_BYTES)
            out.write(iv)

            val cipher = Crypto.cipher(Cipher.ENCRYPT_MODE, key, iv, AAD)
            val encrypting = EncryptingOutputStream(out, cipher)
            val gzip = GZIPOutputStream(encrypting, BUFFER_SIZE)
            val data = DataOutputStream(gzip)

            data.writeInt(entries.size)
            val buffer = ByteArray(BUFFER_SIZE)
            for (entry in entries) {
                val name = entry.name.toByteArray(Charsets.UTF_8)
                data.writeInt(name.size)
                data.write(name)
                data.writeLong(entry.length)
                var remaining = entry.length
                entry.open().use { source ->
                    while (remaining > 0L) {
                        val read = source.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (read <= 0) throw IOException("BLOB_TRUNCATED")
                        data.write(buffer, 0, read)
                        remaining -= read
                    }
                }
            }
            data.flush()
            // Closing gzip flushes the deflate trailer, then closing the
            // encrypting stream writes the final block and the GCM tag.
            gzip.close()
            encrypting.close()
            out.flush()
        } finally {
            Crypto.wipe(key)
        }
    }

    /**
     * Reads a backup and hands each file to [writeEntry] as a stream limited to
     * its recorded length. Every entry is validated before it is written.
     *
     * The GCM tag is only checked when the stream is pumped to the end, so this
     * function drains the decrypting stream before returning; an exception means
     * the archive is corrupt or the passphrase is wrong, and the caller must
     * discard whatever was written.
     */
    fun import(
        input: InputStream,
        passphrase: String,
        writeEntry: (name: String, stream: InputStream, length: Long) -> Unit,
    ): String {
        val magic = ByteArray(MAGIC.size)
        readFully(input, magic)
        if (!magic.contentEquals(MAGIC)) throw IOException("NOT_A_BACKUP")

        val lengthBytes = ByteArray(4)
        readFully(input, lengthBytes)
        val headerLength = bytesToInt(lengthBytes)
        if (headerLength <= 0 || headerLength > MAX_HEADER) throw IOException("BAD_HEADER")
        val headerBytes = ByteArray(headerLength)
        readFully(input, headerBytes)
        val header = JSONObject(String(headerBytes, Charsets.UTF_8))
        val salt = Base64.getDecoder().decode(header.getString("salt"))
        val iterations = header.optInt("iterations", Crypto.ITERATIONS)
        val method = header.optString("method", LockMethod.PIN.name)
            .takeIf { it == LockMethod.PIN.name || it == LockMethod.PATTERN.name }
            ?: LockMethod.PIN.name

        val iv = ByteArray(Crypto.IV_BYTES)
        readFully(input, iv)

        val key = Crypto.deriveKey(passphrase, salt, iterations)
        try {
            val decrypting = DecryptingInputStream(
                input,
                Crypto.cipher(Cipher.DECRYPT_MODE, key, iv, AAD),
            )
            val gzip = GZIPInputStream(decrypting, BUFFER_SIZE)
            val data = DataInputStream(gzip)

            val count = data.readInt()
            if (count <= 0 || count > MAX_ENTRIES) throw IOException("BAD_ENTRY_COUNT")
            var seenKeys = false
            var seenMeta = false
            for (index in 0 until count) {
                val nameLength = data.readInt()
                if (nameLength <= 0 || nameLength > MAX_NAME) throw IOException("BAD_ENTRY_NAME")
                val nameBytes = ByteArray(nameLength)
                data.readFully(nameBytes)
                val name = String(nameBytes, Charsets.UTF_8)
                if (!isValidEntryName(name)) throw IOException("BAD_ENTRY_NAME")
                if (name == "keys.json") {
                    if (seenKeys) throw IOException("DUPLICATE_ENTRY")
                    seenKeys = true
                }
                if (name == "meta.enc") {
                    if (seenMeta) throw IOException("DUPLICATE_ENTRY")
                    seenMeta = true
                }
                val length = data.readLong()
                if (length < 0L || length > maxEntryLength(name)) throw IOException("BAD_ENTRY_LENGTH")
                val bounded = BoundedInputStream(data, length)
                writeEntry(name, bounded, length)
                // Whatever the writer did not consume is skipped, so the next
                // entry always starts at the right offset.
                skipFully(bounded, bounded.remaining)
            }
            if (!seenKeys || !seenMeta) throw IOException("INCOMPLETE_BACKUP")
            // GZIPInputStream stops at the gzip trailer without reading the GCM
            // tag, so the end of the decrypting stream is drained here to force
            // doFinal() and make a wrong passphrase fail loudly.
            val drain = ByteArray(256)
            while (decrypting.read(drain) >= 0) { /* force tag check */ }
            return method
        } finally {
            Crypto.wipe(key)
        }
    }

    /** A view of [source] limited to [size] bytes. */
    private class BoundedInputStream(
        private val source: InputStream,
        size: Long,
    ) : InputStream() {
        var remaining: Long = size
            private set

        override fun read(): Int {
            if (remaining <= 0L) return -1
            val value = source.read()
            if (value >= 0) remaining -= 1
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (remaining <= 0L) return -1
            val allowed = minOf(len.toLong(), remaining).toInt()
            val read = source.read(b, off, allowed)
            if (read > 0) remaining -= read
            return read
        }
    }

    private fun skipFully(input: InputStream, amount: Long) {
        var remaining = amount
        val buffer = ByteArray(BUFFER_SIZE)
        while (remaining > 0L) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read <= 0) throw IOException("UNEXPECTED_END")
            remaining -= read
        }
    }

    private fun intToBytes(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )

    private fun bytesToInt(bytes: ByteArray): Int =
        ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)

    private fun readFully(input: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read <= 0) throw IOException("UNEXPECTED_END")
            offset += read
        }
    }
}

/**
 * Repository-level backup helpers so the view model only deals with streams.
 *
 * Export copies the vault folder's own encrypted files; nothing is decrypted.
 */
fun VaultRepository.exportBackup(passphrase: String, out: OutputStream, lockMethod: LockMethod) {
    val vaultDir = vaultRootDir()
    val entries = ArrayList<BackupPackage.Entry>()
    val keys = File(vaultDir, "keys.json")
    val meta = File(vaultDir, "meta.enc")
    if (!keys.exists() || !meta.exists()) throw IOException("VAULT_INCOMPLETE")
    entries += BackupPackage.Entry("keys.json", keys.length()) { FileInputStream(keys) }
    entries += BackupPackage.Entry("meta.enc", meta.length()) { FileInputStream(meta) }
    val blobs = File(vaultDir, "blobs")
    val blobFiles = blobs.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".enc") }
        ?.sortedBy { it.name }
        .orEmpty()
    for (blob in blobFiles) {
        val name = "blobs/${blob.name}"
        if (!BackupPackage.isValidEntryName(name)) continue
        entries += BackupPackage.Entry(name, blob.length()) { FileInputStream(blob) }
    }
    BackupPackage.export(entries, passphrase, out, lockMethod.name)
}

/** What a restore produced: the number of blobs and the lock method to use. */
data class RestoreResult(val files: Int, val method: LockMethod)

/**
 * Restores a backup over the vault.
 *
 * The archive is unpacked into a staging folder first and the passphrase tag
 * is checked before anything in the real vault is touched. Only then are the
 * old vault folder and the staged one swapped. The vault is left locked, so
 * the next step is unlocking with the passcode the backup was made with.
 *
 * Returns how many encrypted blobs were restored.
 */
fun VaultRepository.restoreBackup(passphrase: String, input: InputStream): RestoreResult {
    val appDir = vaultRootDir().parentFile ?: throw IOException("VAULT_DIR_MISSING")
    val staging = File(appDir, "vault-restore").apply {
        deleteRecursively()
        mkdirs()
    }
    File(staging, "blobs").mkdirs()
    var restoredBlobs = 0
    val methodName = try {
        BackupPackage.import(
            input = input,
            passphrase = passphrase,
            writeEntry = { name, stream, length ->
                val target = File(staging, name)
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { out ->
                    var remaining = length
                    val buffer = ByteArray(64 * 1024)
                    while (remaining > 0L) {
                        val read = stream.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (read <= 0) throw IOException("UNEXPECTED_END")
                        out.write(buffer, 0, read)
                        remaining -= read
                    }
                }
                if (name.startsWith("blobs/")) restoredBlobs += 1
            },
        )
    } catch (error: Exception) {
        staging.deleteRecursively()
        throw error
    }
    val method = runCatching { LockMethod.valueOf(methodName) }.getOrDefault(LockMethod.PIN)

    // Everything arrived and the tag matched. Swap folders: the old vault is
    // only removed after the staged one is in place, and rolled back on failure.
    val vaultDir = vaultRootDir()
    val previous = File(appDir, "vault-previous").apply { deleteRecursively() }
    if (vaultDir.exists() && !vaultDir.renameTo(previous)) {
        staging.deleteRecursively()
        throw IOException("VAULT_SWAP_FAILED")
    }
    if (!staging.renameTo(vaultDir)) {
        // Put the old vault back so the user is not left with nothing.
        if (previous.exists()) previous.renameTo(vaultDir)
        staging.deleteRecursively()
        throw IOException("VAULT_SWAP_FAILED")
    }
    previous.deleteRecursively()
    lock()
    return RestoreResult(restoredBlobs, method)
}
