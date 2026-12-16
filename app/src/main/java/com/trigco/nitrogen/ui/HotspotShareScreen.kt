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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(
                        NitrogenIcons.Close,
                        contentDescription = "Close hotspot share",
                    )
                }
                Spacer(Modifier.width(4.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Hotspot share",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        "Share the tunnel with hotspot clients",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                IconBadgeLike(NitrogenIcons.Router)
            }

            // Hero: honest framing + live status.
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(personality.heroShape())
                    .background(
                        Brush.linearGradient(
                            listOf(
                                colors.primaryContainer,
                                colors.tertiaryContainer,
                            ),
                        ),
                    )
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
                            Text(
                                when {
                                    proxyState.running ->
                                        "Sharing via proxy"
                                    rootApplied -> "Sharing via root NAT"
                                    else -> "Not sharing yet"
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = colors.onPrimaryContainer,
                            )
                            Text(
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
                                color = colors.onPrimaryContainer
                                    .copy(alpha = 0.85f),
                            )
                        }
                    }
                    Text(
                        "Android hotspot traffic bypasses the VPN by " +
                            "design — clients normally get your direct " +
                            "connection. Proxy mode below routes clients " +
                            "that set a proxy through Nitrogen; root " +
                            "mode routes the whole hotspot subnet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onPrimaryContainer.copy(alpha = 0.9f),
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
                        Text(
                            "Connect Nitrogen first — the proxy forwards " +
                                "through the tunnel and refuses traffic " +
                                "while it is off (no direct leak).",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Button(
                        onClick = onConnectTunnel,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(percent = 50),
                    ) {
                        Icon(
                            NitrogenIcons.Power,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Connect tunnel", fontWeight = FontWeight.Bold)
                    }
                }
            }

            // Hotspot detection.
            HotspotCard {
                SectionRow(NitrogenIcons.Router, "1 · Hotspot")
                if (hotspot == null) {
                    Text(
                        "No hotspot interface detected. Turn on Wi-Fi " +
                            "hotspot (or USB tethering), then this " +
                            "screen picks it up automatically.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    val detected = hotspot!!
                    Text(
                        "${detected.name} · ${detected.address.hostAddress} " +
                            "· subnet ${detected.subnetCidr}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "The proxy binds only to this address and only " +
                            "serves clients inside this subnet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FilledTonalButton(
                        onClick = { refreshTick++ },
                        shape = RoundedCornerShape(percent = 50),
                    ) {
                        Icon(
                            NitrogenIcons.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Refresh")
                    }
                    OutlinedButton(
                        onClick = { openHotspotSettings() },
                        shape = RoundedCornerShape(percent = 50),
                    ) {
                        Icon(
                            NitrogenIcons.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Hotspot settings")
                    }
                }
            }

            // Proxy mode.
            HotspotCard {
                SectionRow(NitrogenIcons.Share, "2 · Proxy mode (no root)")
                Text(
                    "SOCKS5 + HTTP CONNECT on one port, forwarded " +
                        "through the tunnel. Anyone on your hotspot " +
                        "can use it while it runs — stop it when done.",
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
                            Text(
                                proxyState.endpoint,
                                style = MaterialTheme.typography.headlineSmall,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.ExtraBold,
                            )
                            Text(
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
                        FilledTonalButton(
                            onClick = {
                                copy("endpoint", proxyState.endpoint)
                            },
                            shape = RoundedCornerShape(percent = 50),
                        ) {
                            Icon(
                                NitrogenIcons.Copy,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (copiedLabel == "endpoint") {
                                    "Copied"
                                } else {
                                    "Copy IP:port"
                                },
                            )
                        }
                        FilledTonalButton(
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
                            shape = RoundedCornerShape(percent = 50),
                        ) {
                            Icon(
                                NitrogenIcons.Share,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Share details")
                        }
                    }
                    Button(
                        onClick = { HotspotProxy.stop() },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(percent = 50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.error,
                            contentColor = colors.onError,
                        ),
                    ) {
                        Text("Stop proxy", fontWeight = FontWeight.Bold)
                    }
                } else {
                    if (proxyState.lastError.isNotBlank()) {
                        Text(
                            proxyState.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.error,
                        )
                    }
                    Button(
                        onClick = {
                            hotspot?.let { HotspotProxy.start(it) }
                        },
                        enabled = hotspot != null && tunnelActive,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(percent = 50),
                    ) {
                        Icon(
                            NitrogenIcons.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                hotspot == null ->
                                    "Waiting for hotspot…"
                                !tunnelActive -> "Connect tunnel first"
                                tunnelState == TunnelState.CONNECTING ->
                                    "Start proxy (tunnel connecting)"
                                else -> "Start proxy"
                            },
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Text(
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
                    Text(
                        "No root (su) detected on this device, so full-" +
                            "subnet routing is unavailable. Proxy mode " +
                            "above is the no-root route.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    Text(
                        "Full route: iptables NAT forwards the whole " +
                            "hotspot subnet into the VPN TUN, so clients " +
                            "need no proxy setting. Rules are tagged " +
                            "and removed exactly by the button below. " +
                            "Nothing runs until you tap and approve the " +
                            "system root prompt.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        "Hotspot: ${hotspot?.subnetCidr ?: "not detected"} · " +
                            "TUN: ${tunInterface ?: "VPN not up"}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (rootMessage.isNotBlank()) {
                        Text(
                            rootMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { showRootConfirm = true },
                            enabled = !rootBusy && !rootApplied &&
                                hotspot != null && tunInterface != null,
                            shape = RoundedCornerShape(percent = 50),
                        ) {
                            Text(
                                if (rootApplied) {
                                    "Root routing on"
                                } else {
                                    "Enable root routing"
                                },
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        OutlinedButton(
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
                            enabled = !rootBusy &&
                                (hotspot ?: lastHotspot) != null &&
                                (tunInterface ?: lastTunInterface) != null,
                            shape = RoundedCornerShape(percent = 50),
                        ) {
                            Text("Remove root rules")
                        }
                    }
                    Text(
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
            title = { Text("Enable root routing?") },
            text = {
                Text(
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
                TextButton(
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
                ) { Text("Ask root & enable") }
            },
            dismissButton = {
                TextButton(onClick = { showRootConfirm = false }) {
                    Text("Cancel")
                }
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
            containerColor = colors.surfaceContainerLow,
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadgeLike(icon)
        Spacer(Modifier.width(10.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

@Composable
private fun IconBadgeLike(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(colors.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = colors.onPrimaryContainer,
            modifier = Modifier.size(20.dp),
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes B"
    bytes < 1_000_000 -> "${bytes / 1_000} KB"
    bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    else -> "%.2f GB".format(bytes / 1_000_000_000.0)
}
