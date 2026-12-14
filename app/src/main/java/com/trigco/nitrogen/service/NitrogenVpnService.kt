package com.trigco.nitrogen.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.trigco.nitrogen.MainActivity
import com.trigco.nitrogen.R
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
 * Hardened against auto-disconnect: START_STICKY, foreground service
 * with a live notification, survives task removal, and restarts with
 * the last saved config if the system kills and recreates it.
 */
class NitrogenVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null

    @Volatile
    private var running = false

    // Resolver failover state (mirrors GoTunnelEngine): the selected
    // resolvers are tried in order, primary first; if the Go core
    // errors before a session is established, the next resolver is
    // started. Once connected, no resolver switching happens.
    @Volatile
    private var config: VpnConfig? = null

    @Volatile
    private var resolverIndex = 0

    @Volatile
    private var sessionEstablished = false

    @Volatile
    private var switchingResolver = false

    @Volatile
    private var userStopped = false

    private data class VpnConfig(
        val domain: String,
        val publicKey: String,
        val resolvers: List<String>,
        val transport: String,
        val recordTypes: List<String>,
    ) {
        fun toJson(resolver: String): String = JSONObject().apply {
            put("domain", domain)
            put("publicKey", publicKey)
            put("resolver", resolver)
            put("transport", transport)
            put("recordTypes", JSONArray(recordTypes))
            put("socksAddr", "127.0.0.1:1080")
            // 6s per record type so failover stays fast.
            put("connectTimeoutSeconds", 6)
        }.toString()

        fun toSavedJson(): String = JSONObject().apply {
            put("domain", domain)
            put("publicKey", publicKey)
            put("resolvers", JSONArray(resolvers))
            put("transport", transport)
            put("recordTypes", JSONArray(recordTypes))
        }.toString()
    }

    @Volatile
    private var resolverLabel: String = "8.8.8.8"

    @Volatile
    private var transportLabel: String = "UDP"

    @Volatile
    private var activeRecordType: String? = null

    private val callback = object : Callback {
        override fun onState(state: String, message: String, recordType: String) {
            // Ignore callbacks from the attempt we are tearing down
            // while switching resolvers.
            if (switchingResolver) return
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
                    sessionEstablished = true
                    _status.value = TunnelStatus(
                        TunnelState.CONNECTED,
                        activeRecordType = type,
                        message = "Connected via ${type ?: "DNS"} · " +
                            "$transportLabel · resolver $resolverLabel",
                    )
                }
                Mobile.StateError -> {
                    if (!sessionEstablished && tryNextResolver(message)) {
                        updateNotification()
                        return
                    }
                    _status.value = TunnelStatus(TunnelState.ERROR, message = message)
                }
                else -> {
                    if (_status.value.state != TunnelState.ERROR) {
                        _status.value = TunnelStatus(message = message)
                    }
                }
            }
            updateNotification()
        }
    }

    /**
     * Starts the Go core with the next selected resolver after a
     * pre-connect error. The TUN interface stays up; tun2socks keeps
     * pointing at the same local SOCKS endpoint. Returns false when
     * no resolvers remain.
     */
    private fun tryNextResolver(errorMessage: String): Boolean {
        val cfg = config ?: return false
        if (userStopped) return false
        if (resolverIndex + 1 >= cfg.resolvers.size) return false
        resolverIndex += 1
        val next = cfg.resolvers[resolverIndex]
        resolverLabel = next
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = "Resolver failed ($errorMessage), trying $next…",
        )
        switchingResolver = true
        return try {
            try { Mobile.stop() } catch (_: Exception) {}
            Mobile.start(cfg.toJson(next), callback)
            true
        } catch (_: Exception) {
            false
        } finally {
            switchingResolver = false
        }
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
        resolverIndex = 0
        sessionEstablished = false

        if (running && Mobile.isRunning()) {
            startForegroundWithNotification()
            return START_STICKY
        }

        startForegroundWithNotification()
        try {
            resolverLabel = cfg.resolvers.firstOrNull() ?: "8.8.8.8"
            transportLabel = cfg.transport.uppercase()
            _status.value = TunnelStatus(
                TunnelState.CONNECTING,
                message = "Connecting via $resolverLabel ($transportLabel)…",
            )
            updateNotification()
            Mobile.start(cfg.toJson(resolverLabel), callback)

            val builder = Builder()
                .setSession("Nitrogen Tunnel")
                .addAddress("10.10.10.2", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("8.8.8.8")
                .setMtu(1500)
                .setBlocking(false)
            try {
                builder.addDisallowedApplication(packageName)
            } catch (_: PackageManager.NameNotFoundException) {
            }
            tun = builder.establish()
                ?: throw IllegalStateException("VPN permission not granted")
            Mobile.startTun(tun!!.detachFd().toLong())
            tun = null
            running = true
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
        userStopped = true
        running = false
        sessionEstablished = false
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
            domain = intent.getStringExtra(EXTRA_DOMAIN) ?: "v.nitrogen.bond",
            publicKey = intent.getStringExtra(EXTRA_PUBLIC_KEY) ?: "",
            resolvers = resolvers,
            transport = intent.getStringExtra(EXTRA_TRANSPORT) ?: "udp",
            recordTypes = (intent.getStringExtra(EXTRA_RECORD_TYPES) ?: "TXT")
                .split(",").map { it.trim() }.filter { it.isNotEmpty() },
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
                domain = obj.optString("domain", "v.nitrogen.bond"),
                publicKey = obj.optString("publicKey", ""),
                resolvers = resolvers,
                transport = obj.optString("transport", "udp"),
                recordTypes = stringList("recordTypes").ifEmpty { listOf("TXT") },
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
        val details = "Mode VPN · ${activeRecordType ?: "—"} · " +
            "$transportLabel · resolver $resolverLabel"

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        builder
            .setContentTitle("Nitrogen Tunnel — $headline")
            .setContentText(details)
            .setStyle(Notification.BigTextStyle().bigText("$details\n${status.message}"))
            .setSmallIcon(R.drawable.ic_stat_nitrogen)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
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
        const val ACTION_STOP = "com.trigco.nitrogen.STOP"
        const val EXTRA_DOMAIN = "domain"
        const val EXTRA_PUBLIC_KEY = "publicKey"
        const val EXTRA_RESOLVER = "resolver"
        const val EXTRA_RESOLVERS = "resolvers"
        const val EXTRA_TRANSPORT = "transport"
        const val EXTRA_RECORD_TYPES = "recordTypes"
        private const val NOTIFICATION_ID = 1
        private const val PREFS = "nitrogen_vpn_service"
        private const val KEY_LAST_CONFIG = "last_config"

        // Companion-object state: survives UI/activity recreation.
        private val _status = MutableStateFlow(TunnelStatus())
        val status: StateFlow<TunnelStatus> = _status
    }
}
