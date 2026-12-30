package com.trigco.nitrogen.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.OpenVpnEngineManager
import com.trigco.nitrogen.core.TunnelController
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.TunnelProfile
import kotlinx.coroutines.launch

/**
 * OpenVPN form + engine-download UI (v0.8.48), shared by the unified
 * Add/Import wizard, the tapped-.ovpn import sheet and Settings so
 * the three surfaces can never drift. Tonal M3 surfaces, one accent,
 * custom Nitrogen icons only.
 */

/** UDP/TCP from the config proto line — non-secret, shown
 *  even for locked/default profiles (v0.8.53). */
fun ovpnProtoLabel(profile: com.trigco.nitrogen.model.Profile): String {
    val proto = profile.ovpnConfig.lineSequence()
        .map { it.trim().lowercase() }
        .firstOrNull { it.startsWith("proto ") }
        ?.substringAfter("proto ")?.trim()
    return when {
        proto == null -> "UDP"
        proto.startsWith("tcp") -> "TCP"
        else -> "UDP"
    }
}

fun ovpnModeLabel(mode: OvpnMode): String = when (mode) {
    OvpnMode.DIRECT -> "Direct"
    OvpnMode.HTTP_PROXY -> "HTTP proxy"
    OvpnMode.SOCKS5 -> "SOCKS5"
    OvpnMode.SSL_SNI -> "SSL / SNI"
}

/** "OpenVPN · HTTP proxy · host:443 TCP" (never for locked). */
fun ovpnSummary(profile: TunnelProfile): String {
    val base = "OpenVPN · ${ovpnModeLabel(profile.ovpnMode)}"
    if (profile.locked) return base
    return try {
        val parsed = OpenVpnConfig.parse(
            profile.ovpnConfig, profile.ovpnMode,
        )
        val primary = parsed.primary
        if (primary == null) {
            base
        } else {
            "$base · ${primary.host}:${primary.port} " +
                parsed.proto.uppercase()
        }
    } catch (_: Exception) {
        base
    }
}

