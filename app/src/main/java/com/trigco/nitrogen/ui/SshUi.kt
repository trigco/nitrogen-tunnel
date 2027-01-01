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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.core.SshConfig
import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.SshMode
import com.trigco.nitrogen.model.TunnelProfile

/**
 * SSH form UI, shared by the unified Add wizard and Settings
 * so the surfaces cannot drift. Tonal M3, one accent, custom
 * Nitrogen icons, mode picker shows only the fields the mode
 * needs. Locked profiles hide host/user/credential and keep
 * only non-secret transport options editable.
 */

fun sshSummary(profile: TunnelProfile): String {
    val base = "SSH · ${SshConfig.modeLabel(profile.sshMode)}"
    if (profile.locked) return base
    return if (profile.sshHost.isBlank()) {
        base
    } else {
        "$base · ${profile.sshHost.trim()}:${profile.sshPort}"
    }
}

/** Editable SSH form state; [build] validates before saving. */
class SshForm(profile: TunnelProfile = TunnelProfile()) {
    var name by mutableStateOf(
        if (profile.isSsh) profile.name else "",
    )
    var mode by mutableStateOf(profile.sshMode)
    var host by mutableStateOf(profile.sshHost)
    var port by mutableStateOf(profile.sshPort.toString())
    var username by mutableStateOf(profile.sshUsername)
    var password by mutableStateOf(profile.sshPassword)
    var privateKey by mutableStateOf(profile.sshPrivateKey)
    var keyPassphrase by mutableStateOf(profile.sshKeyPassphrase)
    var fingerprint by mutableStateOf(
        profile.sshHostKeyFingerprint,
    )
    var proxyHost by mutableStateOf(profile.sshProxyHost)
    var proxyPort by mutableStateOf(
        if (profile.sshProxyPort > 0) {
            profile.sshProxyPort.toString()
        } else {
            ""
        },
    )
    var proxyUsername by mutableStateOf(profile.sshProxyUsername)
    var socks4UserId by mutableStateOf(profile.sshSocks4UserId)
    var proxyPassword by mutableStateOf(profile.sshProxyPassword)
    var payload by mutableStateOf(profile.sshPayload)
    var sni by mutableStateOf(profile.sshSni)
    var wsHost by mutableStateOf(profile.sshWsHost)
    var wsPath by mutableStateOf(profile.sshWsPath)
    var dnsDomain by mutableStateOf(profile.sshDnsDomain)
    var dnsPublicKey by mutableStateOf(profile.sshDnsPublicKey)
    var dnsResolver by mutableStateOf(profile.sshDnsResolver)
    var dnsTransport by mutableStateOf(profile.sshDnsTransport)
    var udpgwPort by mutableStateOf(
        if (profile.sshUdpgwPort > 0) {
            profile.sshUdpgwPort.toString()
        } else {
            ""
        },
    )
    var connections by mutableStateOf(profile.sshConnections)

    /** Paste ssh:// / user@host:port into the fields. */
    fun applyLink(text: String): Boolean {
        val parsed = SshConfig.parseLink(text) ?: return false
        host = parsed.host
        port = parsed.port.toString()
        username = parsed.username
        if (parsed.password.isNotEmpty()) password = parsed.password
        if (parsed.sni.isNotEmpty()) sni = parsed.sni
        parsed.mode?.let { mode = it }
        if (parsed.name.isNotEmpty()) name = parsed.name
        return true
    }

    fun build(): TunnelProfile = TunnelProfile(
        name = name.trim().ifEmpty { "SSH profile" },
        profileType = ProfileType.SSH,
        profileSet = true,
        profileCustomized = true,
        sshMode = mode,
        sshHost = host.trim(),
        sshPort = port.toIntOrNull()?.coerceIn(1, 65535) ?: 22,
        sshUsername = username.trim(),
        sshPassword = password,
        sshPrivateKey = privateKey,
        sshKeyPassphrase = keyPassphrase,
        sshHostKeyFingerprint = fingerprint.trim(),
        sshProxyHost = proxyHost.trim(),
        sshProxyPort = proxyPort.toIntOrNull() ?: 0,
        sshProxyUsername = proxyUsername,
        sshSocks4UserId = socks4UserId,
        sshProxyPassword = proxyPassword,
        sshPayload = payload,
        sshSni = sni.trim(),
        sshWsHost = wsHost.trim(),
        sshWsPath = wsPath.trim(),
        sshDnsDomain = dnsDomain.trim(),
        sshDnsPublicKey = dnsPublicKey.trim(),
        sshDnsResolver = dnsResolver.trim(),
        sshDnsTransport = dnsTransport,
        sshUdpgwPort = udpgwPort.toIntOrNull() ?: 0,
        sshConnections = connections,
    )

