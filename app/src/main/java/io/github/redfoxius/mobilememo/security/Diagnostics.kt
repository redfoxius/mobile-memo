package io.github.redfoxius.mobilememo.security

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A short log of lock and unlock events (lifecycle, prompt results, state changes),
 * shown on the lock screen so a problem can be reported without adb.
 *
 * It holds event names, states and error codes only: never note contents, secrets,
 * passwords or keys. Kept in a small file so it survives a restart.
 */
object Diagnostics {
    private const val MAX_LINES = 200
    private const val FILE = "diagnostics.log"
    private val lines = ArrayDeque<String>()
    private var loaded = false
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun log(context: Context, event: String) {
        Log.i("MemoDiag", event)
        synchronized(this) {
            load(context)
            lines.addLast("${time.format(Date())}  $event")
            while (lines.size > MAX_LINES) lines.removeFirst()
            runCatching { file(context).writeText(lines.joinToString("\n")) }
        }
    }

    /** The log with a header describing the device, for copying into a bug report. */
    fun report(context: Context): String = synchronized(this) {
        load(context)
        val info = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull()
        buildString {
            appendLine("Mobile Memo $info, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
            lines.forEach { appendLine(it) }
        }
    }

    private fun load(context: Context) {
        if (loaded) return
        loaded = true
        runCatching { file(context).readLines().takeLast(MAX_LINES).forEach { lines.addLast(it) } }
    }

    private fun file(context: Context) = File(context.noBackupFilesDir, FILE)
}
