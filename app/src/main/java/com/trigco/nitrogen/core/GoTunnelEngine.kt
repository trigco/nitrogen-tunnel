package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.RecordTypes
import com.trigco.nitrogen.model.TunnelProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import mobile.Callback
import mobile.Mobile
import org.json.JSONArray
import org.json.JSONObject

/**
 * Real tunnel engine backed by the Go VayDNS core (our fork,
 * github.com/trigco/vaydns) compiled with gomobile into
 * app/libs/vaydns.aar. Connect starts a real DNS tunnel session and a
 * local SOCKS endpoint at 127.0.0.1:1080; state changes come from the
 * Go core's session callbacks, never simulated.
 *
 * Record types are tried in order by the Go bridge (failover on
 * timeout). Resolvers: the primary is tried first; if the tunnel
 * errors before connecting, the next selected resolver is tried.
 */
class GoTunnelEngine : TunnelEngine {
    private val _status = MutableStateFlow(TunnelStatus())
    override val status: StateFlow<TunnelStatus> = _status

    @Volatile
    private var profile: TunnelProfile? = null

    @Volatile
    private var resolverIndex = 0

    @Volatile
    private var userStopped = false

    @Volatile
    private var currentResolver: String = ""

    private val callback = object : Callback {
        override fun onState(state: String, message: String, recordType: String) {
            when (state) {
                Mobile.StateConnecting -> _status.value = TunnelStatus(
                    TunnelState.CONNECTING,
                    activeRecordType = recordType.uppercase().ifEmpty { null },
                    message = message,
                )
                Mobile.StateConnected -> _status.value = TunnelStatus(
                    // Only the Go session-established callback may set
                    // CONNECTED; the message names the exact record
                    // type, transport and resolver that worked.
                    TunnelState.CONNECTED,
                    activeRecordType = recordType.uppercase().ifEmpty { null },
                    message = "Connected via " +
                        "${recordType.uppercase().ifEmpty { "DNS" }} · " +
                        "${profile?.transport?.name ?: ""} · resolver " +
                        "$currentResolver · SOCKS5 127.0.0.1:1080",
                )
                Mobile.StateDisconnected -> {
                    if (_status.value.state != TunnelState.ERROR) {
                        _status.value = TunnelStatus(message = message)
                    }
                }
                Mobile.StateError -> {
                    if (!tryNextResolver(message)) {
                        _status.value = TunnelStatus(TunnelState.ERROR, message = message)
                    }
                }
            }
        }
    }

    override suspend fun start(profile: TunnelProfile) {
        if (profile.recordTypes.isEmpty()) {
            _status.value = TunnelStatus(
                TunnelState.ERROR,
                message = "Select at least one record type first",
            )
            return
        }
        this.profile = profile
        userStopped = false
        resolverIndex = 0
        startWithResolver(profile, resolverIndex)
    }

    override suspend fun stop() {
        userStopped = true
        try {
            Mobile.stop()
        } catch (_: Exception) {
        }
        _status.value = TunnelStatus()
    }

    private fun tryNextResolver(errorMessage: String): Boolean {
        val current = profile ?: return false
        if (userStopped) return false
        val resolvers = current.activeResolvers()
        if (resolverIndex + 1 >= resolvers.size) return false
        resolverIndex += 1
        val next = resolvers[resolverIndex]
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = "Resolver failed ($errorMessage), trying ${next.name} ${next.address}…",
        )
        return try {
            Mobile.stop()
            startWithResolver(current, resolverIndex)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun startWithResolver(profile: TunnelProfile, index: Int) {
        val resolvers = profile.activeResolvers()
        val resolver = resolvers.getOrNull(index)?.address ?: profile.resolver
        currentResolver = resolver
        val config = JSONObject().apply {
            put("domain", profile.domain)
            put("publicKey", profile.publicKey)
            put("resolver", resolver)
            put("transport", profile.transport.name.lowercase())
            put("recordTypes", JSONArray(RecordTypes.orderedForConnect(profile.recordTypes)))
            put("socksAddr", "127.0.0.1:1080")
            // 6s per type: with all 36 selected the worst case is
            // ~3.5 minutes, not half an hour.
            put("connectTimeoutSeconds", 6)
        }
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = "Connecting via $resolver (${profile.transport})…",
        )
        try {
            Mobile.start(config.toString(), callback)
        } catch (e: Exception) {
            _status.value = TunnelStatus(
                TunnelState.ERROR,
                message = e.message ?: "Failed to start tunnel",
            )
        }
    }
}
