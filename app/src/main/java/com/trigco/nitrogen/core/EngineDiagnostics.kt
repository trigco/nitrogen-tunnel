package com.trigco.nitrogen.core

import com.trigco.nitrogen.data.NitJson

/** One resolver pipe inside an engine session (diagnostics JSON v1). */
data class PipeDiag(
    val name: String,
    val healthy: Boolean,
    val reason: String,
    val downBps: Long,
    val queries: Long,
    val emptyResponses: Long,
    val truncatedResponses: Long,
    val errorResponses: Long,
    val maxResponseBytes: Int,
)

/** One engine session (diagnostics JSON v1). */
data class SessionDiag(
    val record: String,
    val resolvers: List<String>,
    val mtu: Int,
    val latencyMs: Long,
    val throughputBps: Long,
    val bytesUp: Long,
    val bytesDown: Long,
    val pipes: List<PipeDiag>,
    // Smart telemetry (0 in legacy): sent vs received qps,
    // retransmit count, mean downstream payload per response.
    val sentQps: Long = 0,
    val recvQps: Long = 0,
    val retransmits: Long = 0,
    val avgPayloadBytes: Long = 0,
)

/**
 * Bridge to the engine's diagnostics API (gomobile `Mobile`):
 *  - `Mobile.diagnostics()` -> JSON v1, per-session/per-pipe health,
 *    latency, throughput, MTU (empty: {"v":1,"sessions":[]})
 *  - `Mobile.logs()` -> last 500 engine log lines, oldest first
 *
 * Accessed reflectively on purpose: the symbols only exist in the
 * rebuilt AAR, and this keeps the app compiling (and degrading to
 * "no diagnostics") against an older AAR instead of breaking the
 * build. A keep rule in proguard-rules.pro protects the names.
 * All failures return empty results — diagnostics must never crash
 * the UI or the VPN service.
 */
object EngineDiagnostics {

    fun sessions(): List<SessionDiag> {
        val json = callMobileString("diagnostics") ?: return emptyList()
        return parseSessions(json)
    }

    fun engineLogs(): List<String> {
        val text = callMobileString("logs") ?: return emptyList()
        // Sanitized at read from the ring, before any UI or
        // export sees it: host/IP/UUID never leave the engine
        // log, locked or not.
        return text.lines().filter { it.isNotBlank() }
            .map { SafeError.redactIdentifiers(it) }
    }

    /** Total download rate across sessions, or null if unavailable. */
    fun totalDownBps(): Long? {
        val sessions = sessions()
        if (sessions.isEmpty()) return null
        return sessions.sumOf { it.throughputBps }
    }

    /** Aggregated counters across every engine session. */
    data class Totals(
        /** Cumulative uploaded bytes (all sessions). */
        val bytesUp: Long,
        /** Cumulative downloaded bytes (all sessions). */
        val bytesDown: Long,
        /** Current download rate reported by the engine. */
        val downBps: Long,
    )

    /**
     * Totals for the notification speed poller: the engine reports a
     * download rate directly, while the upload rate is derived by
     * the caller from [Totals.bytesUp] deltas between polls (the
     * diagnostics JSON has no up-rate field). Null when no session
     * is running / diagnostics are unavailable.
     */
    fun totals(): Totals? = totalsOf(sessions())

    /** Pure aggregation behind [totals] (host-unit-testable). */
    fun totalsOf(sessions: List<SessionDiag>): Totals? {
        if (sessions.isEmpty()) return null
        return Totals(
            bytesUp = sessions.sumOf { it.bytesUp },
            bytesDown = sessions.sumOf { it.bytesDown },
            downBps = sessions.sumOf { it.throughputBps },
        )
    }

    private fun callMobileString(method: String): String? = try {
        val mobile = Class.forName("mobile.Mobile")
        val result = mobile.getMethod(method).invoke(null)
        result as? String
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

    /** Parses diagnostics JSON v1; tolerant of missing fields. */
    fun parseSessions(json: String): List<SessionDiag> {
        val root = try {
            NitJson.parse(json)
        } catch (_: Exception) {
            return emptyList()
        } as? Map<*, *> ?: return emptyList()
        val sessions = root["sessions"] as? List<*> ?: return emptyList()
        return sessions.mapNotNull { item ->
            val obj = item as? Map<*, *> ?: return@mapNotNull null
            SessionDiag(
                record = obj.str("record"),
                resolvers = (obj["resolvers"] as? List<*>)
                    ?.mapNotNull { it as? String } ?: emptyList(),
                mtu = obj.long("mtu").toInt(),
                latencyMs = obj.long("latencyMs"),
                throughputBps = obj.long("throughputBps"),
                bytesUp = obj.long("bytesUp"),
                bytesDown = obj.long("bytesDown"),
                sentQps = obj.long("sentQps"),
                recvQps = obj.long("recvQps"),
                retransmits = obj.long("retransmits"),
                avgPayloadBytes = obj.long("avgPayloadBytes"),
                pipes = (obj["pipes"] as? List<*>)
                    ?.mapNotNull { pipeItem ->
                        val pipe = pipeItem as? Map<*, *>
                            ?: return@mapNotNull null
                        PipeDiag(
                            name = pipe.str("name"),
                            healthy = pipe["healthy"] as? Boolean ?: false,
                            reason = pipe.str("reason"),
                            downBps = pipe.long("downBps"),
                            queries = pipe.long("queries"),
                            emptyResponses = pipe.long("emptyResponses"),
                            truncatedResponses = pipe.long("truncatedResponses"),
                            errorResponses = pipe.long("errorResponses"),
                            maxResponseBytes = pipe.long("maxResponseBytes").toInt(),
                        )
                    } ?: emptyList(),
            )
        }
    }

    private fun Map<*, *>.str(key: String): String =
        (this[key] as? String).orEmpty()

    private fun Map<*, *>.long(key: String): Long =
        (this[key] as? Number)?.toLong() ?: 0L

    /** "0 B/s", "512 B/s", "120 KB/s", "3.2 MB/s" (bits or bytes as given). */
    fun formatRate(bps: Long): String = when {
        bps < 1_000 -> "$bps B/s"
        bps < 1_000_000 -> "${bps / 1_000} KB/s"
        else -> "%.1f MB/s".format(bps / 1_000_000.0)
    }
}
