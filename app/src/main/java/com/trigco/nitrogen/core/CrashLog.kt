package com.trigco.nitrogen.core

import android.content.Context
import java.io.File

/**
 * Persistent crash/stage log (v0.8.65).
 *
 * Md's v0.8.64 video: SSH connect killed the whole process
 * and the in-memory AppLog died with it, so Logs showed
 * nothing and the crash could not be localized. This
 * records the last connect stage plus any uncaught throw
 * to a small file; on next start it is replayed into
 * AppLog (Logs tab) so the failure names itself.
 * Never write secrets here — stage names and stack
 * class/message only.
 */
object CrashLog {
    private const val FILE = "last-crash.log"
    private const val MAX_CHARS = 6000

    @Volatile
    private var file: File? = null

    @Volatile
    private var installed = false

    /** Call from MainActivity and the VPN service. */
    fun init(context: Context) {
        try {
            file = File(context.filesDir, FILE)
        } catch (_: Throwable) {
        }
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                record(
                    "uncaught on ${thread.name}: " +
                        "${error.javaClass.name}: ${error.message}",
                )
                record(error.stackTraceToString().take(MAX_CHARS))
            } catch (_: Throwable) {
            }
            // Still let the system handle it (process death
            // is correct for a truly uncaught throw; our
            // connect threads catch Throwable themselves).
            previous?.uncaughtException(thread, error)
        }
        replay()
    }

    /** Stage marker, e.g. "ssh dial start". */
    fun stage(name: String) {
        record("stage: $name")
    }

    fun record(line: String) {
        val target = file ?: return
        try {
            synchronized(this) {
                val stamp = System.currentTimeMillis()
                target.appendText("$stamp $line\n")
                if (target.length() > MAX_CHARS * 2) {
                    val tail = target.readText()
                        .takeLast(MAX_CHARS)
                    target.writeText(tail)
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** Replay the previous run's tail into AppLog once. */
    private fun replay() {
        val target = file ?: return
        try {
            if (!target.exists() || target.length() == 0L) return
            val lines = target.readLines()
                .takeLast(12)
                .filter { it.isNotBlank() }
            if (lines.isEmpty()) return
            AppLog.add(
                "crash",
                "Previous run log (persisted):",
            )
            lines.forEach { line ->
                AppLog.add(
                    "crash",
                    line.substringAfter(' ').take(220),
                )
            }
            target.writeText("")
        } catch (_: Throwable) {
        }
    }
}
