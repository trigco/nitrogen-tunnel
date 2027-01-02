package com.trigco.nitrogen.core

import android.content.Context
import android.content.Intent
import android.net.VpnService
import androidx.core.content.ContextCompat
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.data.DeviceHwid
import com.trigco.nitrogen.data.Hwid
import com.trigco.nitrogen.data.ProfileStore
import com.trigco.nitrogen.data.ServerKeyClient
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.RecordTypes
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.service.NitrogenTileService
import com.trigco.nitrogen.service.NitrogenVpnService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Outcome categories for a controller connect/disconnect/toggle. */
enum class TunnelActionResult {
    /** Tunnel start was dispatched (VPN service or SOCKS engine). */
    Started,

    /** Tunnel stop was dispatched. */
    Stopped,

    /** Connect requested while already connected/connecting. */
    AlreadyActive,

    /** Disconnect requested while already off. */
    AlreadyOff,

    /** No usable profile is set up yet. */
    NoProfile,

    /** Profile is HWID-bound to a different device. */
    HwidMismatch,

    /** Profile expiry has passed. */
    Expired,

    /**
     * VPN mode but Android has not granted VPN permission yet. The
     * caller must surface the system consent dialog — from the tile /
     * a shortcut that means opening the app with
     * [AppActions.ACTION_CONNECT]; the in-app UI launches the
     * VpnService.prepare() intent itself.
     */
    NeedsVpnPermission,

    /** Server-locked profile failed key-service revalidation. */
    ServerValidationFailed,

    /**
     * Panel banned this device (v0.8.55): the last fetched
     * server payload says banned, so no tunnel starts — tile,
     * shortcuts and in-app alike. Server-side the payload also
     * carries no servers/credentials; this is the UX guard.
     */
    AccessBlocked,

    /**
     * OpenVPN profile but the on-demand engine is not downloaded
     * yet. Tile/shortcut callers open the app; the UI shows the
     * one-time download sheet (size + progress), then reconnects.
     */
    NeedsEngineDownload,

    /** Start/stop threw; see [TunnelActionOutcome.message]. */
    Failed,
}

data class TunnelActionOutcome(
    val result: TunnelActionResult,
    val message: String = "",
) {
    val isSuccess: Boolean
        get() = result == TunnelActionResult.Started ||
            result == TunnelActionResult.Stopped ||
            result == TunnelActionResult.AlreadyActive ||
            result == TunnelActionResult.AlreadyOff
}

/**
 * Single connect/disconnect path for every entry point (v0.8.16):
 * the in-app connect button, the Quick Settings tile, launcher
 * shortcuts and the notification Disconnect action all funnel here,
 * so the guards can never drift apart again.
 *
 * Guard order matches the pre-controller UI exactly: no-profile ->
 * HWID binding -> expiry -> (VPN) battery-prompt hook -> VPN
 * permission -> server-locked revalidation -> start. SOCKS mode gets
 * the same server-locked revalidation the VPN path always had.
 *
 * The profile is loaded from [ProfileStore] unless the caller passes
 * its in-memory copy (the UI does, so a just-changed mode/resolver
 * that DataStore has not flushed yet still connects as shown).
 */
object TunnelController {

    fun isActive(status: TunnelStatus): Boolean =
        status.state == TunnelState.CONNECTED ||
            status.state == TunnelState.CONNECTING

    /** Status of whichever engine is active (VPN wins), else VPN's. */
    fun activeStatus(): TunnelStatus {
        val vpn = NitrogenVpnService.status.value
        if (isActive(vpn)) return vpn
        val socks = GoTunnelEngine.sharedStatus.value
        if (isActive(socks)) return socks
        return vpn
    }

    fun isAnyActive(): Boolean =
        isActive(NitrogenVpnService.status.value) ||
            isActive(GoTunnelEngine.sharedStatus.value)

