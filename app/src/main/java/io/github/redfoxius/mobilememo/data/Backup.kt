package io.github.redfoxius.mobilememo.data

import androidx.room.withTransaction
import io.github.redfoxius.mobilememo.attachments.AttachmentStore
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class BackupData(
    val memos: List<Memo>,
    val todos: List<Todo>,
    val secrets: List<Secret>,
    val attachments: List<BackupAttachment> = emptyList(),
)

/**
 * A photo in a backup. Backups don't carry sync ids, so it points at its note or
 * secret by position in [BackupData.memos] / [BackupData.secrets].
 */
class BackupAttachment(val owner: Owner, val index: Int, val name: String, val jpeg: ByteArray) {
    enum class Owner { MEMO, SECRET }

    override fun equals(other: Any?) = other is BackupAttachment && owner == other.owner &&
        index == other.index && name == other.name && jpeg.contentEquals(other.jpeg)

    override fun hashCode() = ((owner.hashCode() * 31 + index) * 31 + name.hashCode()) * 31 + jpeg.contentHashCode()
}

/** A key derived from a backup password, together with the parameters that produced it. */
class BackupKey(val salt: ByteArray, val iterations: Int, val key: ByteArray)

class WrongBackupPasswordException : Exception()

/** The file was encrypted with another salt, i.e. its password was changed on another device. */
class KeyMismatchException : Exception()
class InvalidBackupFileException(message: String) : Exception(message)

/**
 * Backup file format (version 1), independent of the device key:
 *
 * ```
 * "MMEMO" | version: 1 byte | iterations: int32 | salt: 16 bytes | iv: 12 bytes | AES-256-GCM(JSON)
 * ```
 *
 * The key is derived from the user's password with PBKDF2-HMAC-SHA256. The header
 * is passed as GCM associated data, so it cannot be changed without detection.
 */
object BackupCodec {
    private val MAGIC = "MMEMO".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val HEADER_BYTES = 5 + 1 + 4 + SALT_BYTES + IV_BYTES
    private const val GCM_TAG_BITS = 128
    const val MIN_PASSWORD_LENGTH = 8

    fun encode(data: BackupData, password: CharArray): ByteArray =
        encrypt(serialize(data), deriveKey(password))

    /**
     * Derives a reusable key from [password] with a fresh salt. Automatic backups
     * keep it (inside the encrypted database) so they don't need the password each time;
     * the resulting files still open with the password alone.
     */
    fun deriveKey(password: CharArray): BackupKey {
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        return BackupKey(salt, ITERATIONS, deriveKey(password, salt, ITERATIONS).encoded)
    }

    /** Plain JSON of [data]; stable for the same content, so it can be hashed. */
    fun serialize(data: BackupData): ByteArray = toJson(data).toString().toByteArray(Charsets.UTF_8)

