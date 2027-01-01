package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.TunnelProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class TunnelState { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

data class TunnelStatus(
    val state: TunnelState = TunnelState.DISCONNECTED,
    val activeRecordType: String? = null,
    val message: String = "",
    /** Named OpenVPN failure stage for the error sheet; null else. */
    val ovpnError: OpenVpnErrorInfo? = null,
)

/**
 * Bridge to the Go VayDNS core (our fork, github.com/trigco/vaydns),
 * built as an Android library with gomobile:
 *
 *   gomobile bind -target=android -o app/libs/vaydns.aar ./mobile
 *
 * The Go `mobile` package (in the fork) is implemented; the AAR still
 * needs to be built with gomobile + NDK and wired in here. Its API
 * (gomobile generates class `mobile.Mobile`):
 *
 *   Mobile.start(configJson, callback)  // non-blocking, throws on bad config
 *   Mobile.stop()                       // blocks until torn down, idempotent
 *   Mobile.isRunning(): Boolean
 *   Mobile.recordTypes(): String        // all 36 types, comma-joined
 *   Mobile.version(): String
 *   callback.onState(state, message, recordType)
 *     // state: "connecting" | "connected" | "disconnected" | "error"
 *     // recordType: active/tried type, lowercase, "" if n/a
 *     // Called on Go goroutines: hop to Main before touching UI state,
 *     // and do not call start()/stop() synchronously from onState.
 *
 * configJson fields: domain, publicKey, resolver (bare IP/host OK;
 * normalized per transport), transport ("udp" | "doh" | "dot"),
 * recordTypes (array, tried in order with failover), socksAddr
 * (default "127.0.0.1:1080"), connectTimeoutSeconds (default 20).
 *
 * Until the AAR is integrated, the stub below simulates the lifecycle
 * so the UI can be developed and tested.
 */
interface TunnelEngine {
    val status: StateFlow<TunnelStatus>
    suspend fun start(profile: TunnelProfile)
    suspend fun stop()
}

class StubTunnelEngine : TunnelEngine {
    private val _status = MutableStateFlow(TunnelStatus())
    override val status: StateFlow<TunnelStatus> = _status

    override suspend fun start(profile: TunnelProfile) {
        _status.value = TunnelStatus(TunnelState.CONNECTING, message = "Resolving via ${profile.resolver}…")
        kotlinx.coroutines.delay(1200)
        _status.value = TunnelStatus(
            TunnelState.CONNECTED,
            activeRecordType = profile.recordTypes.firstOrNull(),
            message = "Stub engine — Go core AAR not integrated yet",
        )
    }

    override suspend fun stop() {
        _status.value = TunnelStatus()
    }
}