    /**
     * Wait until no engine reports CONNECTED/CONNECTING (bounded).
     * Server-switch taps must await this after disconnect before
     * connecting, or the connect is swallowed as AlreadyActive /
     * toggle disconnects the new attempt (toggle race).
     */
    suspend fun awaitInactive(timeoutMs: Long = 8_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (isAnyActive()) {
            if (System.currentTimeMillis() >= deadline) return false
            delay(100)
        }
        return true
    }

    /** Status the UI shows for [profile]'s mode. OpenVPN/SSH are always VPN. */
    fun statusFor(profile: TunnelProfile): TunnelStatus =
        if (profile.isVpnEngine ||
            profile.mode == TunnelMode.VPN
        ) {
            NitrogenVpnService.status.value
        } else {
            GoTunnelEngine.sharedStatus.value
        }

    suspend fun loadProfile(context: Context): TunnelProfile =
        try {
            ProfileStore(context.applicationContext).load()
        } catch (_: Exception) {
            null
        } ?: TunnelProfile()

    suspend fun toggle(
        context: Context,
        profileOverride: TunnelProfile? = null,
        onBeforeVpnPermission: (() -> Unit)? = null,
    ): TunnelActionOutcome =
        if (isAnyActive()) {
            disconnect(context)
        } else {
            connect(context, profileOverride, onBeforeVpnPermission)
        }

