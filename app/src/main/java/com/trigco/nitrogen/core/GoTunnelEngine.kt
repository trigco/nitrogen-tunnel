package com.trigco.nitrogen.core

import android.content.Context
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
    // Process-wide status (v0.8.16): the Quick Settings tile, launcher
    // shortcuts and TunnelController must see SOCKS state even when
    // the UI/ViewModel that started it is gone, mirroring
    // NitrogenVpnService.status for VPN mode. Every instance shares
    // the companion flow; [shared] is the instance entry points use.
    private val _status: MutableStateFlow<TunnelStatus>
        get() = sharedStatusFlow
    override val status: StateFlow<TunnelStatus> = sharedStatusFlow

    @Volatile
    private var profile: TunnelProfile? = null

    private var userStopped: Boolean
        get() = sharedUserStopped
        set(value) {
            sharedUserStopped = value
        }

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
            // Keep QS tile + dynamic shortcuts in sync even when the
            // UI is closed (SOCKS has no foreground service to do it).
            appContext?.let { context ->
                try {
                    com.trigco.nitrogen.service.NitrogenTileService
                        .requestRefresh(context)
                    AppShortcuts.refreshAsync(context)
                } catch (_: Exception) {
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
        // Usage snapshot before the Go counters vanish.
        appContext?.let { UsageReporter.onDisconnect(it) }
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
            put("bufferSizeKB", profile.bufferSizeKb)
            put("dnsWorkers", profile.dnsWorkers)
            put("smartTransport", profile.smartTransport)
            put("quicTransport", profile.quicTransport)
            put("smartRecord", profile.smartRecord.lowercase())
            put("socksAddr", "127.0.0.1:1080")
            // 6s probe window per combination round.
            put("connectTimeoutSeconds", 6)
        }
        _status.value = TunnelStatus(
            TunnelState.CONNECTING,
            message = if (profile.quicTransport) {
                "Connecting QUIC transport (${profile.smartRecord})…"
            } else if (profile.smartTransport) {
                "Connecting smart transport (${profile.smartRecord})…"
            } else {
                "Probing ${resolvers.size} resolver(s) x " +
                    "${profile.recordTypes.size} record type(s) (${profile.transport})…"
            },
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

    companion object {
        private val sharedStatusFlow = MutableStateFlow(TunnelStatus())

        /** SOCKS tunnel status, readable from tile/shortcuts/service. */
        val sharedStatus: StateFlow<TunnelStatus> = sharedStatusFlow

        @Volatile
        private var sharedUserStopped = false

        /** The one engine instance all entry points start/stop. */
        val shared: GoTunnelEngine by lazy { GoTunnelEngine() }

        /**
         * Application context for tile/shortcut refreshes on SOCKS
         * state changes; set by TunnelController / MainViewModel.
         */
        @Volatile
        var appContext: Context? = null
    }
}
