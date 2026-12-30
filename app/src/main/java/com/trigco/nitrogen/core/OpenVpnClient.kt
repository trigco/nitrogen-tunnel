package com.trigco.nitrogen.core

import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.util.Log
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.TunnelProfile
import net.openvpn.ovpn3.ClientAPI_Config
import net.openvpn.ovpn3.ClientAPI_Event
import net.openvpn.ovpn3.ClientAPI_LogInfo
import net.openvpn.ovpn3.ClientAPI_OpenVPNClient
import net.openvpn.ovpn3.ClientAPI_ProvideCreds

/**
 * OpenVPN3 core adapter (v0.8.48) hosted inside Nitrogen's single
 * [VpnService]. The core drives TUN setup through tun-builder
 * callbacks; we translate them into VpnService.Builder calls so
 * addresses/routes/DNS come from the user's config + server push,
 * never hardcoded. DNS override from the profile wins over pushed
 * DNS; with no pushed DNS and no override we add a public resolver
 * inside the tunnel so DNS cannot leak to the carrier.
 */
class OpenVpnClient(
    private val service: VpnService,
    private val profile: TunnelProfile,
    private val onStatus: (TunnelStatus) -> Unit,
) : ClientAPI_OpenVPNClient() {

    private var builder: VpnService.Builder? = null
    private var dnsServers = mutableListOf<String>()
    private var searchDomains = mutableListOf<String>()
    private var mtu = 0
    private var sessionName = "Nitrogen Tunnel"

    @Volatile
    var connectedSinceMs: Long = 0
        private set

    @Volatile
    private var userStopped = false

    /** Blocking connect; run on a dedicated thread. */
    fun run(relayPort: Int?) {
        try {
            runInternal(relayPort)
        } catch (t: Throwable) {
            if (userStopped) {
                onStatus(TunnelStatus(message = "Disconnected"))
            } else {
                Log.e(TAG, "core failure", t)
                onStatus(
                    TunnelStatus(
                        TunnelState.ERROR,
                        message = t.message
                            ?: "OpenVPN core failed to start.",
                    ),
                )
            }
        }
    }

    private fun runInternal(relayPort: Int?) {
        val config = ClientAPI_Config().apply {
            content = OpenVpnConfig.prepareForCore(profile, relayPort)
            guiVersion = "Nitrogen Tunnel"
            setCompressionMode("yes")
            setEnableLegacyAlgorithms(true)
            setEnableNonPreferredDCAlgorithms(true)
            setAllowLocalLanAccess(true)
            setGoogleDnsFallback(false)
            setSynchronousDnsLookup(true)
            connTimeout = 30
            if (!OpenVpnConfig.hasClientCert(profile.ovpnConfig)) {
                setDisableClientCert(true)
            }
        }
        val eval = eval_config(config)
        if (eval.error) {
            onStatus(
                TunnelStatus(
                    TunnelState.ERROR,
                    message = "OpenVPN config error: ${eval.message}",
                ),
            )
            return
        }
        if (!eval.autologin) {
            val creds = ClientAPI_ProvideCreds().apply {
                username = profile.ovpnUsername
                password = profile.ovpnPassword
                cachePassword = true
            }
            val status = provide_creds(creds)
            if (status.error) {
                onStatus(
                    TunnelStatus(
                        TunnelState.ERROR,
                        message = "OpenVPN credentials error: " +
                            status.message,
                    ),
                )
                return
            }
        }
        onStatus(
            TunnelStatus(
                TunnelState.CONNECTING,
                message = connectingMessage(),
            ),
        )
        val status = connect()
        if (userStopped) {
            onStatus(TunnelStatus(message = "Disconnected"))
        } else if (status.error) {
            onStatus(
                TunnelStatus(
                    TunnelState.ERROR,
                    message = when {
                        status.status.contains(
                            "AUTH", true,
                        ) || status.message.contains(
                            "auth", true,
                        ) -> "Server rejected the login " +
                            "(auth failed). Try another city."
                        status.message.contains(
                            "timeout", true,
                        ) || status.status.contains(
                            "TIMEOUT", true,
                        ) -> "Server did not reply (timeout). " +
                            "It may be blocked or down — " +
                            "try TCP or another city."
                        status.message.isNotBlank() ->
                            "OpenVPN: ${status.message}"
                        else -> "OpenVPN connection failed " +
                            "(${status.status})."
                    },
                ),
            )
        } else {
            onStatus(TunnelStatus(message = "Disconnected"))
        }
    }

    fun stopClient() {
        userStopped = true
        try {
            stop()
        } catch (_: Exception) {
        }
    }

    private fun connectingMessage(): String {
        if (profile.locked) return "Connecting locked profile…"
        val mode = when (profile.ovpnMode) {
            OvpnMode.DIRECT -> "Direct"
            OvpnMode.HTTP_PROXY -> "HTTP proxy"
            OvpnMode.SOCKS5 -> "SOCKS5"
            OvpnMode.SSL_SNI -> "SSL/SNI"
        }
        return "Connecting OpenVPN ($mode)…"
    }

    private fun connectedMessage(): String {
        if (profile.locked) return "Connected"
        val info = try {
            connection_info()
        } catch (_: Exception) {
            null
        }
        val server = info?.serverHost.orEmpty()
        val proto = info?.serverProto.orEmpty().uppercase()
        return buildString {
            append("Connected via OpenVPN")
            if (proto.isNotEmpty()) append(" · $proto")
            if (server.isNotEmpty()) append(" · $server")
        }
    }

    // ---- core callbacks ----------------------------------------------

    override fun event(event: ClientAPI_Event) {
        val name = event.name.orEmpty()
        val info = event.info.orEmpty()
        Log.i(TAG, "event=$name info=$info error=${event.error}")
        when {
            name == "CONNECTED" -> {
                if (connectedSinceMs == 0L) {
                    connectedSinceMs = System.currentTimeMillis()
                }
                onStatus(
                    TunnelStatus(
                        TunnelState.CONNECTED,
                        message = connectedMessage(),
                    ),
                )
            }
            event.fatal -> {
                if (!userStopped) {
                    onStatus(
                        TunnelStatus(
                            TunnelState.ERROR,
                            message = listOf(name, info)
                                .filter { it.isNotBlank() }
                                .joinToString(": "),
                        ),
                    )
                }
            }
            name == "RECONNECTING" || name == "CONNECTING" ||
                name == "WAIT" || name == "AUTH" ||
                name == "GET_CONFIG" || name == "ASSIGN_IP" ||
                name == "ADD_ROUTES" -> {
                if (!userStopped) {
                    onStatus(
                        TunnelStatus(
                            TunnelState.CONNECTING,
                            message = connectingMessage(),
                        ),
                    )
                }
            }
            name == "DISCONNECTED" -> {
                connectedSinceMs = 0
                if (!userStopped) {
                    onStatus(TunnelStatus(message = "Disconnected"))
                }
            }
        }
    }

    override fun log(logInfo: ClientAPI_LogInfo) {
        val text = logInfo.text.orEmpty().trim()
        if (text.isEmpty()) return
        if (profile.locked) {
            Log.i(TAG, "core log (locked profile, hidden)")
        } else {
            Log.i(TAG, text)
            AppLog.add("openvpn", text)
        }
    }

    override fun socket_protect(
        socket: Int,
        remote: String?,
        ipv6: Boolean,
    ): Boolean = service.protect(socket)

    // ---- tun builder --------------------------------------------------

    override fun tun_builder_new(): Boolean {
        builder = service.Builder()
        dnsServers = mutableListOf()
        searchDomains = mutableListOf()
        mtu = 0
        return true
    }

    override fun tun_builder_set_layer(layer: Int): Boolean = layer == 3

    override fun tun_builder_set_remote_address(
        address: String?,
        ipv6: Boolean,
    ): Boolean = true

    override fun tun_builder_add_address(
        address: String?,
        prefixLength: Int,
        gateway: String?,
        ipv6: Boolean,
        net30: Boolean,
    ): Boolean {
        if (address.isNullOrEmpty()) return false
        return try {
            builder?.addAddress(address, prefixLength)
            true
        } catch (e: Exception) {
            Log.w(TAG, "addAddress $address/$prefixLength: ${e.message}")
            false
        }
    }

    override fun tun_builder_set_route_metric_default(
        metric: Int,
    ): Boolean = true

    override fun tun_builder_reroute_gw(
        ipv4: Boolean,
        ipv6: Boolean,
        flags: Long,
    ): Boolean {
        return try {
            if (ipv4) builder?.addRoute("0.0.0.0", 0)
            if (ipv6) builder?.addRoute("::", 0)
            true
        } catch (e: Exception) {
            Log.w(TAG, "reroute_gw: ${e.message}")
            false
        }
    }

    override fun tun_builder_add_route(
        address: String?,
        prefixLength: Int,
        metric: Int,
        ipv6: Boolean,
    ): Boolean {
        if (address.isNullOrEmpty()) return false
        return try {
            builder?.addRoute(address, prefixLength)
            true
        } catch (e: Exception) {
            Log.w(TAG, "addRoute $address/$prefixLength: ${e.message}")
            false
        }
    }

    override fun tun_builder_exclude_route(
        address: String?,
        prefixLength: Int,
        metric: Int,
        ipv6: Boolean,
    ): Boolean {
        if (address.isNullOrEmpty()) return true
        if (Build.VERSION.SDK_INT < 33) return true
        return try {
            builder?.excludeRoute(
                android.net.IpPrefix(
                    java.net.InetAddress.getByName(address),
                    prefixLength,
                ),
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "excludeRoute $address: ${e.message}")
            true
        }
    }

    override fun tun_builder_add_dns_server(
        address: String?,
        ipv6: Boolean,
    ): Boolean {
        if (!address.isNullOrEmpty()) dnsServers += address
        return true
    }

    override fun tun_builder_add_search_domain(
        domain: String?,
    ): Boolean {
        if (!domain.isNullOrEmpty()) searchDomains += domain
        return true
    }

    override fun tun_builder_set_mtu(mtu: Int): Boolean {
        this.mtu = mtu
        return true
    }

    override fun tun_builder_set_session_name(name: String?): Boolean {
        if (!name.isNullOrEmpty()) sessionName = name
        return true
    }

    override fun tun_builder_establish(): Int {
        val b = builder ?: return -1
        b.setSession(sessionName)
        b.setBlocking(false)
        val effectiveMtu = when {
            profile.ovpnMtu in 576..1500 -> profile.ovpnMtu
            mtu in 576..1500 -> mtu
            else -> 1400
        }
        try {
            b.setMtu(effectiveMtu)
        } catch (_: Exception) {
        }
        // DNS: profile override wins; else server-pushed; else a
        // public resolver inside the tunnel (never carrier DNS).
        val override = profile.ovpnDnsOverride.trim()
        val dns = when {
            override.isNotEmpty() -> listOf(override)
            dnsServers.isNotEmpty() -> dnsServers
            else -> listOf("8.8.8.8")
        }
        for (server in dns) {
            try {
                b.addDnsServer(server)
            } catch (e: Exception) {
                Log.w(TAG, "addDnsServer $server: ${e.message}")
            }
        }
        for (domain in searchDomains) {
            try {
                b.addSearchDomain(domain)
            } catch (_: Exception) {
            }
        }
        try {
            b.addDisallowedApplication(service.packageName)
        } catch (_: PackageManager.NameNotFoundException) {
        }
        val tun = b.establish() ?: return -1
        return tun.detachFd()
    }

    override fun tun_builder_persist(): Boolean = false

    override fun tun_builder_teardown(disconnect: Boolean) {
        builder = null
    }

    /** (bytesDown, bytesUp) from the TUN, for live speed. */
    fun byteTotals(): Pair<Long, Long>? = try {
        val stats = tun_stats()
        // InterfaceStats in = received from TUN (upload from the
        // device), out = written to TUN (download to the device).
        stats.bytesOut to stats.bytesIn
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TAG = "OpenVpnClient"
    }
}
