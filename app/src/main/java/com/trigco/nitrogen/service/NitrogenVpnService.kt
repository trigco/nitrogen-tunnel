package com.trigco.nitrogen.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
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
 */
class NitrogenVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null

    private val callback = object : Callback {
        override fun onState(state: String, message: String, recordType: String) {
            _status.value = when (state) {
                Mobile.StateConnecting -> TunnelStatus(
                    TunnelState.CONNECTING,
                    activeRecordType = recordType.uppercase().ifEmpty { null },
                    message = message,
                )
                Mobile.StateConnected -> TunnelStatus(
                    TunnelState.CONNECTED,
                    activeRecordType = recordType.uppercase().ifEmpty { null },
                    message = "VPN active - all traffic via DNS tunnel",
                )
                Mobile.StateError -> TunnelStatus(TunnelState.ERROR, message = message)
                else -> TunnelStatus(message = message)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTunnel()
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        try {
            val config = JSONObject().apply {
                put("domain", intent?.getStringExtra(EXTRA_DOMAIN) ?: "v.nitrogen.bond")
                put("publicKey", intent?.getStringExtra(EXTRA_PUBLIC_KEY) ?: "")
                put("resolver", intent?.getStringExtra(EXTRA_RESOLVER) ?: "8.8.8.8")
                put("transport", intent?.getStringExtra(EXTRA_TRANSPORT) ?: "udp")
                put(
                    "recordTypes",
                    JSONArray(
                        (intent?.getStringExtra(EXTRA_RECORD_TYPES) ?: "TXT")
                            .split(",").filter { it.isNotBlank() }
                    )
                )
                put("socksAddr", "127.0.0.1:1080")
                put("connectTimeoutSeconds", 20)
            }
            _status.value = TunnelStatus(TunnelState.CONNECTING, message = "Starting VPN...")
            Mobile.start(config.toString(), callback)

            val builder = Builder()
                .setSession("Nitrogen Tunnel")
                .addAddress("10.10.10.2", 32)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("8.8.8.8")
                .setMtu(1500)
            try {
                builder.addDisallowedApplication(packageName)
            } catch (_: PackageManager.NameNotFoundException) {
            }
            tun = builder.establish()
                ?: throw IllegalStateException("VPN permission not granted")
            Mobile.startTun(tun!!.detachFd().toLong())
            tun = null
        } catch (e: Exception) {
            _status.value = TunnelStatus(
                TunnelState.ERROR,
                message = e.message ?: "VPN start failed",
            )
            stopTunnel()
            stopSelf()
        }
        return START_STICKY
    }

    private fun stopTunnel() {
        try { Mobile.stopTun() } catch (_: Exception) {}
        try { Mobile.stop() } catch (_: Exception) {}
        tun?.close()
        tun = null
        if (_status.value.state != TunnelState.ERROR) {
            _status.value = TunnelStatus()
        }
    }

    override fun onRevoke() {
        stopTunnel()
        stopSelf()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val channelId = "nitrogen_vpn"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(channelId, "Nitrogen Tunnel VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder
            .setContentTitle("Nitrogen Tunnel")
            .setContentText("VPN connected via DNS tunnel")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.trigco.nitrogen.STOP"
        const val EXTRA_DOMAIN = "domain"
        const val EXTRA_PUBLIC_KEY = "publicKey"
        const val EXTRA_RESOLVER = "resolver"
        const val EXTRA_TRANSPORT = "transport"
        const val EXTRA_RECORD_TYPES = "recordTypes"
        private const val NOTIFICATION_ID = 1
        private val _status = MutableStateFlow(TunnelStatus())
        val status: StateFlow<TunnelStatus> = _status
    }
}
