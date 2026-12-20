package io.github.redfoxius.mobilememo.security

import android.app.KeyguardManager
import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import android.os.SystemClock
import android.util.Log
import io.github.redfoxius.mobilememo.attachments.AttachmentStore
import io.github.redfoxius.mobilememo.backup.AutoBackup
import io.github.redfoxius.mobilememo.data.MemoDatabase
import io.github.redfoxius.mobilememo.sync.FileSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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

    private fun setState(new: State) {
        Diagnostics.log(context, "state ${_state.value} -> $new")
        _state.value = new
    }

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
    @Volatile private var startedActivities = 0
    @Volatile private var unlockedAt = 0L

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
            setState(State.Unlocked)
            return@withLock
        }
        setState(State.Unlocking)
        setState(try {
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
            Diagnostics.log(context, "open failed: key invalidated")
            State.Failed(FailureReason.KEY_INVALIDATED)
        } catch (e: UserNotAuthenticatedException) {
            Log.w(TAG, "Keystore did not accept the authentication", e)
            Diagnostics.log(context, "open failed: user not authenticated")
            State.Failed(FailureReason.AUTH_REJECTED)
        } catch (e: Exception) {
            Log.e(TAG, "Could not open the database", e)
            Diagnostics.log(context, "open failed: ${e.javaClass.simpleName}")
            State.Failed(FailureReason.UNKNOWN)
        })
        if (_state.value == State.Unlocked) unlockedAt = SystemClock.elapsedRealtime()
    }

    /**
     * For the BiometricPrompt callback: runs in the app's scope, not an activity's, so
     * the result isn't lost if the activity is recreated while the prompt is showing.
     */
    fun onAuthenticatedAsync() {
        Diagnostics.log(context, "prompt succeeded")
        scope.launch { onAuthenticated() }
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
        endSession("lock button")
    }

    /**
     * Call right before opening a system screen on purpose (such as the file picker),
     * so that leaving the app for it doesn't lock it and lose the result.
     */
    fun expectExternalActivity() {
        externalActivityPending = true
    }

    /** Call from every activity's onStart. */
    fun onActivityStarted() {
        startedActivities++
        externalActivityPending = false
        Diagnostics.log(context, "activity started ($startedActivities)")
    }

    /**
     * Call from every activity's onStop. When no activity of the app is visible any
     * more, the app has gone to the background: lock, unless it opened a picker or the
     * camera itself. Right after unlocking, wait a moment first: on some phones the
     * fingerprint dialog briefly stops the activity.
     */
    fun onActivityStopped(changingConfigurations: Boolean) {
        if (changingConfigurations) {
            Diagnostics.log(context, "activity stopped for a configuration change")
            return
        }
        startedActivities = (startedActivities - 1).coerceAtLeast(0)
        Diagnostics.log(context, "activity stopped ($startedActivities), external=$externalActivityPending")
        if (startedActivities > 0 || externalActivityPending) return
        val sinceUnlock = SystemClock.elapsedRealtime() - unlockedAt
        if (sinceUnlock < UNLOCK_GRACE_MS) {
            scope.launch {
                delay(UNLOCK_GRACE_MS - sinceUnlock)
                if (startedActivities == 0 && !externalActivityPending) endSession("background")
            }
        } else {
            endSession("background")
        }
    }

    private fun endSession(reason: String) {
        if (_state.value != State.Unlocked) return
        Diagnostics.log(context, "locking: $reason")
        setState(State.Locking)
        scope.launch {
            try {
                closeSession()
            } catch (e: Exception) {
                // Never stay stuck on "Locking": whatever happened, show the lock screen.
                Log.e(TAG, "Closing the session failed", e)
                Diagnostics.log(context, "closing failed: ${e.javaClass.simpleName}")
            }
            setState(State.Locked)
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
        setState(State.Locked)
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
        const val UNLOCK_GRACE_MS = 2_000L
    }
}
