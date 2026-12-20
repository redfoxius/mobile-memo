package io.github.redfoxius.mobilememo

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Build

/** Text and/or photos shared to the app from another app's Share menu. */
data class SharedText(val title: String, val text: String, val images: List<Uri> = emptyList()) {
    companion object {
        /** Long enough for any article; stops a huge payload from freezing the editor. */
        private const val MAX_CHARS = 100_000
        private const val MAX_IMAGES = 20

        fun from(intent: Intent?, ownAuthority: String): SharedText? {
            val action = intent?.action
            if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
            val type = intent.type.orEmpty()
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().take(MAX_CHARS)
            val title = (intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: intent.getStringExtra(Intent.EXTRA_TITLE))
                .orEmpty().take(200).lineSequence().firstOrNull().orEmpty()
            val images = if (type.startsWith("image/")) streams(intent, action) else emptyList()
            // Only content:// from other apps. A file:// uri, or one of our own, could point
            // at this app's private files and copy them into a note.
            val safe = images.filter { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority != ownAuthority }
                .take(MAX_IMAGES)
            if (text.isBlank() && title.isBlank() && safe.isEmpty()) return null
            return SharedText(title.trim(), text.trim(), safe)
        }

        @Suppress("DEPRECATION")
        private fun streams(intent: Intent, action: String): List<Uri> = when {
            action == Intent.ACTION_SEND_MULTIPLE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            action == Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            else -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM))
        }
    }
}
