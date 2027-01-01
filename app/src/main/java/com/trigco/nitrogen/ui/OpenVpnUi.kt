package com.trigco.nitrogen.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.OvpnExternalFiles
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
fun ovpnProtoLabel(profile: TunnelProfile): String {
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
        val auth = parsed.authBadges().firstOrNull()
            ?.let { " · $it" }.orEmpty()
        if (primary == null) {
            "$base$auth"
        } else {
            "$base · ${primary.host}:${primary.port} " +
                parsed.proto.uppercase() + auth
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
    keyPassword: String = "",
    keyPassphrase: String = "",
    saveCredentials: Boolean = true,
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
    // One save choice for password + key passphrase, remembered
    // on the profile; off = session-only, prompt at connect.
    var savePassword by mutableStateOf(
        saveCredentials && password.isNotEmpty() ||
            saveCredentials && keyPassphrase.isNotEmpty() ||
            saveCredentials && keyPassword.isNotEmpty() ||
            saveCredentials,
    )
    var keyPassword by mutableStateOf(
        keyPassword.ifBlank { keyPassphrase },
    )
    var keyPassphrase by mutableStateOf(
        keyPassphrase.ifBlank { keyPassword },
    )
    var dnsOverride by mutableStateOf(dnsOverride)
    var mtu by mutableStateOf(if (mtu > 0) mtu.toString() else "")

    // Inline <auth-user-pass> values auto-filled into the
    // fields (tracked so a config edit can replace its own
    // auto-fill without ever overwriting typed credentials).
    private var autoUser = ""
    private var autoPass = ""

    init {
        applyDetectedAuth()
    }

    /**
     * Auth auto-detection on import/paste/edit: inline
     * credentials prefill BOTH username and password (masked
     * + eye in the field) — no blank field when the file
     * carries the values. Only blank or previously
     * auto-filled fields are touched.
     */
    fun applyDetectedAuth() {
        if (config.isBlank()) return
        val parsed = try {
            OpenVpnConfig.parse(
                config, mode, allowExternalFiles = true,
            )
        } catch (_: Exception) {
            return
        }
        if (parsed.inlineUsername.isNotBlank() &&
            (username.isBlank() || username == autoUser)
        ) {
            username = parsed.inlineUsername
            autoUser = parsed.inlineUsername
        }
        if (parsed.inlinePassword.isNotEmpty() &&
            (password.isEmpty() || password == autoPass)
        ) {
            password = parsed.inlinePassword
            autoPass = parsed.inlinePassword
        }
    }

    /** Config edited in the form: re-detect auth at once. */
    fun onConfigEdited(text: String) {
        config = text
        error = null
        applyDetectedAuth()
    }

    /** Detected auth chips; empty when config is blank/bad.
     *  Locked profiles omit the inline-credentials chip. */
    private var badgesCacheKey = ""
    private var badgesCache: List<String> = emptyList()

    fun authBadges(locked: Boolean = false): List<String> {
        if (config.isBlank()) return emptyList()
        val key = config.length.toString() + ":" +
            config.hashCode() + ":" + mode
        if (key != badgesCacheKey) {
            badgesCacheKey = key
            badgesCache = try {
                OpenVpnConfig.parse(
                    config, mode, allowExternalFiles = true,
                ).authBadges()
            } catch (_: Exception) {
                emptyList()
            }
        }
        val badges = badgesCache
        return if (locked) {
            badges.filter { it != "Inline credentials" }
        } else {
            badges
        }
    }

    /** Build error unless the config field already shows the
     *  identical message as supporting text (the import
     *  sheet showed every parse error twice). */
    fun visibleError(): String? =
        error?.takeIf { it != configInfo() }

    /** Files inlined by attachFiles, shown as included rows. */
    var attachedFiles by mutableStateOf<List<String>>(emptyList())
        private set
    var attachError by mutableStateOf<String?>(null)
        private set

    /** Required external files still missing, by display name. */
    fun missingFiles(): List<OvpnExternalFiles.Ref> =
        OvpnExternalFiles.missing(config, emptyMap())

    /**
     * Inline picked companion files (or a zip's contents) into
     * the config. Returns true when everything resolved; on
     * failure attachError names the exact file(s) still needed
     * and the config text is left untouched.
     */
    fun attachFiles(files: Map<String, ByteArray>): Boolean {
        attachError = null
        val expanded = files.toMutableMap()
        // A picked .zip expands to its entries.
        files.entries.firstOrNull {
            OvpnExternalFiles.isZip(it.value)
        }?.let { zip ->
            try {
                val bundle = OvpnExternalFiles.readZip(zip.value)
                expanded.remove(zip.key)
                expanded.putAll(bundle.files)
                if (config.isBlank() &&
                    bundle.configs.size == 1) {
                    config = bundle.configs[0].second
                }
            } catch (e: Exception) {
                attachError = e.message
                return false
            }
        }
        return try {
            val resolved = OvpnExternalFiles.resolve(config, expanded)
            config = resolved.config
            attachedFiles = (attachedFiles + resolved.inlinedFiles)
                .distinct()
            applyDetectedAuth()
            true
        } catch (e: OpenVpnConfig.ConfigException) {
            attachError = e.message
            false
        }
    }

    fun reportAttachError(message: String) {
        attachError = message
    }

    /** Parsed config info line, or the validation error. */
    fun configInfo(): String {
        if (config.isBlank()) return "Paste or import your .ovpn config."
        val missing = missingFiles()
        if (missing.isNotEmpty()) {
            return "Needs " + missing.joinToString(", ") {
                it.fileName
            } + " — add the files below."
        }
        return try {
            val parsed = OpenVpnConfig.parse(config, mode)
            val primary = parsed.primary
            val warning = parsed.warnings.firstOrNull()?.let {
                " · Warning: $it"
            }.orEmpty()
            if (primary == null) {
                "OpenVPN config$warning"
            } else {
                "${primary.host}:${primary.port} · " +
                    "${parsed.proto.uppercase()}$warning"
            }
        } catch (e: OpenVpnConfig.ConfigException) {
            e.message ?: "Invalid .ovpn config."
        }
    }

    /** Show the key/PKCS#12 password field only when the
     *  config can need one (or one is already saved). */
    fun needsKeyPasswordField(): Boolean {
        if (keyPassword.isNotEmpty()) return true
        val parsed = try {
            OpenVpnConfig.parse(config, mode)
        } catch (_: Exception) {
            return false
        }
        return parsed.needsKeyPassword || parsed.hasPkcs12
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
        // Inline <auth-user-pass> pair fills blank fields
        // atomically (import only pre-fills the username).
        val effectiveUsername = username.ifBlank {
            parsed.inlineUsername
        }
        // Import pre-fills only the username, so a blank
        // password with a matching inline pair still takes
        // the inline password (pair stays atomic).
        val effectivePassword = when {
            password.isNotEmpty() -> password
            parsed.inlineUsername.isNotBlank() &&
                effectiveUsername == parsed.inlineUsername ->
                parsed.inlinePassword
            else -> password
        }
        if (parsed.needsAuthUserPass &&
            effectiveUsername.isBlank()
        ) {
            error = "This config needs a username (auth-user-pass). " +
                "Enter it below."
            return null
        }
        if (parsed.needsKeyPassword &&
            keyPassword.isBlank() && keyPassphrase.isBlank()) {
            error = "This config's key is password-protected " +
                "(askpass / encrypted key). Enter the key " +
                "password below."
            return null
        }
        // Missing username/password is fine: connect prompts for
        // them (and any OTP/passphrase) in the sign-in sheet.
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
            ovpnUsername = effectiveUsername,
            ovpnPassword = if (savePassword) {
                effectivePassword
            } else {
                ""
            },
            ovpnKeyPassword =
                if (savePassword) {
                    keyPassword.ifBlank { keyPassphrase }
                } else {
                    ""
                },
            ovpnKeyPassphrase =
                if (savePassword) {
                    keyPassphrase.ifBlank { keyPassword }
                } else {
                    ""
                },
            ovpnSaveCredentials = savePassword,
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
            keyPassword = profile.ovpnKeyPassword,
            keyPassphrase = profile.ovpnKeyPassphrase,
            saveCredentials = profile.ovpnSaveCredentials,
            dnsOverride = profile.ovpnDnsOverride,
            mtu = profile.ovpnMtu,
        )
    }
}

