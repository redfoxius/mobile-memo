package io.github.redfoxius.mobilememo.sync

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import io.github.redfoxius.mobilememo.data.BackupCodec
import io.github.redfoxius.mobilememo.data.BackupKey
import io.github.redfoxius.mobilememo.data.InvalidBackupFileException
import io.github.redfoxius.mobilememo.data.KeyMismatchException
import io.github.redfoxius.mobilememo.data.MemoDatabase
import io.github.redfoxius.mobilememo.data.Setting
import io.github.redfoxius.mobilememo.data.Tombstone
import io.github.redfoxius.mobilememo.data.WrongBackupPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class SyncConfig(
    val enabled: Boolean = false,
    val folderUri: Uri? = null,
    val hasKey: Boolean = false,
    val lastSyncAt: Long? = null,
    val lastError: SyncError? = null,
) {
    val ready get() = folderUri != null && hasKey
}

enum class SyncError {
    FOLDER_UNAVAILABLE,

    /** The sync file was re-encrypted with another password on another device. */
    PASSWORD_CHANGED,
    WRONG_PASSWORD,
    INVALID_FILE,
    FAILED,
}

sealed interface SyncResult {
    data object NotConfigured : SyncResult
    data object TooSoon : SyncResult

    /** [changedHere] items changed on this device, [fileWritten] if the shared file was updated. */
    data class Done(val changedHere: Int, val fileWritten: Boolean) : SyncResult
    data class Failed(val error: SyncError) : SyncResult
}

/**
 * Two-way sync through one encrypted file in a folder that another app (Syncthing,
 * Nextcloud, …) keeps in sync between devices. This app never goes online itself.
 *
 * Each run: read the shared file and any conflict copies the sync tool made, merge
 * them with the local data ([SyncMerge]), apply the result here, and write the file
 * back only if it changed. Like automatic backups, it runs while the app is unlocked.
 */
class FileSync(private val context: Context, private val db: MemoDatabase) {

    private val settings = db.settingDao()
    private val mutex = Mutex()
    @Volatile private var lastRunAt = 0L

    val config: Flow<SyncConfig> = settings.observeAll().map { list -> parse(list.associate { it.key to it.value }) }

    suspend fun setEnabled(enabled: Boolean) = put(KEY_ENABLED, enabled.toString())

    suspend fun setFolder(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val resolver = context.contentResolver
        current().folderUri?.takeIf { it != uri }?.let { old -> runCatching { resolver.releasePersistableUriPermission(old, flags) } }
        resolver.takePersistableUriPermission(uri, flags)
        put(KEY_FOLDER, uri.toString())
        settings.delete(KEY_LAST_ERROR)
    }

