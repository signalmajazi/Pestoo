package ir.pestoo.myket.data

/**
 * Pure data model. No Android imports here on purpose: everything in this file
 * is unit-testable on the JVM.
 */

data class VaultFolder(
    val id: String,
    val name: String,
    val parentId: String?,
    val createdAt: Long,
    /** A locked folder asks for the vault passcode every time it is opened. */
    val locked: Boolean = false,
)

data class VaultFile(
    val id: String,
    val name: String,
    val folderId: String?,
    val mime: String,
    val size: Long,
    val createdAt: Long,
    val modifiedAt: Long,
    val tags: List<String> = emptyList(),
    val favorite: Boolean = false,
    val deletedAt: Long? = null,
    /** Index into the colour palette; 0 means no colour tag. */
    val colorTag: Int = 0,
)

data class VaultMeta(
    val folders: List<VaultFolder> = emptyList(),
    val files: List<VaultFile> = emptyList(),
)

enum class FileKind { IMAGE, VIDEO, AUDIO, DOCUMENT, ARCHIVE, OTHER }

private val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "tar", "gz", "bz2")
private val DOCUMENT_EXTENSIONS = setOf(
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "rtf", "csv", "md", "epub",
)

fun detectKind(mime: String, name: String): FileKind {
    val lower = mime.lowercase()
    if (lower.startsWith("image/")) return FileKind.IMAGE
    if (lower.startsWith("video/")) return FileKind.VIDEO
    if (lower.startsWith("audio/")) return FileKind.AUDIO

    val extension = name.substringAfterLast('.', "").lowercase()
    if (extension in ARCHIVE_EXTENSIONS) return FileKind.ARCHIVE
    if (extension in DOCUMENT_EXTENSIONS) return FileKind.DOCUMENT
    return FileKind.OTHER
}

const val TRASH_RETENTION_DAYS = 30

/** 0 is "no colour"; 1..COLOR_TAG_COUNT map to the fixed palette. */
const val COLOR_TAG_COUNT = 7

/**
 * Strips path separators and control characters from a user-entered file name
 * and caps its length. Pure function so it can be unit-tested.
 */
fun sanitizeFileName(input: String): String =
    input
        .replace(Regex("[\\u0000-\\u001f\\u007f]"), "")
        .replace('/', '_')
        .replace('\\', '_')
        .trim()
        .take(120)

/**
 * Keeps the original extension when the user typed a bare new name, so
 * renaming "سفر.jpg" to "سفر شمال" still opens as an image. A name that already
 * ends in another extension is taken as typed.
 */
fun keepOriginalExtension(originalName: String, enteredName: String): String {
    val clean = sanitizeFileName(enteredName)
    if (clean.isEmpty()) return clean
    val originalExtension = originalName.substringAfterLast('.', "")
    if (originalExtension.isEmpty() || clean.contains('.')) return clean
    return "$clean.$originalExtension"
}

/** Bytes per kind of the files that are not in the trash, for the storage card. */
fun storageByKind(files: List<VaultFile>): Map<FileKind, Long> {
    val totals = LinkedHashMap<FileKind, Long>()
    for (file in files) {
        if (file.deletedAt != null) continue
        val kind = detectKind(file.mime, file.name)
        totals[kind] = (totals[kind] ?: 0L) + file.size
    }
    return totals
}
private const val DAY_MS = 24L * 60 * 60 * 1000

/** deletedAt can legitimately be 0, so this must not rely on truthiness. */
fun isExpired(file: VaultFile, now: Long): Boolean {
    val deletedAt = file.deletedAt ?: return false
    return now - deletedAt > TRASH_RETENTION_DAYS * DAY_MS
}

enum class SortKey { NAME, SIZE, DATE }

enum class SortDirection { ASCENDING, DESCENDING }

enum class Scope { ACTIVE, TRASH }
