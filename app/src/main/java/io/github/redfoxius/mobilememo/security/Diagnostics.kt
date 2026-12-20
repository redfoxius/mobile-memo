package io.github.redfoxius.mobilememo.security

import android.app.ActivityManager
import android.app.ApplicationExitInfo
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

    /**
     * Records why the previous run of the app ended (crash, freeze, out of memory…), and
     * the type and code location of any crash in this run, so a crash can be reported.
     * Exception messages are left out: they could quote data.
     */
    fun install(context: Context) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val am = app.getSystemService(ActivityManager::class.java)
                am.getHistoricalProcessExitReasons(app.packageName, 0, 1).firstOrNull()?.let {
                    log(app, "previous run ended: ${exitReason(it.reason)} at ${time.format(Date(it.timestamp))}, importance=${it.importance}, status=${it.status}")
                }
            }
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { log(app, "CRASH on ${thread.name}: ${describe(e)}") }
            previous?.uncaughtException(thread, e)
        }
    }

    private fun describe(e: Throwable): String = buildString {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 4) {
            if (depth > 0) append("\n    caused by ")
            append(t.javaClass.name)
            t.stackTrace.take(8).forEach { append("\n      at ").append(it.toString()) }
            t = t.cause
            depth++
        }
    }

    private fun exitReason(reason: Int) = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_ANR -> "not responding (ANR)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
        ApplicationExitInfo.REASON_EXIT_SELF -> "exited"
        ApplicationExitInfo.REASON_SIGNALED -> "killed by signal"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "stopped by the user"
        ApplicationExitInfo.REASON_USER_STOPPED -> "force-stopped"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive resource use"
        ApplicationExitInfo.REASON_OTHER -> "other"
        else -> "reason $reason"
    }

    private fun load(context: Context) {
        if (loaded) return
        loaded = true
        runCatching { file(context).readLines().takeLast(MAX_LINES).forEach { lines.addLast(it) } }
    }

    private fun file(context: Context) = File(context.noBackupFilesDir, FILE)
}