    suspend fun connect(
        context: Context,
        profileOverride: TunnelProfile? = null,
        onBeforeVpnPermission: (() -> Unit)? = null,
    ): TunnelActionOutcome {
        val appContext = context.applicationContext
        GoTunnelEngine.appContext = appContext
        if (isAnyActive()) {
            return TunnelActionOutcome(TunnelActionResult.AlreadyActive)
        }
        val profile = profileOverride ?: loadProfile(appContext)
        // Detailed trace (v0.8.92): tap -> guards -> dispatch ->
        // engine stages -> connected summary. Port only, never
        // host/credential (ConnectLog).
        ConnectLog.tap(profile)

        // Panel ban (v0.8.55): last fetched payload is cached
        // encrypted on device; a banned device never connects,
        // whatever profile/entry point asks. Opening the app
        // refetches, so an unban clears this on next launch.
        val subscription = try {
            DefaultServers.loadCache(appContext)?.subscription
        } catch (_: Exception) {
            null
        }
        if (subscription?.accessBlocked == true) {
            AppLog.add("profile", "Connect refused: access blocked")
            ConnectLog.failed("connect", "guard", "access-blocked")
            return TunnelActionOutcome(
                TunnelActionResult.AccessBlocked,
                subscription.reason.ifBlank {
                    "Access blocked for this device."
                },
            )
        }
        // Expired plan / data limit: default (panel-assigned)
        // servers refuse; the user's own profiles still work.
        if (profile.isDefaultEphemeral &&
            subscription != null &&
            (subscription.isExpired() ||
                subscription.limitReached)
        ) {
            AppLog.add(
                "profile",
                "Connect refused: subscription " +
                    if (subscription.limitReached) {
                        "limit reached"
                    } else {
                        "expired"
                    },
            )
            return TunnelActionOutcome(
                TunnelActionResult.AccessBlocked,
                if (subscription.limitReached) {
                    "Data limit reached for this device."
                } else {
                    "Subscription expired for this device."
                },
            )
        }

        if (!profile.isConfigured) {
            AppLog.add("profile", "Connect refused: no profile set up")
            ConnectLog.failed("connect", "guard", "no-profile")
            return TunnelActionOutcome(
                TunnelActionResult.NoProfile,
                when {
                    profile.isXray ->
                        "Add a profile first — paste a vless:// / " +
                            "vmess:// / trojan:// / ss:// link."
                    profile.isWireGuard ->
                        "Add a profile first — import your .conf file."
                    profile.isSsh ->
                        "Add a profile first — enter your SSH " +
                            "server, or import a .nit file."
                    profile.isOpenVpn ->
                        "Add a profile first — import your .ovpn file."
                    else ->
                        "Add a profile first — import a .nit file or " +
                            "enter your domain and key."
                },
            )
        }
        if (!Hwid.matches(profile.boundHwid, DeviceHwid.current(appContext))) {
            AppLog.add("profile", "Connect refused: HWID mismatch")
            ConnectLog.failed("connect", "guard", "hwid-mismatch")
            return TunnelActionOutcome(
                TunnelActionResult.HwidMismatch,
                "This profile is bound to a different device " +
                    "(HWID mismatch) and cannot connect here.",
            )
        }
        if (profile.isExpired()) {
            AppLog.add("profile", "Connect refused: profile expired")
            ConnectLog.failed("connect", "guard", "expired")
            val expiry = SimpleDateFormat(
                "dd MMM yyyy, hh:mm a", Locale.ENGLISH,
            ).format(Date(profile.expiresAtEpochMs))
            return TunnelActionOutcome(
                TunnelActionResult.Expired,
                "This profile expired on $expiry and cannot connect.",
            )
        }

        if (profile.isOpenVpn) {
            // Validate before any permission prompt: config errors
            // (script/plugin, external cert files, TAP) and the
            // TCP requirement for proxy/payload/SNI modes must be
            // named plainly, not discovered after consent.
            try {
                OpenVpnConfig.parse(profile.ovpnConfig, profile.ovpnMode)
            } catch (e: OpenVpnConfig.ConfigException) {
                AppLog.add("profile", "OpenVPN config refused")
                ConnectLog.failed("connect", "config", "openvpn-config")
                return TunnelActionOutcome(
                    TunnelActionResult.Failed, e.message ?: "Invalid .ovpn config.",
                )
            }
            val proxyError = openVpnProxyError(profile)
            if (proxyError != null) {
                return TunnelActionOutcome(
                    TunnelActionResult.Failed, proxyError,
                )
            }
            if (!OpenVpnEngineManager.isInstalled(appContext)) {
                return TunnelActionOutcome(
                    TunnelActionResult.NeedsEngineDownload,
                    "OpenVPN engine download needed (one time, " +
                        OpenVpnEngineManager.downloadSizeMb() + ").",
                )
            }
        }

        if (profile.isXray) {
            val xrayError = XrayConfig.validate(profile)
            if (xrayError != null) {
                AppLog.add("profile", "Xray config refused")
                ConnectLog.failed("connect", "config", "xray-config")
                return TunnelActionOutcome(
                    TunnelActionResult.Failed, xrayError,
                )
            }
        }

        if (profile.isWireGuard) {
            val wgError = WireGuardConfig.validate(profile)
            if (wgError != null) {
                AppLog.add("profile", "WireGuard config refused")
                ConnectLog.failed("connect", "config", "wireguard-config")
                return TunnelActionOutcome(
                    TunnelActionResult.Failed, wgError,
                )
            }
        }

        if (profile.isSsh) {
            val sshError = SshConfig.validate(profile)
            if (sshError != null) {
                AppLog.add("profile", "SSH config refused")
                ConnectLog.failed("connect", "config", "ssh-config")
                return TunnelActionOutcome(
                    TunnelActionResult.Failed, sshError,
                )
            }
        }

        if (profile.isVpnEngine ||
            profile.mode == TunnelMode.VPN
        ) {
            // UI hook: one-time battery-optimization prompt, shown
            // after the guards pass and before the consent dialog —
            // exactly where the old UI showed it. Tile/shortcut
            // callers pass no hook.
            onBeforeVpnPermission?.invoke()
            if (VpnService.prepare(appContext) != null) {
                ConnectLog.mark(
                    "connect", "vpn-permission",
                    "needed=yes",
                )
                return TunnelActionOutcome(
                    TunnelActionResult.NeedsVpnPermission,
                )
            }
        }

        // Server-locked: revalidate with the key service at most
        // daily; revoked/expired refuses connect. Offline inside the
        // window uses the cached validation.
        if (profile.serverProfileId.isNotEmpty() &&
            !profile.isDefaultEphemeral &&
            ServerKeyClient.needsRevalidation(
                appContext, profile.serverProfileId,
            )
        ) {
            val validateStartMs = System.currentTimeMillis()
            try {
                val key = withContext(Dispatchers.IO) {
                    ServerKeyClient.fetchKey(
                        appContext, profile.serverProfileId,
                    )
                }
                key.fill(0)
                ConnectLog.mark(
                    "connect", "validate",
                    "fetchMs=" +
                        (System.currentTimeMillis() -
                            validateStartMs),
                )
            } catch (e: Exception) {
                ConnectLog.failed(
                    "connect", "validate",
                    e.javaClass.simpleName,
                )
                AppLog.add(
                    "profile",
                    "Server profile validation failed: ${e.message}",
                )
                return TunnelActionOutcome(
                    TunnelActionResult.ServerValidationFailed,
                    e.message ?: "Server profile validation failed.",
                )
            }
        }

        return try {
            if (profile.isVpnEngine ||
                profile.mode == TunnelMode.VPN
            ) {
                ContextCompat.startForegroundService(
                    appContext, vpnStartIntent(appContext, profile),
                )
            } else {
                GoTunnelEngine.shared.start(profile)
            }
            ConnectLog.mark(
                "connect", "dispatch",
                "engine=" +
                    if (profile.isVpnEngine ||
                        profile.mode == TunnelMode.VPN
                    ) {
                        "vpn-service"
                    } else {
                        "socks"
                    },
            )
            refreshSurfaces(appContext, profile)
            // Usage telemetry labels: display names only. The
            // default-server profile name IS "Country · City"
            // (Auto prefixes it); never domain/key/host.
            UsageReporter.onConnect(
                appContext,
                serverLabel = profile.name
                    .removePrefix("Auto · "),
                profileLabel = profile.name,
            )
            TunnelActionOutcome(TunnelActionResult.Started)
        } catch (e: Exception) {
            ConnectLog.failed(
                "connect", "dispatch", e.javaClass.simpleName,
            )
            AppLog.add(
                "tunnel",
                "Connect failed: " + Redact.safeError(
                    profile, e, "connect",
                ),
            )
            TunnelActionOutcome(
                TunnelActionResult.Failed,
                e.message ?: "Failed to start tunnel.",
            )
        }
    }

