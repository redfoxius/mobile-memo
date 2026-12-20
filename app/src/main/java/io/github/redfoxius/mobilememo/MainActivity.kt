package io.github.redfoxius.mobilememo

import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import io.github.redfoxius.mobilememo.security.Diagnostics
import io.github.redfoxius.mobilememo.security.Vault
import io.github.redfoxius.mobilememo.ui.LockScreen
import io.github.redfoxius.mobilememo.ui.MainScreen
import io.github.redfoxius.mobilememo.ui.SessionViewModels
import io.github.redfoxius.mobilememo.ui.theme.MobileMemoTheme
import kotlinx.coroutines.launch

// BiometricPrompt needs a FragmentActivity; AppCompatActivity is one, and it also
// applies the in-app language on Android 8–12.
class MainActivity : AppCompatActivity() {

    private val vault: Vault get() = (application as MemoApp).vault

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diagnostics.log(this, "activity created, restored=${savedInstanceState != null}")
        createPrompt()
        // No screenshots, screen recording or previews in the recent apps list.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        // Text or photos from another app's Share menu, turned into a note once.
        shareConsumed = savedInstanceState?.getBoolean(SHARE_CONSUMED) == true
        if (!shareConsumed) {
            pendingShare = SharedText.from(intent, ownAuthority = "$packageName.files")
        }
        vault.addListener(sessionListener)

        setContent {
            MobileMemoTheme {
                val state by vault.state.collectAsStateWithLifecycle()
                val database = vault.database
                val autoBackup = vault.autoBackup
                val fileSync = vault.fileSync
                val attachments = vault.attachments
                if (state == Vault.State.Unlocked && database != null && autoBackup != null && fileSync != null &&
                    attachments != null
                ) {
                    CompositionLocalProvider(LocalViewModelStoreOwner provides sessionViewModels) {
                        MainScreen(
                            database = database,
                            autoBackup = autoBackup,
                            fileSync = fileSync,
                            attachmentStore = attachments,
                            onLock = vault::lockNow,
                            beforeSessionCloses = vault::beforeSessionCloses,
                            onExternalActivity = vault::expectExternalActivity,
                            shared = pendingShare,
                            onShareConsumed = ::consumeShare,
                            // Opened from another app's Share menu: go back there once the note is saved.
                            onSharedNoteDone = ::finish,
                        )
                    }
                } else {
                    LockScreen(
                        state = state,
                        deviceSecure = vault.isDeviceSecure(),
                        // After the lock button, wait for the user instead of asking right away.
                        autoPrompt = !vault.lockedByUser,
                        onUnlock = ::authenticate,
                        onWipe = { lifecycleScope.launch { vault.wipe() } },
                        diagnostics = { Diagnostics.report(this@MainActivity) },
                    )
                }
            }
        }
    }

    /** The unlocked screens' view models; dropped (with the data they hold) when the session ends. */
    private val sessionViewModels: SessionViewModels by viewModels()
    private val sessionListener = Vault.SessionListener { sessionViewModels.reset() }

    /** Kept here, not in a session view model, so locking in between doesn't make a second note. */
    private var pendingShare by mutableStateOf<SharedText?>(null)
    private var shareConsumed = false

    private fun consumeShare() {
        pendingShare = null
        shareConsumed = true
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SHARE_CONSUMED, shareConsumed)
    }

    override fun onStart() {
        super.onStart()
        vault.onActivityStarted()
    }

    override fun onStop() {
        super.onStop()
        // A fingerprint dialog left open while the app is in the background can get stuck
        // in the system and block every later prompt, so close it; it is shown again on return.
        if (promptShowing && !isChangingConfigurations) {
            Diagnostics.log(this, "app left while the prompt was open; cancelling it")
            prompt.cancelAuthentication()
            promptShowing = false
        }
        // Leaving the app locks it and closes the database (rotation doesn't).
        vault.onActivityStopped(isChangingConfigurations)
    }

    /** A prompt asked for before the window was on screen, shown once it is. */
    private var promptDeferred = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && promptDeferred) {
            promptDeferred = false
            authenticate()
        }
    }

    override fun onDestroy() {
        vault.removeListener(sessionListener)
        super.onDestroy()
    }

    /**
     * One prompt per activity, created in onCreate as AndroidX recommends. Its result goes
     * to the app-level Vault, so it isn't lost if this activity is recreated meanwhile.
     */
    private lateinit var prompt: BiometricPrompt
    private var promptShowing = false
    private var promptShownAt = 0L

    private fun createPrompt() {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                promptShowing = false
                vault.onAuthenticatedAsync()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                promptShowing = false
                Diagnostics.log(this@MainActivity, "prompt error $errorCode")
                val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                if (!cancelled) Toast.makeText(this@MainActivity, errString, Toast.LENGTH_LONG).show()
            }

            override fun onAuthenticationFailed() {
                // A finger that wasn't recognised; the prompt stays open for another try.
                Diagnostics.log(this@MainActivity, "prompt: not recognised")
            }
        }
        prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback)
    }

    private fun authenticate() {
        if (!vault.isDeviceSecure()) {
            Diagnostics.log(this, "prompt not shown: no screen lock on the device")
            return
        }
        // A prompt we think is still open but the user can't see (its result never came):
        // cancel it, then ask again a moment later.
        if (promptShowing && SystemClock.elapsedRealtime() - promptShownAt > 1_000) {
            Diagnostics.log(this, "prompt seemed stuck; cancelling it")
            prompt.cancelAuthentication()
            promptShowing = false
            window.decorView.postDelayed({ if (!isFinishing) authenticate() }, 500)
            return
        }
        if (promptShowing) {
            Diagnostics.log(this, "prompt already showing")
            return
        }
        // Only show the prompt once the app is really in front: shown during the return
        // animation, or while the app is going away, it may never become visible.
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || !hasWindowFocus()) {
            Diagnostics.log(this, "prompt deferred, lifecycle=${lifecycle.currentState}")
            promptDeferred = true
            return
        }
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        } else {
            // BIOMETRIC_STRONG | DEVICE_CREDENTIAL is not supported before Android 11.
            BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.lock_prompt_title))
            .setSubtitle(getString(R.string.lock_prompt_subtitle))
            .setAllowedAuthenticators(authenticators)
            .build()
        Diagnostics.log(this, "prompt requested, lifecycle=${lifecycle.currentState}")
        promptShowing = true
        promptShownAt = SystemClock.elapsedRealtime()
        prompt.authenticate(info)
    }

    private companion object {
        const val SHARE_CONSUMED = "share_consumed"
    }
}
