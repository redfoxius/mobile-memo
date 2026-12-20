package io.github.redfoxius.mobilememo

import android.app.Application
import io.github.redfoxius.mobilememo.security.Diagnostics
import io.github.redfoxius.mobilememo.security.Vault

class MemoApp : Application() {
    val vault: Vault by lazy { Vault(this) }

    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
    }
}
