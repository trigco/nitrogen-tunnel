package com.trigco.nitrogen.core

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.trigco.nitrogen.BuildConfig
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.data.DeviceHwid
import com.trigco.nitrogen.service.NitrogenVpnService
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure delta math behind [UsageReporter] (host-unit-testable).
 * Counters are cumulative per engine session and reset to 0 on
 * a new session, so a current value below the last observed one
 * means the counter restarted: everything current is new.
 * Never negative, never double counts a reported byte.
 */
object UsageDelta {
    fun delta(current: Long, lastObserved: Long): Long = when {
        current <= 0L -> 0L
        lastObserved <= 0L -> current
        current >= lastObserved -> current - lastObserved
        else -> current
    }
}

/**
 * Usage telemetry for the admin panel (v0.8.55): POSTs DELTA
 * up/down bytes to https://apk.nitrogen.bond/usage.json with
 * the same HMAC as ovpn-servers (`hwid.ts`), on disconnect and
 * every 5 minutes while connected. Unknown devices auto-register
 * as Free panel-side. Only hwid + counters + server/profile
 * labels + app version are sent — no name/email/location.
 *
 * No-double-count design: counters are observed every 20s and
 * the delta since the last observation is accumulated into a
 * persisted pending total; pending is only reduced by the exact
 * amount a successful POST carried. A failed POST, an app kill
 * or a counter reset therefore loses at most the unobserved
 * tail, and can never report a byte twice. Last-observed
 * counters are kept per source (DNS diagnostics vs OpenVPN TUN)
 * so switching engines never diffs across sources.
 */
