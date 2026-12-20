package io.github.redfoxius.mobilememo

import android.os.Build
import android.os.Bundle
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
import androidx.lifecycle.lifecycleScope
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
        vault.onAppForeground()
    }

    override fun onStop() {
        super.onStop()
        // Leaving the app locks it and closes the database (rotation doesn't).
        if (!isChangingConfigurations) vault.onAppBackground()
    }

    override fun onDestroy() {
        vault.removeListener(sessionListener)
        super.onDestroy()
    }

    private fun authenticate() {
        if (!vault.isDeviceSecure()) return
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
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                lifecycleScope.launch { vault.onAuthenticated() }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                if (!cancelled) Toast.makeText(this@MainActivity, errString, Toast.LENGTH_LONG).show()
            }
        }
        BiometricPrompt(this, ContextCompat.getMainExecutor(this), callback).authenticate(info)
    }

    private companion object {
        const val SHARE_CONSUMED = "share_consumed"
    }
}
