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

    @Volatile
    private var resolverLabel: String = "8.8.8.8"

    @Volatile
    private var transportLabel: String = "UDP"

    @Volatile
    private var activeRecordType: String? = null

    private val callback = object : Callback {
        override fun onState(state: String, message: String, recordType: String) {
            val type = recordType.uppercase().ifEmpty { null }
            if (type != null) activeRecordType = type
            _status.value = when (state) {
                Mobile.StateConnecting -> TunnelStatus(
                    TunnelState.CONNECTING,
                    activeRecordType = type,
                    message = message,
                )
                Mobile.StateConnected -> TunnelStatus(
                    TunnelState.CONNECTED,
                    activeRecordType = type,
                    message = "VPN active - all traffic via DNS tunnel",
                )
                Mobile.StateError -> TunnelStatus(TunnelState.ERROR, message = message)
                else -> TunnelStatus(message = message)
            }
            updateNotification()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTunnel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val configJson = configFromIntent(intent) ?: lastSavedConfig()
        if (configJson == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        saveConfig(configJson)

        if (running && Mobile.isRunning()) {
            startForegroundWithNotification()
            return START_STICKY
        }

        startForegroundWithNotification()
        try {
            val config = JSONObject(configJson)
            resolverLabel = config.optString("resolver", resolverLabel)
            transportLabel = config.optString("transport", "udp").uppercase()
            _status.value = TunnelStatus(TunnelState.CONNECTING, message = "Starting VPN...")
            updateNotification()
            Mobile.start(configJson, callback)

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
        running = false
        try { Mobile.stopTun() } catch (_: Exception) {}
        try { Mobile.stop() } catch (_: Exception) {}
        tun?.close()
        tun = null
        if (_status.value.state != TunnelState.ERROR) {
            _status.value = TunnelStatus()
        }
    }

    private fun configFromIntent(intent: Intent?): String? {
        if (intent == null || !intent.hasExtra(EXTRA_DOMAIN)) return null
        return JSONObject().apply {
            put("domain", intent.getStringExtra(EXTRA_DOMAIN) ?: "v.nitrogen.bond")
            put("publicKey", intent.getStringExtra(EXTRA_PUBLIC_KEY) ?: "")
            put("resolver", intent.getStringExtra(EXTRA_RESOLVER) ?: "8.8.8.8")
            put("transport", intent.getStringExtra(EXTRA_TRANSPORT) ?: "udp")
            put(
                "recordTypes",
                JSONArray(
                    (intent.getStringExtra(EXTRA_RECORD_TYPES) ?: "TXT")
                        .split(",").filter { it.isNotBlank() },
                ),
            )
            put("socksAddr", "127.0.0.1:1080")
            // 6s per record type so failover stays fast.
            put("connectTimeoutSeconds", 6)
        }.toString()
    }

    private fun saveConfig(configJson: String) {
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_CONFIG, configJson)
            .apply()
    }

    private fun lastSavedConfig(): String? =
        getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_LAST_CONFIG, null)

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