object UsageReporter {
    private const val USAGE_URL =
        "https://apk.nitrogen.bond/usage.json"
    private const val PREFS = "usage_reporter"
    private const val OBSERVE_MS = 20_000L
    private const val FLUSH_MS = 5L * 60 * 1000

    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO,
    )
    private val lock = Any()
    private var loopJob: Job? = null

    @Volatile
    private var appContext: Context? = null

    /**
     * Remember the labels for the session being connected and
     * make sure the observe/flush loop is running. Called from
     * TunnelController.connect (every entry point) and from the
     * VPN service start (system-restarted service). Labels are
     * display names only — never domain/key/host.
     */
    fun onConnect(
        context: Context,
        serverLabel: String,
        profileLabel: String,
    ) {
        appContext = context.applicationContext
        if (serverLabel.isNotBlank() || profileLabel.isNotBlank()) {
            prefs(context).edit()
                .putString("server", serverLabel.take(80))
                .putString("profile", profileLabel.take(80))
                .apply()
        }
        ensureLoop()
    }

    /**
     * Snapshot counters NOW (before the engine stops and its
     * counters vanish) and flush pending. Safe to call from
     * every stop path; repeat calls within a minute with no
     * new pending bytes do not re-POST.
     */
    fun onDisconnect(context: Context) {
        appContext = context.applicationContext
        scope.launch {
            observe(context)
            flush(context, force = false)
        }
    }

    private fun ensureLoop() {
        synchronized(lock) {
            if (loopJob?.isActive == true) return
            loopJob = scope.launch { loop() }
        }
    }

    private suspend fun loop() {
        var lastFlushMs = System.currentTimeMillis()
        var wasActive = false
        while (true) {
            delay(OBSERVE_MS)
            val context = appContext ?: continue
            val active = TunnelController.isAnyActive()
            if (active) {
                wasActive = true
                observe(context)
                val now = System.currentTimeMillis()
                if (now - lastFlushMs >= FLUSH_MS) {
                    lastFlushMs = now
                    flush(context, force = true)
                }
            } else if (wasActive) {
                // Tunnel ended without a stop-path snapshot
                // (error/revoke): counters may already be gone,
                // observe() then no-ops and pending still flushes.
                wasActive = false
                observe(context)
                flush(context, force = false)
                lastFlushMs = System.currentTimeMillis()
            }
        }
    }

    /** Fold current counters into persisted pending deltas. */
    private fun observe(context: Context) {
        val (source, up, down) = currentCounters() ?: return
        synchronized(lock) {
            val prefs = prefs(context)
            val lastUp = prefs.getLong("last_${source}_up", 0L)
            val lastDown = prefs.getLong("last_${source}_down", 0L)
            val addUp = UsageDelta.delta(up, lastUp)
            val addDown = UsageDelta.delta(down, lastDown)
            prefs.edit()
                .putLong("last_${source}_up", up)
                .putLong("last_${source}_down", down)
                .putLong(
                    "pending_up",
                    prefs.getLong("pending_up", 0L) + addUp,
                )
                .putLong(
                    "pending_down",
                    prefs.getLong("pending_down", 0L) + addDown,
                )
                .commit()
        }
    }

    /**
     * (source, up, down) from whichever engine is running:
     * OpenVPN TUN counters when present, else DNS engine
     * diagnostics totals. Null when no counters exist.
     */
    private fun currentCounters(): Triple<String, Long, Long>? {
        NitrogenVpnService.xrayByteTotals()?.let { (down, up) ->
            return Triple("xray", up, down)
        }
        NitrogenVpnService.wgByteTotals()?.let { (down, up) ->
            return Triple("wireguard", up, down)
        }
        NitrogenVpnService.sshByteTotals()?.let { (down, up) ->
            return Triple("ssh", up, down)
        }
        NitrogenVpnService.ovpnByteTotals()?.let { (down, up) ->
            return Triple("ovpn", up, down)
        }
        EngineDiagnostics.totals()?.let { totals ->
            return Triple("dns", totals.bytesUp, totals.bytesDown)
        }
        return null
    }

    /**
     * POST pending deltas. [force] (5-min heartbeat) reports
     * even a zero delta so panel last-seen stays fresh; a
     * disconnect flush with zero pending is skipped if the
     * last successful report was under a minute ago.
     */
    private fun flush(context: Context, force: Boolean) {
        val hwid = DeviceHwid.current(context)
        if (hwid.isBlank()) return
        data class Snapshot(
            val up: Long, val down: Long,
            val server: String, val profile: String,
        )
        val snapshot = synchronized(lock) {
            val prefs = prefs(context)
            val pendingUp = prefs.getLong("pending_up", 0L)
            val pendingDown = prefs.getLong("pending_down", 0L)
            val lastFlush = prefs.getLong("last_flush_ms", 0L)
            if (!force && pendingUp == 0L && pendingDown == 0L &&
                System.currentTimeMillis() - lastFlush < 60_000L
            ) {
                null
            } else {
                Snapshot(
                    up = pendingUp,
                    down = pendingDown,
                    server = prefs.getString("server", "") ?: "",
                    profile = prefs.getString("profile", "") ?: "",
                )
            }
        } ?: return
        val sentUp = snapshot.up
        val sentDown = snapshot.down
        // Direct-message read acks, reactions and replies ride
        // the usage POST too, so the panel catches up even if
        // the immediate flush on dismiss/react/reply failed
        // offline. Entries clear only on HTTP 200 (below).
        val readIds = DefaultServers.pendingReadMessageIds(context)
        val reactions =
            DefaultServers.pendingMessageReactions(context)
        val replies = DefaultServers.pendingMessageReplies(context)
        val ts = System.currentTimeMillis() / 1000
        val body = JSONObject()
            .put("hwid", hwid)
            .put("ts", ts)
            .put("sig", DefaultServers.hmacHex(hwid, ts))
            .put("up", sentUp)
            .put("down", sentDown)
            .put("server", snapshot.server)
            .put("profile", snapshot.profile)
            .put("appVersion", BuildConfig.VERSION_NAME)
            .put("deviceName", deviceName(context))
            .put("model", Build.MODEL ?: "")
            .put("manufacturer", Build.MANUFACTURER ?: "")
            .put("android", Build.VERSION.RELEASE ?: "")
            .put("readMessageIds", JSONArray(readIds))
            .put(
                "messageReactions",
                JSONArray().apply {
                    reactions.forEach { (id, emoji) ->
                        put(
                            JSONObject()
                                .put("id", id)
                                .put("emoji", emoji),
                        )
                    }
                },
            )
            .put(
                "messageReplies",
                JSONArray().apply {
                    replies.forEach { r ->
                        put(
                            JSONObject()
                                .put("id", r.id)
                                .put("replyId", r.replyId)
                                .put("text", r.text)
                                .put("ts", r.ts),
                        )
                    }
                },
            )
            .toString()
        val ok = try {
            val conn = URL(USAGE_URL).openConnection()
                as HttpURLConnection
            conn.connectTimeout = 12_000
            conn.readTimeout = 20_000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("User-Agent", "NitrogenTunnel")
            conn.setRequestProperty(
                "Content-Type", "application/json",
            )
            try {
                conn.outputStream.use {
                    it.write(body.toByteArray(Charsets.UTF_8))
                }
                conn.responseCode == 200
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            false
        }
        if (!ok) return
        DefaultServers.clearMessageOutbox(
            context, readIds, reactions, replies,
        )
        synchronized(lock) {
            val prefs = prefs(context)
            prefs.edit()
                .putLong(
                    "pending_up",
                    (prefs.getLong("pending_up", 0L) - sentUp)
                        .coerceAtLeast(0L),
                )
                .putLong(
                    "pending_down",
                    (prefs.getLong("pending_down", 0L) - sentDown)
                        .coerceAtLeast(0L),
                )
                .putLong(
                    "last_flush_ms", System.currentTimeMillis(),
                )
                .commit()
        }
    }

    /** Original device name (Settings → About) with model fallback. */
    private fun deviceName(context: Context): String {
        val named = try {
            Settings.Global.getString(
                context.contentResolver,
                Settings.Global.DEVICE_NAME,
            )
        } catch (_: Exception) {
            null
        }?.trim().orEmpty()
        if (named.isNotBlank()) return named.take(60)
        val maker = (Build.MANUFACTURER ?: "").trim()
        val model = (Build.MODEL ?: "").trim()
        return listOf(maker, model)
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .take(60)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, 0)
}