    /**
     * Sets the sync password. If the folder already has a sync file (made on another
     * device), the password must open it; then its salt is reused so every device
     * derives the same key.
     */
    suspend fun setPassword(password: CharArray): SyncError? = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val folder = current().folderUri
                val existing = folder?.let { dir(it) }?.findFile(FILE_NAME)?.let(::read)
                val key = if (existing != null) {
                    BackupCodec.deriveKeyFor(existing, password).also { k ->
                        SyncCodec.decode(BackupCodec.decrypt(existing, k)) // check that it opens
                    }
                } else {
                    BackupCodec.deriveKey(password)
                }
                put(KEY_SALT, key.salt.b64())
                put(KEY_ITERATIONS, key.iterations.toString())
                put(KEY_KEY, key.key.b64())
                settings.delete(KEY_LAST_ERROR)
                null
            } catch (e: WrongBackupPasswordException) {
                SyncError.WRONG_PASSWORD
            } catch (e: InvalidBackupFileException) {
                SyncError.INVALID_FILE
            } catch (e: SyncCodec.InvalidSyncFileException) {
                SyncError.INVALID_FILE
            } catch (e: Exception) {
                Log.e(TAG, "Could not set the sync password", e)
                SyncError.FAILED
            } finally {
                password.fill('\u0000')
            }
        }
    }

    /** For automatic triggers: skips if disabled or if it ran moments ago. */
    suspend fun syncIfEnabled(): SyncResult {
        val cfg = current()
        if (!cfg.enabled || !cfg.ready) return SyncResult.NotConfigured
        if (System.currentTimeMillis() - lastRunAt < MIN_INTERVAL_MS) return SyncResult.TooSoon
        return syncNow()
    }

    suspend fun syncNow(): SyncResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            lastRunAt = System.currentTimeMillis()
            val values = settings.getAll().associate { it.key to it.value }
            val folder = parse(values).folderUri
            val key = loadKey(values)
            if (folder == null || key == null) return@withContext SyncResult.NotConfigured
            try {
                syncWith(folder, key).also {
                    put(KEY_LAST_SYNC, System.currentTimeMillis().toString())
                    settings.delete(KEY_LAST_ERROR)
                }
            } catch (e: SyncFailure) {
                put(KEY_LAST_ERROR, e.error.name)
                SyncResult.Failed(e.error)
            } catch (e: Exception) {
                Log.e(TAG, "Sync failed", e)
                put(KEY_LAST_ERROR, SyncError.FAILED.name)
                SyncResult.Failed(SyncError.FAILED)
            }
        }
    }

    private class SyncFailure(val error: SyncError) : Exception(error.name)

    private suspend fun syncWith(folder: Uri, key: BackupKey): SyncResult {
        val dir = dir(folder)?.takeIf { it.canWrite() } ?: throw SyncFailure(SyncError.FOLDER_UNAVAILABLE)
        val main = dir.findFile(FILE_NAME)
        val conflicts = dir.listFiles().filter { f -> f.isFile && isConflictCopy(f.name.orEmpty()) }

        val remote = main?.let { decryptOrFail(read(it), key) }
        // Conflict copies made with another password can't be read; leave them alone.
        val readable = conflicts.mapNotNull { f ->
            runCatching { f to SyncCodec.decode(BackupCodec.decrypt(read(f), key)) }.getOrNull()
        }

        var merged = SyncState()
        var changedHere = 0
        db.withTransaction {
            val local = localState()
            merged = (listOfNotNull(remote) + readable.map { it.second }).fold(local, SyncMerge::merge)
            changedHere = applyMerged(local, merged)
        }

        val fileWritten = remote == null || merged.withoutIds() != remote.withoutIds() || readable.isNotEmpty()
        if (fileWritten) {
            val bytes = BackupCodec.encrypt(SyncCodec.encode(merged), key)
            val target = main ?: dir.createFile("application/octet-stream", FILE_NAME)
                ?: throw SyncFailure(SyncError.FOLDER_UNAVAILABLE)
            context.contentResolver.openOutputStream(target.uri, "wt")!!.use { it.write(bytes) }
            // Read it back: a provider that ignores truncation would leave a broken file.
            if (!read(target).contentEquals(bytes)) throw SyncFailure(SyncError.FAILED)
            readable.forEach { (f, _) -> runCatching { f.delete() } }
        }
        return SyncResult.Done(changedHere, fileWritten)
    }

    private fun decryptOrFail(bytes: ByteArray, key: BackupKey): SyncState = try {
        SyncCodec.decode(BackupCodec.decrypt(bytes, key))
    } catch (e: KeyMismatchException) {
        throw SyncFailure(SyncError.PASSWORD_CHANGED)
    } catch (e: WrongBackupPasswordException) {
        throw SyncFailure(SyncError.WRONG_PASSWORD)
    } catch (e: InvalidBackupFileException) {
        throw SyncFailure(SyncError.INVALID_FILE)
    } catch (e: SyncCodec.InvalidSyncFileException) {
        throw SyncFailure(SyncError.INVALID_FILE)
    }

    private suspend fun localState(): SyncState = SyncState.of(
        db.memoDao().getAll(), db.todoDao().getAll(), db.secretDao().getAll(),
        db.tombstoneDao().getAll().associate { it.uid to it.deletedAt },
    ).withoutIds()

    /** Makes the database match [merged]. Returns how many items changed. */
    private suspend fun applyMerged(local: SyncState, merged: SyncState): Int {
        var changed = 0
        val memoDao = db.memoDao()
        for ((uid, m) in merged.memos) {
            if (local.memos[uid] == m) continue
            val existing = memoDao.getByUid(uid)
            if (existing == null) memoDao.insert(m.copy(id = 0)) else memoDao.update(m.copy(id = existing.id))
            changed++
        }
        val todoDao = db.todoDao()
        for ((uid, t) in merged.todos) {
            if (local.todos[uid] == t) continue
            val existing = todoDao.getByUid(uid)
            if (existing == null) todoDao.insert(t.copy(id = 0)) else todoDao.update(t.copy(id = existing.id))
            changed++
        }
        val secretDao = db.secretDao()
        for ((uid, s) in merged.secrets) {
            if (local.secrets[uid] == s) continue
            val existing = secretDao.getByUid(uid)
            if (existing == null) secretDao.insert(s.copy(id = 0)) else secretDao.update(s.copy(id = existing.id))
            changed++
        }
        // Items deleted elsewhere (or whose tombstone won).
        for (uid in local.memos.keys - merged.memos.keys) { memoDao.deleteByUid(uid); changed++ }
        for (uid in local.todos.keys - merged.todos.keys) { todoDao.deleteByUid(uid); changed++ }
        for (uid in local.secrets.keys - merged.secrets.keys) { secretDao.deleteByUid(uid); changed++ }
        // The delete triggers wrote fresh tombstones; replace them with the merged ones.
        val tombstones = db.tombstoneDao()
        tombstones.deleteAll()
        tombstones.putAll(merged.tombstones.map { (uid, at) -> Tombstone(uid, at) })
        return changed
    }

    private fun dir(uri: Uri) = DocumentFile.fromTreeUri(context, uri)

    private fun read(file: DocumentFile): ByteArray =
        context.contentResolver.openInputStream(file.uri)!!.use { it.readBytes() }

    private suspend fun current() = parse(settings.getAll().associate { it.key to it.value })

    private suspend fun put(key: String, value: String) = settings.put(Setting(key, value))

    private fun parse(v: Map<String, String>) = SyncConfig(
        enabled = v[KEY_ENABLED].toBoolean(),
        folderUri = v[KEY_FOLDER]?.let(Uri::parse),
        hasKey = v[KEY_KEY] != null,
        lastSyncAt = v[KEY_LAST_SYNC]?.toLongOrNull(),
        lastError = v[KEY_LAST_ERROR]?.let { runCatching { SyncError.valueOf(it) }.getOrNull() },
    )

    private fun loadKey(v: Map<String, String>): BackupKey? {
        val salt = v[KEY_SALT] ?: return null
        val iterations = v[KEY_ITERATIONS]?.toIntOrNull() ?: return null
        val key = v[KEY_KEY] ?: return null
        return BackupKey(salt.unb64(), iterations, key.unb64())
    }

    private fun ByteArray.b64(): String = Base64.encodeToString(this, Base64.NO_WRAP)
    private fun String.unb64(): ByteArray = Base64.decode(this, Base64.NO_WRAP)

    companion object {
        private const val TAG = "FileSync"
        const val FILE_NAME = "mobile-memo.sync"
        private const val MIN_INTERVAL_MS = 30_000L

        private const val KEY_ENABLED = "sync.enabled"
        private const val KEY_FOLDER = "sync.folder"
        private const val KEY_SALT = "sync.salt"
        private const val KEY_ITERATIONS = "sync.iterations"
        private const val KEY_KEY = "sync.key"
        private const val KEY_LAST_SYNC = "sync.last_sync"
        private const val KEY_LAST_ERROR = "sync.last_error"

        /**
         * Conflict copies: Syncthing writes `mobile-memo.sync-conflict-<date>-<id>.sync`,
         * Nextcloud `mobile-memo (conflicted copy <date>).sync`.
         */
        internal fun isConflictCopy(name: String) =
            name != FILE_NAME && name.startsWith("mobile-memo") && name.endsWith(".sync") &&
                name.contains("conflict", ignoreCase = true)
    }
}
