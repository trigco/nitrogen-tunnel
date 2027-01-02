package com.trigco.nitrogen.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.trigco.nitrogen.R
import com.trigco.nitrogen.core.AppActions
import com.trigco.nitrogen.core.CrashLog
import com.trigco.nitrogen.core.AppShortcuts
import com.trigco.nitrogen.core.ConnectLog
import com.trigco.nitrogen.core.UnderlayProbe
import com.trigco.nitrogen.core.EngineDiagnostics
import com.trigco.nitrogen.core.OpenVpnAuthPrompts
import com.trigco.nitrogen.core.OpenVpnClient
import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.OpenVpnEngineManager
import com.trigco.nitrogen.core.OpenVpnErrors
import com.trigco.nitrogen.core.OpenVpnRelay
import com.trigco.nitrogen.core.Redact
import com.trigco.nitrogen.core.SshConfig
import com.trigco.nitrogen.core.SshEngine
import com.trigco.nitrogen.core.WireGuardConfig
import com.trigco.nitrogen.core.WireGuardEngine
import com.trigco.nitrogen.core.WgStage
import com.trigco.nitrogen.core.WgStageException
import com.trigco.nitrogen.core.WireGuardStages
import com.trigco.nitrogen.core.XrayConfig
import com.trigco.nitrogen.core.XrayEngine
import com.trigco.nitrogen.core.TunnelState
import com.trigco.nitrogen.core.UsageReporter
import com.trigco.nitrogen.core.TunnelStatus
import com.trigco.nitrogen.data.ProfileStore
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.ui.theme.ColorPreset
import com.trigco.nitrogen.ui.theme.ThemeMode
import com.trigco.nitrogen.ui.theme.ThemePrefs
import com.trigco.nitrogen.ui.theme.presetScheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.StateFlow
import mobile.Callback
import mobile.Mobile
import org.json.JSONArray
import org.json.JSONObject

/**
 * VPN (TUN) mode: starts the Go VayDNS tunnel (local SOCKS5 at
 * 127.0.0.1:1080), establishes the TUN interface, and forwards all
 * device traffic through the tunnel via tun2socks in the Go core.
 * Our own app is excluded from the VPN so the DNS tunnel traffic
 * itself does not loop.
 *
 * Hardened against auto-disconnect (users saw the VPN turn itself
 * off after ~1 minute): START_STICKY, foreground service with a live
 * ongoing notification, partial WakeLock + WifiLock while running,
 * survives task removal, restarts with the last saved config if the
 * system kills and recreates it, and a watchdog that restarts the
 * Go core with backoff if it errors/dies while the user has not
 * stopped the VPN. State transitions are logged under [TAG].
 *
 * The Go core probes every selected resolver x record-type
 * combination in parallel; the first session wins and the core
 * fails over internally, so the app no longer switches resolvers.
 */
class NitrogenVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null

    @Volatile
    private var running = false

    @Volatile
    private var config: VpnConfig? = null

    @Volatile
    private var sessionEstablished = false

    @Volatile
    private var userStopped = false

    // Watchdog: consecutive Go-core failures since last connect.
    @Volatile
    private var restartAttempts = 0

    /** True while the watchdog itself stops/starts the core, so the
     * resulting teardown callbacks do not schedule another restart. */
    @Volatile
    private var restartingCore = false

    private val watchdogHandler = Handler(Looper.getMainLooper())
    private var pendingRestart: Runnable? = null

    // OpenVPN session (v0.8.48): exactly one engine runs at a time
    // inside this single VpnService; generation guards callbacks
    // from a previous session after a clean switch/stop.
    @Volatile
    private var ovpnProfile: TunnelProfile? = null

    @Volatile
    private var ovpnClient: OpenVpnClient? = null

    @Volatile
    private var ovpnRelay: OpenVpnRelay? = null

    @Volatile
    private var ovpnGeneration = 0

    @Volatile
    private var ovpnDetailsLabel: String = "OpenVPN"

    // SSH session: same one-engine-at-a-time rule; generation
    // guards callbacks from a previous session.
    @Volatile
    private var sshProfile: TunnelProfile? = null

    @Volatile
    private var sshEngine: SshEngine? = null

    @Volatile
    private var sshGeneration = 0

    @Volatile
    private var sshDetailsLabel: String = "SSH"

    // Xray / WireGuard sessions: same one-engine rule.
    @Volatile
    private var xrayProfile: TunnelProfile? = null

    @Volatile
    private var xrayGeneration = 0

    @Volatile
    private var xrayDetailsLabel: String = "Xray"

    /** SSH-upstream phase engine (Xray over DNSTT-SSH). */
    @Volatile
    private var xraySshEngine: SshEngine? = null

    // Xray-over-DNS underlay watchdog: after the latch, a Go
    // core error (or SSH-upstream transport death) restarts
    // the underlay with backoff instead of leaving a zombie
    // Connected whose streams all die. Exhaustion errors out.
    @Volatile
    private var xrayUnderlayEstablished = false

    /** Watchdog arms only after real Connected (probe+TUN):
     *  a death during connect is the probe's classified
     *  failure, never a watchdog "Connected" shortcut. */
    @Volatile
    private var xrayUnderlayConnected = false

    @Volatile
    private var xrayUnderlayProfile: TunnelProfile? = null

    @Volatile
    private var xrayUnderlayJson: String? = null

    @Volatile
    private var xrayUnderlayCallback: Callback? = null

    @Volatile
    private var xrayUnderlayRestartAttempts = 0

    @Volatile
    private var xrayUnderlayStableSinceMs = 0L

    private val xrayUnderlayRestartInFlight =
        java.util.concurrent.atomic.AtomicBoolean(false)
    private var pendingXrayUnderlayRestart: Runnable? = null

    @Volatile
    private var wgProfile: TunnelProfile? = null

    @Volatile
    private var wgGeneration = 0

    @Volatile
    private var wgDetailsLabel: String = "WireGuard"

    /**
     * Terminal connect failure (v0.8.73): set synchronously by
     * engineFailed, cleared only by an explicit user connect
     * (prepareEngineSwitch / DNS start) or a real Connected.
     * While set, a START_STICKY recreate (null intent) must
     * NOT flip the UI back to CONNECTING and retry the same
     * dead profile — that was the "Connecting + error at
     * once, timer running" state. Persisted too, because the
     * recreate can land in a fresh process.
     */
    @Volatile
    private var terminalErrorMessage: String? = null

    /** SlowDNS: Go DNS core runs under SSH as transport. */
    @Volatile
    private var slowDnsActive = false

    // SlowDNS transport watchdog state: a dead dnstt core
    // under a live SSH session is restarted (debounced,
    // capped, stable-period reset) instead of leaving SSH
    // reconnecting into a dead raw port forever.
    @Volatile
    private var slowDnsProfile: TunnelProfile? = null

    @Volatile
    private var slowDnsEstablished = false

    @Volatile
    private var slowDnsLatch:
        java.util.concurrent.CountDownLatch? = null

    @Volatile
    private var slowDnsRestartAttempts = 0

    @Volatile
    private var slowDnsStableSinceMs = 0L

    private val slowDnsRestartInFlight =
        java.util.concurrent.atomic.AtomicBoolean(false)
    private var pendingSlowDnsRestart: Runnable? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private data class VpnConfig(
        val domain: String,
        val publicKey: String,
        val resolvers: List<String>,
        val transport: String,
        val recordTypes: List<String>,
        /** 0 = adaptive MTU in the engine; else fixed cap. */
        val mtu: Int = 0,
        val bufferSizeKb: Int = 0,
        val dnsWorkers: Int = 0,
        val smartTransport: Boolean = false,
        val quicTransport: Boolean = false,
        val smartRecord: String = "TXT",
        /** Locked .nit profile: hide resolver/record/transport everywhere. */
        val locked: Boolean = false,
    ) {
        /**
         * TUN interface MTU clamped to 1280..1500: IPv6 address on
         * the interface requires >=1280, else Android throws
         * "Cannot set address" for manual 512/1000/1232 caps.
         * Engine DNS cap stays at the manual value.
         */
        fun effectiveTunMtu(): Int =
            if (mtu == 0) 1500 else mtu.coerceIn(1280, 1500)

        fun toJson(): String = JSONObject().apply {
            put("domain", domain)
            put("publicKey", publicKey)
            // Primary for older cores; full list for parallel probing.
            put("resolver", resolvers.firstOrNull() ?: "8.8.8.8")
            put("resolvers", JSONArray(resolvers))
            put("transport", transport)
            put("recordTypes", JSONArray(recordTypes))
            put("mtu", mtu)
            put("bufferSizeKB", bufferSizeKb)
            put("dnsWorkers", dnsWorkers)
            put("smartTransport", smartTransport)
            put("quicTransport", quicTransport)
            put("smartRecord", smartRecord.lowercase())
            put("socksAddr", "127.0.0.1:1080")
            // 6s probe window per combination round.
            put("connectTimeoutSeconds", 6)
        }.toString()

        fun toSavedJson(): String = JSONObject().apply {
            put("domain", domain)
            put("publicKey", publicKey)
            put("resolvers", JSONArray(resolvers))
            put("transport", transport)
            put("recordTypes", JSONArray(recordTypes))
            put("mtu", mtu)
            put("bufferSizeKB", bufferSizeKb)
            put("dnsWorkers", dnsWorkers)
            put("smartTransport", smartTransport)
            put("quicTransport", quicTransport)
            put("smartRecord", smartRecord)
            put("locked", locked)
        }.toString()
    }

    @Volatile
    private var resolverLabel: String = "8.8.8.8"

    @Volatile
    private var transportLabel: String = "UDP"

    @Volatile
    private var activeRecordType: String? = null

    /** Wall-clock ms when the current session connected (0 = not connected). */
    @Volatile
    private var connectedSinceMs: Long = 0L

    /** Latest download rate label for the notification ("" = unknown). */
    @Volatile
    private var downSpeedLabel: String = ""

    /** Latest upload rate label, derived from bytesUp deltas. */
    @Volatile
    private var upSpeedLabel: String = ""

    @Volatile
    private var lastBytesUp: Long = -1L

    @Volatile
    private var lastBytesDown: Long = -1L

    @Volatile
    private var lastSpeedPollMs: Long = 0L

    private val speedPoller = object : Runnable {
        override fun run() {
            if (_status.value.state != TunnelState.CONNECTED) return
            // Fetch off the main thread; refresh notification after.
            Thread {
                if (ovpnProfile != null || sshProfile != null || xrayProfile != null || wgProfile != null) {
                    pollOvpnSpeed()
                    watchdogHandler.post { updateNotification() }
                    return@Thread
                }
                val totals = EngineDiagnostics.totals()
                if (totals == null) {
                    downSpeedLabel = ""
                    upSpeedLabel = ""
                    lastBytesUp = -1L
                } else {
                    downSpeedLabel = "↓ " +
                        EngineDiagnostics.formatRate(totals.downBps)
                    // The diagnostics JSON reports no upload rate;
                    // derive it from the cumulative bytesUp counter
                    // between polls (5 s apart). First poll after
                    // connect has no baseline yet.
                    val nowMs = System.currentTimeMillis()
                    val prevBytes = lastBytesUp
                    val prevMs = lastSpeedPollMs
                    upSpeedLabel = if (prevBytes >= 0 && nowMs > prevMs &&
                        totals.bytesUp >= prevBytes
                    ) {
                        val upBps = (totals.bytesUp - prevBytes) * 1000 /
                            (nowMs - prevMs)
                        "↑ " + EngineDiagnostics.formatRate(upBps)
                    } else {
                        ""
                    }
                    lastBytesUp = totals.bytesUp
                    lastSpeedPollMs = nowMs
                }
                watchdogHandler.post { updateNotification() }
            }.start()
            // Throttled: one notification refresh per 5 s at most.
            watchdogHandler.postDelayed(this, 5_000)
        }
    }

    /** Live OpenVPN down/up rates from TUN (or relay) counters. */
    private fun pollOvpnSpeed() {
        val totals = when {
            sshProfile != null -> sshByteTotals()
            xrayProfile != null -> XrayEngine.byteTotals()
            wgProfile != null -> WireGuardEngine.byteTotals()
            else -> ovpnByteTotals()
        }
        if (totals == null) {
            downSpeedLabel = ""
            upSpeedLabel = ""
            lastBytesDown = -1L
            lastBytesUp = -1L
            return
        }
        val (down, up) = totals
        val nowMs = System.currentTimeMillis()
        val prevDown = lastBytesDown
        val prevUp = lastBytesUp
        val prevMs = lastSpeedPollMs
        if (prevDown >= 0 && prevUp >= 0 && nowMs > prevMs &&
            down >= prevDown && up >= prevUp
        ) {
            downSpeedLabel = "↓ " + EngineDiagnostics.formatRate(
                (down - prevDown) * 1000 / (nowMs - prevMs),
            )
            upSpeedLabel = "↑ " + EngineDiagnostics.formatRate(
                (up - prevUp) * 1000 / (nowMs - prevMs),
            )
        }
        lastBytesDown = down
        lastBytesUp = up
        lastSpeedPollMs = nowMs
    }

    /** Last state the tile/shortcuts were refreshed for. */
    @Volatile
    private var lastSurfaceState: TunnelState? = null

    /**
     * Keep the Quick Settings tile + dynamic launcher shortcuts in
     * sync on tunnel state transitions (not on every 5 s speed
     * refresh — AppShortcuts also signature-caches its publishes).
     */
    private fun refreshSurfaces() {
        val state = _status.value.state
        if (state == lastSurfaceState) return
        lastSurfaceState = state
        NitrogenTileService.requestRefresh(this)
        AppShortcuts.refreshAsync(this)
    }

    private val callback = object : Callback {
        override fun onState(state: String, message: String, recordType: String) {
            if (config?.locked == true) {
                Log.i(TAG, "state=$state (locked profile, details hidden)")
            } else {
                Log.i(TAG, "state=$state type=$recordType msg=$message")
            }
            if (restartingCore &&
                state != Mobile.StateConnected &&
                state != Mobile.StateConnecting
            ) {
                return
            }
            val type = recordType.uppercase().ifEmpty { null }
            if (type != null) activeRecordType = type
            when (state) {
                Mobile.StateConnecting -> _status.value = TunnelStatus(
                    TunnelState.CONNECTING,
                    activeRecordType = type,
                    message = message,
                )
                Mobile.StateConnected -> {
                    // Only the Go core's session-established callback
                    // may produce CONNECTED — never simulated here.
                    // Its message names the winning record+resolver.
                    if (connectedSinceMs == 0L) {
                        connectedSinceMs = System.currentTimeMillis()
                        lastBytesUp = -1L
                        lastSpeedPollMs = 0L
                        // Speeds are generic counters, shown even for
                        // locked profiles; record/resolver stay hidden.
                        watchdogHandler.removeCallbacks(speedPoller)
                        watchdogHandler.post(speedPoller)
                    }
                    sessionEstablished = true
                    restartAttempts = 0
                    ConnectLog.mark(
                        "dns", "first-packet",
                        "record=" + (type?.lowercase() ?: "dns"),
                    )
                    ConnectLog.connected("dns")
                    _status.value = TunnelStatus(
                        TunnelState.CONNECTED,
                        activeRecordType = type,
                        message = message.ifBlank {
                            "Connected via ${type ?: "DNS"} · " +
                                "$transportLabel · resolver $resolverLabel"
                        },
                    )
                }
                Mobile.StateError -> {
                    sessionEstablished = false
                    ConnectLog.mark(
                        "dns", "engine-error",
                        "restartAttempt=$restartAttempts",
                    )
                    if (!userStopped && running) {
                        // Watchdog: keep the TUN up and restart the
                        // core instead of leaving a dead VPN.
                        scheduleCoreRestart(message)
                    } else {
                        _status.value = TunnelStatus(
                            TunnelState.ERROR,
                            message = message,
                        )
                    }
                }
                else -> {
                    // Disconnected callback not caused by the user:
                    // treat like a core death and restart.
                    if (!userStopped && running) {
                        sessionEstablished = false
                        scheduleCoreRestart(message)
                    } else if (_status.value.state != TunnelState.ERROR) {
                        _status.value = TunnelStatus(message = message)
                    }
                }
            }
            updateNotification()
            refreshSurfaces()
        }
    }

    /**
     * Watchdog restart with backoff (3s, 6s, 12s, ... capped 60s).
     * The TUN interface and tun2socks stay up; only the Go tunnel
     * core is restarted, so apps see a brief stall, not a VPN drop.
     * Gives up after [MAX_RESTART_ATTEMPTS] and surfaces the error.
     */
    private fun scheduleCoreRestart(reason: String) {
        if (terminalErrorMessage != null) return
        val cfg = config ?: return
        if (pendingRestart != null) return
        restartAttempts += 1
        if (restartAttempts > MAX_RESTART_ATTEMPTS) {
            Log.e(TAG, "watchdog giving up after $MAX_RESTART_ATTEMPTS restarts: $reason")
            _status.value = TunnelStatus(
                TunnelState.ERROR,
                message = "Tunnel keeps failing: $reason",
            )
            updateNotification()
            return
        }
        val delayMs = minOf(3_000L shl (restartAttempts - 1), 60_000L)
        Log.w(
            TAG,
            "watchdog restart #$restartAttempts in ${delayMs}ms: $reason",
        )
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            activeRecordType = activeRecordType,
            message = "Connection lost, reconnecting " +
                "(attempt $restartAttempts)…",
        )
        updateNotification()
        val restart = Runnable {
            pendingRestart = null
            if (userStopped || !running) return@Runnable
            restartingCore = true
            try {
                try { Mobile.stop() } catch (_: Exception) {}
                Mobile.start(cfg.toJson(), callback)
                Log.i(TAG, "watchdog restarted Go core")
            } catch (e: Exception) {
                Log.e(TAG, "watchdog restart failed", e)
                restartingCore = false
                scheduleCoreRestart(e.message ?: "restart failed")
                return@Runnable
            }
            restartingCore = false
        }
        pendingRestart = restart
        watchdogHandler.postDelayed(restart, delayMs)
    }

    private fun cancelWatchdog() {
        pendingRestart?.let { watchdogHandler.removeCallbacks(it) }
        pendingRestart = null
        pendingSlowDnsRestart?.let {
            watchdogHandler.removeCallbacks(it)
        }
        pendingSlowDnsRestart = null
    }

    /**
     * Partial WakeLock + WifiLock so Doze / Wi-Fi power saving cannot
     * starve the tunnel ~1 minute after connect. Held only while
     * the VPN is running; released in [stopTunnel].
     */
    private fun acquireLocks() {
        try {
            if (wakeLock?.isHeld != true) {
                val power = getSystemService(Context.POWER_SERVICE)
                    as PowerManager
                wakeLock = power.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "NitrogenTunnel::VpnWakeLock",
                ).apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "wake lock failed", e)
        }
        try {
            if (wifiLock?.isHeld != true) {
                val wifi = applicationContext
                    .getSystemService(Context.WIFI_SERVICE) as WifiManager
                // Battery/heat: WIFI_MODE_FULL keeps Wi-Fi awake without
                // forcing the radio into low-latency/high-perf mode for
                // the whole session (major heat contributor).
                @Suppress("DEPRECATION")
                val mode = WifiManager.WIFI_MODE_FULL
                wifiLock = wifi.createWifiLock(mode, "NitrogenTunnel::VpnWifiLock")
                    .apply {
                        setReferenceCounted(false)
                        acquire()
                    }
            }
        } catch (e: Exception) {
            Log.w(TAG, "wifi lock failed", e)
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
        wakeLock = null
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {}
        wifiLock = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTunnel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        // Usage loop must run even when the system recreated
        // the service without TunnelController; blank labels
        // keep the stored server/profile names.
        UsageReporter.onConnect(applicationContext, "", "")

        val requestedType =
            intent?.getStringExtra(EXTRA_PROFILE_TYPE)
        if (requestedType in setOf("openvpn", "ssh", "xray", "wireguard")) {
            val json = intent?.getStringExtra(EXTRA_OVPN_PROFILE)
            val profile = json?.let {
                ProfileStore(applicationContext).decodeProfileJson(it)
            }
            val matches = when (requestedType) {
                "ssh" -> profile?.isSsh == true
                "xray" -> profile?.isXray == true
                "wireguard" -> profile?.isWireGuard == true
                else -> profile?.isOpenVpn == true
            }
            if (profile == null || !matches) {
                _status.value = TunnelStatus(
                    TunnelState.ERROR,
                    message = "Profile could not be read.",
                )
                stopSelf()
                return START_NOT_STICKY
            }
            when (requestedType) {
                "ssh" -> startSsh(profile)
                "xray" -> startXray(profile)
                "wireguard" -> startWireGuard(profile)
                else -> startOpenVpn(profile)
            }
            return START_STICKY
        }
        if (intent == null &&
            lastSavedType() in setOf("openvpn", "ssh", "xray", "wireguard")
        ) {
            // Terminal-failure guard (v0.8.73): the last
            // explicit connect already failed with a named
            // stage error. A sticky recreate is not a user
            // retry — restore the single final ERROR and stop,
            // never CONNECTING again for the failed generation.
            val terminal = terminalErrorMessage
                ?: getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getString(KEY_TERMINAL_ERROR_MSG, null)
            if (terminal != null) {
                terminalErrorMessage = terminal
                _status.value = TunnelStatus(
                    TunnelState.ERROR,
                    message = terminal,
                )
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            // Crash-loop guard (v0.8.64 video: process died
            // on SSH connect, START_STICKY recreated the
            // service, same connect crashed again on the
            // splash, twice). Auto-reconnect at most twice
            // in 5 minutes; then stop with an error state.
            if (!autoRestartAllowed()) {
                CrashLog.init(applicationContext)
                CrashLog.record("auto-restart guard tripped")
                _status.value = TunnelStatus(
                    TunnelState.ERROR,
                    message = "Connection kept crashing; " +
                        "auto-reconnect stopped. Tap Connect " +
                        "to try again.",
                )
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            // System recreated the service: reload the active
            // profile from the store (credentials never sit in
            // service prefs) and reconnect if it is still OpenVPN.
            startForegroundWithNotification()
            acquireLocks()
            _status.value = TunnelStatus(
                TunnelState.CONNECTING,
                message = "Reconnecting…",
            )
            Thread {
                val profile = try {
                    runBlocking {
                        ProfileStore(applicationContext).loadLibrary()
                            .active
                    }
                } catch (_: Exception) {
                    null
                }
                watchdogHandler.post {
                    if (profile != null && profile.isXray &&
                        profile.isConfigured
                    ) {
                        startXray(profile)
                    } else if (profile != null && profile.isWireGuard &&
                        profile.isConfigured
                    ) {
                        startWireGuard(profile)
                    } else if (profile != null && profile.isSsh &&
                        profile.isConfigured
                    ) {
                        startSsh(profile)
                    } else if (profile != null &&
                        profile.isOpenVpn && profile.isConfigured
                    ) {
                        startOpenVpn(profile)
                    } else {
                        stopTunnel()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }.start()
            return START_STICKY
        }

        val cfg = configFromIntent(intent) ?: lastSavedConfig()
        if (cfg == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        stopOpenVpnSession()
        stopSshSession()
        stopXraySession()
        stopWireGuardSession()
        config = cfg
        clearTerminalError()
        saveConfig(cfg.toSavedJson())
        userStopped = false
        sessionEstablished = false
        restartAttempts = 0
        cancelWatchdog()
        if (cfg.locked) {
            Log.i(TAG, "start: locked profile (details hidden)")
        } else {
            Log.i(
                TAG,
                "start: resolvers=${cfg.resolvers} types=${cfg.recordTypes} " +
                    "transport=${cfg.transport} mtu=${cfg.mtu}",
            )
        }

        if (running && Mobile.isRunning()) {
            startForegroundWithNotification()
            acquireLocks()
            return START_STICKY
        }

        startForegroundWithNotification()
        acquireLocks()
        try {
            resolverLabel = cfg.resolvers.firstOrNull() ?: "8.8.8.8"
            transportLabel = cfg.transport.uppercase()
            _status.value = TunnelStatus(
                TunnelState.CONNECTING,
                message = if (cfg.locked) {
                    "Connecting locked profile…"
                } else {
                    "Probing ${cfg.resolvers.size} resolver(s) x " +
                        "${cfg.recordTypes.size} record type(s) ($transportLabel)…"
                },
            )
            updateNotification()
            running = true
            val routeStartMs = System.currentTimeMillis()
            ConnectLog.mark(
                "dns", "resolve",
                "resolvers=${cfg.resolvers.size} " +
                    "records=${cfg.recordTypes.size} " +
                    "transport=${cfg.transport.lowercase()}",
            )
            Mobile.start(cfg.toJson(), callback)

            val builder = Builder()
                .setSession("Nitrogen Tunnel")
                .addAddress("10.10.10.2", 32)
                .addRoute("0.0.0.0", 0)
                // IPv6: without an address+route, AAAA answers make apps
                // stall on IPv6 timeouts before falling back to IPv4,
                // which is why webpages felt slow.
                .addAddress("fd00:10:10:10::2", 128)
                .addRoute("::", 0)
                .addDnsServer("8.8.8.8")
                .addDnsServer("2001:4860:4860::8888")
                .setMtu(cfg.effectiveTunMtu())
                .setBlocking(false)
            try {
                builder.addDisallowedApplication(packageName)
            } catch (_: PackageManager.NameNotFoundException) {
            }
            tun = builder.establish()
                ?: throw IllegalStateException("VPN permission not granted")
            ConnectLog.routeDns(
                tag = "dns",
                routes = 2,
                defaultRoute = true,
                defaultRouteV6 = true,
                endpointBypass = 1,
                mtu = cfg.effectiveTunMtu(),
                dnsServers = listOf(
                    "8.8.8.8", "2001:4860:4860::8888",
                ),
                dnsSource = "public",
                locked = cfg.locked,
                userConfiguredDns = false,
                durationMs = System.currentTimeMillis() -
                    routeStartMs,
            )
            Mobile.startTun(tun!!.detachFd().toLong())
            tun = null
        } catch (e: Exception) {
            running = false
            ConnectLog.failed(
                "dns", "tun", e.javaClass.simpleName,
            )
            _status.value = TunnelStatus(
                TunnelState.ERROR,
                message = e.message ?: "VPN start failed",
            )
            stopTunnel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_STICKY
    }

    private fun stopOpenVpnSession() {
        ovpnGeneration += 1
        // Wake a core thread parked on the sign-in sheet.
        OpenVpnAuthPrompts.cancelPending()
        try { ovpnClient?.stopClient() } catch (_: Exception) {}
        try { ovpnRelay?.stop() } catch (_: Exception) {}
        ovpnClient = null
        ovpnRelay = null
        ovpnProfile = null
        activeOvpnClient = null
        activeOvpnRelay = null
    }

    private fun startOpenVpn(profile: TunnelProfile) {
        clearTerminalError()
        // Clean switch: proven DNS core stops, watchdog cancelled.
        stopSshSession()
        stopXraySession()
        stopWireGuardSession()
        cancelWatchdog()
        try { Mobile.stopTun() } catch (_: Exception) {}
        try { Mobile.stop() } catch (_: Exception) {}
        tun?.close()
        tun = null
        stopOpenVpnSession()
        config = null
        ovpnProfile = profile
        userStopped = false
        sessionEstablished = false
        restartAttempts = 0
        connectedSinceMs = 0L
        downSpeedLabel = ""
        upSpeedLabel = ""
        lastBytesDown = -1L
        lastBytesUp = -1L
        lastSpeedPollMs = 0L
        ovpnDetailsLabel = if (profile.locked) {
            "Locked profile · details hidden"
        } else {
            val mode = when (profile.ovpnMode) {
                OvpnMode.DIRECT -> "Direct"
                OvpnMode.HTTP_PROXY -> "HTTP proxy"
                OvpnMode.SOCKS5 -> "SOCKS5"
                OvpnMode.SSL_SNI -> "SSL/SNI"
            }
            try {
                val parsed = OpenVpnConfig.parse(
                    profile.ovpnConfig, profile.ovpnMode,
                )
                val primary = parsed.primary
                if (primary == null) {
                    "OpenVPN · $mode"
                } else {
                    "OpenVPN · $mode · ${primary.host}:" +
                        "${primary.port} " +
                        parsed.proto.uppercase()
                }
            } catch (_: Exception) {
                "OpenVPN · $mode"
            }
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_TYPE, "openvpn")
            .apply()
        startForegroundWithNotification()
        acquireLocks()
        running = true
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = if (profile.locked) {
                "Connecting locked profile…"
            } else {
                "Connecting OpenVPN…"
            },
        )
        updateNotification()
        refreshSurfaces()
        val generation = ovpnGeneration
        Thread({
            try {
                // Engine must be present + SHA-verified + loaded
                // before the SWIG client class is touched.
                runBlocking {
                    OpenVpnEngineManager.ensureLoaded(
                        applicationContext,
                    ) { fraction ->
                        if (generation == ovpnGeneration) {
                            _status.value = TunnelStatus(
                                TunnelState.CONNECTING,
                                message = "Downloading OpenVPN " +
                                    "engine… " +
                                    "${(fraction * 100).toInt()}%",
                            )
                            watchdogHandler.post {
                                updateNotification()
                            }
                        }
                    }
                }
                if (generation != ovpnGeneration || userStopped) {
                    return@Thread
                }
                val parsed = OpenVpnConfig.parse(
                    profile.ovpnConfig, profile.ovpnMode,
                )
                val relay = if (profile.ovpnMode == OvpnMode.DIRECT) {
                    null
                } else {
                    OpenVpnRelay(
                        this,
                        profile,
                        parsed.relayRemotes.firstOrNull()
                            ?: parsed.primary!!,
                        remotes = parsed.relayRemotes
                            .ifEmpty { listOf(parsed.primary!!) },
                        remoteRandom = parsed.remoteRandom,
                    )
                }
                ovpnRelay = relay
                activeOvpnRelay = relay
                val relayPort = relay?.start()
                ConnectLog.mark(
                    "openvpn", "engine-start",
                    "mode=" + profile.ovpnMode.name.lowercase() +
                        " remotes=${parsed.remotes.size}" +
                        " relay=" +
                        (if (relayPort != null) "yes" else "no"),
                )
                val client = OpenVpnClient(
                    this,
                    profile,
                    onStoreProfile = { stored ->
                        persistOvpnAuthChoice(profile, stored)
                    },
                ) { status ->
                    handleOvpnStatus(generation, status)
                }
                ovpnClient = client
                activeOvpnClient = client
                client.run(relayPort)
            } catch (e: Exception) {
                ConnectLog.failed(
                    "openvpn", "engine-start",
                    e.javaClass.simpleName,
                )
                if (generation == ovpnGeneration && !userStopped) {
                    // Locked: class/stage only — the raw
                    // message can carry the hidden host/path.
                    val safe = Redact.safeError(
                        profile, e, "openvpn start",
                    )
                    Log.e(TAG, "OpenVPN start failed: $safe")
                    // Named stage even for locked profiles
                    // (parse/relay/engine start failures were
                    // the bare generic line, no sheet).
                    val info = OpenVpnErrors.classify(
                        e.message, e.javaClass.simpleName,
                    )
                    _status.value = TunnelStatus(
                        TunnelState.ERROR,
                        message = if (profile.locked) {
                            info.statusLine
                        } else {
                            e.message ?: info.statusLine
                        },
                        ovpnError = info,
                    )
                }
            } finally {
                try { ovpnRelay?.stop() } catch (_: Exception) {}
                if (generation == ovpnGeneration) {
                    watchdogHandler.post {
                        if (generation == ovpnGeneration &&
                            _status.value.state != TunnelState.CONNECTED
                        ) {
                            // Preserve the WHOLE error status:
                            // rebuilding it from message only
                            // dropped ovpnError, so the named
                            // stage sheet never showed.
                            val errorStatus = _status.value
                                .takeIf {
                                    it.state ==
                                        TunnelState.ERROR
                                }
                            stopTunnel()
                            if (errorStatus != null) {
                                _status.value = errorStatus
                            }
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                }
            }
        }, "ovpn-core").apply { isDaemon = true }.start()
    }


    /**
     * Write back a connect-prompt save choice (slice C): only
     * the auth fields merge into the matching stored profile —
     * save-encrypted keeps them (ProfileStore encrypts at rest),
     * session-only clears stored password/passphrase. Identity
     * must still match, so a profile edited/replaced mid-connect
     * never receives another profile's credentials. The OTP
     * response is never part of [stored]. Runs on the core thread.
     */
    private fun persistOvpnAuthChoice(
        connecting: TunnelProfile,
        stored: TunnelProfile,
    ) {
        if (connecting.locked) return
        try {
            runBlocking {
                val store = ProfileStore(applicationContext)
                val library = store.loadLibrary()
                fun identityMatches(entry: TunnelProfile): Boolean =
                    entry.isOpenVpn && !entry.locked &&
                        entry.ovpnConfig == connecting.ovpnConfig
                val entry = library.profiles.firstOrNull {
                    connecting.id.isNotBlank() &&
                        it.id == connecting.id &&
                        identityMatches(it)
                } ?: library.active?.takeIf { identityMatches(it) }
                    ?: library.profiles
                        .filter { identityMatches(it) }
                        .singleOrNull()
                if (entry != null) {
                    store.saveLibrary(
                        library.update(
                            entry.id,
                            entry.copy(
                                ovpnUsername = stored.ovpnUsername,
                                ovpnPassword = stored.ovpnPassword,
                                ovpnKeyPassphrase =
                                    stored.ovpnKeyPassphrase,
                                ovpnSaveCredentials =
                                    stored.ovpnSaveCredentials,
                            ),
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            // Non-fatal: the session copy still connects; the
            // user is simply asked again next time.
            Log.w(TAG, "auth choice persist failed: " +
                e.javaClass.simpleName)
        }
    }

    private fun stopSshSession() {
        sshGeneration += 1
        // Wake a thread parked on the SlowDNS transport latch
        // now, not at its 90 s timeout.
        slowDnsLatch?.countDown()
        slowDnsEstablished = false
        slowDnsRestartAttempts = 0
        slowDnsStableSinceMs = 0L
        pendingSlowDnsRestart?.let {
            watchdogHandler.removeCallbacks(it)
        }
        pendingSlowDnsRestart = null
        try { sshEngine?.stop() } catch (_: Exception) {}
        sshEngine = null
        sshProfile = null
        activeSshEngine = null
    }

    /**
     * SSH session: engine auth first (real connect, no fake
     * CONNECTED), then the same TUN + Go tun2socks path the
     * DNS engine uses — tun2socks forwards to the SSH SOCKS
     * at 127.0.0.1:1080. SlowDNS first brings the proven Go
     * DNS core up as transport (SOCKS 1081) and SSH rides it;
     * the DNS core itself is untouched.
     */
    private fun startSsh(profile: TunnelProfile) {
        clearTerminalError()
        cancelWatchdog()
        try { Mobile.stopTun() } catch (_: Exception) {}
        try { Mobile.stop() } catch (_: Exception) {}
        slowDnsActive = false
        slowDnsProfile = null
        tun?.close()
        tun = null
        stopOpenVpnSession()
        stopSshSession()
        stopXraySession()
        stopWireGuardSession()
        config = null
        sshProfile = profile
        userStopped = false
        sessionEstablished = false
        restartAttempts = 0
        connectedSinceMs = 0L
        downSpeedLabel = ""
        upSpeedLabel = ""
        lastBytesDown = -1L
        lastBytesUp = -1L
        lastSpeedPollMs = 0L
        sshDetailsLabel = if (profile.locked) {
            "Locked profile · details hidden"
        } else {
            "SSH · ${SshConfig.modeLabel(profile.sshMode)} · " +
                "${profile.sshHost.trim()}:${profile.sshPort}"
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_TYPE, "ssh")
            .apply()
        startForegroundWithNotification()
        acquireLocks()
        running = true
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = if (profile.locked) {
                "Connecting locked profile…"
            } else {
                "Connecting SSH…"
            },
        )
        updateNotification()
        refreshSurfaces()
        val generation = sshGeneration
        Thread({
            try {
                val transportPort =
                    if (profile.sshMode == SshMode.SLOWDNS) {
                        startSlowDnsTransport(profile, generation)
                    } else {
                        0
                    }
                if (generation != sshGeneration || userStopped) {
                    return@Thread
                }
                val engine = SshEngine(
                    profile = profile,
                    protect = { socket -> protect(socket) },
                    transportPort = transportPort,
                    onStatus = { status ->
                        handleSshStatus(generation, status)
                    },
                    onHostKeyPin = { fingerprint, key ->
                        persistSshHostKeyPin(
                            profile, fingerprint, key,
                        )
                    },
                    onTransportDead = {
                        scheduleSlowDnsRestart(
                            generation,
                            "SSH reconnect failed over SlowDNS",
                        )
                    },
                )
                sshEngine = engine
                activeSshEngine = engine
                if (generation != sshGeneration || userStopped) {
                    // Stop/switch raced engine creation: never
                    // start a session nobody owns.
                    engine.stop()
                    if (sshEngine === engine) sshEngine = null
                    if (activeSshEngine === engine) {
                        activeSshEngine = null
                    }
                    return@Thread
                }
                CrashLog.init(applicationContext)
                CrashLog.stage("ssh dial start")
                // Mode-aware pre-resolve ONLY (SshConfig.
                // preResolveHosts): SlowDNS resolves nothing,
                // proxy modes only the proxy, direct/SSL/WS
                // only the TCP target. engine.preResolve()
                // resolves host+proxy for every mode and
                // leaks the hidden endpoint to the system
                // resolver, so it is deliberately not called.
                val resolveStartMs = System.currentTimeMillis()
                var resolvedCount = 0
                for (host in SshConfig.preResolveHosts(profile)) {
                    try {
                        resolvedCount += java.net.InetAddress
                            .getAllByName(host).size
                    } catch (_: Exception) {
                    }
                }
                ConnectLog.mark(
                    "ssh", "resolve",
                    "candidates=$resolvedCount resolveMs=" +
                        (System.currentTimeMillis() -
                            resolveStartMs),
                )
                val authStartMs = System.currentTimeMillis()
                engine.start()
                ConnectLog.mark(
                    "ssh", "auth-probe",
                    "authProbeMs=" +
                        (System.currentTimeMillis() -
                            authStartMs),
                )
                CrashLog.stage("ssh engine up, establishing TUN")
                if (generation != sshGeneration || userStopped) {
                    engine.stop()
                    return@Thread
                }
                // SSH is really up; now capture device traffic.
                val builder = Builder()
                    .setSession("Nitrogen Tunnel")
                    .addAddress("10.10.10.2", 32)
                    .addRoute("0.0.0.0", 0)
                    .addAddress("fd00:10:10:10::2", 128)
                    .addRoute("::", 0)
                    .addDnsServer("8.8.8.8")
                    .addDnsServer("2001:4860:4860::8888")
                    .setMtu(1500)
                    .setBlocking(false)
                try {
                    builder.addDisallowedApplication(packageName)
                } catch (_: PackageManager.NameNotFoundException) {
                }
                val established = builder.establish()
                    ?: throw IllegalStateException(
                        "VPN permission not granted",
                    )
                if (generation != sshGeneration || userStopped) {
                    // Stopped while establishing: no zombie TUN.
                    try { established.close() } catch (_: Exception) {}
                    engine.stop()
                    return@Thread
                }
                tun = established
                ConnectLog.routeDns(
                    tag = "ssh",
                    routes = 2,
                    defaultRoute = true,
                    defaultRouteV6 = true,
                    endpointBypass = 1,
                    mtu = 1500,
                    dnsServers = listOf(
                        "8.8.8.8", "2001:4860:4860::8888",
                    ),
                    dnsSource = "public",
                    locked = profile.locked,
                    userConfiguredDns = false,
                    durationMs = 0,
                )
                Mobile.startTun(established.detachFd().toLong())
                if (generation != sshGeneration || userStopped) {
                    try { Mobile.stopTun() } catch (_: Exception) {}
                    engine.stop()
                    return@Thread
                }
                CrashLog.stage("ssh TUN up")
                ConnectLog.connected("ssh")
                clearAutoRestartGuard()
                sessionEstablished = true
                if (connectedSinceMs == 0L) {
                    connectedSinceMs =
                        engine.connectedSinceMs.takeIf { it > 0 }
                            ?: System.currentTimeMillis()
                    watchdogHandler.removeCallbacks(speedPoller)
                    watchdogHandler.post(speedPoller)
                }
                watchdogHandler.post {
                    updateNotification()
                    refreshSurfaces()
                }
            } catch (e: Throwable) {
                // Error too: an SSH failure must show as an
                // error state, never kill the process
                // (v0.8.64 video: crash to launcher, no log).
                val safe = Redact.safeError(
                    profile, e, "ssh start",
                )
                ConnectLog.failed(
                    "ssh", "connect", e.javaClass.simpleName,
                )
                CrashLog.record("ssh start failed: $safe")
                if (generation == sshGeneration && !userStopped) {
                    // No throwable: logcat must not carry the
                    // raw (possibly locked) endpoint message.
                    Log.e(TAG, "SSH start failed: $safe")
                    _status.value = TunnelStatus(
                        TunnelState.ERROR,
                        message = safe,
                    )
                    watchdogHandler.post {
                        val message = _status.value.message
                        stopTunnel()
                        _status.value = TunnelStatus(
                            TunnelState.ERROR, message = message,
                        )
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }, "ssh-core").apply { isDaemon = true }.start()
    }

    /**
     * Provider SlowDNS (dnstt): Go core in dnsttCompat mode,
     * raw TCP forwarder on 1081 (1080 stays the SSH SOCKS
     * tun2socks uses). The provider upstream is a fixed SSH
     * daemon, so no SOCKS handshake: SSH dials the raw port
     * and its banner comes back through TXT queries.
     */
    private fun stopXraySession() {
        xrayGeneration += 1
        pendingXrayUnderlayRestart?.let {
            watchdogHandler.removeCallbacks(it)
        }
        pendingXrayUnderlayRestart = null
        xrayUnderlayEstablished = false
        xrayUnderlayConnected = false
        xrayUnderlayProfile = null
        xrayUnderlayJson = null
        xrayUnderlayCallback = null
        xrayUnderlayRestartAttempts = 0
        xrayUnderlayRestartInFlight.set(false)
        try { XrayEngine.stop() } catch (_: Exception) {}
        try { xraySshEngine?.stop() } catch (_: Exception) {}
        xraySshEngine = null
        xrayProfile = null
    }

    /**
     * Underlay died after connect: restart the Go DNS core
     * (and the SSH-upstream phase when present) with backoff.
     * Existing streams die; new dials ride the fresh core via
     * the same local ports, so no TUN rebuild is needed.
     */
    private fun scheduleXrayUnderlayRestart(
        generation: Int,
        reason: String,
    ) {
        if (userStopped || generation != xrayGeneration ||
            !xrayUnderlayEstablished ||
            !xrayUnderlayConnected
        ) {
            return
        }
        val profile = xrayUnderlayProfile ?: return
        val json = xrayUnderlayJson ?: return
        val callback = xrayUnderlayCallback ?: return
        if (!xrayUnderlayRestartInFlight.compareAndSet(
                false, true,
            )
        ) {
            return
        }
        if (xrayUnderlayStableSinceMs > 0 &&
            System.currentTimeMillis() -
            xrayUnderlayStableSinceMs >= 60_000L
        ) {
            xrayUnderlayRestartAttempts = 0
        }
        xrayUnderlayRestartAttempts += 1
        ConnectLog.mark(
            "xray", "underlay-watchdog",
            "mode=" + profile.xrayDnsEngineNorm + "-" +
                (if (profile.xrayDnsEngineNorm == "dnstt") {
                    profile.xrayDnsUpstreamNorm
                } else {
                    "socks5"
                }) +
                " restartAttempt=" +
                xrayUnderlayRestartAttempts +
                " reason=" + reason,
        )
        if (xrayUnderlayRestartAttempts >
            MAX_SLOWDNS_RESTARTS
        ) {
            xrayUnderlayRestartInFlight.set(false)
            watchdogHandler.post {
                if (generation == xrayGeneration &&
                    !userStopped
                ) {
                    val message = "SlowDNS upstream keeps " +
                        "failing. Reconnect to retry."
                    markTerminalError(message)
                    stopTunnel()
                    _status.value = TunnelStatus(
                        TunnelState.ERROR, message = message,
                    )
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    refreshSurfaces()
                    stopSelf()
                }
            }
            return
        }
        val delayMs = SshEngine.backoffMs(
            xrayUnderlayRestartAttempts,
        )
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = if (profile.locked) {
                "Connecting locked profile…"
            } else {
                "DNS underlay lost, restarting " +
                    "(attempt " +
                    "$xrayUnderlayRestartAttempts)…"
            },
        )
        watchdogHandler.post { updateNotification() }
        val restart = Runnable {
            pendingXrayUnderlayRestart = null
            Thread({
                var rescheduled = false
                try {
                    if (generation != xrayGeneration ||
                        userStopped ||
                        !xrayUnderlayEstablished
                    ) {
                        return@Thread
                    }
                    try { Mobile.stop() } catch (_: Exception) {}
                    try {
                        xraySshEngine?.stop()
                    } catch (_: Exception) {}
                    xraySshEngine = null
                    Mobile.start(json, callback)
                    // Give the core a bounded window to come
                    // back before re-running the SSH phase;
                    // the phase peek/auth is the real check.
                    val deadline = System.currentTimeMillis() +
                        90_000L
                    var up = false
                    while (System.currentTimeMillis() <
                        deadline
                    ) {
                        if (generation != xrayGeneration ||
                            userStopped
                        ) {
                            return@Thread
                        }
                        if (UnderlayProbe.peek(
                                SLOWDNS_TRANSPORT_PORT,
                                timeoutMs = 2_000,
                            ) != UnderlayProbe.Kind.UNREACHABLE
                        ) {
                            up = true
                            break
                        }
                        Thread.sleep(1_000)
                    }
                    if (!up) {
                        throw IllegalStateException(
                            "underlay restart timeout",
                        )
                    }
                    startXrayUnderlayPhase(profile, generation)
                    xrayUnderlayStableSinceMs =
                        System.currentTimeMillis()
                    _status.value = TunnelStatus(
                        TunnelState.CONNECTED,
                        message = if (profile.locked) {
                            "Connected"
                        } else {
                            "Connected via Xray"
                        },
                    )
                    watchdogHandler.post {
                        updateNotification()
                    }
                    ConnectLog.mark(
                        "xray", "underlay-restarted",
                        "restartAttempt=" +
                            xrayUnderlayRestartAttempts,
                    )
                } catch (e: Throwable) {
                    if (generation == xrayGeneration &&
                        !userStopped &&
                        xrayUnderlayEstablished
                    ) {
                        xrayUnderlayRestartInFlight.set(false)
                        scheduleXrayUnderlayRestart(
                            generation,
                            e.javaClass.simpleName,
                        )
                        rescheduled = true
                    }
                } finally {
                    if (!rescheduled) {
                        xrayUnderlayRestartInFlight.set(false)
                    }
                }
            }, "xray-underlay-restart")
                .apply { isDaemon = true }.start()
        }
        pendingXrayUnderlayRestart = restart
        watchdogHandler.postDelayed(restart, delayMs)
    }

    private fun stopWireGuardSession() {
        wgGeneration += 1
        try { WireGuardEngine.stop() } catch (_: Exception) {}
        wgProfile = null
    }

    private fun prepareEngineSwitch() {
        // Explicit user connect: a previous terminal failure
        // no longer blocks anything.
        clearTerminalError()
        cancelWatchdog()
        try { Mobile.stopTun() } catch (_: Exception) {}
        try { Mobile.stop() } catch (_: Exception) {}
        slowDnsActive = false
        tun?.close()
        tun = null
        stopOpenVpnSession()
        stopSshSession()
        stopXraySession()
        stopWireGuardSession()
        config = null
        userStopped = false
        sessionEstablished = false
        restartAttempts = 0
        connectedSinceMs = 0L
        downSpeedLabel = ""
        upSpeedLabel = ""
        lastBytesDown = -1L
        lastBytesUp = -1L
        lastSpeedPollMs = 0L
        try {
            Mobile.setProtectCallback(object : mobile.ProtectCallback {
                override fun protect(fd: Long): Boolean = protect(fd.toInt())
            })
        } catch (_: Throwable) {}
    }

    private fun establishSocksTun(
        mtu: Int = 1500,
        dnsOverride: String = "",
        locked: Boolean = false,
    ) {
        val routeStartMs = System.currentTimeMillis()
        val builder = Builder()
            .setSession("Nitrogen Tunnel")
            .addAddress("10.10.10.2", 32)
            .addRoute("0.0.0.0", 0)
            .addAddress("fd00:10:10:10::2", 128)
            .addRoute("::", 0)
        // Xray DNS override (comma list of IPs) rides the TUN;
        // the Go structured profile has no DNS field. Invalid
        // entries are skipped, never crash the builder.
        val dnsServers = dnsOverride.split(",")
            .map { it.trim() }
            .filter {
                // Numeric IP only (addDnsServer rejects names);
                // regex keeps minSdk 26 safe (no InetAddresses).
                it.matches(
                    Regex(
                        "^(\\d{1,3}\\.){3}\\d{1,3}$|" +
                            "^[0-9a-fA-F:]+$",
                    ),
                ) && (it.contains('.') ||
                    it.count { c -> c == ':' } >= 2)
            }
        if (dnsServers.isEmpty()) {
            builder.addDnsServer("8.8.8.8")
            builder.addDnsServer("2001:4860:4860::8888")
        } else {
            dnsServers.forEach { builder.addDnsServer(it) }
        }
        builder
            .setMtu(mtu)
            .setBlocking(false)
        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
        }
        val established = builder.establish()
            ?: throw IllegalStateException("VPN permission not granted")
        tun = established
        val effectiveDns = dnsServers.ifEmpty {
            listOf("8.8.8.8", "2001:4860:4860::8888")
        }
        ConnectLog.routeDns(
            tag = "xray",
            routes = 2,
            defaultRoute = true,
            defaultRouteV6 = true,
            endpointBypass = 1,
            mtu = mtu,
            dnsServers = effectiveDns,
            dnsSource = if (dnsServers.isEmpty()) {
                "public"
            } else {
                "override"
            },
            locked = locked,
            userConfiguredDns = dnsServers.isNotEmpty() &&
                !locked,
            durationMs = System.currentTimeMillis() -
                routeStartMs,
        )
        Mobile.startTun(established.detachFd().toLong())
    }

    private fun engineConnected(sinceMs: Long) {
        if (wgProfile == null &&
            xrayProfile?.xrayOverDns == true
        ) {
            xrayUnderlayConnected = true
            xrayUnderlayStableSinceMs =
                System.currentTimeMillis()
        }
        ConnectLog.connected(
            if (wgProfile != null) "wireguard" else "xray",
        )
        clearAutoRestartGuard()
        clearTerminalError()
        sessionEstablished = true
        connectedSinceMs = sinceMs.takeIf { it > 0 } ?: System.currentTimeMillis()
        _status.value = TunnelStatus(TunnelState.CONNECTED, message = "Connected")
        watchdogHandler.removeCallbacks(speedPoller)
        watchdogHandler.post(speedPoller)
        watchdogHandler.post {
            updateNotification()
            refreshSurfaces()
        }
    }

    private fun markTerminalError(message: String) {
        terminalErrorMessage = message
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(KEY_TERMINAL_ERROR_MSG, message)
                .putLong(
                    KEY_TERMINAL_ERROR_AT,
                    System.currentTimeMillis(),
                )
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun clearTerminalError() {
        terminalErrorMessage = null
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .remove(KEY_TERMINAL_ERROR_MSG)
                .remove(KEY_TERMINAL_ERROR_AT)
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun engineFailed(
        tag: String, generation: Int, current: () -> Int, e: Throwable,
        profile: TunnelProfile? = null,
    ) {
        // Crash file + logcat + status all get the redacted
        // form: a locked Xray/WG error embeds its endpoint/key.
        // A WgStageException message is stage-only and
        // secret-free by construction, so it is shown verbatim
        // even locked — the stage IS the actionable fact
        // (resolve / handshake-timeout / probe / config / tun).
        val stageError = e as? WgStageException
        val safe = stageError?.let {
            "stage=${it.stage.wire} tx=${it.txBytes} " +
                "rx=${it.rxBytes}"
        } ?: profile?.let {
            Redact.safeError(it, e, "$tag start")
        } ?: "$tag failed (${e.javaClass.simpleName})."
        CrashLog.record("$tag start failed: $safe")
        if (generation == current() && !userStopped &&
            stageError?.stage != WgStage.STOPPED
        ) {
            ConnectLog.failed(
                tag,
                stageError?.stage?.wire ?: "connect",
                e.javaClass.simpleName,
            )
        }
        if (generation != current() || userStopped) return
        if (stageError?.stage == WgStage.STOPPED) return
        Log.e(TAG, "$tag start failed: $safe")
        val message = when {
            stageError != null -> stageError.message
                ?: WireGuardStages.userMessage(stageError.stage)
            // Secret-free stage hints (SSH-upstream shape)
            // stay visible even locked: they name no host,
            // domain or credential.
            e.message?.startsWith("SlowDNS upstream") == true ->
                e.message!!
            profile?.locked == true ->
                "Connection failed. Locked profile " +
                    "details are hidden."
            else -> e.message ?: "$tag failed to connect."
        }
        // Synchronous teardown, single final ERROR (v0.8.73):
        // the old watchdogHandler.post left a window where the
        // UI showed Connecting + error together and a sticky
        // recreate could set CONNECTING again. Mark terminal
        // first, publish ERROR, tear down on this thread, then
        // re-assert the same ERROR (StateFlow conflates the
        // equal value, so observers see exactly one ERROR and
        // the elapsed timer clears with it).
        markTerminalError(message)
        _status.value = TunnelStatus(
            TunnelState.ERROR,
            message = message,
        )
        try {
            stopTunnel()
        } catch (_: Throwable) {
        }
        _status.value = TunnelStatus(
            TunnelState.ERROR,
            message = message,
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        refreshSurfaces()
        stopSelf()
    }

    private fun startXray(profile: TunnelProfile) {
        prepareEngineSwitch()
        xrayProfile = profile
        xrayDetailsLabel = if (profile.locked) {
            "Locked profile · details hidden"
        } else {
            "Xray · ${XrayConfig.summary(profile)}"
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_TYPE, "xray").apply()
        startForegroundWithNotification()
        acquireLocks()
        running = true
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = if (profile.locked) "Connecting locked profile…"
            else "Connecting Xray…",
        )
        updateNotification()
        refreshSurfaces()
        val generation = xrayGeneration
        Thread({
            try {
                if (profile.xrayOverDns) {
                    startDnsTransportForXray(profile, generation)
                    if (generation != xrayGeneration ||
                        userStopped
                    ) {
                        return@Thread
                    }
                    startXrayUnderlayPhase(profile, generation)
                }
                if (generation != xrayGeneration || userStopped) return@Thread
                CrashLog.init(applicationContext)
                CrashLog.stage("xray start")
                val xrayStartMs = System.currentTimeMillis()
                XrayEngine.start(profile)
                ConnectLog.mark(
                    "xray", "handshake-probe",
                    "handshakeProbeMs=" +
                        (System.currentTimeMillis() -
                            xrayStartMs) +
                        " probeMs=${XrayEngine.lastProbeMs}",
                )
                if (generation != xrayGeneration || userStopped) {
                    XrayEngine.stop()
                    return@Thread
                }
                establishSocksTun(
                    profile.xrayMtu.takeIf { it in 1280..1500 } ?: 1500,
                    profile.xrayDnsOverride,
                    locked = profile.locked,
                )
                CrashLog.stage("xray TUN up")
                engineConnected(XrayEngine.connectedSinceMs)
            } catch (e: Throwable) {
                engineFailed("xray", generation, { xrayGeneration }, e, profile)
            }
        }, "xray-core").apply { isDaemon = true }.start()
    }

    /**
     * Xray-over-DNS underlay: start the Go DNS core as a SOCKS
     * transport on SLOWDNS_TRANSPORT_PORT; Xray's pre-dialer
     * (combo socks5, XrayConfig.comboObject) then dials the
     * server — WS included — only through it. Two engines:
     * "dnstt" mirrors startSlowDnsCore exactly (TXT forced,
     * adaptive MTU, dnsttCompat), "nitrogen" is the Nitrogen
     * DNS tunnel with the profile's resolver/record choices.
     * Domain/key come from xrayDns* with legacy domain/
     * publicKey fallback. Nothing secret is logged; Go error
     * text goes through Redact before it can surface.
     */

    /**
     * DNSTT upstream phase (v0.8.92), after the raw forwarder
     * is up on 1081 and before Xray starts:
     * - ssh: provider upstream is an SSH daemon (normal
     *   SlowDNS account). SSH auth over the raw stream via
     *   SshEngine, serving SOCKS on 1082; Xray's pre-dialer
     *   then dials the Xray server through SSH direct-tcpip.
     * - raw: upstream should be the Xray listener. Peek one
     *   stream: an SSH banner means the account is SSH-shaped
     *   and raw can never work — fail fast naming the fix.
     * - socks5 / Nitrogen engine: nothing extra.
     * Logs: mode always; resolver/record/transport class only
     * when unlocked; never domain, key or host.
     */
    private fun startXrayUnderlayPhase(
        profile: TunnelProfile,
        generation: Int,
    ) {
        val engine = profile.xrayDnsEngineNorm
        val upstream = if (engine == "dnstt") {
            profile.xrayDnsUpstreamNorm
        } else {
            "socks5"
        }
        val link = try {
            XrayConfig.parseAny(profile.xrayConfig.trim())
        } catch (_: Exception) {
            null
        }
        val wsTls = link?.network == "ws" &&
            link.security == "tls"
        ConnectLog.mark(
            "xray", "underlay",
            "mode=$engine-$upstream" +
                (if (profile.locked) {
                    ""
                } else {
                    " net=" + (link?.network ?: "tcp") +
                        " security=" +
                        (link?.security ?: "none") +
                        " wsTls=" + (if (wsTls) "yes" else "no")
                }),
        )
        if (engine != "dnstt") return
        when (upstream) {
            "ssh" -> {
                if (link == null) {
                    throw IllegalStateException(
                        "SlowDNS upstream SSH phase needs a " +
                            "valid Xray link.",
                    )
                }
                val sshProfile = profile.copy(
                    profileType =
                        com.trigco.nitrogen.model
                            .ProfileType.SSH,
                    sshMode =
                        com.trigco.nitrogen.model
                            .SshMode.SLOWDNS,
                    // Channel target identity for the probe;
                    // the dial itself rides the raw port.
                    sshHost = link.host,
                    sshPort = link.port,
                    sshUsername = profile.xrayDnsSshUsername,
                    sshPassword = profile.xrayDnsSshPassword,
                    sshPrivateKey = "",
                    sshHostKeyFingerprint =
                        profile.xrayDnsSshHostKeyFingerprint,
                    sshConnections = 1,
                    sshUdpgwPort = 0,
                )
                val sshEngine = SshEngine(
                    profile = sshProfile,
                    protect = { socket -> protect(socket) },
                    transportPort = SLOWDNS_TRANSPORT_PORT,
                    onHostKeyPin = { fingerprint, key ->
                        persistXraySshPin(
                            profile, fingerprint, key,
                        )
                    },
                    onTransportDead = {
                        scheduleXrayUnderlayRestart(
                            generation, "ssh-transport",
                        )
                    },
                    socksPort =
                        XrayConfig.SSH_UPSTREAM_SOCKS_PORT,
                )
                xraySshEngine = sshEngine
                val sshStartMs = System.currentTimeMillis()
                try {
                    sshEngine.start()
                } catch (e: Throwable) {
                    ConnectLog.mark(
                        "xray", "underlay-ssh",
                        "mode=dnstt-ssh authMs=" +
                            (System.currentTimeMillis() -
                                sshStartMs) +
                            " error=" +
                            e.javaClass.simpleName,
                    )
                    throw IllegalStateException(
                        "SlowDNS upstream SSH login failed. " +
                            "Check the SlowDNS account " +
                            "username and password.",
                    )
                }
                if (generation != xrayGeneration ||
                    userStopped
                ) {
                    sshEngine.stop()
                    throw IllegalStateException(
                        "Xray-over-DNS cancelled",
                    )
                }
                ConnectLog.mark(
                    "xray", "underlay-ssh",
                    "mode=dnstt-ssh authMs=" +
                        (System.currentTimeMillis() -
                            sshStartMs) +
                        " socksPort=" +
                        XrayConfig.SSH_UPSTREAM_SOCKS_PORT,
                )
            }
            "raw" -> {
                val peekStartMs = System.currentTimeMillis()
                val kind = UnderlayProbe.peek(
                    SLOWDNS_TRANSPORT_PORT,
                )
                ConnectLog.mark(
                    "xray", "underlay-peek",
                    "mode=dnstt-raw upstreamClass=" +
                        kind.name.lowercase() +
                        " peekMs=" +
                        (System.currentTimeMillis() -
                            peekStartMs),
                )
                if (kind == UnderlayProbe.Kind.SSH_BANNER) {
                    throw IllegalStateException(
                        "SlowDNS upstream is SSH, not Xray. " +
                            "Edit the profile: DNSTT " +
                            "upstream = SSH, then enter " +
                            "the SlowDNS account username " +
                            "and password.",
                    )
                }
            }
            else -> Unit // socks5: explicit, nothing to probe
        }
    }

    /** Persist the SSH-upstream TOFU pin into the Xray
     *  profile (identity-checked like the SSH profile pin). */
    private fun persistXraySshPin(
        profile: TunnelProfile,
        fingerprint: String,
        key: ByteArray,
    ): Boolean = try {
        runBlocking {
            val store = ProfileStore(applicationContext)
            val library = store.loadLibrary()
            fun identityMatches(entry: TunnelProfile): Boolean =
                entry.isXray &&
                    entry.xrayConfig == profile.xrayConfig &&
                    entry.effectiveXrayDnsDomain ==
                    profile.effectiveXrayDnsDomain
            val entry = library.profiles.firstOrNull {
                profile.id.isNotBlank() && it.id == profile.id &&
                    identityMatches(it)
            } ?: library.active?.takeIf { identityMatches(it) }
                ?: library.profiles
                    .filter { identityMatches(it) }
                    .singleOrNull()
            when {
                entry != null -> {
                    when {
                        entry.xrayDnsSshHostKeyFingerprint
                            .isBlank() -> {
                            store.saveLibrary(
                                library.update(
                                    entry.id,
                                    entry.copy(
                                        xrayDnsSshHostKeyFingerprint =
                                            fingerprint,
                                    ),
                                ),
                            )
                            true
                        }
                        else -> SshConfig.fingerprintMatches(
                            entry.xrayDnsSshHostKeyFingerprint,
                            key,
                        )
                    }
                }
                else -> false
            }
        }
    } catch (e: Throwable) {
        Log.e(
            TAG,
            "Xray SSH pin persist failed: " +
                e.javaClass.simpleName,
        )
        false
    }

    private fun startDnsTransportForXray(profile: TunnelProfile, generation: Int) {
        val engine = profile.xrayDnsEngineNorm
        if (engine !in setOf("nitrogen", "dnstt")) {
            throw IllegalStateException(
                "Unknown Xray DNS engine. " +
                    "Choose Nitrogen DNS or DNSTT.")
        }
        val dnstt = engine == "dnstt"
        val label = if (dnstt) "DNSTT" else "Nitrogen DNS"
        val domain = profile.effectiveXrayDnsDomain
        val publicKey = profile.effectiveXrayDnsPublicKey
        if (domain.isBlank() || domain.any { it.isWhitespace() }) {
            throw IllegalStateException(
                "Xray over $label needs the $label domain.")
        }
        if (publicKey.isBlank()) {
            throw IllegalStateException(
                "Xray over $label needs the $label public key.")
        }
        val transport = profile.xrayDnsTransportNorm
        if (transport !in setOf("udp", "doh", "dot")) {
            throw IllegalStateException(
                "Xray DNS resolver transport must be " +
                    "UDP, DoH or DoT.")
        }
        val record = profile.xrayDnsRecordNorm
        if (!dnstt && record != "auto" &&
            record.uppercase() !in
            com.trigco.nitrogen.model.RecordTypes.all
                .map { it.name }
        ) {
            throw IllegalStateException(
                "Unknown Xray DNS record type.")
        }
        val explicitResolver = profile.xrayDnsResolver.trim()
        // DNSTT: blank resolver = 8.8.8.8, never inherited.
        // Nitrogen: blank = profile resolver + rotation;
        // explicit = that resolver alone.
        val resolver: String
        val resolvers: List<String>
        when {
            explicitResolver.isNotEmpty() -> {
                resolver = explicitResolver
                resolvers = listOf(explicitResolver)
            }
            dnstt -> {
                resolver = "8.8.8.8"
                resolvers = listOf(resolver)
            }
            else -> {
                resolver = profile.resolver
                resolvers = profile.activeResolvers()
                    .map { it.address }
            }
        }
        val json = JSONObject().apply {
            put("domain", domain)
            put("publicKey", publicKey)
            put("resolver", resolver)
            put("resolvers", JSONArray(resolvers))
            put("transport", transport)
            put(
                "recordTypes",
                JSONArray(
                    when {
                        // dnstt wire format is TXT-only.
                        dnstt -> listOf("txt")
                        record == "auto" -> profile.recordTypes
                            .map { it.lowercase() }
                        else -> listOf(record)
                    },
                ),
            )
            if (dnstt) {
                // Mirror startSlowDnsCore: adaptive MTU and
                // proven dnstt timing, no Nitrogen extras.
                put("mtu", 0)
                put("bufferSizeKB", 0)
                put("dnsWorkers", 0)
                put("smartTransport", false)
                put("quicTransport", false)
                put("smartRecord", "txt")
                put("dnsttCompat", true)
                put("connectTimeoutSeconds", 20)
            } else {
                put("mtu", profile.mtu)
                put("bufferSizeKB", profile.bufferSizeKb)
                put("dnsWorkers", profile.dnsWorkers)
                put("smartTransport", profile.smartTransport)
                put("quicTransport", profile.quicTransport)
                put(
                    "smartRecord",
                    profile.smartRecord.trim().lowercase()
                        .ifEmpty { "txt" },
                )
                put("dnsttCompat", false)
                put("connectTimeoutSeconds", 30)
            }
            put("socksAddr", "127.0.0.1:$SLOWDNS_TRANSPORT_PORT")
        }.toString()
        val latch = java.util.concurrent.CountDownLatch(1)
        val error = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val callback = object : Callback {
            override fun onState(state: String, message: String, recordType: String) {
                when (state) {
                    Mobile.StateConnected -> latch.countDown()
                    Mobile.StateError -> {
                        error.set(message)
                        latch.countDown()
                        // Death after the latch was invisible
                        // (zombie Connected): watchdog it.
                        if (xrayUnderlayEstablished &&
                            !userStopped &&
                            generation == xrayGeneration
                        ) {
                            scheduleXrayUnderlayRestart(
                                generation, "core-error",
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
        val resolverClass = when {
            explicitResolver.isNotEmpty() -> "user"
            dnstt -> "public"
            else -> "profile"
        }
        ConnectLog.mark(
            "xray", "underlay-start",
            "mode=$engine" +
                (if (engine == "dnstt") {
                    "-" + profile.xrayDnsUpstreamNorm
                } else {
                    "-socks5"
                }) +
                (if (profile.locked) {
                    ""
                } else {
                    " resolverClass=$resolverClass" +
                        " resolvers=${resolvers.size}" +
                        " recordClass=" +
                        (if (dnstt) "txt" else record) +
                        " transportClass=$transport"
                }),
        )
        val underlayStartMs = System.currentTimeMillis()
        slowDnsActive = true
        Mobile.start(json, callback)
        val ready = latch.await(90, java.util.concurrent.TimeUnit.SECONDS)
        ConnectLog.mark(
            "xray", "underlay-ready",
            "mode=$engine ready=" +
                (if (ready && error.get() == null) {
                    "yes"
                } else {
                    "no"
                }) +
                " underlayMs=" +
                (System.currentTimeMillis() - underlayStartMs),
        )
        if (generation != xrayGeneration || userStopped) {
            throw IllegalStateException("Xray-over-DNS cancelled")
        }
        if (!ready || error.get() != null) {
            slowDnsActive = false
            xrayUnderlayEstablished = false
            try { Mobile.stop() } catch (_: Exception) {}
            throw IllegalStateException(
                Redact.safeMessage(
                    profile,
                    "$label transport failed" +
                        (error.get()?.let { ": $it" }
                            ?: " (timeout)"),
                    "xray dns transport",
                ),
            )
        }
        xrayUnderlayProfile = profile
        xrayUnderlayJson = json
        xrayUnderlayCallback = callback
        xrayUnderlayEstablished = true
        xrayUnderlayStableSinceMs =
            System.currentTimeMillis()
    }

    private fun startWireGuard(profile: TunnelProfile) {
        prepareEngineSwitch()
        wgProfile = profile
        wgDetailsLabel = if (profile.locked) {
            "Locked profile · details hidden"
        } else {
            "WireGuard · UDP"
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putString(KEY_LAST_TYPE, "wireguard").apply()
        startForegroundWithNotification()
        acquireLocks()
        running = true
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = if (profile.locked) "Connecting locked profile…"
            else "Connecting WireGuard…",
        )
        updateNotification()
        refreshSurfaces()
        val generation = wgGeneration
        Thread({
            try {
                // stage=config: validate/parse before anything.
                val cfg = try {
                    WireGuardConfig.validate(profile)?.let {
                        throw IllegalArgumentException(it)
                    }
                    WireGuardConfig.parse(profile.wgConfig)
                } catch (e: IllegalArgumentException) {
                    throw WgStageException(
                        WgStage.CONFIG,
                        if (profile.locked) {
                            WireGuardStages.userMessage(
                                WgStage.CONFIG,
                            )
                        } else {
                            WireGuardStages.userMessage(
                                WgStage.CONFIG,
                            ) + " " + (e.message ?: "")
                        },
                        cause = e,
                    )
                }
                // stage=resolve, BEFORE establish() (v0.8.73):
                // resolving after the TUN was up sent the lookup
                // through the dead tunnel's DNS, and only the
                // first A record was ever tried. Now every A
                // record is a candidate and an unresolvable
                // endpoint fails fast with stage=resolve.
                val resolveStartMs = System.currentTimeMillis()
                val candidates =
                    WireGuardEngine.resolveCandidates(cfg)
                ConnectLog.mark(
                    "wireguard", "resolve",
                    "peers=${cfg.peers.size} candidates=" +
                        candidates.sumOf { it.size } +
                        " candidateCounts=" +
                        candidates.joinToString(",") {
                            it.size.toString()
                        } +
                        " resolveMs=" +
                        (System.currentTimeMillis() -
                            resolveStartMs),
                )
                val attempts = WireGuardStages.attemptCount(
                    candidates.map { it.size },
                )
                val timeoutSeconds =
                    WireGuardStages.attemptTimeoutSeconds(attempts)
                com.trigco.nitrogen.core.AppLog.add(
                    "wireguard",
                    "stage=resolve result=ok " +
                        "peers=${cfg.peers.size} " +
                        "candidates=" +
                        candidates.joinToString(",") {
                            it.size.toString()
                        } +
                        " attempts=$attempts",
                )
                // MTU is set on the Builder, before establish()
                // — the only place Android allows it. Go gets
                // the same value as its pinned device MTU and
                // must never SIOCSIFMTU-ioctl it (EPERM for
                // apps). Auto = 1280.
                val mtu = WireGuardConfig.effectiveMtu(profile, cfg)
                CrashLog.init(applicationContext)
                var lastFailure: WgStageException? = null
                for (attempt in 1..attempts) {
                    if (generation != wgGeneration ||
                        userStopped
                    ) {
                        return@Thread
                    }
                    if (attempt > 1) {
                        _status.value = TunnelStatus(
                            TunnelState.CONNECTING,
                            message = "WireGuard handshake " +
                                "হয়নি, পরের ঠিকানায় চেষ্টা " +
                                "করছি (attempt " +
                                "$attempt/$attempts)…",
                        )
                        updateNotification()
                    }
                    val resolved = candidates.map { list ->
                        list[minOf(attempt - 1, list.size - 1)]
                    }
                    // Fresh Builder + establish() per attempt:
                    // Go owns the fd and closes it with the
                    // failed device, so a retry cannot reuse it.
                    val established = try {
                        buildWireGuardTun(profile, cfg, mtu)
                    } catch (e: WgStageException) {
                        throw e
                    } catch (e: Throwable) {
                        throw WgStageException(
                            WgStage.TUN,
                            WireGuardStages.userMessage(
                                WgStage.TUN,
                            ),
                            cause = e,
                        )
                    }
                    tun = established
                    com.trigco.nitrogen.core.AppLog.add(
                        "wireguard",
                        "stage=established attempt=" +
                            "$attempt/$attempts mtu=$mtu " +
                            "source=" +
                            WireGuardConfig.mtuSource(
                                profile, cfg,
                            ) +
                            " api=${Build.VERSION.SDK_INT}",
                    )
                    CrashLog.stage(
                        "wireguard start mtu=$mtu " +
                            "attempt=$attempt/$attempts",
                    )
                    ConnectLog.mark(
                        "wireguard", "candidate",
                        "candidateIndex=${attempt - 1} " +
                            "candidates=" +
                            candidates.sumOf { it.size } +
                            " attempt=$attempt/$attempts",
                    )
                    val handshakeStartMs =
                        System.currentTimeMillis()
                    try {
                        WireGuardEngine.startAttempt(
                            profile, cfg, resolved,
                            established.detachFd(), mtu,
                            timeoutSeconds, attempt, attempts,
                        )
                    } catch (e: WgStageException) {
                        ConnectLog.mark(
                            "wireguard", "handshake",
                            "attempt=$attempt/$attempts " +
                                "candidateIndex=${attempt - 1}" +
                                " handshakeMs=" +
                                (System.currentTimeMillis() -
                                    handshakeStartMs) +
                                " stage=${e.stage.wire}",
                        )
                        lastFailure = e
                        // Only a handshake timeout earns the
                        // next A record: resolve/config/tun/
                        // probe failures would repeat identically
                        // on every address.
                        val retryable =
                            e.stage ==
                                WgStage.HANDSHAKE_TIMEOUT &&
                                attempt < attempts &&
                                generation == wgGeneration &&
                                !userStopped
                        try {
                            WireGuardEngine.stop()
                        } catch (_: Throwable) {
                        }
                        try {
                            established.close()
                        } catch (_: Throwable) {
                        }
                        if (tun === established) tun = null
                        if (!retryable) throw e
                        continue
                    }
                    if (generation != wgGeneration ||
                        userStopped
                    ) {
                        WireGuardEngine.stop()
                        return@Thread
                    }
                    ConnectLog.mark(
                        "wireguard", "handshake-probe",
                        "attempt=$attempt/$attempts " +
                            "candidateIndex=${attempt - 1}" +
                            " handshakeProbeMs=" +
                            (System.currentTimeMillis() -
                                handshakeStartMs),
                    )
                    CrashLog.stage("wireguard handshake up")
                    engineConnected(
                        WireGuardEngine.connectedSinceMs,
                    )
                    return@Thread
                }
                throw lastFailure ?: WgStageException(
                    WgStage.HANDSHAKE_TIMEOUT,
                    WireGuardStages.userMessage(
                        WgStage.HANDSHAKE_TIMEOUT,
                    ),
                )
            } catch (e: Throwable) {
                engineFailed(
                    "wireguard", generation,
                    { wgGeneration }, e, profile,
                )
            }
        }, "wireguard-core").apply { isDaemon = true }.start()
    }

    /**
     * Builder + establish() for one WireGuard attempt.
     * Throws stage=tun when Android refuses the interface.
     * Single-family full tunnel: the other family gets a
     * blocking default route so it cannot leak around the
     * TUN — with a dummy address of that family first when
     * the config has none, because a route for a family with
     * no interface address can make establish() reject the
     * whole VPN. The blocking route is guarded: if Android
     * still refuses it, log and continue rather than fail a
     * connect that would otherwise work (the leak risk is
     * logged, never silent).
     */
    private fun buildWireGuardTun(
        profile: TunnelProfile,
        cfg: WireGuardConfig.Config,
        mtu: Int,
    ): android.os.ParcelFileDescriptor {
        val routeStartMs = System.currentTimeMillis()
        val builder = Builder()
            .setSession("Nitrogen Tunnel")
            .setMtu(mtu)
            .setBlocking(false)
        for (addr in cfg.addresses) {
            val ip = addr.substringBefore("/")
            val prefix = addr.substringAfter("/", "")
                .toIntOrNull()
                ?: if (ip.contains(":")) 128 else 32
            builder.addAddress(ip, prefix)
        }
        val routes = WireGuardConfig.routePrefixes(cfg)
        for (allowed in routes) {
            val ip = allowed.substringBefore("/")
            val prefix = allowed.substringAfter("/", "")
                .toIntOrNull()
                ?: if (ip.contains(":")) 128 else 32
            builder.addRoute(ip, prefix)
        }
        val fullV4 = routes.contains("0.0.0.0/0")
        val fullV6 = routes.contains("::/0")
        var blockingRouteOk = true
        val hasV4Addr = cfg.addresses.any { !it.contains(":") }
        val hasV6Addr = cfg.addresses.any { it.contains(":") }
        try {
            if (fullV4 && !fullV6) {
                if (!hasV6Addr) {
                    builder.addAddress("fd00:10:10:10::2", 128)
                }
                builder.addRoute("::", 0)
            }
            if (fullV6 && !fullV4) {
                if (!hasV4Addr) {
                    builder.addAddress("10.10.10.2", 32)
                }
                builder.addRoute("0.0.0.0", 0)
            }
        } catch (e: Throwable) {
            blockingRouteOk = false
            com.trigco.nitrogen.core.AppLog.add(
                "wireguard",
                "stage=tun-blocking-route result=fail " +
                    "err=${e.javaClass.simpleName} " +
                    "(other family may bypass TUN)",
            )
        }
        val dnsServers =
            WireGuardConfig.effectiveDnsServers(profile, cfg)
        dnsServers.forEach { builder.addDnsServer(it) }
        val dnsSource = when {
            profile.wgDnsOverride.isNotBlank() -> "override"
            cfg.dns.isNotEmpty() -> "config"
            else -> "public"
        }
        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
        }
        val established = builder.establish()
            ?: throw WgStageException(
                WgStage.TUN,
                WireGuardStages.userMessage(WgStage.TUN),
            )
        ConnectLog.routeDns(
            tag = "wireguard",
            routes = routes.size,
            defaultRoute = fullV4,
            defaultRouteV6 = fullV6 ||
                (fullV4 && blockingRouteOk),
            endpointBypass = 1,
            mtu = mtu,
            dnsServers = dnsServers,
            dnsSource = dnsSource,
            locked = profile.locked,
            userConfiguredDns =
                dnsSource == "override" && !profile.locked,
            durationMs = System.currentTimeMillis() -
                routeStartMs,
        )
        return established
    }

    private fun startSlowDnsTransport(
        profile: TunnelProfile,
        generation: Int,
    ): Int {
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = if (profile.locked) {
                "Connecting locked profile…"
            } else {
                "Connecting SlowDNS transport…"
            },
        )
        slowDnsProfile = profile
        slowDnsActive = true
        slowDnsEstablished = false
        slowDnsRestartAttempts = 0
        val underlayStartMs = System.currentTimeMillis()
        ConnectLog.mark(
            "ssh", "underlay-start",
            "mode=dnstt-ssh" +
                (if (profile.locked) {
                    ""
                } else {
                    " resolverClass=profile resolvers=1" +
                        " recordClass=txt" +
                        " transportClass=" +
                        profile.sshDnsTransport.name.lowercase()
                }),
        )
        try {
            startSlowDnsCore(profile, generation)
        } catch (e: Throwable) {
            if (generation == sshGeneration && !userStopped) {
                slowDnsActive = false
                slowDnsProfile = null
                try { Mobile.stop() } catch (_: Exception) {}
            }
            throw e
        }
        slowDnsEstablished = true
        slowDnsStableSinceMs = System.currentTimeMillis()
        ConnectLog.mark(
            "ssh", "underlay-ready",
            "mode=dnstt-ssh ready=yes underlayMs=" +
                (System.currentTimeMillis() -
                    underlayStartMs),
        )
        return SLOWDNS_TRANSPORT_PORT
    }

    /**
     * Start the Go dnstt core and wait for it, interruptibly:
     * the latch is awaited in slices and counted down by
     * stopSshSession, so Disconnect cancels in ~250 ms, not
     * at the 90 s timeout. Throws on error/timeout/cancel.
     */
    private fun startSlowDnsCore(
        profile: TunnelProfile,
        generation: Int,
    ) {
        val cfg = SshConfig.slowDnsTransport(profile)
        com.trigco.nitrogen.core.AppLog.add(
            "slowdns",
            Redact.safeMessage(
                profile,
                "stage=start transport=${cfg.transport} " +
                    "resolvers=1 records=txt " +
                    "dnsttCompat=true",
                "slowdns start",
            ),
        )
        val json = JSONObject().apply {
            put("domain", cfg.domain)
            put("publicKey", cfg.publicKey)
            put("resolver", cfg.resolver)
            put("resolvers", JSONArray(listOf(cfg.resolver)))
            put("transport", cfg.transport)
            put("recordTypes", JSONArray(cfg.recordTypes))
            put("mtu", cfg.mtu)
            put("bufferSizeKB", cfg.bufferSizeKB)
            put("dnsWorkers", cfg.dnsWorkers)
            put("smartTransport", false)
            put("quicTransport", false)
            put("smartRecord", "txt")
            put("dnsttCompat", cfg.dnsttCompat)
            put("socksAddr", "127.0.0.1:$SLOWDNS_TRANSPORT_PORT")
            put("connectTimeoutSeconds", cfg.connectTimeoutSeconds)
        }.toString()
        val latch = java.util.concurrent.CountDownLatch(1)
        val transportError =
            java.util.concurrent.atomic.AtomicReference<String?>(null)
        slowDnsLatch = latch
        val transportCallback = object : Callback {
            override fun onState(
                state: String, message: String, recordType: String,
            ) {
                if (generation != sshGeneration) return
                com.trigco.nitrogen.core.AppLog.add(
                    "slowdns",
                    Redact.safeMessage(
                        profile, "stage=$state $message",
                        "slowdns",
                    ),
                )
                when (state) {
                    Mobile.StateConnected -> latch.countDown()
                    Mobile.StateError -> {
                        transportError.set(message)
                        latch.countDown()
                        // Established transport died under SSH:
                        // watchdog-restart it; SSH heal rides
                        // the same raw port once it is back.
                        if (slowDnsEstablished && !userStopped &&
                            slowDnsLatch === latch
                        ) {
                            scheduleSlowDnsRestart(
                                generation, message,
                            )
                        }
                    }
                    else -> Unit
                }
            }
        }
        if (generation != sshGeneration || userStopped) {
            throw IllegalStateException("SlowDNS cancelled")
        }
        Mobile.start(json, transportCallback)
        val deadlineMs = System.currentTimeMillis() + 90_000L
        var ready = false
        while (System.currentTimeMillis() < deadlineMs) {
            if (generation != sshGeneration || userStopped) {
                throw IllegalStateException("SlowDNS cancelled")
            }
            if (latch.await(
                    250, java.util.concurrent.TimeUnit.MILLISECONDS,
                )
            ) {
                ready = true
                break
            }
        }
        if (generation != sshGeneration || userStopped) {
            throw IllegalStateException("SlowDNS cancelled")
        }
        if (!ready || transportError.get() != null) {
            throw IllegalStateException(
                Redact.safeMessage(
                    profile,
                    "SlowDNS transport failed" +
                        (transportError.get()
                            ?.let { ": $it" } ?: " (timeout)"),
                    "slowdns transport",
                ),
            )
        }
    }

    /**
     * SlowDNS transport-dead watchdog: restart the Go dnstt
     * core with backoff (3s, 6s, ... capped 60s), debounced
     * so the engine hook and the core error callback cannot
     * double-restart. Attempts reset only after the transport
     * has been stable 60 s. Exhaustion tears the tunnel down
     * with an error instead of a zombie TUN.
     */
    private fun scheduleSlowDnsRestart(
        generation: Int,
        reason: String,
    ) {
        if (!slowDnsActive || userStopped ||
            generation != sshGeneration
        ) {
            return
        }
        val profile = slowDnsProfile ?: return
        if (!slowDnsRestartInFlight.compareAndSet(false, true)) {
            return
        }
        if (slowDnsStableSinceMs > 0 &&
            System.currentTimeMillis() - slowDnsStableSinceMs >=
            60_000L
        ) {
            slowDnsRestartAttempts = 0
        }
        slowDnsRestartAttempts += 1
        if (slowDnsRestartAttempts > MAX_SLOWDNS_RESTARTS) {
            slowDnsRestartInFlight.set(false)
            Log.e(
                TAG,
                "SlowDNS watchdog giving up: " +
                    Redact.safeMessage(
                        profile, reason, "slowdns watchdog",
                    ),
            )
            watchdogHandler.post {
                if (generation == sshGeneration && !userStopped) {
                    val message = "SlowDNS transport keeps " +
                        "failing. Reconnect to retry."
                    stopTunnel()
                    _status.value = TunnelStatus(
                        TunnelState.ERROR, message = message,
                    )
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            return
        }
        val delayMs = SshEngine.backoffMs(slowDnsRestartAttempts)
        Log.w(
            TAG,
            "SlowDNS restart #$slowDnsRestartAttempts " +
                "in ${delayMs}ms: " +
                Redact.safeMessage(
                    profile, reason, "slowdns restart",
                ),
        )
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = if (profile.locked) {
                "Connecting locked profile…"
            } else {
                "SlowDNS transport lost, restarting " +
                    "(attempt $slowDnsRestartAttempts)…"
            },
        )
        watchdogHandler.post { updateNotification() }
        val restart = Runnable {
            pendingSlowDnsRestart = null
            Thread({
                var rescheduled = false
                try {
                    if (generation != sshGeneration || userStopped ||
                        !slowDnsActive
                    ) {
                        return@Thread
                    }
                    slowDnsEstablished = false
                    try { Mobile.stop() } catch (_: Exception) {}
                    startSlowDnsCore(profile, generation)
                    slowDnsEstablished = true
                    slowDnsStableSinceMs =
                        System.currentTimeMillis()
                    Log.i(TAG, "SlowDNS transport restarted")
                } catch (e: Throwable) {
                    if (generation == sshGeneration &&
                        !userStopped && slowDnsActive
                    ) {
                        slowDnsRestartInFlight.set(false)
                        scheduleSlowDnsRestart(
                            generation,
                            e.message ?: "restart failed",
                        )
                        rescheduled = true
                    }
                } finally {
                    if (!rescheduled) {
                        slowDnsRestartInFlight.set(false)
                    }
                }
            }, "slowdns-restart").apply { isDaemon = true }.start()
        }
        pendingSlowDnsRestart = restart
        watchdogHandler.postDelayed(restart, delayMs)
    }

    /**
     * TOFU host-key pin persistence: merge ONLY the fingerprint
     * into the stored profile (by id, else a unique identity
     * match; locked/default profiles included — internal
     * merge, no UI edit, no other field touched, so a stale
     * in-memory profile cannot overwrite newer edits).
     * Returns false when no stored profile matches or a
     * different pin is already stored; the engine then fails
     * closed. Runs on the engine connect thread.
     */
    private fun persistSshHostKeyPin(
        profile: TunnelProfile,
        fingerprint: String,
        key: ByteArray,
    ): Boolean = try {
        runBlocking {
            val store = ProfileStore(applicationContext)
            val library = store.loadLibrary()
            fun identityMatches(entry: TunnelProfile): Boolean =
                entry.profileType == profile.profileType &&
                    entry.sshHost.trim() == profile.sshHost.trim() &&
                    entry.sshPort == profile.sshPort &&
                    entry.sshUsername.trim() ==
                    profile.sshUsername.trim() &&
                    entry.sshMode == profile.sshMode
            // Id match must still be the same server identity:
            // a slot/profile edited or replaced mid-connect
            // must not receive this server's pin.
            val entry = library.profiles.firstOrNull {
                profile.id.isNotBlank() && it.id == profile.id &&
                    identityMatches(it)
            } ?: library.active?.takeIf { identityMatches(it) }
                ?: library.profiles.filter { identityMatches(it) }
                    .singleOrNull()
            when {
                entry != null -> {
                    when {
                        entry.sshHostKeyFingerprint.isBlank() -> {
                            store.saveLibrary(
                                library.update(
                                    entry.id,
                                    entry.copy(
                                        sshHostKeyFingerprint =
                                            fingerprint,
                                    ),
                                ),
                            )
                            true
                        }
                        else -> SshConfig.fingerprintMatches(
                            entry.sshHostKeyFingerprint, key,
                        )
                    }
                }
                library.profiles.isEmpty() -> {
                    val single = store.load()
                    if (single != null && identityMatches(single)) {
                        if (single.sshHostKeyFingerprint.isBlank()) {
                            store.save(
                                single.copy(
                                    sshHostKeyFingerprint =
                                        fingerprint,
                                ),
                            )
                            true
                        } else {
                            SshConfig.fingerprintMatches(
                                single.sshHostKeyFingerprint, key,
                            )
                        }
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    } catch (e: Throwable) {
        // No throwable: raw text stays out of logcat.
        Log.e(TAG, "SSH host-key pin persist failed: " +
            e.javaClass.simpleName)
        false
    }

    private fun handleSshStatus(
        generation: Int,
        status: TunnelStatus,
    ) {
        if (generation != sshGeneration) return
        when (status.state) {
            TunnelState.CONNECTED -> {
                sessionEstablished = true
                restartAttempts = 0
            }
            TunnelState.ERROR, TunnelState.DISCONNECTED -> {
                sessionEstablished = false
                if (status.state == TunnelState.DISCONNECTED) {
                    connectedSinceMs = 0L
                }
            }
            TunnelState.CONNECTING -> Unit
        }
        // Engine error text may embed endpoint/proxy/
        // payload: locked gets stage-only, unlocked gets
        // secrets/IP:port stripped (Redact).
        val sshProf = sshProfile
        val safeStatus = if (
            sshProf != null &&
            (status.state == TunnelState.ERROR ||
                status.state == TunnelState.DISCONNECTED) &&
            status.message.isNotBlank()
        ) {
            status.copy(
                message = Redact.safeMessage(
                    sshProf, status.message, "ssh",
                ),
            )
        } else {
            status
        }
        _status.value = safeStatus
        watchdogHandler.post {
            updateNotification()
            refreshSurfaces()
            // Monitor exhaustion / fatal host-key error: tear
            // the TUN + transport down (error message kept)
            // instead of leaving a zombie VPN capturing
            // traffic into a dead SSH engine.
            if (status.state == TunnelState.ERROR &&
                generation == sshGeneration && !userStopped
            ) {
                val message = safeStatus.message
                stopTunnel()
                _status.value = TunnelStatus(
                    TunnelState.ERROR, message = message,
                )
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun handleOvpnStatus(
        generation: Int,
        status: TunnelStatus,
    ) {
        if (generation != ovpnGeneration) return
        when (status.state) {
            TunnelState.CONNECTED -> {
                ConnectLog.connected("openvpn")
                if (connectedSinceMs == 0L) {
                    connectedSinceMs =
                        ovpnClient?.connectedSinceMs
                            ?.takeIf { it > 0 }
                            ?: System.currentTimeMillis()
                    lastBytesDown = -1L
                    lastBytesUp = -1L
                    lastSpeedPollMs = 0L
                    watchdogHandler.removeCallbacks(speedPoller)
                    watchdogHandler.post(speedPoller)
                }
                sessionEstablished = true
                restartAttempts = 0
            }
            TunnelState.ERROR, TunnelState.DISCONNECTED -> {
                sessionEstablished = false
                if (status.state == TunnelState.ERROR) {
                    ConnectLog.failed(
                        "openvpn",
                        status.ovpnError?.stage?.name
                            ?.lowercase() ?: "connect",
                        status.ovpnError?.stage?.name
                            ?.lowercase() ?: "error",
                    )
                }
                if (status.state == TunnelState.DISCONNECTED) {
                    connectedSinceMs = 0L
                }
            }
            TunnelState.CONNECTING -> Unit
        }
        val relayError = ovpnRelay?.lastError
        _status.value = if (
            status.state == TunnelState.ERROR && relayError != null &&
            !status.message.contains(relayError)
        ) {
            status.copy(message = relayError)
        } else {
            status
        }
        watchdogHandler.post {
            updateNotification()
            refreshSurfaces()
        }
    }

    private fun autoRestartAllowed(): Boolean {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val windowStart = prefs.getLong(KEY_AUTO_RESTART_AT, 0L)
        val count = prefs.getInt(KEY_AUTO_RESTART_COUNT, 0)
        return if (now - windowStart > 5 * 60_000L) {
            prefs.edit()
                .putLong(KEY_AUTO_RESTART_AT, now)
                .putInt(KEY_AUTO_RESTART_COUNT, 1)
                .apply()
            true
        } else if (count < 2) {
            prefs.edit()
                .putInt(KEY_AUTO_RESTART_COUNT, count + 1)
                .apply()
            true
        } else {
            false
        }
    }

    private fun clearAutoRestartGuard() {
        try {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .remove(KEY_AUTO_RESTART_AT)
                .remove(KEY_AUTO_RESTART_COUNT)
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun lastSavedType(): String? =
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_LAST_TYPE, null)

    /** Swiping the app from Recents must not kill the VPN. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
    }

    override fun onRevoke() {
        stopTunnel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }

    private fun stopTunnel() {
        // Usage snapshot before engines stop (counters vanish
        // with them); covers notification Disconnect, revoke
        // and error teardown, not just TunnelController.
        if (running || ovpnProfile != null || sshProfile != null || xrayProfile != null || wgProfile != null) {
            UsageReporter.onDisconnect(applicationContext)
        }
        connectedSinceMs = 0L
        downSpeedLabel = ""
        upSpeedLabel = ""
        lastBytesDown = -1L
        lastBytesUp = -1L
        lastSpeedPollMs = 0L
        watchdogHandler.removeCallbacks(speedPoller)
        Log.i(TAG, "stopTunnel userStopped=$userStopped running=$running")
        userStopped = true
        running = false
        sessionEstablished = false
        cancelWatchdog()
        releaseLocks()
        // Stop EVERY engine, not just the active profile's:
        // a switch that left another engine alive must not
        // leak it past Disconnect/revoke/destroy. Each stop
        // is a no-op when that engine never started (same
        // unconditional calls prepareEngineSwitch makes).
        stopXraySession()
        stopWireGuardSession()
        stopSshSession()
        stopOpenVpnSession()
        try { Mobile.stopTun() } catch (_: Exception) {}
        try { Mobile.stop() } catch (_: Exception) {}
        slowDnsActive = false
        slowDnsProfile = null
        tun?.close()
        tun = null
        if (_status.value.state != TunnelState.ERROR) {
            _status.value = TunnelStatus()
        }
        refreshSurfaces()
    }

    private fun configFromIntent(intent: Intent?): VpnConfig? {
        if (intent == null || !intent.hasExtra(EXTRA_DOMAIN)) return null
        // EXTRA_RESOLVERS: comma-joined, primary first (failover order).
        // EXTRA_RESOLVER kept as a single-resolver fallback.
        val resolvers = (intent.getStringExtra(EXTRA_RESOLVERS) ?: "")
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty {
                listOf(intent.getStringExtra(EXTRA_RESOLVER) ?: "8.8.8.8")
            }
        return VpnConfig(
            domain = intent.getStringExtra(EXTRA_DOMAIN)?.takeIf { it.isNotBlank() } ?: return null,
            publicKey = intent.getStringExtra(EXTRA_PUBLIC_KEY) ?: "",
            resolvers = resolvers,
            transport = intent.getStringExtra(EXTRA_TRANSPORT) ?: "udp",
            recordTypes = (intent.getStringExtra(EXTRA_RECORD_TYPES) ?: "TXT")
                .split(",").map { it.trim() }.filter { it.isNotEmpty() },
            mtu = intent.getIntExtra(EXTRA_MTU, 0),
            bufferSizeKb = intent.getIntExtra(EXTRA_BUFFER, 0),
            dnsWorkers = intent.getIntExtra(EXTRA_DNS_WORKERS, 0),
            smartTransport = intent.getBooleanExtra(EXTRA_SMART, false),
            quicTransport = intent.getBooleanExtra(EXTRA_QUIC, false),
            smartRecord = intent.getStringExtra(EXTRA_SMART_RECORD) ?: "TXT",
            locked = intent.getBooleanExtra(EXTRA_LOCKED, false),
        )
    }

    private fun saveConfig(configJson: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_CONFIG, configJson)
            .putString(KEY_LAST_TYPE, "dns")
            .apply()
    }

    private fun lastSavedConfig(): VpnConfig? {
        val json = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getString(KEY_LAST_CONFIG, null) ?: return null
        return try {
            val obj = JSONObject(json)
            fun stringList(key: String): List<String> {
                val array = obj.optJSONArray(key) ?: return emptyList()
                return (0 until array.length()).map { array.optString(it) }
                    .filter { it.isNotEmpty() }
            }
            val resolvers = stringList("resolvers").ifEmpty {
                listOf(obj.optString("resolver", "8.8.8.8"))
            }
            VpnConfig(
                domain = obj.optString("domain", "").takeIf { it.isNotBlank() } ?: return null,
                publicKey = obj.optString("publicKey", ""),
                resolvers = resolvers,
                transport = obj.optString("transport", "udp"),
                recordTypes = stringList("recordTypes").ifEmpty { listOf("TXT") },
                mtu = obj.optInt("mtu", 0),
                bufferSizeKb = obj.optInt("bufferSizeKB", 0),
                dnsWorkers = obj.optInt("dnsWorkers", 0),
                smartTransport = obj.optBoolean("smartTransport", false),
                quicTransport = obj.optBoolean("quicTransport", false),
                smartRecord = obj.optString("smartRecord", "TXT"),
                locked = obj.optBoolean("locked", false),
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun startForegroundWithNotification() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        if (!running && _status.value.state == TunnelState.DISCONNECTED) return
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {
        }
    }

    /**
     * Premium preset-matched notification (v0.8.16): custom
     * RemoteViews (collapsed + expanded) in the active preset's
     * colors — Dynamic falls back to Nitrogen Emerald — with the
     * Shield N logo, state headline, elapsed chronometer, live
     * down/up speeds, record/resolver (redacted when locked),
     * indeterminate progress while connecting, and Disconnect/Open
     * actions in the layout plus as standard notification actions.
     *
     * Status-bar icon: the small icon is set explicitly on every
     * build (alpha-only white Shield N silhouette,
     * ic_stat_nitrogen) and the channel is silent
     * IMPORTANCE_DEFAULT with badges on — the old IMPORTANCE_LOW /
     * badge-off channel left the connected icon invisible in the
     * status bar on the owner's device. A new channel id is used
     * because Android never raises an existing channel's importance.
     */
    private fun buildNotification(): Notification {
        val channelId = "nitrogen_vpn_v2"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            // Retire the old low-importance channel (icon bug above).
            try {
                if (manager.getNotificationChannel("nitrogen_vpn") != null) {
                    manager.deleteNotificationChannel("nitrogen_vpn")
                }
            } catch (_: Exception) {
            }
            if (manager.getNotificationChannel(channelId) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        channelId,
                        "Nitrogen Tunnel VPN",
                        NotificationManager.IMPORTANCE_DEFAULT,
                    ).apply {
                        description =
                            "Shows while the Nitrogen tunnel VPN is active"
                        // Silent: importance is for status-bar/shade
                        // visibility, never for alerting.
                        setSound(null, null)
                        enableVibration(false)
                        setShowBadge(true)
                    },
                )
            }
        }

        val openIntent = PendingIntent.getActivity(
            this,
            2,
            AppActions.openIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, NitrogenVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val status = _status.value
        val headline = when (status.state) {
            TunnelState.CONNECTED -> "VPN connected"
            TunnelState.CONNECTING -> "Connecting…"
            TunnelState.ERROR -> "Connection error"
            TunnelState.DISCONNECTED -> "VPN"
        }
        val locked = config?.locked == true ||
            ovpnProfile?.locked == true ||
            sshProfile?.locked == true ||
            xrayProfile?.locked == true ||
            wgProfile?.locked == true
        val resolverCount = config?.resolvers?.size ?: 1
        // Record/resolver/transport summary; locked profiles redact
        // every profile detail (speeds below are generic counters).
        val details = if (locked) {
            "Locked profile · details hidden"
        } else if (xrayProfile != null) {
            xrayDetailsLabel
        } else if (wgProfile != null) {
            wgDetailsLabel
        } else if (sshProfile != null) {
            sshDetailsLabel
        } else if (ovpnProfile != null) {
            ovpnDetailsLabel
        } else {
            buildString {
                activeRecordType?.let { append("$it · ") }
                if (resolverCount > 1) {
                    append("$resolverCount resolvers · ")
                }
                append(resolverLabel)
                append(" · ").append(transportLabel)
            }
        }
        val speedText = listOf(downSpeedLabel, upSpeedLabel)
            .filter { it.isNotEmpty() }.joinToString("  ")
        val collapsedDetails = when {
            status.state == TunnelState.CONNECTED && speedText.isNotEmpty() ->
                "$details  ·  $speedText"
            status.state == TunnelState.ERROR &&
                status.message.isNotBlank() && !locked ->
                    com.trigco.nitrogen.core.SafeError
                        .sanitize(status.message)
            else -> details
        }

        // Preset colors (Dynamic -> emerald fallback), dark/light
        // from the saved theme mode, system night mode for System.
        // Notification surface follows the SYSTEM shade, not the
        // app theme: app-dark + system-light gave light text on a
        // light shade (owner screenshot). System night decides.
        val dark = (resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val scheme = presetScheme(ThemePrefs.loadPreset(this), dark)
            ?: presetScheme(ColorPreset.NitrogenEmerald, dark)!!

        fun tintBackground(views: RemoteViews, id: Int, color: Int) {
            // Background tint keeps the drawable's rounded shape;
            // pre-API-31 the emerald fallback drawables show.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                views.setColorStateList(
                    id, "setBackgroundTintList",
                    ColorStateList.valueOf(color),
                )
            }
        }

        fun fillCommon(
            views: RemoteViews,
            rootId: Int,
            logoId: Int,
            headlineId: Int,
            detailsId: Int,
            chronometerId: Int,
            disconnectId: Int,
            detailsText: String,
        ) {
            tintBackground(views, rootId, scheme.surfaceContainerLow.toArgb())
            tintBackground(views, logoId, scheme.primaryContainer.toArgb())
            views.setTextViewText(headlineId, headline)
            views.setTextColor(headlineId, scheme.onSurface.toArgb())
            views.setTextViewText(detailsId, detailsText)
            views.setTextColor(detailsId, scheme.onSurfaceVariant.toArgb())
            val showChronometer = status.state == TunnelState.CONNECTED &&
                connectedSinceMs > 0L
            views.setViewVisibility(
                chronometerId,
                if (showChronometer) View.VISIBLE else View.GONE,
            )
            if (showChronometer) {
                // Chronometer base is elapsed-realtime based.
                val base = SystemClock.elapsedRealtime() -
                    (System.currentTimeMillis() - connectedSinceMs)
                views.setChronometer(chronometerId, base, null, true)
                views.setTextColor(
                    chronometerId, scheme.onSurfaceVariant.toArgb(),
                )
            }
            tintBackground(views, disconnectId, scheme.primary.toArgb())
            views.setTextColor(disconnectId, scheme.onPrimary.toArgb())
            views.setOnClickPendingIntent(disconnectId, stopIntent)
        }

        val collapsed = RemoteViews(
            packageName, R.layout.notification_collapsed,
        ).apply {
            fillCommon(
                this,
                R.id.notif_collapsed_root,
                R.id.notif_collapsed_logo,
                R.id.notif_collapsed_headline,
                R.id.notif_collapsed_details,
                R.id.notif_collapsed_chronometer,
                R.id.notif_collapsed_disconnect,
                collapsedDetails,
            )
        }
        val expanded = RemoteViews(
            packageName, R.layout.notification_expanded,
        ).apply {
            fillCommon(
                this,
                R.id.notif_expanded_root,
                R.id.notif_expanded_logo,
                R.id.notif_expanded_headline,
                R.id.notif_expanded_details,
                R.id.notif_expanded_chronometer,
                R.id.notif_expanded_disconnect,
                details,
            )
            val connected = status.state == TunnelState.CONNECTED
            setViewVisibility(
                R.id.notif_expanded_speed_row,
                if (connected) View.VISIBLE else View.GONE,
            )
            setTextViewText(
                R.id.notif_expanded_down,
                downSpeedLabel.ifEmpty { "↓ —" },
            )
            setTextColor(
                R.id.notif_expanded_down, scheme.primary.toArgb(),
            )
            setTextViewText(
                R.id.notif_expanded_up,
                upSpeedLabel.ifEmpty { "↑ —" },
            )
            setTextColor(
                R.id.notif_expanded_up, scheme.tertiary.toArgb(),
            )
            val connecting = status.state == TunnelState.CONNECTING
            setViewVisibility(
                R.id.notif_expanded_progress,
                if (connecting) View.VISIBLE else View.GONE,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setColorStateList(
                    R.id.notif_expanded_progress,
                    "setIndeterminateTintList",
                    ColorStateList.valueOf(scheme.primary.toArgb()),
                )
            }
            tintBackground(
                this, R.id.notif_expanded_open,
                scheme.secondaryContainer.toArgb(),
            )
            setTextColor(
                R.id.notif_expanded_open,
                scheme.onSecondaryContainer.toArgb(),
            )
            setOnClickPendingIntent(R.id.notif_expanded_open, openIntent)
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        // Redacted lock-screen version: state only, no details,
        // for locked and unlocked profiles alike.
        val publicVersion = if (Build.VERSION.SDK_INT >=
            Build.VERSION_CODES.O
        ) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }.setSmallIcon(R.drawable.ic_stat_nitrogen)
            .setContentTitle("Nitrogen Tunnel")
            .setContentText(headline)
            .build()

        builder
            // Small icon on EVERY build, incl. custom RemoteViews:
            // alpha-only white Shield N silhouette for the status bar.
            .setSmallIcon(R.drawable.ic_stat_nitrogen)
            .setLargeIcon(
                Icon.createWithResource(this, R.drawable.ic_logo_mark),
            )
            .setContentTitle("Nitrogen Tunnel — $headline")
            .setContentText(collapsedDetails)
            .setCustomContentView(collapsed)
            .setCustomBigContentView(expanded)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            // Accent only; never colorized (that can wash the
            // custom surface and small icon out on some OEM skins).
            .setColor(scheme.primary.toArgb())
            .setColorized(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .apply {
                // Elapsed connected time rendered by the system
                // chronometer — no per-second updates needed.
                if (status.state == TunnelState.CONNECTED &&
                    connectedSinceMs > 0L
                ) {
                    setWhen(connectedSinceMs)
                    setShowWhen(true)
                    setUsesChronometer(true)
                } else {
                    setShowWhen(false)
                    setUsesChronometer(false)
                }
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(
                Notification.FOREGROUND_SERVICE_IMMEDIATE,
            )
        }
        return builder.build()
    }

    companion object {
        private const val TAG = "NitrogenVPN"
        private const val MAX_RESTART_ATTEMPTS = 10
        const val ACTION_STOP = "com.trigco.nitrogen.STOP"
        const val EXTRA_DOMAIN = "domain"
        const val EXTRA_PUBLIC_KEY = "publicKey"
        const val EXTRA_RESOLVER = "resolver"
        const val EXTRA_RESOLVERS = "resolvers"
        const val EXTRA_TRANSPORT = "transport"
        const val EXTRA_RECORD_TYPES = "recordTypes"
        const val EXTRA_MTU = "mtu"
        const val EXTRA_BUFFER = "bufferSizeKb"
        const val EXTRA_DNS_WORKERS = "dnsWorkers"
        const val EXTRA_SMART = "smartTransport"
        const val EXTRA_QUIC = "quicTransport"
        const val EXTRA_SMART_RECORD = "smartRecord"
        const val EXTRA_LOCKED = "locked"
        const val EXTRA_PROFILE_TYPE = "profileType"
        const val EXTRA_OVPN_PROFILE = "ovpnProfile"
        private const val NOTIFICATION_ID = 1
        // Distinct DNS-engine SOCKS (SlowDNS transport and
        // Xray-over-DNS combo socks5 target). Not the app
        // SOCKS 1080, not the combo relay 1082.
        private const val SLOWDNS_TRANSPORT_PORT = 1081
        private const val MAX_SLOWDNS_RESTARTS = 5
        private const val PREFS = "nitrogen_vpn_service"
        private const val KEY_AUTO_RESTART_AT = "auto_restart_at"
        private const val KEY_AUTO_RESTART_COUNT =
            "auto_restart_count"
        private const val KEY_LAST_CONFIG = "last_config"
        private const val KEY_LAST_TYPE = "last_type"
        private const val KEY_TERMINAL_ERROR_MSG =
            "terminal_error_msg"
        private const val KEY_TERMINAL_ERROR_AT =
            "terminal_error_at"

        @Volatile
        private var activeOvpnClient: OpenVpnClient? = null

        @Volatile
        private var activeOvpnRelay: OpenVpnRelay? = null

        /** (bytesDown, bytesUp) for live OpenVPN speed, or null. */
        fun ovpnByteTotals(): Pair<Long, Long>? =
            activeOvpnClient?.byteTotals()
                ?: activeOvpnRelay?.let { it.bytesDown to it.bytesUp }

        @Volatile
        private var activeSshEngine: SshEngine? = null

        /** (bytesDown, bytesUp) for live SSH speed, or null. */
        fun sshByteTotals(): Pair<Long, Long>? =
            activeSshEngine?.let {
                it.bytesDown.get() to it.bytesUp.get()
            }

        fun xrayByteTotals(): Pair<Long, Long>? = XrayEngine.byteTotals()

        fun wgByteTotals(): Pair<Long, Long>? = WireGuardEngine.byteTotals()

        /** Host-key fingerprint seen by the live SSH session. */
        fun sshSeenFingerprint(): String =
            activeSshEngine?.seenFingerprint.orEmpty()

        // Companion-object state: survives UI/activity recreation.
        private val _status = MutableStateFlow(TunnelStatus())
        val status: StateFlow<TunnelStatus> = _status
    }
}
