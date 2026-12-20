package io.github.redfoxius.mobilememo

import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.redfoxius.mobilememo.security.Vault
import io.github.redfoxius.mobilememo.ui.LockScreen
import io.github.redfoxius.mobilememo.ui.MainScreen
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
        // Read on every create: the intent survives rotation, and MainScreen remembers
        // (in a view model) that it already turned it into a note.
        val shared = SharedText.from(intent, ownAuthority = "$packageName.files")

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
                    MainScreen(
                        database = database,
                        autoBackup = autoBackup,
                        fileSync = fileSync,
                        attachmentStore = attachments,
                        onLock = vault::lock,
                        onExternalActivity = vault::expectExternalActivity,
                        shared = shared,
                        // Opened from another app's Share menu: go back there once the note is saved.
                        onSharedNoteDone = ::finish,
                    )
                } else {
                    LockScreen(
                        state = state,
                        deviceSecure = vault.isDeviceSecure(),
                        onUnlock = ::authenticate,
                        onWipe = { lifecycleScope.launch { vault.wipe() } },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        vault.onAppForeground(SystemClock.elapsedRealtime())
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            // Leaving the app is a good moment for a due backup: edits are done.
            if (vault.state.value == Vault.State.Unlocked) runBackgroundWork()
            vault.onAppBackground(SystemClock.elapsedRealtime())
        }
    }

    /** Sync first, so a backup made right after includes what came from other devices. */
    private fun runBackgroundWork() {
        val sync = vault.fileSync
        val backup = vault.autoBackup
        val attachments = vault.attachments
        (application as MemoApp).appScope.launch {
            sync?.syncIfEnabled()
            // Photos of items deleted here or by sync.
            attachments?.cleanup()
            backup?.runIfDue()
        }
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
                lifecycleScope.launch {
                    vault.onAuthenticated()
                    runBackgroundWork()
                }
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
}
