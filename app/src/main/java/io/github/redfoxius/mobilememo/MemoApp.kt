package io.github.redfoxius.mobilememo

import android.app.Application
import io.github.redfoxius.mobilememo.security.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class MemoApp : Application() {
    val vault: Vault by lazy { Vault(this) }

    /** For work that should finish even if the screen goes away, such as a backup. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
}
