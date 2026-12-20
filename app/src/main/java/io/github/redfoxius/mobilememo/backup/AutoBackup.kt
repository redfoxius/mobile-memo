package io.github.redfoxius.mobilememo.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import io.github.redfoxius.mobilememo.attachments.AttachmentStore
import io.github.redfoxius.mobilememo.data.BackupCodec
import io.github.redfoxius.mobilememo.data.BackupKey
import io.github.redfoxius.mobilememo.data.MemoDatabase
import io.github.redfoxius.mobilememo.data.Setting
import io.github.redfoxius.mobilememo.data.readBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BackupInterval(val millis: Long) {
    DAILY(24 * 60 * 60 * 1000L),
    WEEKLY(7 * 24 * 60 * 60 * 1000L),
}

data class AutoBackupConfig(
    val enabled: Boolean = false,
    val folderUri: Uri? = null,
    val hasPassword: Boolean = false,
    val interval: BackupInterval = BackupInterval.DAILY,
    val lastCheckAt: Long? = null,
    val lastWrittenAt: Long? = null,
    val lastError: AutoBackupError? = null,
) {
    val ready get() = folderUri != null && hasPassword
}

enum class AutoBackupError { FOLDER_UNAVAILABLE, WRITE_FAILED }

sealed interface AutoBackupResult {
    data object NotDue : AutoBackupResult
    data object NotConfigured : AutoBackupResult
    data object Unchanged : AutoBackupResult
    data class Written(val name: String) : AutoBackupResult
    data class Failed(val error: AutoBackupError) : AutoBackupResult
}

/**
 * Writes encrypted `.mmbak` backups to a folder the user picked.
 *
 * The data can only be read while the app is unlocked (the database key needs
 * authentication), so instead of a background job a backup that is due runs when the
 * app is unlocked or sent to the background. The backup key is derived from the
 * user's backup password once and stored in the (encrypted) settings table, so the
 * files open with that password on any device.
 */
