package io.github.redfoxius.mobilememo.ui.trash

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.redfoxius.mobilememo.data.Memo
import io.github.redfoxius.mobilememo.data.MemoDao
import io.github.redfoxius.mobilememo.data.Secret
import io.github.redfoxius.mobilememo.data.SecretDao
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TrashViewModel(private val memoDao: MemoDao, private val secretDao: SecretDao) : ViewModel() {

    val memos: StateFlow<List<Memo>> = memoDao.observeTrash()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val secrets: StateFlow<List<Secret>> = secretDao.observeTrash()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // Runs once per app start (the view model lives as long as the activity).
        purgeOld()
    }

    fun restore(memo: Memo) = viewModelScope.launch {
        memoDao.update(memo.copy(deletedAt = null, updatedAt = System.currentTimeMillis()))
    }

    fun restore(secret: Secret) = viewModelScope.launch {
        secretDao.update(secret.copy(deletedAt = null, updatedAt = System.currentTimeMillis()))
    }

    fun deleteForever(memo: Memo) = viewModelScope.launch { memoDao.delete(memo) }

    fun deleteForever(secret: Secret) = viewModelScope.launch { secretDao.delete(secret) }

    fun empty() = viewModelScope.launch {
        memoDao.purgeTrash(Long.MAX_VALUE)
        secretDao.purgeTrash(Long.MAX_VALUE)
    }

    private fun purgeOld() = viewModelScope.launch {
        val cutoff = System.currentTimeMillis() - KEEP_DAYS * 24 * 60 * 60 * 1000L
        memoDao.purgeTrash(cutoff)
        secretDao.purgeTrash(cutoff)
    }

    companion object {
        const val KEEP_DAYS = 30

        fun factory(memoDao: MemoDao, secretDao: SecretDao): ViewModelProvider.Factory = viewModelFactory {
            initializer { TrashViewModel(memoDao, secretDao) }
        }
    }
}