    suspend fun disconnect(context: Context): TunnelActionOutcome {
        val appContext = context.applicationContext
        GoTunnelEngine.appContext = appContext
        val vpnActive = isActive(NitrogenVpnService.status.value)
        val socksActive = isActive(GoTunnelEngine.sharedStatus.value)
        if (!vpnActive && !socksActive) {
            return TunnelActionOutcome(TunnelActionResult.AlreadyOff)
        }
        // Snapshot usage counters before the engines stop and
        // their counters vanish; flush is async + persisted.
        UsageReporter.onDisconnect(appContext)
        return try {
            if (vpnActive) {
                appContext.startService(
                    Intent(appContext, NitrogenVpnService::class.java)
                        .setAction(NitrogenVpnService.ACTION_STOP),
                )
            }
            if (socksActive) {
                GoTunnelEngine.shared.stop()
            }
            refreshSurfaces(appContext, profile = null)
            TunnelActionOutcome(TunnelActionResult.Stopped)
        } catch (e: Exception) {
            AppLog.add(
                "tunnel",
                "Disconnect failed: " +
                    SafeError.sanitize(e.message),
            )
            TunnelActionOutcome(
                TunnelActionResult.Failed,
                e.message ?: "Failed to stop tunnel.",
            )
        }
    }

    /** VPN service start intent with the exact extras it has always taken. */
    fun vpnStartIntent(context: Context, profile: TunnelProfile): Intent =
        Intent(context, NitrogenVpnService::class.java).apply {
            if (profile.isVpnEngine) {
                // Whole profile as encrypted-at-rest JSON (same
                // encoding ProfileStore persists); the service
                // decodes it and never saves credentials to prefs.
                putExtra(
                    NitrogenVpnService.EXTRA_PROFILE_TYPE,
                    when {
                        profile.isSsh -> "ssh"
                        profile.isXray -> "xray"
                        profile.isWireGuard -> "wireguard"
                        else -> "openvpn"
                    },
                )
                putExtra(
                    NitrogenVpnService.EXTRA_OVPN_PROFILE,
                    ProfileStore(context.applicationContext)
                        .encodeProfileJson(profile),
                )
                putExtra(NitrogenVpnService.EXTRA_LOCKED, profile.locked)
                return@apply
            }
            putExtra(NitrogenVpnService.EXTRA_DOMAIN, profile.domain)
            putExtra(NitrogenVpnService.EXTRA_PUBLIC_KEY, profile.publicKey)
            putExtra(NitrogenVpnService.EXTRA_RESOLVER, profile.resolver)
            // All selected resolvers, primary first, for failover.
            putExtra(
                NitrogenVpnService.EXTRA_RESOLVERS,
                profile.activeResolvers().joinToString(",") { it.address },
            )
            putExtra(
                NitrogenVpnService.EXTRA_TRANSPORT,
                profile.transport.name.lowercase(),
            )
            putExtra(NitrogenVpnService.EXTRA_MTU, profile.mtu)
            putExtra(NitrogenVpnService.EXTRA_BUFFER, profile.bufferSizeKb)
            putExtra(NitrogenVpnService.EXTRA_DNS_WORKERS, profile.dnsWorkers)
            putExtra(NitrogenVpnService.EXTRA_SMART, profile.smartTransport)
            putExtra(NitrogenVpnService.EXTRA_QUIC, profile.quicTransport)
            putExtra(NitrogenVpnService.EXTRA_SMART_RECORD, profile.smartRecord)
            putExtra(NitrogenVpnService.EXTRA_LOCKED, profile.locked)
            putExtra(
                NitrogenVpnService.EXTRA_RECORD_TYPES,
                RecordTypes.orderedForConnect(
                    profile.recordTypes,
                    profile.favoriteRecordTypes,
                ).joinToString(","),
            )
        }