/** Editable OpenVPN form state; [build] validates before saving. */
class OvpnForm(
    name: String = "",
    config: String = "",
    mode: OvpnMode = OvpnMode.DIRECT,
    proxyHost: String = "",
    proxyPort: Int = 0,
    proxyUsername: String = "",
    proxyPassword: String = "",
    payload: String = "",
    sni: String = "",
    username: String = "",
    password: String = "",
    dnsOverride: String = "",
    mtu: Int = 0,
) {
    var name by mutableStateOf(name)
    var config by mutableStateOf(config)
    var mode by mutableStateOf(mode)
    var proxyHost by mutableStateOf(proxyHost)
    var proxyPort by mutableStateOf(
        if (proxyPort > 0) proxyPort.toString() else "",
    )
    var proxyUsername by mutableStateOf(proxyUsername)
    var proxyPassword by mutableStateOf(proxyPassword)
    var payload by mutableStateOf(payload)
    var sni by mutableStateOf(sni)
    var username by mutableStateOf(username)
    var password by mutableStateOf(password)
    var savePassword by mutableStateOf(password.isNotEmpty())
    var dnsOverride by mutableStateOf(dnsOverride)
    var mtu by mutableStateOf(if (mtu > 0) mtu.toString() else "")

    /** Parsed config info line, or the validation error. */
    fun configInfo(): String {
        if (config.isBlank()) return "Paste or import your .ovpn config."
        return try {
            val parsed = OpenVpnConfig.parse(config, mode)
            val primary = parsed.primary
            val auth = if (parsed.needsAuthUserPass) {
                " · username/password needed"
            } else {
                ""
            }
            if (primary == null) {
                "OpenVPN config$auth"
            } else {
                "${primary.host}:${primary.port} · " +
                    "${parsed.proto.uppercase()}$auth"
            }
        } catch (e: OpenVpnConfig.ConfigException) {
            e.message ?: "Invalid .ovpn config."
        }
    }

    fun isConfigValid(): Boolean = try {
        OpenVpnConfig.parse(config, mode)
        true
    } catch (_: Exception) {
        false
    }

    /**
     * Validated profile, or null with [error] set. Password is kept
     * only when the user left "save password" on.
     */
    var error by mutableStateOf<String?>(null)
        private set

    fun build(fallbackName: String): TunnelProfile? {
        error = null
        val parsed = try {
            OpenVpnConfig.parse(config, mode)
        } catch (e: OpenVpnConfig.ConfigException) {
            error = e.message ?: "Invalid .ovpn config."
            return null
        }
        if (parsed.needsAuthUserPass && username.isBlank()) {
            error = "This config needs a username (auth-user-pass). " +
                "Enter it below."
            return null
        }
        val profile = TunnelProfile(
            name = name.trim().ifEmpty { fallbackName },
            profileSet = true,
            profileCustomized = true,
            profileType = ProfileType.OPENVPN,
            ovpnConfig = config,
            ovpnMode = mode,
            ovpnProxyHost = proxyHost.trim(),
            ovpnProxyPort = proxyPort.trim().toIntOrNull() ?: 0,
            ovpnProxyUsername = proxyUsername,
            ovpnProxyPassword = proxyPassword,
            ovpnPayload = payload,
            ovpnSni = sni.trim(),
            ovpnUsername = username,
            ovpnPassword = if (savePassword) password else "",
            ovpnDnsOverride = dnsOverride.trim(),
            ovpnMtu = mtu.trim().toIntOrNull()
                ?.takeIf { it in 576..1500 } ?: 0,
        )
        val proxyError = TunnelController.openVpnProxyError(profile)
        if (proxyError != null) {
            error = proxyError
            return null
        }
        if (mtu.isNotBlank() &&
            (mtu.trim().toIntOrNull()?.let { it in 576..1500 } != true)
        ) {
            error = "MTU must be empty (auto) or 576–1500."
            return null
        }
        return profile
    }

    companion object {
        fun fromProfile(profile: TunnelProfile): OvpnForm = OvpnForm(
            name = profile.name,
            config = profile.ovpnConfig,
            mode = profile.ovpnMode,
            proxyHost = profile.ovpnProxyHost,
            proxyPort = profile.ovpnProxyPort,
            proxyUsername = profile.ovpnProxyUsername,
            proxyPassword = profile.ovpnProxyPassword,
            payload = profile.ovpnPayload,
            sni = profile.ovpnSni,
            username = profile.ovpnUsername,
            password = profile.ovpnPassword,
            dnsOverride = profile.ovpnDnsOverride,
            mtu = profile.ovpnMtu,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OvpnFormFields(
    form: OvpnForm,
    showName: Boolean = true,
    showConfig: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showName) {
            OutlinedTextField(
                value = form.name,
                onValueChange = { form.name = it },
                label = { Text("Profile name") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (showConfig) {
            OutlinedTextField(
                value = form.config,
                onValueChange = { form.config = it },
                label = { Text(".ovpn config") },
                placeholder = {
                    Text("client\nremote server.example.com 1194\n…")
                },
                supportingText = { Text(form.configInfo()) },
                isError = form.config.isNotBlank() &&
                    !form.isConfigValid(),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 220.dp),
            )
        }
        Text(
            "Connection mode",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = colors.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OvpnMode.entries.forEach { mode ->
                FilterChip(
                    selected = form.mode == mode,
                    onClick = { form.mode = mode },
                    label = { Text(ovpnModeLabel(mode)) },
                    leadingIcon = {
                        Icon(
                            when (mode) {
                                OvpnMode.DIRECT -> NitrogenIcons.Globe
                                OvpnMode.HTTP_PROXY -> NitrogenIcons.Router
                                OvpnMode.SOCKS5 -> NitrogenIcons.Swap
                                OvpnMode.SSL_SNI -> NitrogenIcons.Lock
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
            }
        }
        if (form.mode != OvpnMode.DIRECT) {
            Surface(
                color = colors.secondaryContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "Proxy / payload / SNI modes need an OpenVPN " +
                        "TCP config (proto tcp). A UDP config can " +
                        "only connect Direct.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSecondaryContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }
        if (form.mode == OvpnMode.HTTP_PROXY ||
            form.mode == OvpnMode.SOCKS5 ||
            form.mode == OvpnMode.SSL_SNI
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = form.proxyHost,
                    onValueChange = { form.proxyHost = it },
                    label = {
                        Text(
                            if (form.mode == OvpnMode.SSL_SNI) {
                                "SSL proxy host (optional)"
                            } else {
                                "Proxy host"
                            },
                        )
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f).height(64.dp),
                )
                OutlinedTextField(
                    value = form.proxyPort,
                    onValueChange = {
                        form.proxyPort = it.filter { c -> c.isDigit() }
                    },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                    ),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f).height(64.dp),
                )
            }
        }
        if (form.mode == OvpnMode.HTTP_PROXY ||
            form.mode == OvpnMode.SOCKS5
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = form.proxyUsername,
                    onValueChange = { form.proxyUsername = it },
                    label = { Text("Proxy user") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f).height(64.dp),
                )
                OutlinedTextField(
                    value = form.proxyPassword,
                    onValueChange = { form.proxyPassword = it },
                    label = { Text("Proxy password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f).height(64.dp),
                )
            }
        }
        if (form.mode == OvpnMode.HTTP_PROXY ||
            form.mode == OvpnMode.SSL_SNI
        ) {
            OutlinedTextField(
                value = form.payload,
                onValueChange = { form.payload = it },
                label = { Text("Payload (optional)") },
                placeholder = {
                    Text(
                        "CONNECT [host_port] [protocol][crlf]" +
                            "Host: [host][crlf][crlf]",
                    )
                },
                supportingText = {
                    Text(
                        "Placeholders: [host] [port] [host_port] " +
                            "[sni] [crlf] [split] [delay_split]",
                    )
                },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 72.dp, max = 140.dp),
            )
        }
        if (form.mode == OvpnMode.SSL_SNI) {
            OutlinedTextField(
                value = form.sni,
                onValueChange = { form.sni = it },
                label = { Text("SNI hostname") },
                placeholder = { Text("example.com") },
                supportingText = {
                    Text(
                        "The far end must be an SSL proxy in front " +
                            "of OpenVPN TCP.",
                    )
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = form.username,
                onValueChange = { form.username = it },
                label = { Text("Username") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).height(64.dp),
            )
            OutlinedTextField(
                value = form.password,
                onValueChange = { form.password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).height(64.dp),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = form.savePassword,
                onCheckedChange = { form.savePassword = it },
            )
            Text(
                "Save password on this device (encrypted)",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = form.dnsOverride,
                onValueChange = { form.dnsOverride = it },
                label = { Text("DNS override") },
                placeholder = { Text("Server DNS") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).height(64.dp),
            )
            OutlinedTextField(
                value = form.mtu,
                onValueChange = {
                    form.mtu = it.filter { c -> c.isDigit() }
                },
                label = { Text("MTU") },
                placeholder = { Text("Auto") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                ),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).height(64.dp),
            )
        }
        form.error?.let { error ->
            Text(
                error,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error,
            )
        }
    }
}

/**
 * Built-in engine sheet (never shown: engine ships in APK).: size up front, progress, SHA-256
 * note, then [onReady] so connect continues without another tap.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EngineDownloadSheet(
    onDismiss: () -> Unit,
    onReady: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by OpenVpnEngineManager.state.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { OpenVpnEngineManager.refresh(context) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
        ),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(
                    color = colors.primaryContainer,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(
                        NitrogenIcons.Download,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier
                            .padding(14.dp)
                            .size(26.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "OpenVPN engine",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        "Built in · no download needed",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Text(
                "The OpenVPN core is not inside the APK, so the " +
                    "app stays small. It downloads once from " +
                    "Nitrogen's CDN, is SHA-256 verified before " +
                    "use, and is cached on this device for every " +
                    "OpenVPN profile. A new engine version " +
                    "replaces the old one — it never piles up.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            when (val current = state) {
                is OpenVpnEngineManager.State.Downloading -> {
                    LinearProgressIndicator(
                        progress = { current.fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "Downloading… " +
                            "${(current.fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                is OpenVpnEngineManager.State.Installed -> Text(
                    "Engine ${current.version} is ready.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.primary,
                )
                else -> Unit
            }
            error?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(
                    text = "Later",
                    kind = PillKind.Outlined,
                    height = 54.dp,
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
                PillButton(
                    text = if (state is
                        OpenVpnEngineManager.State.Installed
                    ) {
                        "Connect"
                    } else {
                        "Connect"
                    },
                    icon = NitrogenIcons.Download,
                    height = 54.dp,
                    modifier = Modifier.weight(1.5f),
                    enabled = state !is
                        OpenVpnEngineManager.State.Downloading,
                    onClick = {
                        if (state is
                            OpenVpnEngineManager.State.Installed
                        ) {
                            onReady()
                        } else {
                            error = null
                            scope.launch {
                                try {
                                    OpenVpnEngineManager
                                        .ensureLoaded(context)
                                    onReady()
                                } catch (e: Exception) {
                                    error = e.message
                                        ?: "Engine failed to load. " +
                                        "Check connection and retry."
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

/** Settings engine row: version/size, download, delete. */
@Composable
fun EngineSettingsRow(tunnelActive: Boolean) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by OpenVpnEngineManager.state.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { OpenVpnEngineManager.refresh(context) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                color = colors.primaryContainer,
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(
                    NitrogenIcons.Download,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier
                        .padding(10.dp)
                        .size(22.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "OpenVPN engine",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    when (val current = state) {
                        is OpenVpnEngineManager.State.Installed ->
                            "Built in · version ${current.version}"
                        is OpenVpnEngineManager.State.Downloading ->
                            "Downloading… " +
                                "${(current.fraction * 100).toInt()}%"
                        is OpenVpnEngineManager.State.Failed ->
                            current.message
                        OpenVpnEngineManager.State.NotInstalled ->
                            "Not downloaded · " +
                                "${OpenVpnEngineManager.downloadSizeMb()} MB one time"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        if (state is OpenVpnEngineManager.State.Downloading) {
            val fraction =
                (state as OpenVpnEngineManager.State.Downloading)
                    .fraction
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        error?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state is OpenVpnEngineManager.State.Installed) {
                PillButton(
                    text = "Delete engine",
                    icon = NitrogenIcons.Delete,
                    kind = PillKind.Outlined,
                    height = 48.dp,
                    modifier = Modifier.weight(1f),
                    enabled = !tunnelActive,
                    onClick = {
                        OpenVpnEngineManager.delete(context)
                        error = null
                    },
                )
            } else {
                PillButton(
                    text = "Built-in engine",
                    icon = NitrogenIcons.Download,
                    kind = PillKind.Tonal,
                    height = 48.dp,
                    modifier = Modifier.weight(1f),
                    enabled = state !is
                        OpenVpnEngineManager.State.Downloading,
                    onClick = {
                        error = null
                        scope.launch {
                            try {
                                OpenVpnEngineManager
                                    .ensureLoaded(context)
                            } catch (e: Exception) {
                                error = e.message
                                    ?: "Engine failed to load."
                            }
                        }
                    },
                )
            }
        }
        if (tunnelActive &&
            state is OpenVpnEngineManager.State.Installed
        ) {
            Text(
                "Disconnect to delete the engine.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/**
 * Settings OpenVPN section: same form as Add/Import, saved through
 * the ViewModel setters (locked profiles never reach here), plus
 * engine version/size/delete.
 */
@Composable
fun OpenVpnSettingsSection(
    profile: TunnelProfile,
    viewModel: MainViewModel,
) {
    val colors = MaterialTheme.colorScheme
    val form = remember(profile.id) { OvpnForm.fromProfile(profile) }
    var saved by remember(profile.id) { mutableStateOf(false) }
    val vpnStatus by com.trigco.nitrogen.service.NitrogenVpnService
        .status.collectAsState()
    val tunnelActive =
        vpnStatus.state == com.trigco.nitrogen.core.TunnelState.CONNECTED ||
            vpnStatus.state ==
            com.trigco.nitrogen.core.TunnelState.CONNECTING
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                color = colors.primaryContainer,
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(
                    NitrogenIcons.Shield,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier
                        .padding(10.dp)
                        .size(22.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "OpenVPN",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    ovpnSummary(profile),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Surface(
            color = colors.surfaceContainer,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                OvpnFormFields(form)
                if (saved) {
                    Text(
                        "Saved. Changes apply on next connect.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primary,
                    )
                }
                PillButton(
                    text = "Save OpenVPN settings",
                    icon = NitrogenIcons.Check,
                    height = 52.dp,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val built = form.build(profile.name)
                        if (built != null) {
                            if (profile.id.isNotEmpty()) {
                                viewModel.renameProfile(
                                    profile.id, built.name,
                                )
                            }
                            viewModel.setOvpnConfig(built.ovpnConfig)
                            viewModel.setOvpnMode(built.ovpnMode)
                            viewModel.setOvpnProxyHost(
                                built.ovpnProxyHost,
                            )
                            viewModel.setOvpnProxyPort(
                                built.ovpnProxyPort,
                            )
                            viewModel.setOvpnProxyUsername(
                                built.ovpnProxyUsername,
                            )
                            viewModel.setOvpnProxyPassword(
                                built.ovpnProxyPassword,
                            )
                            viewModel.setOvpnPayload(built.ovpnPayload)
                            viewModel.setOvpnSni(built.ovpnSni)
                            viewModel.setOvpnUsername(built.ovpnUsername)
                            viewModel.setOvpnPassword(built.ovpnPassword)
                            viewModel.setOvpnDnsOverride(
                                built.ovpnDnsOverride,
                            )
                            viewModel.setOvpnMtu(built.ovpnMtu)
                            saved = true
                        } else {
                            saved = false
                        }
                    },
                )
            }
        }
        Surface(
            color = colors.surfaceContainer,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                EngineSettingsRow(tunnelActive = tunnelActive)
            }
        }
    }
}