    fun encrypt(plain: ByteArray, key: BackupKey): ByteArray {
        val iv = ByteArray(IV_BYTES).also(SecureRandom()::nextBytes)
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC).put(VERSION).putInt(key.iterations).put(key.salt).put(iv)
            .array()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            updateAAD(header)
        }
        return header + cipher.doFinal(plain)
    }

    fun decode(bytes: ByteArray, password: CharArray): BackupData {
        val plain = decrypt(bytes, deriveKeyFor(bytes, password))
        return try {
            fromJson(JSONObject(String(plain, Charsets.UTF_8)))
        } catch (e: org.json.JSONException) {
            throw InvalidBackupFileException("Corrupted content")
        }
    }

    /** Derives the key for an existing file from [password] and the salt in the file's header. */
    fun deriveKeyFor(bytes: ByteArray, password: CharArray): BackupKey {
        val header = header(bytes)
        return BackupKey(header.salt, header.iterations, deriveKey(password, header.salt, header.iterations).encoded)
    }

    /**
     * Decrypts with a key derived earlier. Throws [KeyMismatchException] if the file was
     * written with a different salt (a new password), [WrongBackupPasswordException] if
     * the key does not open it.
     */
    fun decrypt(bytes: ByteArray, key: BackupKey): ByteArray {
        val header = header(bytes)
        if (header.iterations != key.iterations || !header.salt.contentEquals(key.salt)) throw KeyMismatchException()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key.key, "AES"), GCMParameterSpec(GCM_TAG_BITS, header.iv))
            updateAAD(bytes, 0, HEADER_BYTES)
        }
        return try {
            cipher.doFinal(bytes, HEADER_BYTES, bytes.size - HEADER_BYTES)
        } catch (e: AEADBadTagException) {
            throw WrongBackupPasswordException()
        }
    }

    private class Header(val iterations: Int, val salt: ByteArray, val iv: ByteArray)

    private fun header(bytes: ByteArray): Header {
        if (bytes.size <= HEADER_BYTES || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            throw InvalidBackupFileException("Not a Mobile Memo backup")
        }
        val buffer = ByteBuffer.wrap(bytes, MAGIC.size, HEADER_BYTES - MAGIC.size)
        val version = buffer.get()
        if (version != VERSION) throw InvalidBackupFileException("Unsupported version $version")
        val iterations = buffer.int
        if (iterations !in 100_000..10_000_000) throw InvalidBackupFileException("Bad header")
        val salt = ByteArray(SALT_BYTES).also { buffer.get(it) }
        val iv = ByteArray(IV_BYTES).also { buffer.get(it) }
        return Header(iterations, salt, iv)
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(raw, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun toJson(d: BackupData) = JSONObject()
        .put("attachments", JSONArray(d.attachments.map {
            JSONObject().put("owner", it.owner.name.lowercase()).put("index", it.index).put("name", it.name)
                .put("data", java.util.Base64.getEncoder().encodeToString(it.jpeg))
        }))
        .put("memos", JSONArray(d.memos.map {
            JSONObject().put("title", it.title).put("body", it.body)
                .put("createdAt", it.createdAt).put("updatedAt", it.updatedAt)
                .put("pinned", it.pinned).put("tags", JSONArray(it.tags))
        }))
        .put("todos", JSONArray(d.todos.map {
            JSONObject().put("text", it.text).put("done", it.done).put("createdAt", it.createdAt)
        }))
        .put("secrets", JSONArray(d.secrets.map {
            JSONObject().put("name", it.name).put("username", it.username).put("password", it.password)
                .put("url", it.url).put("notes", it.notes)
                .put("createdAt", it.createdAt).put("updatedAt", it.updatedAt)
                .put("pinned", it.pinned).put("tags", JSONArray(it.tags))
        }))

    private fun fromJson(o: JSONObject) = BackupData(
        attachments = o.optJSONArray("attachments").objects().mapNotNull {
            val owner = runCatching { BackupAttachment.Owner.valueOf(it.getString("owner").uppercase()) }.getOrNull()
                ?: return@mapNotNull null
            BackupAttachment(owner, it.getInt("index"), it.optString("name", "photo.jpg"),
                java.util.Base64.getDecoder().decode(it.getString("data")))
        },
        memos = o.optJSONArray("memos").objects().map {
            Memo(
                title = it.getString("title"), body = it.getString("body"),
                createdAt = it.getLong("createdAt"), updatedAt = it.getLong("updatedAt"),
                pinned = it.optBoolean("pinned"), tags = it.tags(),
            )
        },
        todos = o.optJSONArray("todos").objects().map {
            Todo(text = it.getString("text"), done = it.getBoolean("done"), createdAt = it.getLong("createdAt"))
        },
        secrets = o.optJSONArray("secrets").objects().map {
            Secret(
                name = it.getString("name"), username = it.getString("username"),
                password = it.getString("password"), url = it.getString("url"), notes = it.getString("notes"),
                createdAt = it.getLong("createdAt"), updatedAt = it.getLong("updatedAt"),
                pinned = it.optBoolean("pinned"), tags = it.tags(),
            )
        },
    )

    // Older backups have no tags; they read as none.
    private fun JSONObject.tags(): List<String> =
        optJSONArray("tags")?.let { a -> Tags.normalize(List(a.length()) { a.optString(it) }) } ?: emptyList()

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else List(length()) { getJSONObject(it) }
}

/** Everything except items in the trash, with their photos if [attachments] is given. */
suspend fun MemoDatabase.readBackup(attachments: AttachmentStore? = null): BackupData {
    val memos = memoDao().getAll().filter { it.deletedAt == null }
    val secrets = secretDao().getAll().filter { it.deletedAt == null }
    val photos = if (attachments == null) emptyList() else {
        val memoIndex = memos.withIndex().associate { (i, m) -> m.uid to i }
        val secretIndex = secrets.withIndex().associate { (i, s) -> s.uid to i }
        attachmentDao().getAll().mapNotNull { a ->
            val owner = memoIndex[a.ownerUid]?.let { BackupAttachment.Owner.MEMO to it }
                ?: secretIndex[a.ownerUid]?.let { BackupAttachment.Owner.SECRET to it }
                ?: return@mapNotNull null
            val jpeg = runCatching { attachments.readBytes(a) }.getOrNull() ?: return@mapNotNull null
            BackupAttachment(owner.first, owner.second, a.name, jpeg)
        }
    }
    return BackupData(memos, todoDao().getAll(), secrets, photos)
}

/** Adds the backup's rows (and photos) alongside the existing ones; nothing is overwritten. */
suspend fun MemoDatabase.importBackup(data: BackupData, attachments: AttachmentStore? = null) {
    withTransaction {
        memoDao().insertAll(data.memos.map { it.copy(id = 0) })
        todoDao().insertAll(data.todos.map { it.copy(id = 0) })
        secretDao().insertAll(data.secrets.map { it.copy(id = 0) })
    }
    if (attachments == null) return
    for (photo in data.attachments) {
        val ownerUid = when (photo.owner) {
            BackupAttachment.Owner.MEMO -> data.memos.getOrNull(photo.index)?.uid
            BackupAttachment.Owner.SECRET -> data.secrets.getOrNull(photo.index)?.uid
        } ?: continue
        runCatching { attachments.addJpeg(ownerUid, photo.jpeg, photo.name) }
    }
}
