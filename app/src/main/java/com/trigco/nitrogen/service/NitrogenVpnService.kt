package com.trigco.nitrogen.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.Context
import android.net.VpnService
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.util.Log
import com.trigco.nitrogen.MainActivity
import com.trigco.nitrogen.R
import com.trigco.nitrogen.core.EngineDiagnostics
import com.trigco.nitrogen.core.TunnelState
import com.trigco.nitrogen.core.TunnelStatus
import kotlinx.coroutines.flow.MutableStateFlow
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
        /** Locked .nit profile: hide resolver/record/transport everywhere. */
        val locked: Boolean = false,
    ) {
        /** TUN interface MTU: Auto uses the max the engine tries. */
        fun effectiveTunMtu(): Int = if (mtu == 0) 1400 else mtu

        fun toJson(): String = JSONObject().apply {
            put("domain", domain)
            put("publicKey", publicKey)
            // Primary for older cores; full list for parallel probing.
            put("resolver", resolvers.firstOrNull() ?: "8.8.8.8")
            put("resolvers", JSONArray(resolvers))
            put("transport", transport)
            put("recordTypes", JSONArray(recordTypes))
            put("mtu", mtu)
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
    private var speedLabel: String = ""

    private val speedPoller = object : Runnable {
        override fun run() {
            if (_status.value.state != TunnelState.CONNECTED) return
            // Fetch off the main thread; refresh notification after.
            Thread {
                val bps = EngineDiagnostics.totalDownBps()
                speedLabel = bps?.let {
                    "↓ " + EngineDiagnostics.formatRate(it)
                } ?: ""
                watchdogHandler.post { updateNotification() }
            }.start()
            // Throttled: one notification refresh per 5 s at most.
            watchdogHandler.postDelayed(this, 5_000)
        }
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
                        if (config?.locked != true) {
                            watchdogHandler.removeCallbacks(speedPoller)
                            watchdogHandler.post(speedPoller)
                        }
                    }
                    sessionEstablished = true
                    restartAttempts = 0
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
        }
    }

    /**
     * Watchdog restart with backoff (3s, 6s, 12s, ... capped 60s).
     * The TUN interface and tun2socks stay up; only the Go tunnel
     * core is restarted, so apps see a brief stall, not a VPN drop.
     * Gives up after [MAX_RESTART_ATTEMPTS] and surfaces the error.
     */
    private fun scheduleCoreRestart(reason: String) {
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

        val cfg = configFromIntent(intent) ?: lastSavedConfig()
        if (cfg == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        config = cfg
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
            Mobile.startTun(tun!!.detachFd().toLong())
            tun = null
        } catch (e: Exception) {
            running = false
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
        connectedSinceMs = 0L
        speedLabel = ""
        watchdogHandler.removeCallbacks(speedPoller)
        Log.i(TAG, "stopTunnel userStopped=$userStopped running=$running")
        userStopped = true
        running = false
        sessionEstablished = false
        cancelWatchdog()
        releaseLocks()
        try { Mobile.stopTun() } catch (_: Exception) {}
        try { Mobile.stop() } catch (_: Exception) {}
        tun?.close()
        tun = null
        if (_status.value.state != TunnelState.ERROR) {
            _status.value = TunnelStatus()
        }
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
            locked = intent.getBooleanExtra(EXTRA_LOCKED, false),
        )
    }

    private fun saveConfig(configJson: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_CONFIG, configJson)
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

    private fun buildNotification(): Notification {
        val channelId = "nitrogen_vpn"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(channelId) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(
                        channelId,
                        "Nitrogen Tunnel VPN",
                        NotificationManager.IMPORTANCE_LOW,
                    ).apply {
                        description = "Shows while the DNS tunnel VPN is active"
                        setShowBadge(false)
                    },
                )
            }
        }

        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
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
        val locked = config?.locked == true
        val resolverCount = config?.resolvers?.size ?: 1
        // Short summary: record, resolver(s), download rate (from
        // engine diagnostics, refreshed every 5 s).
        val details = if (locked) {
            "Locked profile · details hidden"
        } else {
            buildString {
                activeRecordType?.let { append("$it · ") }
                if (resolverCount > 1) {
                    append("$resolverCount resolvers · ")
                }
                append(resolverLabel)
                if (speedLabel.isNotEmpty()) append(" · $speedLabel")
            }
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        builder
            .setContentTitle("Nitrogen Tunnel — $headline")
            .setContentText(details)
            .setStyle(Notification.BigTextStyle().bigText(if (locked) details else "$details\n${status.message}"))
            .setSmallIcon(R.drawable.ic_stat_nitrogen)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .apply {
                // Elapsed connected time (HH:MM:SS) rendered by the
                // system chronometer — no per-second updates needed,
                // which keeps the FGS notification quiet.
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
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(
                Notification.Action.Builder(
                    R.drawable.ic_stat_nitrogen,
                    "Disconnect",
                    stopIntent,
                ).build(),
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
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
        const val EXTRA_LOCKED = "locked"
        private const val NOTIFICATION_ID = 1
        private const val PREFS = "nitrogen_vpn_service"
        private const val KEY_LAST_CONFIG = "last_config"

        // Companion-object state: survives UI/activity recreation.
        private val _status = MutableStateFlow(TunnelStatus())
        val status: StateFlow<TunnelStatus> = _status
    }
}