class AutoBackup(
    private val context: Context,
    private val db: MemoDatabase,
    private val attachments: AttachmentStore,
) {

    private val settings = db.settingDao()
    private val mutex = Mutex()

    val config: Flow<AutoBackupConfig> = settings.observeAll().map { list -> parse(list.associate { it.key to it.value }) }

    suspend fun setEnabled(enabled: Boolean) = put(KEY_ENABLED, enabled.toString())

    suspend fun setInterval(interval: BackupInterval) = put(KEY_INTERVAL, interval.name)

    /** Keeps read/write access to [uri] across restarts. */
    suspend fun setFolder(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val resolver = context.contentResolver
        // Release the previous folder so permissions don't pile up.
        current().folderUri?.takeIf { it != uri }?.let { old ->
            runCatching { resolver.releasePersistableUriPermission(old, flags) }
        }
        resolver.takePersistableUriPermission(uri, flags)
        put(KEY_FOLDER, uri.toString())
        settings.delete(KEY_LAST_ERROR)
    }

    suspend fun setPassword(password: CharArray) {
        val key = withContext(Dispatchers.Default) { BackupCodec.deriveKey(password) }
        password.fill('\u0000')
        put(KEY_SALT, key.salt.b64())
        put(KEY_ITERATIONS, key.iterations.toString())
        put(KEY_KEY, key.key.b64())
        // The next backup must be written with the new key even if nothing changed.
        settings.delete(KEY_LAST_HASH)
    }

    /** Runs a backup if one is due. Safe to call often. */
    suspend fun runIfDue(now: Long = System.currentTimeMillis()): AutoBackupResult {
        val cfg = current()
        if (!cfg.enabled || !cfg.ready) return AutoBackupResult.NotConfigured
        val last = cfg.lastCheckAt
        if (last != null && now - last < cfg.interval.millis) return AutoBackupResult.NotDue
        return backupNow(now)
    }

    /** Runs a backup now, regardless of the schedule. */
    suspend fun backupNow(now: Long = System.currentTimeMillis()): AutoBackupResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            val values = settings.getAll().associate { it.key to it.value }
            val cfg = parse(values)
            val key = loadKey(values)
            val folder = cfg.folderUri
            if (folder == null || key == null) return@withContext AutoBackupResult.NotConfigured

            val plain = BackupCodec.serialize(db.readBackup(attachments))
            val hash = MessageDigest.getInstance("SHA-256").digest(plain).b64()
            if (hash == values[KEY_LAST_HASH]) {
                put(KEY_LAST_CHECK, now.toString())
                settings.delete(KEY_LAST_ERROR)
                return@withContext AutoBackupResult.Unchanged
            }

            val dir = DocumentFile.fromTreeUri(context, folder)
            if (dir == null || !dir.canWrite()) return@withContext fail(AutoBackupError.FOLDER_UNAVAILABLE)

            val name = FILE_PREFIX + SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(Date(now)) + FILE_SUFFIX
            try {
                val bytes = BackupCodec.encrypt(plain, key)
                val file = dir.createFile("application/octet-stream", name)
                    ?: return@withContext fail(AutoBackupError.WRITE_FAILED)
                context.contentResolver.openOutputStream(file.uri, "wt")!!.use { it.write(bytes) }
                rotate(dir)
            } catch (e: Exception) {
                Log.e(TAG, "Automatic backup failed", e)
                return@withContext fail(AutoBackupError.WRITE_FAILED)
            } finally {
                plain.fill(0)
            }
            put(KEY_LAST_HASH, hash)
            put(KEY_LAST_CHECK, now.toString())
            put(KEY_LAST_WRITTEN, now.toString())
            settings.delete(KEY_LAST_ERROR)
            AutoBackupResult.Written(name)
        }
    }

    private suspend fun fail(error: AutoBackupError): AutoBackupResult {
        put(KEY_LAST_ERROR, error.name)
        return AutoBackupResult.Failed(error)
    }

    /** Keeps the newest [KEEP_FILES] automatic backups; never touches other files. */
    private fun rotate(dir: DocumentFile) {
        dir.listFiles()
            .filter { f -> f.isFile && f.name.orEmpty().let { it.startsWith(FILE_PREFIX) && it.endsWith(FILE_SUFFIX) } }
            .sortedByDescending { it.name }
            .drop(KEEP_FILES)
            .forEach { runCatching { it.delete() } }
    }

    private suspend fun current() = parse(settings.getAll().associate { it.key to it.value })

    private suspend fun put(key: String, value: String) = settings.put(Setting(key, value))

    private fun parse(v: Map<String, String>) = AutoBackupConfig(
        enabled = v[KEY_ENABLED].toBoolean(),
        folderUri = v[KEY_FOLDER]?.let(Uri::parse),
        hasPassword = v[KEY_KEY] != null,
        interval = v[KEY_INTERVAL]?.let { runCatching { BackupInterval.valueOf(it) }.getOrNull() } ?: BackupInterval.DAILY,
        lastCheckAt = v[KEY_LAST_CHECK]?.toLongOrNull(),
        lastWrittenAt = v[KEY_LAST_WRITTEN]?.toLongOrNull(),
        lastError = v[KEY_LAST_ERROR]?.let { runCatching { AutoBackupError.valueOf(it) }.getOrNull() },
    )

    private fun loadKey(v: Map<String, String>): BackupKey? {
        val salt = v[KEY_SALT] ?: return null
        val iterations = v[KEY_ITERATIONS]?.toIntOrNull() ?: return null
        val key = v[KEY_KEY] ?: return null
        return BackupKey(salt.unb64(), iterations, key.unb64())
    }

    private fun ByteArray.b64(): String = Base64.encodeToString(this, Base64.NO_WRAP)
    private fun String.unb64(): ByteArray = Base64.decode(this, Base64.NO_WRAP)

    private companion object {
        const val TAG = "AutoBackup"
        const val FILE_PREFIX = "mobile-memo-auto-"
        const val FILE_SUFFIX = ".mmbak"
        const val KEEP_FILES = 10

        const val KEY_ENABLED = "autobackup.enabled"
        const val KEY_FOLDER = "autobackup.folder"
        const val KEY_INTERVAL = "autobackup.interval"
        const val KEY_SALT = "autobackup.salt"
        const val KEY_ITERATIONS = "autobackup.iterations"
        const val KEY_KEY = "autobackup.key"
        const val KEY_LAST_HASH = "autobackup.last_hash"
        const val KEY_LAST_CHECK = "autobackup.last_check"
        const val KEY_LAST_WRITTEN = "autobackup.last_written"
        const val KEY_LAST_ERROR = "autobackup.last_error"
    }
}
