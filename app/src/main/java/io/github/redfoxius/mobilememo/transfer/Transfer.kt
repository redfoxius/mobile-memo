package io.github.redfoxius.mobilememo.transfer

import io.github.redfoxius.mobilememo.data.Secret
import io.github.redfoxius.mobilememo.data.Tags

/** A secret read from another password manager, before it is saved. */
data class ImportedSecret(
    val name: String,
    val username: String = "",
    val password: String = "",
    val url: String = "",
    val notes: String = "",
    val tags: List<String> = emptyList(),
    val pinned: Boolean = false,
) {
    fun toSecret(now: Long) = Secret(
        name = name, username = username, password = password, url = url, notes = notes,
        createdAt = now, updatedAt = now, pinned = pinned, tags = Tags.normalize(tags),
    )
}

data class ImportResult(val secrets: List<ImportedSecret>, val skippedItems: Int = 0)

enum class ImportFormat { KEEPASS, BITWARDEN_JSON, CSV }

enum class ExportFormat(val mimeType: String, val extension: String) {
    KEEPASS("application/octet-stream", "kdbx"),
    BITWARDEN("application/json", "json"),
}

/** Why an import could not be done. */
enum class TransferProblem {
    WRONG_PASSWORD,
    INVALID_FILE,

    /** Bitwarden "account restricted" export: needs the Bitwarden account key. */
    BITWARDEN_ACCOUNT_ENCRYPTED,

    /** Bitwarden password-protected export that uses Argon2id. */
    BITWARDEN_ARGON2,
}

class TransferException(val problem: TransferProblem, cause: Throwable? = null) :
    Exception(problem.name, cause)

object Transfer {
    private val KDBX_SIGNATURE = byteArrayOf(0x03, 0xD9.toByte(), 0xA2.toByte(), 0x9A.toByte())

    fun detect(bytes: ByteArray): ImportFormat {
        if (bytes.size >= 4 && bytes.copyOfRange(0, 4).contentEquals(KDBX_SIGNATURE)) return ImportFormat.KEEPASS
        val start = bytes.toString(Charsets.UTF_8).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        return if (start.startsWith("{")) ImportFormat.BITWARDEN_JSON else ImportFormat.CSV
    }

    /** Whether the file needs a password before it can be read. */
    fun needsPassword(bytes: ByteArray): Boolean = when (detect(bytes)) {
        ImportFormat.KEEPASS -> true
        ImportFormat.BITWARDEN_JSON -> BitwardenFormat.isPasswordProtected(bytes)
        ImportFormat.CSV -> false
    }

    fun read(bytes: ByteArray, password: CharArray?): ImportResult = when (detect(bytes)) {
        ImportFormat.KEEPASS -> KeePassFormat.read(bytes, password ?: CharArray(0))
        ImportFormat.BITWARDEN_JSON -> BitwardenFormat.read(bytes, password)
        ImportFormat.CSV -> CsvFormat.read(bytes)
    }

    fun write(format: ExportFormat, secrets: List<Secret>, password: CharArray): ByteArray = when (format) {
        ExportFormat.KEEPASS -> KeePassFormat.write(secrets, password)
        ExportFormat.BITWARDEN -> BitwardenFormat.write(secrets, password)
    }

    /**
     * Drops entries that already exist (same name, login and password) or repeat
     * within the file, so importing the same file twice adds nothing.
     */
    fun withoutDuplicates(incoming: List<ImportedSecret>, existing: List<Secret>): List<ImportedSecret> {
        val seen = existing.mapTo(HashSet()) { Triple(it.name.trim(), it.username.trim(), it.password) }
        return incoming.filter { seen.add(Triple(it.name.trim(), it.username.trim(), it.password)) }
    }

    /** Joins extra values into one notes text: "label: value" lines under the notes. */
    internal fun notesWithExtras(notes: String, extras: List<Pair<String, String>>): String {
        val lines = extras.filter { it.second.isNotBlank() }.map { (k, v) -> "$k: $v" }
        if (lines.isEmpty()) return notes
        return listOf(notes.trimEnd(), lines.joinToString("\n")).filter { it.isNotEmpty() }.joinToString("\n\n")
    }
}
