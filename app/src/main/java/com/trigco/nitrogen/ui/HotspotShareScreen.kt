package com.trigco.nitrogen.ui

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.core.HotspotDetector
import com.trigco.nitrogen.core.HotspotInterface
import com.trigco.nitrogen.core.HotspotProxy
import com.trigco.nitrogen.core.RootNat
import com.trigco.nitrogen.core.TunnelState
import com.trigco.nitrogen.ui.theme.LocalPresetPersonality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Hotspot share tool (v0.8.16). Honest copy throughout: Android
 * tethering bypasses the VPN, proxy mode needs a client-side proxy
 * setting, root mode is the only full-route option and runs only
 * on an explicit tap behind the system root prompt.
 */
@Composable
fun HotspotShareScreen(
    tunnelState: TunnelState,
    onConnectTunnel: () -> Unit,
    onClose: () -> Unit,
    /** OpenVPN profile: proxy sockets bind to the VPN network
     *  (through the TUN) instead of the DNS engine SOCKS.
     *  Hotspot sharing works for every profile type. */
    isOpenVpn: Boolean = false,
    isSsh: Boolean = false,
    /** Xray: engine SOCKS at 127.0.0.1:1080, like SSH/DNS. */
    isXray: Boolean = false,
    /** WireGuard: no SOCKS inbound; proxy sockets bind to the
     *  VPN network (through the TUN), like OpenVPN. */
    isWireGuard: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val personality = LocalPresetPersonality.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val proxyState by HotspotProxy.state.collectAsState()
    var hotspot by remember { mutableStateOf<HotspotInterface?>(null) }
    var tunInterface by remember { mutableStateOf<String?>(null) }
    // Last seen values so root-rule cleanup still works after the
    // hotspot/VPN (and their interfaces) have gone down.
    var lastHotspot by remember { mutableStateOf<HotspotInterface?>(null) }
    var lastTunInterface by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableStateOf(0) }
    val rootDetected = remember { RootNat.suDetected() }
    var rootApplied by remember { mutableStateOf(false) }
    var rootBusy by remember { mutableStateOf(false) }
    var rootMessage by remember { mutableStateOf("") }
    var showRootConfirm by remember { mutableStateOf(false) }
    var copiedLabel by remember { mutableStateOf("") }

    // Re-detect while open so turning the hotspot on/off (or the VPN
    // TUN appearing) updates the screen without leaving it.
    LaunchedEffect(refreshTick) {
        while (true) {
            val detected = withContext(Dispatchers.IO) {
                HotspotDetector.detect() to
                    HotspotDetector.detectTunInterface()
            }
            hotspot = detected.first
            tunInterface = detected.second
            if (detected.first != null) lastHotspot = detected.first
            if (detected.second != null) {
                lastTunInterface = detected.second
            }
            delay(3_000)
        }
    }

    val tunnelActive = tunnelState == TunnelState.CONNECTED ||
        tunnelState == TunnelState.CONNECTING

    fun copy(label: String, text: String) {
        clipboard.setText(AnnotatedString(text))
        copiedLabel = label
    }

    fun openHotspotSettings() {
        val intents = listOf(
            Intent("android.settings.TETHER_SETTINGS"),
            Intent().setComponent(
                ComponentName(
                    "com.android.settings",
                    "com.android.settings.TetherSettings",
                ),
            ),
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return
            } catch (_: Exception) {
                // Try the next fallback.
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.background,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            colors.primaryContainer.copy(
                                alpha = personality.backgroundTint,
                            ),
                            colors.background,
                        ),
                        endY = 1000f,
                    ),
                )
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(
                    onClick = onClose,
                    shape = personality.chip(),
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        NitrogenIcons.Close,
                        contentDescription = "Close hotspot share",
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    NitrogenText(
                        "Hotspot share",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NitrogenText(
                        "Share the tunnel with hotspot clients",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                IconBadge(NitrogenIcons.Router, size = 44.dp)
            }

            // Hero: honest framing + live status.
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(personality.heroShape())
                    .background(heroBrush(active = true))
                    .border(
                        1.dp,
                        colors.outline.copy(alpha = 0.35f),
                        personality.heroShape(),
                    ),
            ) {
                Column(
                    Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NitrogenLogoPremium(44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            NitrogenText(
                                when {
                                    proxyState.running ->
                                        "Sharing via proxy"
                                    rootApplied -> "Sharing via root NAT"
                                    else -> "Not sharing yet"
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = heroForeground(),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                            NitrogenText(
                                "Tunnel: " + when (tunnelState) {
                                    TunnelState.CONNECTED -> "connected"
                                    TunnelState.CONNECTING -> "connecting…"
                                    TunnelState.ERROR -> "error"
                                    TunnelState.DISCONNECTED -> "off"
                                } + " · Hotspot: " +
                                    (hotspot?.let {
                                        "${it.name} ${it.address.hostAddress}"
                                    } ?: "not detected"),
                                style = MaterialTheme.typography.bodySmall,
                                color = heroForeground()
                                    .copy(alpha = 0.85f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    NitrogenText(
                        "Android hotspot traffic bypasses the VPN by " +
                            "design — clients normally get your direct " +
                            "connection. Proxy mode below routes clients " +
                            "that set a proxy through Nitrogen; root " +
                            "mode routes the whole hotspot subnet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = heroForeground().copy(alpha = 0.9f),
                    )
                }
            }

            if (!tunnelActive) {
                HotspotCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            NitrogenIcons.Error,
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        NitrogenText(
                            "Connect Nitrogen first — the proxy forwards " +
                                "through the tunnel and refuses traffic " +
                                "while it is off (no direct leak).",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    PillButton(
                        text = "Connect tunnel",
                        icon = NitrogenIcons.Power,
                        height = 54.dp,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onConnectTunnel,
                    )
                }
            }

            // Hotspot detection.
            HotspotCard {
                SectionRow(NitrogenIcons.Router, "1 · Hotspot")
                if (hotspot == null) {
                    NitrogenText(
                        "No hotspot interface detected. Turn on Wi-Fi " +
                            "hotspot (or USB tethering), then this " +
                            "screen picks it up automatically.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    val detected = hotspot!!
                    NitrogenText(
                        "${detected.name} · ${detected.address.hostAddress} " +
                            "· subnet ${detected.subnetCidr}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    NitrogenText(
                        "The proxy binds only to this address and only " +
                            "serves clients inside this subnet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton(
                        text = "Refresh",
                        icon = NitrogenIcons.Refresh,
                        kind = PillKind.Tonal,
                        height = 50.dp,
                        modifier = Modifier.weight(1f),
                        onClick = { refreshTick++ },
                    )
                    PillButton(
                        text = "Hotspot settings",
                        icon = NitrogenIcons.Settings,
                        kind = PillKind.Outlined,
                        height = 50.dp,
                        modifier = Modifier.weight(1.4f),
                        onClick = { openHotspotSettings() },
                    )
                }
            }

            // Proxy mode.
            HotspotCard {
                SectionRow(NitrogenIcons.Share, "2 · Proxy mode (no root)")
                NitrogenText(
                    "SOCKS5 + HTTP CONNECT on one port, forwarded " +
                        "through the " +
                        (when {
                            isOpenVpn -> "OpenVPN"
                            isSsh -> "SSH"
                            isXray -> "Xray"
                            isWireGuard -> "WireGuard"
                            else -> "DNS"
                        }) +
                        " tunnel. Anyone on your hotspot can use " +
                        "it while it runs — stop it when done.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                if (proxyState.running) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = colors.primaryContainer,
                        contentColor = colors.onPrimaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            NitrogenText(
                                proxyState.endpoint,
                                style = MaterialTheme.typography.headlineSmall,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                            NitrogenText(
                                "Host ${proxyState.bindAddress} · " +
                                    "Port ${proxyState.port} · no username/" +
                                    "password · ${proxyState.activeClients} " +
                                    "client(s) now, " +
                                    "${proxyState.totalClients} total · " +
                                    "↑ ${formatBytes(proxyState.bytesUp)} " +
                                    "↓ ${formatBytes(proxyState.bytesDown)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton(
                            text = if (copiedLabel == "endpoint") {
                                "Copied"
                            } else {
                                "Copy IP:port"
                            },
                            icon = NitrogenIcons.Copy,
                            kind = PillKind.Tonal,
                            height = 50.dp,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                copy("endpoint", proxyState.endpoint)
                            },
                        )
                        PillButton(
                            text = "Share details",
                            icon = NitrogenIcons.Share,
                            kind = PillKind.Tonal,
                            height = 50.dp,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val text = "Nitrogen hotspot proxy\n" +
                                    "Host: ${proxyState.bindAddress}\n" +
                                    "Port: ${proxyState.port}\n" +
                                    "Type: SOCKS5 (apps) or HTTP proxy " +
                                    "(Wi-Fi settings)\nNo username/password"
                                copy("instructions", text)
                                val share = Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, text)
                                try {
                                    context.startActivity(
                                        Intent.createChooser(
                                            share, "Share proxy details",
                                        ),
                                    )
                                } catch (_: Exception) {
                                }
                            },
                        )
                    }
                    // Destructive stop keeps the error family
                    // (PillButton has no error kind).
                    Surface(
                        onClick = { HotspotProxy.stop() },
                        shape = RoundedCornerShape(percent = 50),
                        color = colors.error,
                        contentColor = colors.onError,
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                    ) {
                        Row(
                            horizontalArrangement =
                                Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                NitrogenIcons.Power,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            NitrogenText(
                                "Stop proxy",
                                style = MaterialTheme.typography
                                    .labelLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                } else {
                    if (proxyState.lastError.isNotBlank()) {
                        NitrogenText(
                            proxyState.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                    }
                    PillButton(
                        text = when {
                            hotspot == null -> "Waiting for hotspot…"
                            !tunnelActive -> "Connect tunnel first"
                            tunnelState == TunnelState.CONNECTING ->
                                "Start proxy (tunnel connecting)"
                            else -> "Start proxy"
                        },
                        icon = NitrogenIcons.Bolt,
                        height = 54.dp,
                        enabled = hotspot != null && tunnelActive,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            hotspot?.let { detected ->
                                HotspotProxy.start(
                                    detected,
                                    vpnNetworkProvider =
                                        if (isOpenVpn || isWireGuard) {
                                            { vpnNetwork(context) }
                                        } else {
                                            null
                                        },
                                )
                            }
                        },
                    )
                }
                NitrogenText(
                    "Client setup: join this hotspot, then set a proxy —\n" +
                        "• Android/iPhone Wi-Fi settings: Proxy = Manual, " +
                        "host and port above (HTTP CONNECT; covers HTTPS " +
                        "and most apps that honour the system proxy).\n" +
                        "• Apps with SOCKS5 settings (e.g. Telegram): " +
                        "SOCKS5, same host/port, no login.\n" +
                        "• Apps that ignore proxy settings will still " +
                        "use the direct hotspot connection — that is an " +
                        "Android limit, not a Nitrogen setting.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            // Root mode.
            HotspotCard {
                SectionRow(NitrogenIcons.Shield, "3 · Root mode (optional)")
                if (!rootDetected) {
                    NitrogenText(
                        "No root (su) detected on this device, so full-" +
                            "subnet routing is unavailable. Proxy mode " +
                            "above is the no-root route.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    NitrogenText(
                        "Full route: iptables NAT forwards the whole " +
                            "hotspot subnet into the VPN TUN, so clients " +
                            "need no proxy setting. Rules are tagged " +
                            "and removed exactly by the button below. " +
                            "Nothing runs until you tap and approve the " +
                            "system root prompt.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    NitrogenText(
                        "Hotspot: ${hotspot?.subnetCidr ?: "not detected"} · " +
                            "TUN: ${tunInterface ?: "VPN not up"}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (rootMessage.isNotBlank()) {
                        NitrogenText(
                            rootMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PillButton(
                            text = if (rootApplied) {
                                "Root routing on"
                            } else {
                                "Enable root routing"
                            },
                            icon = NitrogenIcons.Shield,
                            height = 52.dp,
                            enabled = !rootBusy && !rootApplied &&
                                hotspot != null && tunInterface != null,
                            modifier = Modifier.weight(1.2f),
                            onClick = { showRootConfirm = true },
                        )
                        PillButton(
                            text = "Remove root rules",
                            icon = NitrogenIcons.Delete,
                            kind = PillKind.Outlined,
                            height = 52.dp,
                            enabled = !rootBusy &&
                                (hotspot ?: lastHotspot) != null &&
                                (tunInterface ?: lastTunInterface) != null,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                val detected = hotspot ?: lastHotspot
                                val tun = tunInterface ?: lastTunInterface
                                if (detected != null && tun != null) {
                                    rootBusy = true
                                    scope.launch {
                                        val result = withContext(
                                            Dispatchers.IO,
                                        ) {
                                            RootNat.runAsRoot(
                                                RootNat.removeCommands(
                                                    detected, tun,
                                                ),
                                            )
                                        }
                                        rootBusy = false
                                        rootApplied = false
                                        rootMessage = if (result.success) {
                                            "Root rules removed."
                                        } else {
                                            "Cleanup: ${result.output}"
                                        }
                                    }
                                }
                            },
                        )
                    }
                    NitrogenText(
                        "Best-effort: some OEM kernels/routing policies " +
                            "still keep tethered traffic off the TUN. " +
                            "If clients lose internet, remove the rules " +
                            "and use proxy mode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }

    if (showRootConfirm) {
        AlertDialog(
            onDismissRequest = { showRootConfirm = false },
            shape = RoundedCornerShape(32.dp),
            containerColor = colors.surfaceContainerHigh,
            icon = {
                IconBadge(
                    NitrogenIcons.Shield, size = 44.dp,
                    container = colors.errorContainer,
                    content = colors.onErrorContainer,
                    accent = colors.error,
                )
            },
            title = {
                NitrogenText(
                    "Enable root routing?",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                NitrogenText(
                    "This asks for root and adds iptables NAT rules " +
                        "routing ${hotspot?.subnetCidr} into " +
                        "${tunInterface ?: "the VPN TUN"}. " +
                        "Rules are tagged \"nitrogen-hotspot\" and " +
                        "the Remove button deletes exactly those " +
                        "rules. No root command runs without this tap " +
                        "and the system root prompt.",
                )
            },
            confirmButton = {
                PillButton(
                    text = "Ask root & enable",
                    icon = NitrogenIcons.Shield,
                    height = 48.dp,
                    onClick = {
                        showRootConfirm = false
                        val detected = hotspot
                        val tun = tunInterface
                        if (detected != null && tun != null) {
                            rootBusy = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    RootNat.runAsRoot(
                                        RootNat.applyCommands(detected, tun),
                                    )
                                }
                                rootBusy = false
                                rootApplied = result.success
                                rootMessage = if (result.success) {
                                    "Root routing enabled for " +
                                        "${detected.subnetCidr} → $tun."
                                } else {
                                    "Root routing failed: ${result.output}"
                                }
                            }
                        }
                    },
                )
            },
            dismissButton = {
                PillButton(
                    text = "Cancel",
                    kind = PillKind.Outlined,
                    height = 48.dp,
                    onClick = { showRootConfirm = false },
                )
            },
        )
    }
}

@Composable
private fun HotspotCard(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    ElevatedCard(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.elevatedCardColors(
            containerColor = colors.surfaceContainer,
            contentColor = colors.onSurface,
        ),
        elevation = CardDefaults.elevatedCardElevation(
            defaultElevation = 2.dp,
        ),
    ) {
        Column(
            Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun SectionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(icon, size = 38.dp, shapeKey = title)
        Spacer(Modifier.width(12.dp))
        NitrogenText(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes B"
    bytes < 1_000_000 -> "${bytes / 1_000} KB"
    bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    else -> "%.2f GB".format(bytes / 1_000_000_000.0)
}


/** Current VPN network (the TUN), or null when no tunnel is up.
 *  Hotspot proxy sockets bind to it in OpenVPN mode. */
private fun vpnNetwork(
    context: android.content.Context,
): android.net.Network? = try {
    val cm = context.getSystemService(
        android.content.Context.CONNECTIVITY_SERVICE,
    ) as android.net.ConnectivityManager
    cm.allNetworks.firstOrNull { network ->
        cm.getNetworkCapabilities(network)?.hasTransport(
            android.net.NetworkCapabilities.TRANSPORT_VPN,
        ) == true
    }
} catch (_: Exception) {
    null
}
