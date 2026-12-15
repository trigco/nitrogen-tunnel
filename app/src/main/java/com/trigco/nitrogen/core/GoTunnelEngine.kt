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
 * The Go bridge probes every selected resolver x record-type
 * combination in parallel (resolvers primary-first, record types
 * favorites-first) and the first established session wins; if the
 * winner drops it fails over to the next combination internally.
 */
class GoTunnelEngine : TunnelEngine {
    private val _status = MutableStateFlow(TunnelStatus())
    override val status: StateFlow<TunnelStatus> = _status

    @Volatile
    private var profile: TunnelProfile? = null

    @Volatile
    private var userStopped = false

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
                    // CONNECTED; its message names the exact record
                    // type + resolver combination that won the probe.
                    TunnelState.CONNECTED,
                    activeRecordType = recordType.uppercase().ifEmpty { null },
                    message = message.ifBlank {
                        "Connected via ${recordType.uppercase()}"
                    } + " · SOCKS5 127.0.0.1:1080",
                )
                Mobile.StateDisconnected -> {
                    if (_status.value.state != TunnelState.ERROR) {
                        _status.value = TunnelStatus(message = message)
                    }
                }
                Mobile.StateError -> {
                    if (!userStopped) {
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
        startTunnel(profile)
    }

    override suspend fun stop() {
        userStopped = true
        try {
            Mobile.stop()
        } catch (_: Exception) {
        }
        _status.value = TunnelStatus()
    }

    private fun startTunnel(profile: TunnelProfile) {
        // All selected resolvers, primary first: the Go core probes
        // resolver x record-type combinations in parallel.
        val resolvers = profile.activeResolvers().map { it.address }
        val config = JSONObject().apply {
            put("domain", profile.domain)
            put("publicKey", profile.publicKey)
            put("resolver", resolvers.firstOrNull() ?: profile.resolver)
            put("resolvers", JSONArray(resolvers))
            put("transport", profile.transport.name.lowercase())
            put(
                "recordTypes",
                JSONArray(
                    RecordTypes.orderedForConnect(
                        profile.recordTypes,
                        profile.favoriteRecordTypes,
                    ),
                ),
            )
            // 0 = adaptive MTU in the engine (1400->1232->1000->512
            // per session, stepping down also when a session connects
            // but carries no downstream data); a fixed value caps
            // every session. Per-resolver health reasons (no-data /
            // truncated / empty-responses / error-responses) come
            // back in the connected status message.
            put("mtu", profile.mtu)
            put("socksAddr", "127.0.0.1:1080")
            // 6s probe window per combination round.
            put("connectTimeoutSeconds", 6)
        }
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = "Probing ${resolvers.size} resolver(s) x " +
                "${profile.recordTypes.size} record type(s) (${profile.transport})…",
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