    /** Proxy field validation shared by UI connect + tile. */
    fun openVpnProxyError(profile: TunnelProfile): String? {
        val host = profile.ovpnProxyHost.trim()
        val port = profile.ovpnProxyPort
        return when (profile.ovpnMode) {
            OvpnMode.DIRECT -> null
            OvpnMode.HTTP_PROXY, OvpnMode.SOCKS5 ->
                if (host.isEmpty() || port !in 1..65535) {
                    "Enter the proxy host and port for this mode."
                } else {
                    null
                }
            OvpnMode.SSL_SNI ->
                if (profile.ovpnSni.trim().isEmpty()) {
                    "Enter the SNI hostname for SSL/TLS mode."
                } else if (host.isNotEmpty() && port !in 1..65535) {
                    "Enter the SSL proxy port (or clear the host " +
                        "to wrap straight to the OpenVPN server)."
                } else {
                    null
                }
        }
    }

    /**
     * Nudge the tile + dynamic shortcuts after a state change. The
     * status flows update a beat later (service/engine callbacks), so
     * the service and UI also refresh on every status change; this
     * covers the immediate tap feedback.
     */
    private fun refreshSurfaces(context: Context, profile: TunnelProfile?) {
        try {
            NitrogenTileService.requestRefresh(context)
        } catch (_: Exception) {
        }
        try {
            if (profile != null) {
                AppShortcuts.refresh(context, profile)
            } else {
                AppShortcuts.refreshAsync(context)
            }
        } catch (_: Exception) {
        }
    }
}
