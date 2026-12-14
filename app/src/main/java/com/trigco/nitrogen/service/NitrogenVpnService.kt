package com.trigco.nitrogen.service

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor

/**
 * TUN-mode VPN service. Once the Go core is integrated, packets from
 * the TUN interface are forwarded to the local SOCKS5 endpoint exposed
 * by the VayDNS client (tun2socks), and DNS queries are routed through
 * the selected resolver + record types.
 */
class NitrogenVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTunnel()
            stopSelf()
            return START_NOT_STICKY
        }
        tun = Builder()
            .setSession("Nitrogen Tunnel")
            .addAddress("10.10.10.2", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer("8.8.8.8")
            .setMtu(1500)
            .establish()
        return START_STICKY
    }

    private fun stopTunnel() {
        tun?.close()
        tun = null
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.trigco.nitrogen.STOP"
    }
}
