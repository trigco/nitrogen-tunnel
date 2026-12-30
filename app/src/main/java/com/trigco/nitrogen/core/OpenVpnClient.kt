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
    private var connectedSinceMsInternal: Long = 0

    /** Connected-since of whichever attempt is live. */
    val connectedSinceMs: Long
        get() = activeChild?.connectedSinceMs
            ?: connectedSinceMsInternal

    @Volatile
    private var userStopped = false

    /** Second-attempt client (auth fallback), if running. */
    @Volatile
    private var activeChild: OpenVpnClient? = null

    @Volatile
    private var authFailed = false

    /** True while a further credential pair remains to try. */
    @Volatile
    private var authRetryPending = false

    private val hasAltPair: Boolean
        get() = profile.ovpnAltUsername.isNotBlank() &&
            profile.ovpnAltPassword.isNotBlank() &&
            (profile.ovpnAltUsername != profile.ovpnUsername ||
                profile.ovpnAltPassword != profile.ovpnPassword)

    /**
     * Blocking connect; run on a dedicated thread. On an auth
     * failure with a second credential pair available, retries
     * ONCE with that pair (fresh core instance) before any error
     * reaches the UI.
     */
    fun run(relayPort: Int?) {
        authRetryPending = hasAltPair
        val firstAuthFailed = runAttempt(relayPort)
        authRetryPending = false
        if (!firstAuthFailed || userStopped || !hasAltPair) return
        onStatus(
            TunnelStatus(
                TunnelState.CONNECTING,
                message = connectingMessage(),
            ),
        )
        val child = OpenVpnClient(
            service,
            profile.copy(
                ovpnUsername = profile.ovpnAltUsername,
                ovpnPassword = profile.ovpnAltPassword,
                ovpnAltUsername = "",
                ovpnAltPassword = "",
            ),
            onStatus,
        )
        activeChild = child
        if (userStopped) {
            child.stopClient()
            onStatus(TunnelStatus(message = "Disconnected"))
            return
        }
        child.runAttempt(relayPort)
    }

    /** One connect attempt. Returns true on auth failure. */
    private fun runAttempt(relayPort: Int?): Boolean {
        return try {
            runInternal(relayPort)
        } catch (t: Throwable) {
            if (userStopped) {
                onStatus(TunnelStatus(message = "Disconnected"))
                false
            } else if (authFailed && authRetryPending) {
                true
            } else {
                if (profile.locked) {
                    // Locked: event/class name only, no detail
                    // that could carry host or credential text.
                    Log.e(TAG, "core failure: " +
                        t.javaClass.simpleName)
                } else {
                    Log.e(TAG, "core failure", t)
                }
                onStatus(
                    TunnelStatus(
                        TunnelState.ERROR,
                        message = if (profile.locked) {
                            "OpenVPN connection failed."
                        } else {
                            t.message
                                ?: "OpenVPN core failed to start."
                        },
                    ),
                )
                authFailed
            }
        }
    }

    private fun runInternal(relayPort: Int?): Boolean {
        val config = ClientAPI_Config().apply {
            content = OpenVpnConfig.prepareForCore(profile, relayPort)
            guiVersion = "Nitrogen Tunnel"
            // Compression follows the config (proven path):
            // full only when the config asks for it, otherwise
            // decompress-only so a pushed compress cannot break
            // framing the config never negotiated.
            setCompressionMode(
                if (OpenVpnConfig.hasCompression(
                        profile.ovpnConfig,
                    )
                ) {
                    "yes"
                } else {
                    "asym"
                },
            )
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
                    message = if (profile.locked) {
                        "OpenVPN config error."
                    } else {
                        "OpenVPN config error: ${eval.message}"
                    },
                ),
            )
            return false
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
                        message = if (profile.locked) {
                            "OpenVPN credentials error."
                        } else {
                            "OpenVPN credentials error: " +
                                status.message
                        },
                    ),
                )
                return false
            }
        }
        onStatus(
            TunnelStatus(
                TunnelState.CONNECTING,
                message = connectingMessage(),
            ),
        )
        val status = connect()
        val authError = authFailed ||
            status.status.contains("AUTH", true) ||
            status.message.contains("auth", true)
        if (userStopped) {
            onStatus(TunnelStatus(message = "Disconnected"))
            return false
        }
        if (status.error && authError && authRetryPending) {
            // Second pair gets its chance; no error flash.
            return true
        }
        if (status.error) {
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
                        profile.locked ->
                            "OpenVPN connection failed."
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
        return status.error && authError
    }

    fun stopClient() {
        userStopped = true
        activeChild?.stopClient()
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
        if (profile.locked) {
            // Locked profile: event NAME only — info can carry
            // host/credential detail and must never be logged.
            Log.i(TAG, "event=$name")
        } else {
            Log.i(TAG, "event=$name info=$info error=${event.error}")
        }
        if (name.contains("AUTH_FAILED", true) ||
            (event.fatal && name.contains("AUTH", true))
        ) {
            authFailed = true
        }
        when {
            name == "CONNECTED" -> {
                if (connectedSinceMsInternal == 0L) {
                    connectedSinceMsInternal =
                        System.currentTimeMillis()
                }
                onStatus(
                    TunnelStatus(
                        TunnelState.CONNECTED,
                        message = connectedMessage(),
                    ),
                )
            }
            event.fatal -> {
                if (!userStopped &&
                    !(authFailed && authRetryPending)
                ) {
                    onStatus(
                        TunnelStatus(
                            TunnelState.ERROR,
                            message = if (profile.locked) {
                                "OpenVPN connection failed."
                            } else {
                                listOf(name, info)
                                    .filter { it.isNotBlank() }
                                    .joinToString(": ")
                            },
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
                connectedSinceMsInternal = 0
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
            if (!profile.locked) Log.w(TAG, "addAddress $address/$prefixLength: ${e.message}")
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
            if (!profile.locked) Log.w(TAG, "addRoute $address/$prefixLength: ${e.message}")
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
            if (!profile.locked) Log.w(TAG, "excludeRoute $address: ${e.message}")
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
                if (!profile.locked) Log.w(TAG, "addDnsServer $server: ${e.message}")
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
    fun byteTotals(): Pair<Long, Long>? =
        activeChild?.byteTotals() ?: ownByteTotals()

    private fun ownByteTotals(): Pair<Long, Long>? = try {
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
