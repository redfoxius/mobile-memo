package io.github.redfoxius.mobilememo

import android.app.Application
import io.github.redfoxius.mobilememo.security.Vault

class MemoApp : Application() {
    val vault: Vault by lazy { Vault(this) }
}
