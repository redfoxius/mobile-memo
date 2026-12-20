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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns the encrypted database and the lock state of the app.
 *
 * Unlocking opens the database for a session; locking ends it. When the session ends
 * (the lock button, or leaving the app) open drafts are saved, running sync and backup
 * work is allowed to finish, every screen's state is dropped, the database is closed
 * and the keys held for it are overwritten. Until the next unlock nothing in the app
 * can read the data: the database key is only usable right after authentication.
 */
class Vault(private val context: Context) {

    sealed interface State {
        data object Locked : State

        /** Ending the session (saving and closing); the lock screen waits for it. */
        data object Locking : State
        data object Unlocking : State
        data object Unlocked : State
        data class Failed(val reason: FailureReason) : State
    }

    enum class FailureReason { KEY_INVALIDATED, AUTH_REJECTED, UNKNOWN }

    /** Something that keeps state for the open session, such as an activity's view models. */
    fun interface SessionListener {
        /** Runs on the main thread just before the database closes. */
        fun onSessionClosing()
    }

    private val keyStore = DatabaseKeyStore(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessionMutex = Mutex()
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

    private val sessionJobs = mutableSetOf<Job>()
    private val beforeClose = mutableListOf<suspend () -> Unit>()
    private val listeners = mutableSetOf<SessionListener>()

    @Volatile private var externalActivityPending = false

    /** Set by a manual lock, so the lock screen doesn't ask for the fingerprint right away. */
    @Volatile var lockedByUser = false
        private set

    /** Encryption needs a PIN, pattern or password on the device. */
    fun isDeviceSecure(): Boolean =
        context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** Call after the BiometricPrompt reported success. */
    suspend fun onAuthenticated() = sessionMutex.withLock {
        lockedByUser = false
        if (database != null) {
            _state.value = State.Unlocked
            return@withLock
        }
        _state.value = State.Unlocking
        _state.value = try {
            val db = withContext(Dispatchers.IO) { openDatabase() }
            database = db
            val store = AttachmentStore(context, db)
            attachments = store
            autoBackup = AutoBackup(context, db, store)
            fileSync = FileSync(context, db)
            // Pick up changes from other devices, then back up if due.
            runInSession { sessionWork() }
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

    /** Runs [block] as part of the session: locking waits for it before closing the database. */
    fun runInSession(block: suspend () -> Unit) {
        if (database == null) return
        val job = scope.launch { block() }
        synchronized(sessionJobs) { sessionJobs += job }
        job.invokeOnCompletion { synchronized(sessionJobs) { sessionJobs -= job } }
    }

    /** [hook] runs once when the current session ends, before anything is closed (e.g. saving a draft). */
    fun beforeSessionCloses(hook: suspend () -> Unit) {
        synchronized(beforeClose) { beforeClose += hook }
    }

    fun addListener(listener: SessionListener) = synchronized(listeners) { listeners += listener }

    fun removeListener(listener: SessionListener) = synchronized(listeners) { listeners -= listener }

    /** The lock button. */
    fun lockNow() {
        lockedByUser = true
        endSession()
    }

    /**
     * Call right before opening a system screen on purpose (such as the file picker),
     * so that leaving the app for it doesn't lock it and lose the result.
     */
    fun expectExternalActivity() {
        externalActivityPending = true
    }

    /** The app went to the background: lock, unless it opened a picker or the camera itself. */
    fun onAppBackground() {
        if (externalActivityPending) return
        endSession()
    }

    fun onAppForeground() {
        externalActivityPending = false
    }

    private fun endSession() {
        if (_state.value != State.Unlocked) return
        _state.value = State.Locking
        scope.launch {
            closeSession()
            _state.value = State.Locked
        }
    }

    private suspend fun closeSession() = sessionMutex.withLock {
        val db = database ?: return@withLock
        // 1. Let screens save what they hold (open drafts).
        val hooks = synchronized(beforeClose) { beforeClose.toList().also { beforeClose.clear() } }
        hooks.forEach { runCatching { it() }.onFailure { e -> Log.w(TAG, "Saving before lock failed", e) } }
        // 2. Work still running from this session, then sync and backup once more, so they
        //    include the edits just saved. All of it is quick; don't wait forever.
        val done = withTimeoutOrNull(SESSION_WORK_TIMEOUT_MS) {
            synchronized(sessionJobs) { sessionJobs.toList() }.joinAll()
            runCatching { sessionWork() }.onFailure { e -> Log.w(TAG, "Sync or backup before lock failed", e) }
        }
        if (done == null) {
            Log.w(TAG, "Session work didn't finish in time; cancelling it")
            synchronized(sessionJobs) { sessionJobs.toList() }.forEach { it.cancel() }
        }
        // 3. Drop every screen's state, which still references the open database.
        val toNotify = synchronized(listeners) { listeners.toList() }
        withContext(Dispatchers.Main) { toNotify.forEach { it.onSessionClosing() } }
        // 4. Close and overwrite what can be overwritten.
        attachments?.clearMemory()
        autoBackup = null
        fileSync = null
        attachments = null
        database = null
        withContext(Dispatchers.IO) { db.closeAndWipe() }
    }

    /** Sync first, so a backup made right after includes what came from other devices. */
    private suspend fun sessionWork() {
        fileSync?.syncIfEnabled()
        // Photos of items deleted here or by sync.
        attachments?.cleanup()
        autoBackup?.runIfDue()
    }

    /** Erases every note, task and secret and returns to a fresh, locked state. */
    suspend fun wipe() = sessionMutex.withLock {
        withContext(Dispatchers.IO) {
            attachments?.clearMemory()
            database?.closeAndWipe()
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
        const val SESSION_WORK_TIMEOUT_MS = 20_000L
    }
}
