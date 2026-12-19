package io.github.redfoxius.mobilememo.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.redfoxius.mobilememo.R

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun ConfirmDeleteDialog(title: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

fun relativeTime(millis: Long): String =
    DateUtils.getRelativeTimeSpanString(
        millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE,
    ).toString()

/**
 * Copies text to the clipboard. Sensitive values are flagged so that Android 13+
 * does not show them in the clipboard preview, and are wiped after
 * [SENSITIVE_CLIP_LIFETIME_MS].
 */
fun copyToClipboard(context: Context, label: String, text: String, sensitive: Boolean) {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val clip = ClipData.newPlainText(if (sensitive) SENSITIVE_CLIP_LABEL else label, text)
    if (sensitive) {
        val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ClipDescription.EXTRA_IS_SENSITIVE
        } else {
            "android.content.extra.IS_SENSITIVE"
        }
        clip.description.extras = PersistableBundle().apply { putBoolean(key, true) }
    }
    clipboard.setPrimaryClip(clip)
    ClipboardCleaner.schedule(clipboard, enabled = sensitive)
    // Android 13+ shows its own confirmation.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
    }
}

const val SENSITIVE_CLIP_LIFETIME_MS = 45_000L
private const val SENSITIVE_CLIP_LABEL = "mobile-memo-secret"

/** Wipes a copied secret from the clipboard after a short delay. */
private object ClipboardCleaner {
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null

    fun schedule(clipboard: ClipboardManager, enabled: Boolean) {
        pending?.let(handler::removeCallbacks)
        pending = null
        if (!enabled) return
        val task = Runnable {
            pending = null
            // Since Android 10 the clipboard can't be read from the background, so the
            // description may be null. Only skip clearing when we can see that the
            // user has copied something else since.
            val label = runCatching { clipboard.primaryClipDescription?.label }.getOrNull()
            if (label != null && label != SENSITIVE_CLIP_LABEL) return@Runnable
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                clipboard.clearPrimaryClip()
            } else {
                clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
        pending = task
        handler.postDelayed(task, SENSITIVE_CLIP_LIFETIME_MS)
    }
}