/**
 * Referenced-files card (slice D): each ca/cert/key/ta/p12 the
 * config names, missing or included, with one multi-file picker.
 * Tonal grouped surface, one accent, no nested cards.
 */
@Composable
private fun OvpnExternalFilesCard(form: OvpnForm) {
    val missing = form.missingFiles()
    if (missing.isEmpty() && form.attachedFiles.isEmpty() &&
        form.attachError == null) {
        return
    }
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val files = OvpnImportFiles.readAll(context, uris)
                form.attachFiles(files)
            } catch (e: Exception) {
                form.reportAttachError(
                    e.message ?: "Could not read those files.",
                )
            }
        }
    }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            NitrogenText(
                "Referenced files",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            form.attachedFiles.forEach { name ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp),
                ) {
                    Icon(
                        NitrogenIcons.CheckCircle,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    NitrogenText(
                        name,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    NitrogenText(
                        "Included · encrypted",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            missing.forEach { ref ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp),
                ) {
                    Icon(
                        NitrogenIcons.Import,
                        contentDescription = null,
                        tint = colors.error,
                        modifier = Modifier.size(20.dp),
                    )
                    NitrogenText(
                        ref.fileName,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    NitrogenText(
                        ref.directive + " · missing",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error,
                    )
                }
            }
            form.attachError?.let {
                NitrogenText(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }
            if (missing.isNotEmpty()) {
                NitrogenText(
                    "Select them together — or pick the .zip " +
                        "your provider gave you. Files are saved " +
                        "inside the profile, encrypted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                FilledTonalButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Icon(
                        NitrogenIcons.Add,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    NitrogenText(
                        "  Add files",
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OvpnFormFields(
    form: OvpnForm,
    showName: Boolean = true,
    showConfig: Boolean = true,
    identityKey: Any? = form,
    /**
     * Locked/default profile: config AND the auth-user-pass
     * username/password are hidden entirely (no field, no eye)
     * — only non-secret transport options render. The form
     * state still carries them for build()/merge, which freeze
     * them; they must never reach a rendered surface.
     */
    locked: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showName) {
            OutlinedTextField(
                value = form.name,
                onValueChange = { form.name = it },
                label = { NitrogenText("Profile name") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (showConfig && !locked) {
            SecretMultilineField(
                value = form.config,
                onValueChange = { form.onConfigEdited(it) },
                label = ".ovpn config",
                secretName = "OpenVPN config",
                summaryNoun = "Config saved",
                identityKey = identityKey,
                placeholder = {
                    NitrogenText("client\nremote server.example.com 1194\n…")
                },
                supportingText = { NitrogenText(form.configInfo()) },
                isError = form.config.isNotBlank() &&
                    !form.isConfigValid(),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 220.dp),
            )
        }
        OvpnExternalFilesCard(form)
        val badges = form.authBadges(locked)
        if (badges.isNotEmpty()) {
            FlowRow(
                horizontalArrangement =
                    Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                badges.forEach { badge ->
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = colors.secondaryContainer,
                        contentColor =
                            colors.onSecondaryContainer,
                    ) {
                        Row(
                            verticalAlignment =
                                Alignment.CenterVertically,
                            horizontalArrangement =
                                Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(
                                horizontal = 12.dp,
                                vertical = 7.dp,
                            ),
                        ) {
                            Icon(
                                NitrogenIcons.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                            )
                            NitrogenText(
                                badge,
                                style = MaterialTheme.typography
                                    .labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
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
            OvpnMode.entries.forEach { mode ->
                FilterChip(
                    selected = form.mode == mode,
                    onClick = { form.mode = mode },
                    label = { NitrogenText(ovpnModeLabel(mode)) },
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
                NitrogenText(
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
                        NitrogenText(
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
                    label = { NitrogenText("Port") },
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
                    label = { NitrogenText("Proxy user") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f).height(64.dp),
                )
                SecretTextField(
                    value = form.proxyPassword,
                    onValueChange = { form.proxyPassword = it },
                    label = "Proxy password",
                    secretName = "proxy password",
                    identityKey = identityKey,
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
                label = { NitrogenText("Payload (optional)") },
                placeholder = {
                    NitrogenText(
                        "CONNECT [host_port] [protocol][crlf]" +
                            "Host: [host][crlf][crlf]",
                    )
                },
                supportingText = {
                    NitrogenText(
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
                label = { NitrogenText("SNI hostname") },
                placeholder = { NitrogenText("example.com") },
                supportingText = {
                    NitrogenText(
                        "The far end must be an SSL proxy in front " +
                            "of OpenVPN TCP.",
                    )
                },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (!locked) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = form.username,
                onValueChange = { form.username = it },
                label = { NitrogenText("Username") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).height(64.dp),
            )
            SecretTextField(
                value = form.password,
                onValueChange = { form.password = it },
                label = "Password",
                secretName = "password",
                identityKey = identityKey,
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
            NitrogenText(
                "Save password & passphrase on this device " +
                    "(encrypted). Off = ask at connect.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
        if (form.needsKeyPasswordField()) {
            SecretTextField(
                value = form.keyPassword,
                onValueChange = {
                    form.keyPassword = it
                    form.keyPassphrase = it
                },
                label = "Key / PKCS#12 password",
                secretName = "key password",
                identityKey = identityKey,
                modifier = Modifier.fillMaxWidth().height(64.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = form.dnsOverride,
                onValueChange = { form.dnsOverride = it },
                label = { NitrogenText("DNS override") },
                placeholder = { NitrogenText("Server DNS") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).height(64.dp),
            )
            OutlinedTextField(
                value = form.mtu,
                onValueChange = {
                    form.mtu = it.filter { c -> c.isDigit() }
                },
                label = { NitrogenText("MTU") },
                placeholder = { NitrogenText("Auto") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                ),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.weight(1f).height(64.dp),
            )
        }
        form.visibleError()?.let { error ->
            NitrogenText(
                error,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error,
            )
        }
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
                    NitrogenText(
                        "OpenVPN engine",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    NitrogenText(
                        "Built in · no download needed",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            NitrogenText(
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
                    NitrogenText(
                        "Downloading… " +
                            "${(current.fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                is OpenVpnEngineManager.State.Installed -> NitrogenText(
                    "Engine ${current.version} is ready.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.primary,
                )
                else -> Unit
            }
            error?.let {
                NitrogenText(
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
                NitrogenText(
                    "OpenVPN engine",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                NitrogenText(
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
            NitrogenText(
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
            NitrogenText(
                "Disconnect to delete the engine.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/**
 * Settings OpenVPN section: same form as Add/Import, saved through
 * the ViewModel setters. Locked profiles render transport options
 * only (config/credentials hidden, frozen on save), plus engine
 * version/size/delete.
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
                NitrogenText(
                    "OpenVPN",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                )
                NitrogenText(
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
                OvpnFormFields(
                    form,
                    identityKey = profile.id.ifEmpty { form },
                    locked = profile.locked,
                )
                if (saved) {
                    NitrogenText(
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
                        if (built != null && profile.locked) {
                            // Locked: ONLY non-secret transport
                            // options save; config/username/
                            // password setters never run, and a
                            // blank field never wipes a stored
                            // option (mergeLockedEdit rule).
                            viewModel.setOvpnMode(built.ovpnMode)
                            if (built.ovpnProxyHost.isNotEmpty()) {
                                viewModel.setOvpnProxyHost(
                                    built.ovpnProxyHost,
                                )
                            }
                            if (built.ovpnProxyPort > 0) {
                                viewModel.setOvpnProxyPort(
                                    built.ovpnProxyPort,
                                )
                            }
                            if (built.ovpnProxyUsername
                                    .isNotEmpty()
                            ) {
                                viewModel.setOvpnProxyUsername(
                                    built.ovpnProxyUsername,
                                )
                            }
                            if (built.ovpnProxyPassword
                                    .isNotEmpty()
                            ) {
                                viewModel.setOvpnProxyPassword(
                                    built.ovpnProxyPassword,
                                )
                            }
                            if (built.ovpnPayload.isNotEmpty()) {
                                viewModel.setOvpnPayload(
                                    built.ovpnPayload,
                                )
                            }
                            if (built.ovpnSni.isNotEmpty()) {
                                viewModel.setOvpnSni(built.ovpnSni)
                            }
                            if (built.ovpnDnsOverride
                                    .isNotEmpty()
                            ) {
                                viewModel.setOvpnDnsOverride(
                                    built.ovpnDnsOverride,
                                )
                            }
                            viewModel.setOvpnMtu(built.ovpnMtu)
                            saved = true
                        } else if (built != null) {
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
                            viewModel.setOvpnKeyPassword(
                                built.ovpnKeyPassword,
                            )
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
