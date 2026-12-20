package io.github.redfoxius.mobilememo.security

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import android.util.Log
import io.github.redfoxius.mobilememo.attachments.AttachmentStore
import io.github.redfoxius.mobilememo.backup.AutoBackup
import io.github.redfoxius.mobilememo.data.MemoDatabase
import io.github.redfoxius.mobilememo.sync.FileSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Owns the encrypted database and the lock state of the app.
 *
 * The database is opened once, after the first successful authentication, and then
 * stays open for the life of the process. Locking again (manually or after the app
 * has been in the background) only hides the UI until the user authenticates again.
 */
class Vault(private val context: Context) {

    sealed interface State {
        data object Locked : State
        data object Unlocking : State
        data object Unlocked : State
        data class Failed(val reason: FailureReason) : State
    }

    enum class FailureReason { KEY_INVALIDATED, AUTH_REJECTED, UNKNOWN }

    private val keyStore = DatabaseKeyStore(context)
    private val _state = MutableStateFlow<State>(State.Locked)
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile
    var database: MemoDatabase? = null
        private set

    @Volatile
    var autoBackup: AutoBackup? = null
        private set

    @Volatile
    var fileSync: FileSync? = null
        private set

    @Volatile
    var attachments: AttachmentStore? = null
        private set

    private var backgroundedAt = 0L
    private var externalActivityPending = false

    /** Encryption needs a PIN, pattern or password on the device. */
    fun isDeviceSecure(): Boolean =
        context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Call after the BiometricPrompt reported success. */
    suspend fun onAuthenticated() {
        if (database != null) {
            _state.value = State.Unlocked
            return
        }
        _state.value = State.Unlocking
        _state.value = try {
            val db = withContext(Dispatchers.IO) { openDatabase() }
            database = db
            val store = AttachmentStore(context, db)
            attachments = store
            autoBackup = AutoBackup(context, db, store)
            fileSync = FileSync(context, db)
            State.Unlocked
        } catch (e: KeyPermanentlyInvalidatedException) {
            Log.w(TAG, "Database key was invalidated", e)
            State.Failed(FailureReason.KEY_INVALIDATED)
        } catch (e: UserNotAuthenticatedException) {
            Log.w(TAG, "Keystore did not accept the authentication", e)
            State.Failed(FailureReason.AUTH_REJECTED)
        } catch (e: Exception) {
            Log.e(TAG, "Could not open the database", e)
            State.Failed(FailureReason.UNKNOWN)
        }
    }

    fun lock() {
        if (_state.value == State.Unlocked) _state.value = State.Locked
    }

    /**
     * Call right before opening a system screen on purpose (such as the file picker),
     * so that taking a while there does not lock the app and lose the result.
     */
    fun expectExternalActivity() {
        externalActivityPending = true
    }

    fun onAppBackground(nowMillis: Long) {
        if (externalActivityPending) return
        if (_state.value == State.Unlocked) backgroundedAt = nowMillis
    }

    fun onAppForeground(nowMillis: Long) {
        externalActivityPending = false
        if (backgroundedAt != 0L && nowMillis - backgroundedAt >= LOCK_AFTER_BACKGROUND_MS) lock()
        backgroundedAt = 0L
    }

    /** Erases every note, task and secret and returns to a fresh, locked state. */
    suspend fun wipe() {
        withContext(Dispatchers.IO) {
            database?.close()
            database = null
            autoBackup = null
            fileSync = null
            attachments = null
            java.io.File(context.noBackupFilesDir, "attachments").deleteRecursively()
            keyStore.wipe()
        }
        _state.value = State.Locked
    }

    private fun openDatabase(): MemoDatabase {
        val passphrase = keyStore.loadOrCreatePassphrase()
        try {
            val db = MemoDatabase.open(context, passphrase)
            db.openHelper.writableDatabase // Fails here if the passphrase is wrong.
            return db
        } finally {
            passphrase.fill(0)
        }
    }

    private companion object {
        const val TAG = "Vault"
        const val LOCK_AFTER_BACKGROUND_MS = 60_000L
    }
}
