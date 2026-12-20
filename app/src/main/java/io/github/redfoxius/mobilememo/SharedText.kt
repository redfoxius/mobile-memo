package io.github.redfoxius.mobilememo

import android.content.Intent

/** Text shared to the app from another app's Share menu. */
data class SharedText(val title: String, val text: String) {
    companion object {
        /** Long enough for any article; stops a huge payload from freezing the editor. */
        private const val MAX_CHARS = 100_000

        fun from(intent: Intent?): SharedText? {
            if (intent?.action != Intent.ACTION_SEND) return null
            if (intent.type?.startsWith("text/") != true) return null
            val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().take(MAX_CHARS)
            val title = (intent.getStringExtra(Intent.EXTRA_SUBJECT) ?: intent.getStringExtra(Intent.EXTRA_TITLE))
                .orEmpty().take(200).lineSequence().firstOrNull().orEmpty()
            if (text.isBlank() && title.isBlank()) return null
            return SharedText(title.trim(), text.trim())
        }
    }
}
