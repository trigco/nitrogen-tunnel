package com.trigco.nitrogen.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.trigco.nitrogen.R
import com.trigco.nitrogen.core.AppActions
import com.trigco.nitrogen.core.AppLog
import com.trigco.nitrogen.core.AppShortcuts
import com.trigco.nitrogen.core.GoTunnelEngine
import com.trigco.nitrogen.core.TunnelActionResult
import com.trigco.nitrogen.core.TunnelController
import com.trigco.nitrogen.core.TunnelState
import com.trigco.nitrogen.model.TunnelProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Quick Settings tile (v0.8.16): one-tap connect/disconnect from the
 * shade, through the same [TunnelController] path as the in-app
 * button — identical guards (profile/HWID/expiry/server-locked).
 *
 *  - No profile: tile stays INACTIVE with an "Add profile" subtitle;
 *    tapping opens the app straight into the Add Profile wizard.
 *  - VPN permission not granted yet: tapping opens the app, which
 *    runs the system consent dialog and then connects.
 *  - Long-press opens the app (platform default for app tiles).
 *
 * The icon is a monochrome expressive Shield N (the system tints
 * tile icons); state is carried by shape/alpha variants — outline
 * (off), outline + chasing arc (connecting), solid with the N
 * knocked out (connected) — swapped on every state refresh.
 */
class NitrogenTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartListening() {
        super.onStartListening()
        scope.launch {
            val profile = TunnelController.loadProfile(this@NitrogenTileService)
            updateTile(profile)
            AppShortcuts.refresh(this@NitrogenTileService, profile)
        }
    }

    override fun onClick() {
        super.onClick()
        // Locked device: the system unlocks first, then runs this.
        if (isLocked) {
            unlockAndRun { toggleFromTile() }
        } else {
            toggleFromTile()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun toggleFromTile() {
        scope.launch {
            val profile = TunnelController.loadProfile(this@NitrogenTileService)
            // Immediate feedback while guards/revalidation run.
            updateTile(profile, optimistic = if (TunnelController.isAnyActive()) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE)
            val outcome = TunnelController.toggle(
                this@NitrogenTileService, profileOverride = profile,
            )
            AppLog.add("tile", "Tile toggle -> ${outcome.result}")
            when (outcome.result) {
                TunnelActionResult.NoProfile ->
                    openApp(AppActions.ACTION_ADD_PROFILE)
                TunnelActionResult.NeedsVpnPermission ->
                    openApp(AppActions.ACTION_CONNECT)
                TunnelActionResult.NeedsEngineDownload ->
                    // Engine sheet lives in the app; opening it
                    // runs connect again into the download sheet.
                    openApp(AppActions.ACTION_CONNECT)
                TunnelActionResult.Started,
                TunnelActionResult.Stopped,
                TunnelActionResult.AlreadyActive,
                TunnelActionResult.AlreadyOff -> Unit
                else -> {
                    if (outcome.message.isNotBlank()) {
                        Toast.makeText(
                            this@NitrogenTileService,
                            outcome.message,
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    openApp(action = null)
                }
            }
            updateTile(profile)
            AppShortcuts.refresh(this@NitrogenTileService, profile)
            requestRefresh(this@NitrogenTileService)
        }
    }

    private fun updateTile(profile: TunnelProfile, optimistic: Int? = null) {
        val tile = qsTile ?: return
        val vpnStatus = NitrogenVpnService.status.value
        val socksStatus = GoTunnelEngine.sharedStatus.value
        val status = when {
            TunnelController.isActive(vpnStatus) -> vpnStatus
            TunnelController.isActive(socksStatus) -> socksStatus
            else -> TunnelController.statusFor(profile)
        }
        val connected = status.state == TunnelState.CONNECTED
        val connecting = status.state == TunnelState.CONNECTING ||
            (optimistic == Tile.STATE_ACTIVE && !connected)

        tile.state = when {
            optimistic != null -> optimistic
            connected || connecting -> Tile.STATE_ACTIVE
            // No profile still gets INACTIVE (not UNAVAILABLE): the
            // tap must stay live so it can open the wizard.
            else -> Tile.STATE_INACTIVE
        }
        tile.label = "Nitrogen Tunnel"
        tile.icon = Icon.createWithResource(
            this,
            when {
                connected -> R.drawable.ic_tile_connected
                connecting -> R.drawable.ic_tile_connecting
                else -> R.drawable.ic_tile_off
            },
        )

        val subtitle = when {
            !profile.isConfigured && !connected && !connecting ->
                "Add profile"
            profile.locked -> "Locked profile"
            profile.isXray -> "Xray · " + profile.xrayCombo
            profile.isWireGuard -> "WireGuard · UDP"
            profile.isSsh -> "SSH"
            profile.isOpenVpn && (connected || connecting) ->
                "OpenVPN · " + when (profile.ovpnMode) {
                    com.trigco.nitrogen.model.OvpnMode.DIRECT ->
                        "Direct"
                    com.trigco.nitrogen.model.OvpnMode.HTTP_PROXY ->
                        "HTTP proxy"
                    com.trigco.nitrogen.model.OvpnMode.SOCKS5 ->
                        "SOCKS5"
                    com.trigco.nitrogen.model.OvpnMode.SSL_SNI ->
                        "SSL/SNI"
                }
            profile.isOpenVpn && profile.isConfigured ->
                "OpenVPN · " + when (profile.ovpnMode) {
                    com.trigco.nitrogen.model.OvpnMode.DIRECT ->
                        "Direct"
                    com.trigco.nitrogen.model.OvpnMode.HTTP_PROXY ->
                        "HTTP proxy"
                    com.trigco.nitrogen.model.OvpnMode.SOCKS5 ->
                        "SOCKS5"
                    com.trigco.nitrogen.model.OvpnMode.SSL_SNI ->
                        "SSL/SNI"
                }
            connected -> buildString {
                append(profile.mode.name)
                status.activeRecordType?.let { append(" · ").append(it) }
                profile.activeResolvers().firstOrNull()?.let {
                    append(" · ").append(it.address)
                }
            }
            connecting -> "Connecting…"
            profile.isConfigured -> buildString {
                append(profile.mode.name)
                com.trigco.nitrogen.model.RecordTypes.orderedForConnect(
                    profile.recordTypes, profile.favoriteRecordTypes,
                ).firstOrNull()?.let {
                    append(" · ").append(it)
                }
                profile.activeResolvers().firstOrNull()?.let {
                    append(" · ").append(it.address)
                }
            }
            else -> "Add profile"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = when {
                connected -> "Connected"
                connecting -> "Connecting"
                else -> "Off"
            }
        }
        tile.contentDescription = when {
            connected -> "Nitrogen Tunnel connected, $subtitle. Tap to disconnect."
            connecting -> "Nitrogen Tunnel connecting. Tap to cancel."
            !profile.isConfigured ->
                "Nitrogen Tunnel, no profile yet. Tap to add a profile."
            else -> "Nitrogen Tunnel off, $subtitle. Tap to connect."
        }
        tile.updateTile()
    }

    private fun openApp(action: String?) {
        val intent = if (action != null) {
            AppActions.intent(this, action)
        } else {
            AppActions.openIntent(this)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // API 34+: startActivityAndCollapse(Intent) is deprecated
            // and throws for background starts; PendingIntent form.
            val pending = PendingIntent.getActivity(
                this,
                action?.hashCode() ?: 0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /**
         * Ask the system to rebind the tile so onStartListening
         * refreshes state/subtitle/icon. Called on tunnel status
         * changes from the VPN service, the UI and the controller.
         * No-op (and harmless) when the tile is not added.
         */
        fun requestRefresh(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(
                        context.applicationContext,
                        NitrogenTileService::class.java,
                    ),
                )
            } catch (_: Exception) {
            }
        }
    }
}