    fun validationError(): String? = SshConfig.validate(build())
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SshFormFields(
    form: SshForm,
    locked: Boolean = false,
    showName: Boolean = true,
    identityKey: Any? = form,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!locked) {
            var link by androidx.compose.runtime.remember {
                mutableStateOf("")
            }
            var linkOk by androidx.compose.runtime.remember {
                mutableStateOf(false)
            }
            // The link embeds the password, so it is a secret
            // field too: masked by default, eye to reveal.
            SecretTextField(
                value = link,
                onValueChange = {
                    link = it
                    linkOk = it.isNotBlank() && form.applyLink(it)
                },
                label = "Paste ssh:// link",
                secretName = "SSH link",
                identityKey = identityKey,
                placeholder = {
                    NitrogenText("ssh://user:pass@host:443?sni=…&mode=ssl")
                },
                supportingText = {
                    NitrogenText(
                        if (linkOk) {
                            "Link applied — host, port and " +
                                "login filled below."
                        } else {
                            "ssh://user:pass@host:port fills " +
                                "the form automatically."
                        },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (showName && !locked) {
            Field(form.name, { form.name = it }, "Profile name")
        }
        if (!locked) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(
                    form.host, { form.host = it }, "SSH host",
                    Modifier.weight(1f),
                )
                Field(
                    form.port,
                    { form.port = it.filter { c -> c.isDigit() } },
                    "Port",
                    Modifier.weight(0.45f),
                    KeyboardType.Number,
                )
            }
            Field(form.username, { form.username = it }, "Username")
            Field(
                form.password, { form.password = it },
                "Password", password = true,
                identityKey = identityKey,
            )
            SecretMultilineField(
                value = form.privateKey,
                onValueChange = { form.privateKey = it },
                label = "Private key (optional, RSA/ECDSA/Ed25519)",
                secretName = "private key",
                summaryNoun = "Key saved",
                identityKey = identityKey,
                placeholder = {
                    NitrogenText("-----BEGIN OPENSSH PRIVATE KEY-----")
                },
                supportingText = {
                    NitrogenText(
                        when {
                            form.privateKey.isBlank() ->
                                "Password or key — either works"
                            SshConfig.looksLikePrivateKey(
                                form.privateKey,
                            ) -> SshConfig.privateKeyKind(
                                form.privateKey,
                            ) + " key"
                            else -> "Does not look like a key"
                        },
                    )
                },
                isError = form.privateKey.isNotBlank() &&
                    !SshConfig.looksLikePrivateKey(form.privateKey),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp, max = 160.dp),
            )
            if (form.privateKey.isNotBlank()) {
                Field(
                    form.keyPassphrase,
                    { form.keyPassphrase = it },
                    "Key passphrase (if set)",
                    password = true,
                    identityKey = identityKey,
                )
            }
            Field(
                form.fingerprint, { form.fingerprint = it },
                "Host key fingerprint (SHA256:…, optional pin)",
            )
        }
        NitrogenText(
            "Connection mode",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = colors.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SshMode.entries.forEach { mode ->
                FilterChip(
                    selected = form.mode == mode,
                    onClick = { form.mode = mode },
                    label = { NitrogenText(SshConfig.modeLabel(mode)) },
                    leadingIcon = {
                        Icon(
                            when (mode) {
                                SshMode.DIRECT -> NitrogenIcons.Globe
                                SshMode.DIRECT_PAYLOAD ->
                                    NitrogenIcons.Bolt
                                SshMode.HTTP_PROXY,
                                SshMode.HTTP_PROXY_PAYLOAD,
                                -> NitrogenIcons.Router
                                SshMode.SOCKS5_PROXY,
                                SshMode.SOCKS4_PROXY,
                                -> NitrogenIcons.Swap
                                SshMode.SSL_SNI,
                                SshMode.PROXY_SNI,
                                -> NitrogenIcons.Lock
                                SshMode.WS, SshMode.WS_TLS,
                                SshMode.WS_PROXY,
                                -> NitrogenIcons.Split
                                SshMode.SLOWDNS ->
                                    NitrogenIcons.Records
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                )
            }
        }
        if (form.mode in SshConfig.proxyModes ||
            form.mode == SshMode.SSL_SNI
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(
                    form.proxyHost, { form.proxyHost = it },
                    if (form.mode == SshMode.SSL_SNI) {
                        "SSL proxy host (optional)"
                    } else {
                        "Proxy host"
                    },
                    Modifier.weight(1f),
                )
                Field(
                    form.proxyPort,
                    {
                        form.proxyPort =
                            it.filter { c -> c.isDigit() }
                    },
                    "Port",
                    Modifier.weight(0.42f),
                    KeyboardType.Number,
                )
            }
            if (form.mode == SshMode.SOCKS4_PROXY) {
                Field(
                    form.socks4UserId,
                    { form.socks4UserId = it },
                    "SOCKS4 user ID (optional)",
                )
            }
            if (form.mode == SshMode.HTTP_PROXY ||
                form.mode == SshMode.HTTP_PROXY_PAYLOAD ||
                form.mode == SshMode.SOCKS5_PROXY ||
                form.mode == SshMode.PROXY_SNI ||
                form.mode == SshMode.WS_PROXY
            ) {
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(10.dp),
                ) {
                    Field(
                        form.proxyUsername,
                        { form.proxyUsername = it },
                        "Proxy username (optional)",
                        Modifier.weight(1f),
                    )
                    Field(
                        form.proxyPassword,
                        { form.proxyPassword = it },
                        "Proxy password",
                        Modifier.weight(1f),
                        password = true,
                        identityKey = identityKey,
                    )
                }
            }
        }
        if (form.mode == SshMode.DIRECT_PAYLOAD ||
            form.mode == SshMode.HTTP_PROXY_PAYLOAD ||
            form.mode == SshMode.HTTP_PROXY ||
            form.mode == SshMode.SSL_SNI ||
            form.mode == SshMode.PROXY_SNI ||
            form.mode == SshMode.WS_PROXY
        ) {
            NitrogenText(
                "Payload presets",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = colors.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SshConfig.payloadPresets.forEach { (label, value) ->
                    FilterChip(
                        selected = form.payload == value,
                        onClick = { form.payload = value },
                        label = { NitrogenText(label) },
                    )
                }
            }
            OutlinedTextField(
                value = form.payload,
                onValueChange = { form.payload = it },
                label = { NitrogenText("Payload") },
                placeholder = {
                    NitrogenText(
                        "GET / HTTP/1.1[crlf]Host: [host][crlf]" +
                            "Upgrade: websocket[crlf][crlf]",
                    )
                },
                supportingText = {
                    NitrogenText(
                        "[host] [port] [host_port] [sni] " +
                            "[crlf] [lf] [cr] [split] " +
                            "[delay_split] [protocol]",
                    )
                },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp, max = 160.dp),
            )
        }
        if (form.mode in SshConfig.tlsModes ||
            form.mode == SshMode.WS_PROXY
        ) {
            Field(
                form.sni, { form.sni = it },
                if (form.mode == SshMode.WS_PROXY) {
                    "SNI (blank = plain WS via proxy)"
                } else {
                    "SNI hostname"
                },
            )
        }
        if (form.mode in SshConfig.wsModes) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(
                    form.wsHost, { form.wsHost = it },
                    "WS Host header (optional)",
                    Modifier.weight(1f),
                )
                Field(
                    form.wsPath, { form.wsPath = it },
                    "WS path",
                    Modifier.weight(0.6f),
                )
            }
        }
        if (form.mode == SshMode.SLOWDNS) {
            Surface(
                color = colors.secondaryContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                NitrogenText(
                    if (locked) {
                        "SlowDNS (dnstt): the provider NS " +
                            "domain and key stay hidden. " +
                            "Resolver and transport below " +
                            "stay editable."
                    } else {
                        "Provider SlowDNS (dnstt): enter " +
                            "the NS domain exactly as given " +
                            "by the provider and its public " +
                            "key. SSH rides TXT DNS queries; " +
                            "speed is SlowDNS speed."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSecondaryContainer,
                    modifier = Modifier.padding(12.dp),
                )
            }
            if (!locked) {
                Field(
                    form.dnsDomain, { form.dnsDomain = it },
                    "Provider NS domain",
                )
                Field(
                    form.dnsPublicKey, { form.dnsPublicKey = it },
                    "Provider public key (64 hex)",
                )
            }
            Field(
                form.dnsResolver, { form.dnsResolver = it },
                "Resolver (blank = 8.8.8.8)",
            )
            NitrogenText(
                "Resolver transport",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = colors.onSurfaceVariant,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    com.trigco.nitrogen.model.Transport.UDP to "UDP",
                    com.trigco.nitrogen.model.Transport.DOH to "DoH",
                    com.trigco.nitrogen.model.Transport.DOT to "DoT",
                ).forEach { (transport, label) ->
                    FilterChip(
                        selected = form.dnsTransport == transport,
                        onClick = { form.dnsTransport = transport },
                        label = { NitrogenText(label) },
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(
                form.udpgwPort,
                { form.udpgwPort = it.filter { c -> c.isDigit() } },
                "udpgw port (0 = off, usually 7300)",
                Modifier.weight(1f),
                KeyboardType.Number,
            )
        }
        NitrogenText(
            "Parallel SSH connections",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = colors.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(1, 2, 4).forEach { count ->
                FilterChip(
                    selected = form.connections == count,
                    onClick = { form.connections = count },
                    label = {
                        NitrogenText(
                            if (count == 1) {
                                "1 (single)"
                            } else {
                                "$count (faster on high ping)"
                            },
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    keyboardType: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    identityKey: Any? = null,
) {
    if (password) {
        // SSH password / key passphrase / proxy+SOCKS password:
        // shared secret field with show/hide eye, same 64dp
        // geometry as the paired plain fields.
        SecretTextField(
            value = value,
            onValueChange = onChange,
            label = label,
            secretName = label.lowercase()
                .substringBefore(" ("),
            identityKey = identityKey,
            modifier = modifier.height(64.dp),
        )
        return
    }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { NitrogenText(label, maxLines = 1, softWrap = false) },
        singleLine = true,
        visualTransformation = BanglaVisualTransformation,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
        ),
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.height(64.dp),
    )
}

/** Settings SSH section: same form as Add, saved through the
 *  ViewModel (locked keeps secrets frozen, transport options
 *  editable). Shows the seen host-key fingerprint after a
 *  connect so it can be pinned. */
@androidx.compose.runtime.Composable
fun SshSettingsSection(
    profile: TunnelProfile,
    viewModel: MainViewModel,
) {
    val colors = MaterialTheme.colorScheme
    val form = androidx.compose.runtime.remember(profile.id) {
        SshForm(profile)
    }
    var saved by androidx.compose.runtime.remember(profile.id) {
        mutableStateOf(false)
    }
    var error by androidx.compose.runtime.remember(profile.id) {
        mutableStateOf<String?>(null)
    }
    val seenFingerprint = com.trigco.nitrogen.service
        .NitrogenVpnService.sshSeenFingerprint()
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(
            verticalAlignment =
                androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                color = colors.primaryContainer,
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(
                    NitrogenIcons.Lock,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier
                        .padding(10.dp)
                        .size(22.dp),
                )
            }
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    "SSH",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                )
                NitrogenText(
                    sshSummary(profile),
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
                SshFormFields(
                    form,
                    locked = profile.locked,
                    identityKey = profile.id.ifEmpty { form },
                )
                if (!profile.locked &&
                    seenFingerprint.isNotEmpty() &&
                    form.fingerprint.isBlank()
                ) {
                    NitrogenText(
                        "Seen host key: $seenFingerprint — " +
                            "paste it above to pin it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                error?.let {
                    NitrogenText(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                    )
                }
                if (saved) {
                    NitrogenText(
                        "Saved. Changes apply on next connect.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.primary,
                    )
                }
                PillButton(
                    text = "Save SSH settings",
                    icon = NitrogenIcons.Check,
                    height = 52.dp,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val built = form.build()
                        val validation = if (profile.locked) {
                            null
                        } else {
                            SshConfig.validate(built)
                        }
                        if (validation != null) {
                            error = validation
                            saved = false
                        } else if (
                            viewModel.updateSshProfile(built)
                        ) {
                            if (profile.id.isNotEmpty() &&
                                !profile.locked
                            ) {
                                viewModel.renameProfile(
                                    profile.id, built.name,
                                )
                            }
                            error = null
                            saved = true
                        } else {
                            error = "Could not save SSH settings."
                            saved = false
                        }
                    },
                )
            }
        }
    }
}

/** ssh:// deep link parked by MainActivity; NitrogenApp opens
 *  the Add wizard on the SSH step with the form prefilled. */
object PendingSshLink {
    var link by mutableStateOf<String?>(null)
        private set

    fun post(value: String) {
        link = value
    }

    fun consume() {
        link = null
    }
}
