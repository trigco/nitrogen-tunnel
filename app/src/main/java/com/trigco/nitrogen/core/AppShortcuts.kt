package com.trigco.nitrogen.core

import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import com.trigco.nitrogen.R
import com.trigco.nitrogen.model.TunnelProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Launcher shortcuts (v0.8.16). Static shortcuts in
 * res/xml/shortcuts.xml cover the cold-install case; these dynamic
 * shortcuts reuse the same IDs, so publishing them replaces the
 * static entries with state/profile-aware labels and ranking:
 *
 *  - connected:    Disconnect first, Connect relabelled "Connected"
 *  - disconnected: Connect first, Disconnect relabelled "Disconnected"
 *  - no profile:   Add Profile first
 *
 * Dynamic shortcuts cannot be published disabled (the platform
 * rejects them), so the inapplicable action stays enabled but
 * relabelled to the current state; tapping it just opens the app
 * (connect only fires while disconnected, disconnect only while
 * active — see PendingAppAction handling in NitrogenApp).
 *
 * Locked profiles never leak record/resolver into labels.
 */
object AppShortcuts {
    const val ID_CONNECT = "shortcut_connect"
    const val ID_DISCONNECT = "shortcut_disconnect"
    const val ID_ADD_PROFILE = "shortcut_add_profile"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Last published signature; publishing is rate-limited by the OS. */
    @Volatile
    private var lastSignature: String? = null

    /** Refresh from a caller that already has the profile (UI/tile). */
    fun refresh(context: Context, profile: TunnelProfile) {
        val appContext = context.applicationContext
        val status = TunnelController.activeStatus()
        val active = TunnelController.isActive(status)
        val signature = buildString {
            append(active).append('|').append(status.state).append('|')
            append(profile.isConfigured).append('|').append(profile.locked)
            append('|').append(profile.name).append('|')
            append(profile.mode).append('|')
            append(profile.profileType).append('|')
            append(profile.ovpnMode).append('|')
            if (!profile.locked && !profile.isVpnEngine) {
                append(status.activeRecordType).append('|')
                append(profile.activeResolvers().firstOrNull()?.address)
                append('|').append(profile.recordTypes.size)
            }
        }
        if (signature == lastSignature) return

        val detail = detailLabel(profile, status)
        val connect = shortcut(
            appContext, ID_CONNECT,
            shortLabel = if (active) "Connected" else "Connect",
            longLabel = when {
                active -> "Connected — $detail"
                profile.isConfigured -> "Connect — $detail"
                else -> "Connect (add a profile first)"
            },
            iconRes = R.drawable.ic_shortcut_connect,
            action = AppActions.ACTION_CONNECT,
            rank = when {
                active -> 1
                profile.isConfigured -> 0
                else -> 1
            },
        )
        val disconnect = shortcut(
            appContext, ID_DISCONNECT,
            shortLabel = if (active) "Disconnect" else "Disconnected",
            longLabel = if (active) {
                "Disconnect — $detail"
            } else {
                "Disconnected — tap Connect to start"
            },
            iconRes = R.drawable.ic_shortcut_disconnect,
            action = AppActions.ACTION_DISCONNECT,
            rank = if (active) 0 else 2,
        )
        val addProfile = shortcut(
            appContext, ID_ADD_PROFILE,
            shortLabel = "Add Profile",
            longLabel = if (profile.isConfigured) {
                "Add or replace profile"
            } else {
                "Add Profile — DNS tunnel or OpenVPN"
            },
            iconRes = R.drawable.ic_shortcut_add_profile,
            action = AppActions.ACTION_ADD_PROFILE,
            rank = if (profile.isConfigured) 2 else 0,
        )

        try {
            val manager = appContext.getSystemService(ShortcutManager::class.java)
                ?: return
            val shortcuts = listOf(connect, disconnect, addProfile)
                .sortedBy { it.rank }
                .take(manager.maxShortcutCountPerActivity.coerceAtLeast(1))
            if (manager.setDynamicShortcuts(shortcuts)) {
                lastSignature = signature
            }
        } catch (_: Exception) {
            // Rate-limited or launcher without shortcut support:
            // static shortcuts still work; retry on next change.
        }
    }

    /** Refresh from a caller without the profile (VPN service). */
    fun refreshAsync(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            try {
                refresh(appContext, TunnelController.loadProfile(appContext))
            } catch (_: Exception) {
            }
        }
    }

    private fun detailLabel(
        profile: TunnelProfile,
        status: TunnelStatus,
    ): String = when {
        !profile.isConfigured -> "no profile yet"
        profile.locked -> "Locked profile"
        profile.isSsh -> "SSH · " +
            SshConfig.modeLabel(profile.sshMode)
        profile.isXray -> "Xray · " + profile.xrayCombo
        profile.isWireGuard -> "WireGuard · UDP"
        profile.isOpenVpn -> "OpenVPN · " + when (profile.ovpnMode) {
            com.trigco.nitrogen.model.OvpnMode.DIRECT -> "Direct"
            com.trigco.nitrogen.model.OvpnMode.HTTP_PROXY ->
                "HTTP proxy"
            com.trigco.nitrogen.model.OvpnMode.SOCKS5 -> "SOCKS5"
            com.trigco.nitrogen.model.OvpnMode.SSL_SNI -> "SSL/SNI"
        }
        else -> buildString {
            append(profile.mode.name)
            val record = status.activeRecordType
                ?: com.trigco.nitrogen.model.RecordTypes.orderedForConnect(
                    profile.recordTypes, profile.favoriteRecordTypes,
                ).firstOrNull()
            if (record != null) append(" · ").append(record)
            profile.activeResolvers().firstOrNull()?.let {
                append(" · ").append(it.address)
            }
        }
    }

    private fun shortcut(
        context: Context,
        id: String,
        shortLabel: String,
        longLabel: String,
        iconRes: Int,
        action: String,
        rank: Int,
    ): ShortcutInfo = ShortcutInfo.Builder(context, id)
        .setShortLabel(shortLabel)
        .setLongLabel(longLabel)
        .setIcon(Icon.createWithResource(context, iconRes))
        .setIntent(AppActions.intent(context, action))
        .setRank(rank)
        .build()
}
