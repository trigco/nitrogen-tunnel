package com.trigco.nitrogen.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-app log: bounded ring buffer (last [MAX_LINES] lines) with
 * timestamps, shown on the Logs tab and copy/share-able for bug
 * reports.
 *
 * Rules: never log secrets, passwords, public keys, or any field of
 * a locked profile. Callers pass already-redacted text for locked
 * profiles (state only, no engine message).
 */
object AppLog {
    const val MAX_LINES = 800

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun add(tag: String, message: String) {
        val stamp = synchronized(timeFormat) { timeFormat.format(Date()) }
        // Hostnames/URLs never reach the Logs tab or a shared
        // bug report, whoever logged them.
        val line = "$stamp  [$tag] ${SafeError.sanitize(message)}"
        val next = _lines.value + line
        _lines.value =
            if (next.size > MAX_LINES) next.takeLast(MAX_LINES) else next
    }

    @Synchronized
    fun clear() {
        _lines.value = emptyList()
    }

    /**
     * Undo a clear: put [snapshot] back in front of any lines logged
     * since the clear, keeping the ring bound.
     */
    @Synchronized
    fun restore(snapshot: List<String>) {
        if (snapshot.isEmpty()) return
        _lines.value = (snapshot + _lines.value).takeLast(MAX_LINES)
    }

    fun dump(): String = _lines.value.joinToString("\n")
}

/** One live engine session parsed out of the status message. */
data class SessionInfo(
    val recordType: String,
    val resolver: String,
    val mtu: Int?,
)

/**
 * Parses per-session detail out of the engine status string, e.g.
 * "Connected · UDP · 3 session(s): TXT via 8.8.8.8 MTU1400,
 * NULL via 1.1.1.1 MTU512". The engine exposes no structured
 * per-pipe API (no speed / latency / health), so this is best-effort:
 * unknown formats simply yield an empty list and the raw string
 * stays available in Logs.
 */
object SessionStatus {
    private val sessionPattern = Regex(
        """([A-Za-z0-9]+)\s+via\s+(\S+?)(?:\s+MTU\s*=?\s*(\d+))?(?=,|;|\)|$)""",
    )

    fun parse(message: String): List<SessionInfo> =
        sessionPattern.findAll(message).map { match ->
            SessionInfo(
                recordType = match.groupValues[1].uppercase(),
                resolver = match.groupValues[2].trimEnd(',', ';', ')'),
                mtu = match.groupValues[3].toIntOrNull(),
            )
        }.distinctBy { it.recordType to it.resolver }.toList()
}
