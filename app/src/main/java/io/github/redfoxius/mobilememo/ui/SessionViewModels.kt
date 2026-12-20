package io.github.redfoxius.mobilememo.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner

/**
 * Holds the view models of one unlocked session (notes, secrets, settings…), apart from
 * the activity's own store, which also keeps AndroidX state such as the fragments that
 * BiometricPrompt uses. Locking calls [reset]: those view models, and the decrypted
 * data and database they hold, are dropped; the next session starts with new ones.
 * Survives rotation like any view model.
 */
class SessionViewModels : ViewModel(), ViewModelStoreOwner {
    private var store = ViewModelStore()

    override val viewModelStore: ViewModelStore
        get() = store

    fun reset() {
        store.clear()
        store = ViewModelStore()
    }

    override fun onCleared() = store.clear()
}
