package com.trigco.nitrogen.model

enum class Transport { UDP, TCP, DOH, DOT }
enum class TunnelMode { SOCKS, VPN }

/** Profile kind: proven DNS tunnel, user-config OpenVPN
 *  (v0.8.48), or SSH (Kotlin/JSch engine). */
enum class ProfileType { DNS, OPENVPN, SSH, XRAY, WIREGUARD }

/**
 * How an SSH profile reaches its server (any host, any port).
 * Every mode ends in a raw byte stream the SSH handshake runs
 * over; see SshDialer for the chain each mode builds.
 */
enum class SshMode {
    /** Straight TCP to host:port. */
    DIRECT,
    /** Payload sent straight to the server, then SSH banner. */
    DIRECT_PAYLOAD,
    /** HTTP proxy CONNECT (payload empty). */
    HTTP_PROXY,
    /** HTTP proxy + custom payload (incl. 101 Switching
     *  Protocols style payloads; 200/101 both accepted). */
    HTTP_PROXY_PAYLOAD,
    SOCKS5_PROXY,
    SOCKS4_PROXY,
    /** TLS wrap (SNI) straight to proxy/server; optional
     *  payload inside the TLS before SSH. */
    SSL_SNI,
    /** HTTP proxy/payload first, then TLS+SNI inside it. */
    PROXY_SNI,
    /** WebSocket upgrade over plain HTTP (Host + path). */
    WS,
    /** WebSocket over TLS (SNI + Host + path). */
    WS_TLS,
    /** WS/WS-TLS reached through HTTP proxy + payload. */
    WS_PROXY,
    /** Provider SlowDNS (original dnstt): SSH stream over a
     *  TXT DNS tunnel to the provider's fixed SSH daemon.
     *  NOT the Nitrogen DNS tunnel; wire-incompatible. */
    SLOWDNS,
}

/**
 * How an OpenVPN profile reaches its server. Everything except
 * [DIRECT] rides a local TCP relay, so those modes need an OpenVPN
 * TCP config (the UI and validator say so plainly).
 */
enum class OvpnMode { DIRECT, HTTP_PROXY, SOCKS5, SSL_SNI }

/** One DNS resolver the user can pick for tunnel traffic. */
data class ResolverEntry(
    val name: String,
    val address: String,
    /** True for user-added resolvers (deletable); false for built-in presets. */
    val custom: Boolean = false,
    /** Built-in group label (e.g. "Robi"); empty for public/custom. */
    val group: String = "",
)

data class TunnelProfile(
    /** Stable library id; "" until stored in the profile library. */
    val id: String = "",
    val name: String = "My profile",
    // No default/factory profile (v0.8.15): a fresh install starts
    // empty and the owner adds their own domain/key or imports a
    // .nit file. Nothing is prefilled or shown.
    val domain: String = "",
    val publicKey: String = "",
    /**
     * True once a real profile exists (entered manually, imported,
     * locked or server-locked). False = empty/onboarding state:
     * Connect and Export stay disabled.
     */
    val profileSet: Boolean = false,
    /**
     * Provenance: true when the domain/key were entered manually or
     * arrived via .nit import. The v0.8.15 migration uses it to tell
     * a deliberately-kept profile apart from the untouched factory
     * defaults older versions prefilled (see [ProfileMigration]).
     */
    val profileCustomized: Boolean = false,
    /**
     * Primary resolver address. Kept as a plain string for compatibility
     * with the engine config; always one of [selectedResolvers] when that
     * set is non-empty (the ViewModel keeps them in sync).
     */
    val resolver: String = "8.8.8.8",
    /** All known resolvers: built-in presets plus user-added customs. */
    val resolvers: List<ResolverEntry> = Resolvers.presetEntries,
    /**
     * Addresses of the resolvers selected for rotation / failover.
     * The engine should try [resolver] first, then the rest of these.
     */
    val selectedResolvers: Set<String> = setOf("8.8.8.8", "1.1.1.1"),
    val transport: Transport = Transport.UDP,
    val mode: TunnelMode = TunnelMode.VPN,
    /** Multi-select: the engine rotates / fails over across these types. */
    val recordTypes: Set<String> = RecordTypes.recommended,
    /**
     * User-starred record types. Favorites are shown first, tried
     * first when connecting, and are what the "Recommended" chip
     * selects once the user has starred anything.
     */
    val favoriteRecordTypes: Set<String> = emptySet(),
    /**
     * Tunnel MTU cap sent to the engine as "mtu" in the config JSON.
     * 0 = Auto: the engine adapts per session/resolver, trying
     * 1400 -> 1232 -> 1000 -> 512 until one works (some resolvers
     * only pass small answers, e.g. 512, others handle 1000/1400).
     * A fixed value (512/1000/1232/1400) caps every session at it;
     * the engine may still step below the cap when a session
     * connects but downstream data does not flow (local/ISP
     * resolvers that truncate or filter large answers). The status
     * line names the reason per resolver, e.g.
     * "192.168.1.1:53:0B/s(no-data q=340 empty=210 trunc=12 ...)".
     */
    val mtu: Int = MTU_AUTO,
    /** smux/KCP buffer KB; 0 = Auto (4 MB). See BUFFER_OPTIONS. */
    val bufferSizeKb: Int = 0,
    /** Total in-flight DNS query workers; 0 = Auto (proven). See DNS_WORKER_OPTIONS. */
    val dnsWorkers: Int = 0,
    /** Experimental smart transport (Phase 2 A/B); default off, legacy fallback. */
    val smartTransport: Boolean = false,
    /** Experimental QUIC transport; default off, legacy fallback. */
    val quicTransport: Boolean = false,
    /** Smart Transport record type: "TXT" (default) or "CAA". */
    val smartRecord: String = "TXT",
    /**
     * True for a profile imported from a locked `.nit` file: every
     * field above stays hidden in the UI, nothing is editable, and
     * it can only be re-exported locked. Connecting still works.
     * Defaults false so profiles saved before this field existed
     * load unchanged.
     */
    val locked: Boolean = false,
    /** Exporter note shown to importer (plain or HTML). */
    val note: String = "",
    /** Expiry epoch ms; 0 = never. Expired profiles refuse connect. */
    val expiresAtEpochMs: Long = 0,
    /** Server-locked profile id; key lives on key service, "" = not server-locked. */
    val serverProfileId: String = "",
    /**
     * HWID this profile is bound to (compact 32-hex, see Hwid);
     * "" = works on any device. Import/connect refuse a mismatch.
     * Changes on factory reset, so bound profiles must be
     * re-exported after one.
     */
    val boundHwid: String = "",
    /**
     * Profile icon selection: "default-shield-flag" (Shield N
     * disc + flag badge), "flag:XX", "operator:ID" or
     * "custom:https://…" — see ProfileIcons. Flat-with-default:
     * old saved/.nit profiles decode as the default icon.
     */
    val icon: String = PROFILE_ICON_DEFAULT,
    // ---- OpenVPN (v0.8.48) -------------------------------------------
    // Flat-with-defaults like every other field: old saved profiles
    // and old .nit payloads decode as DNS with empty OVPN fields.
    val profileType: ProfileType = ProfileType.DNS,
    /** Raw user .ovpn config text (inline certs/keys included). */
    val ovpnConfig: String = "",
    val ovpnMode: OvpnMode = OvpnMode.DIRECT,
    /** Proxy host for HTTP_PROXY / SOCKS5 / SSL_SNI modes. */
    val ovpnProxyHost: String = "",
    val ovpnProxyPort: Int = 0,
    val ovpnProxyUsername: String = "",
    val ovpnProxyPassword: String = "",
    /** Custom payload template ([host]/[port]/[crlf] placeholders). */
    val ovpnPayload: String = "",
    /** TLS SNI hostname for SSL_SNI mode. */
    val ovpnSni: String = "",
    /** auth-user-pass credentials; saved only if the user keeps them. */
    val ovpnUsername: String = "",
    val ovpnPassword: String = "",
    /**
     * Second credential PAIR for default servers (inline config
     * pair vs shared pair): tried once, atomically, only when the
     * primary pair is rejected with an auth failure. Never mixed
     * half-and-half with the primary.
     */
    val ovpnAltUsername: String = "",
    val ovpnAltPassword: String = "",
    /** Third/fourth fallback pairs (inline + per-server +
     *  shared + second shared): the full chain is kept, no
     *  pair is dropped (v0.8.82). */
    val ovpnAlt2Username: String = "",
    val ovpnAlt2Password: String = "",
    val ovpnAlt3Username: String = "",
    val ovpnAlt3Password: String = "",
    /** Passphrase for an encrypted client key / PKCS#12
     *  bundle (askpass). Distinct from the auth-user-pass
     *  password; handed to the core API only, never written
     *  into config text or logs. */
    val ovpnKeyPassword: String = "",
    /** Passphrase for an encrypted client key / PKCS#12 bundle. */
    val ovpnKeyPassphrase: String = "",
    /**
     * Remembered connect-prompt choice: true = username/password/
     * key passphrase may be saved (encrypted at rest), false =
     * session-only, ask again next connect. OTP codes never save.
     */
    val ovpnSaveCredentials: Boolean = true,
    /** DNS server override; "" = config/server-pushed DNS. */
    val ovpnDnsOverride: String = "",
    /** TUN MTU override; 0 = config/server value. */
    val ovpnMtu: Int = 0,
    // ---- SSH ----------------------------------------------------------
    // Flat-with-defaults like OpenVPN: old saved/.nit profiles
    // decode as non-SSH with empty SSH fields. Any host, any port.
    val sshMode: SshMode = SshMode.DIRECT,
    val sshHost: String = "",
    val sshPort: Int = 22,
    val sshUsername: String = "",
    /** Password auth (also keyboard-interactive fallback). */
    val sshPassword: String = "",
    /** Private key text (OpenSSH/PEM: RSA, ECDSA, Ed25519). */
    val sshPrivateKey: String = "",
    val sshKeyPassphrase: String = "",
    /** Pinned host-key fingerprint "SHA256:..." or hex MD5;
     *  "" = trust on first use, then pin what was seen. */
    val sshHostKeyFingerprint: String = "",
    val sshProxyHost: String = "",
    val sshProxyPort: Int = 0,
    val sshProxyUsername: String = "",
    val sshProxyPassword: String = "",
    /** SOCKS4 userid (null-terminated ident string sent in
     *  the SOCKS4 request); "" = fall back to proxy username
     *  at dial time. Distinct from SOCKS5/HTTP proxy auth. */
    val sshSocks4UserId: String = "",
    /** Payload template ([host]/[crlf]/[split] placeholders). */
    val sshPayload: String = "",
    /** TLS SNI for SSL_SNI / PROXY_SNI / WS_TLS. */
    val sshSni: String = "",
    /** WebSocket Host header; "" = sshHost. */
    val sshWsHost: String = "",
    /** WebSocket path; "" = "/". */
    val sshWsPath: String = "",
    /** SlowDNS provider NS domain + 64-hex dnstt public key. */
    val sshDnsDomain: String = "",
    val sshDnsPublicKey: String = "",
    /** Recursive resolver; "" = 8.8.8.8. Never inherited. */
    val sshDnsResolver: String = "",
    /** Resolver transport: UDP, DOH or DOT (TCP rejected). */
    val sshDnsTransport: Transport = Transport.UDP,
    /** UDP gateway (badvpn-udpgw on server loopback, reached
     *  through an SSH channel); 0 = off, DNS-over-TCP only. */
    val sshUdpgwPort: Int = 0,
    /** Parallel SSH connections striping channels: 1, 2 or 4. */
    val sshConnections: Int = 1,
    /**
     * Non-empty when stored/imported config named a mode or
     * transport this build does not know (e.g.
     * "unknown-ssh-mode:FOO"). The profile is kept for
     * inspection/editing but is NEVER usable/connectable:
     * silently downgrading an unknown mode to DIRECT/UDP
     * could dial the wrong endpoint in the clear. Cleared
     * only by an explicit edit that picks a known mode.
     */
    val configError: String = "",
    // ---- Xray ---------------------------------------------------------
    // Flat-with-defaults. xrayConfig is the share link
    // (vless:// vmess:// trojan:// ss://) or full JSON config;
    // secret-bearing, encrypted at rest, hidden when locked.
    val xrayConfig: String = "",
    /** Combo chain: direct|ws-payload|proxy-connect|proxy-payload|
     *  socks5|socks4 (see XrayConfig.comboObject / Go combo). */
    val xrayCombo: String = "direct",
    val xrayProxyHost: String = "",
    val xrayProxyPort: Int = 0,
    val xrayProxyUsername: String = "",
    val xrayProxyPassword: String = "",
    /** TLS wrap to the proxy itself (proxy+SNI+WS). */
    val xrayProxyTls: Boolean = false,
    /** Payload template for payload combos ([host]/[crlf]/[split]). */
    val xrayPayload: String = "",
    /** Expected payload response status; 0 = accept 101 or 200. */
    val xrayExpectStatus: Int = 0,
    /** Xray-over-DNS: chain outbound through the DNS tunnel SOCKS. */
    val xrayOverDns: Boolean = false,
    /** DNS underlay engine: "nitrogen" (Nitrogen DNS tunnel) or
     *  "dnstt" (SlowDNS/dnstt, TXT only). Unknown values refuse
     *  at validate/connect, never silently downgrade. */
    val xrayDnsEngine: String = "nitrogen",
    /** Underlay NS domain; "" = fall back to [domain] (legacy
     *  profiles that carried the tunnel identity there). */
    val xrayDnsDomain: String = "",
    /** Underlay server public key (64 hex); "" = [publicKey]. */
    val xrayDnsPublicKey: String = "",
    /** Recursive resolver; "" = auto (DNSTT: 8.8.8.8; Nitrogen:
     *  [resolver] + selected-resolver rotation). */
    val xrayDnsResolver: String = "",
    /** Resolver transport: "udp" | "doh" | "dot" (TCP rejected). */
    val xrayDnsTransport: String = "udp",
    /** Nitrogen record type: "auto" (= [recordTypes]) or one
     *  record name ("txt", "null", "cname", "caa", "https",
     *  "tlsa", …). DNSTT always forces TXT. */
    val xrayDnsRecord: String = "auto",
    /** DNSTT upstream type: "raw" (provider fixed upstream is
     *  the Xray listener itself), "socks5" (own dnstt-server
     *  -> microsocks) or "ssh" (provider fixed upstream is an
     *  SSH daemon — the normal SlowDNS account: SSH auth over
     *  the raw stream, then a direct-tcpip channel to the
     *  Xray server). Blank = raw for DNSTT. Nitrogen engine
     *  always speaks SOCKS. */
    val xrayDnsUpstream: String = "",
    /** SSH-upstream credentials (SlowDNS account user/pass).
     *  Secret-bearing: encrypted at rest, hidden when locked. */
    val xrayDnsSshUsername: String = "",
    val xrayDnsSshPassword: String = "",
    /** Pinned SSH host-key fingerprint for the upstream
     *  daemon ("SHA256:..."); "" = trust on first use. */
    val xrayDnsSshHostKeyFingerprint: String = "",
    /** Non-secret locked overrides (editable when locked). */
    val xraySni: String = "",
    val xrayWsHost: String = "",
    val xrayWsPath: String = "",
    /** TLS cert pin (SHA-256 hex/base64); "" = system verify.
     *  There is deliberately NO allowInsecure option: generated
     *  config always verifies, pin/verify-name only narrow it. */
    val xrayPinnedPeerCertSha256: String = "",
    /** Cert name to verify against (verifyPeerCertByName). */
    val xrayVerifyPeerCertByName: String = "",
    val xrayDnsOverride: String = "",
    val xrayMtu: Int = 0,
    // ---- WireGuard ----------------------------------------------------
    // Raw .conf text (contains PrivateKey: encrypted at rest,
    // hidden when locked, scripts rejected by the parser).
    val wgConfig: String = "",
    val wgDnsOverride: String = "",
    /** TUN MTU override; 0 = config value or 1280. */
    val wgMtu: Int = 0,
) {
    val isOpenVpn: Boolean get() = profileType == ProfileType.OPENVPN
    val isSsh: Boolean get() = profileType == ProfileType.SSH
    val isXray: Boolean get() = profileType == ProfileType.XRAY
    val isWireGuard: Boolean get() = profileType == ProfileType.WIREGUARD
    /** Any non-DNS engine (nav/tile/hotspot branch on this, not pairs). */
    val isVpnEngine: Boolean get() = profileType != ProfileType.DNS
    val typeLabel: String
        get() = when (profileType) {
            ProfileType.DNS -> "DNS"
            ProfileType.OPENVPN -> "OpenVPN"
            ProfileType.SSH -> "SSH"
            ProfileType.XRAY -> "Xray"
            ProfileType.WIREGUARD -> "WireGuard"
        }

    /** Ephemeral default-server slot (OpenVPN or DNS): locked,
     * hidden from My Profiles, never exportable. */
    val isDefaultEphemeral: Boolean
        get() = serverProfileId == "default-ovpn" ||
            serverProfileId == "default-dns" ||
            serverProfileId == "default-ssh" ||
            serverProfileId == "default-xray" ||
            serverProfileId == "default-wireguard"

    /** Library kind pill label; locked details stay hidden. */
    val kindLabel: String
        get() = when {
            serverProfileId.isNotEmpty() -> when {
                isOpenVpn -> "Locked · OpenVPN"
                isSsh -> "Locked · SSH"
                isXray -> "Locked · Xray"
                isWireGuard -> "Locked · WireGuard"
                else -> "Locked · server"
            }
            locked -> when {
                isOpenVpn -> "Locked · OpenVPN"
                isSsh -> "Locked · SSH"
                isXray -> "Locked · Xray"
                isWireGuard -> "Locked · WireGuard"
                else -> "Locked"
            }
            isOpenVpn -> "OpenVPN"
            isSsh -> "SSH"
            isXray -> "Xray"
            isWireGuard -> "WireGuard"
            else -> "Plain"
        }

    /** Credentials look usable for this profile type. */
    val hasUsableCredentials: Boolean
        get() = if (configError.isNotEmpty()) {
            false
        } else if (isXray) {
            xrayConfig.isNotBlank()
        } else if (isWireGuard) {
            wgConfig.contains("[Interface]") && wgConfig.contains("[Peer]")
        } else if (isSsh) {
            sshHost.isNotBlank() && sshHost.none { it.isWhitespace() } &&
                sshPort in 1..65535 && sshUsername.isNotBlank() &&
                (sshPassword.isNotEmpty() || sshPrivateKey.isNotBlank()) &&
                (sshMode != SshMode.SLOWDNS ||
                    (sshDnsDomain.isNotBlank() &&
                        isValidPublicKey(sshDnsPublicKey)))
        } else if (isOpenVpn) {
            ovpnConfig.isNotBlank() &&
                ovpnConfig.lineSequence().any {
                    it.trimStart().startsWith("remote ") ||
                        it.trimStart().startsWith("remote\t")
                }
        } else {
            domain.isNotBlank() && domain.none { it.isWhitespace() } &&
                (serverProfileId.isNotEmpty() || isValidPublicKey(publicKey))
        }

    /** A real, connectable profile exists (not the empty state). */
    val isConfigured: Boolean get() = profileSet && hasUsableCredentials

    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        expiresAtEpochMs > 0 && nowMs > expiresAtEpochMs

    /**
     * MTU for the Android TUN interface. The engine cap and TUN MTU
     * are different things: manual caps below 1280 (512/1000/1232)
     * must NOT be set on the TUN, because the interface carries an
     * IPv6 address and IPv6 requires MTU >= 1280 — Android throws
     * "Cannot set address" and every manual MTU failed. Clamp the
     * TUN to 1280..1500; the engine still caps DNS payload at the
     * manual value. Auto uses 1500.
     */
    fun effectiveTunMtu(): Int =
        if (mtu == MTU_AUTO) MTU_MAX else mtu.coerceIn(1280, MTU_MAX)

    /** Selected resolver entries, primary first. Falls back to [resolver]. */
    fun activeResolvers(): List<ResolverEntry> {
        val selected = resolvers.filter { it.address in selectedResolvers }
        if (selected.isEmpty()) {
            return listOf(ResolverEntry(name = "Primary", address = resolver))
        }
        return selected.sortedByDescending { it.address == resolver }
    }

    /** Canonical Xray-over-DNS engine ("nitrogen" when blank). */
    val xrayDnsEngineNorm: String
        get() = xrayDnsEngine.trim().lowercase()
            .ifEmpty { "nitrogen" }
    val xrayDnsTransportNorm: String
        get() = xrayDnsTransport.trim().lowercase()
            .ifEmpty { "udp" }
    val xrayDnsUpstreamNorm: String
        get() = xrayDnsUpstream.trim().lowercase()
            .ifEmpty { "raw" }
    val xrayDnsRecordNorm: String
        get() = xrayDnsRecord.trim().lowercase()
            .ifEmpty { "auto" }
    /** Effective underlay domain: explicit field, else legacy. */
    val effectiveXrayDnsDomain: String
        get() = xrayDnsDomain.trim().ifBlank { domain.trim() }
    val effectiveXrayDnsPublicKey: String
        get() = xrayDnsPublicKey.trim()
            .ifBlank { publicKey.trim() }
}

/** MTU setting values: [MTU_AUTO] plus the fixed caps the UI offers. */
const val MTU_AUTO = 0
const val MTU_MAX = 1500
val MTU_OPTIONS = listOf(MTU_AUTO, 512, 1000, 1232, 1400, 1500)
const val MTU_MIN = 512
/** Custom MTU is any value in 512..1500 (TUN stays clamped 1280+). */
fun isValidMtu(mtu: Int): Boolean = mtu == MTU_AUTO || mtu in MTU_MIN..MTU_MAX
/** Buffer presets KB; 0 = Auto. Bigger helps video/high-RTT, uses RAM. */
val BUFFER_OPTIONS = listOf(0, 1024, 2048, 4096, 8192, 16384)
/** DNS workers: 0 = Auto (legacy 100 total / Smart 256 / QUIC 128). */
val DNS_WORKER_OPTIONS = listOf(0, 100, 200, 300, 500)

object Resolvers {
    /**
     * Built-in resolvers grouped for easy extension: add a group (or
     * an entry to one) here and it appears in the Resolvers tab,
     * selectable in the rotation and primary-able like any other.
     * Order is display order. Addresses are the identity — saved
     * selections reference addresses, so never reuse an address for
     * a different resolver.
     */
    val groups: List<Pair<String, List<Pair<String, String>>>> = listOf(
        "Public" to listOf(
            "8.8.8.8" to "Google",
            "8.8.4.4" to "Google secondary",
            "1.1.1.1" to "Cloudflare",
            "1.0.0.1" to "Cloudflare secondary",
            "9.9.9.9" to "Quad9",
            "208.67.222.222" to "OpenDNS",
            "94.140.14.14" to "AdGuard",
        ),
        // Robi (BD carrier) resolvers, owner-supplied 2026-12-15.
        // Local/carrier resolvers go through the same striping and
        // no-data failover logic as any selected resolver.
        "Robi" to listOf(
            "58.145.191.174" to "Robi1",
            "58.145.184.102" to "Robi2",
            "103.25.250.54" to "Robi3",
        ),
    )

    val presets: List<Pair<String, String>> =
        groups.flatMap { (_, entries) -> entries }

    val presetEntries: List<ResolverEntry> = groups.flatMap { (group, entries) ->
        entries.map { (address, name) ->
            ResolverEntry(
                name = name,
                address = address,
                group = if (group == "Public") "" else group,
            )
        }
    }

    /**
     * Merge current built-ins into a saved/imported resolver list:
     * built-ins always present (new ones like Robi appear for
     * existing installs), user customs preserved after them, a saved
     * custom duplicating a built-in address collapses into the
     * built-in. Selection (by address) is untouched.
     */
    fun mergeBuiltIns(saved: List<ResolverEntry>): List<ResolverEntry> {
        // Preserve user drag order: saved order wins, built-in
        // metadata refreshes, missing built-ins append at end.
        val byAddress = presetEntries.associateBy { it.address }
        val seen = mutableSetOf<String>()
        val ordered = saved.mapNotNull { entry ->
            if (!seen.add(entry.address)) return@mapNotNull null
            byAddress[entry.address] ?: entry.takeIf { it.custom }
        }
        return ordered + presetEntries.filter { it.address !in seen }
    }
}


/** 64-hex server public key check, shared by UI validation/migration. */
fun isValidPublicKey(key: String): Boolean =
    key.length == 64 && key.all {
        it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
    }

/** Plausible tunnel domain: labels of letters/digits/hyphens + a dot. */
fun isValidTunnelDomain(domain: String): Boolean {
    val d = domain.trim()
    if (d.length !in 4..253 || d.any { it.isWhitespace() }) return false
    val labels = d.split('.')
    if (labels.size < 2) return false
    return labels.all { label ->
        label.length in 1..63 &&
            !label.startsWith('-') && !label.endsWith('-') &&
            label.all { it.isLetterOrDigit() || it == '-' }
    } && labels.last().length >= 2 && labels.last().all { it.isLetter() }
}

/**
 * v0.8.15 no-default-profile migration. Older versions prefilled a
 * factory domain/key and persisted them on first launch, so a stored
 * profile is not proof the owner ever set one up.
 *
 * Rule (owner-specified): a stored profile is treated as UNSET only
 * when it still exactly equals the old factory domain+key AND was
 * never imported/customized (no provenance flag, not locked, not
 * server-locked). Everything else is preserved untouched:
 *  - own domain and/or key (even one field changed) -> kept, set
 *  - factory values re-entered manually / imported -> kept, set
 *    (provenance flag present)
 *  - locked / server-locked imported profile -> kept, set
 *  - partial/invalid entry -> kept as-is but not connectable
 * Other settings (resolvers, records, transport...) always survive,
 * including on the unset path — only domain/key are cleared.
 */
object ProfileMigration {
    // Old factory defaults, kept ONLY to recognise untouched
    // pre-v0.8.15 installs. Never prefilled or shown in the UI.
    const val FACTORY_DOMAIN = "v.nitrogen.bond"
    const val FACTORY_PUBLIC_KEY =
        "66202ea88608386a234708d20d3d265ac54598b4e1131d87131028036b54fe39"

    fun isUntouchedFactory(profile: TunnelProfile): Boolean =
        !profile.isOpenVpn &&
            !profile.isSsh &&
            !profile.isXray &&
            !profile.isWireGuard &&
            !profile.locked &&
            profile.serverProfileId.isEmpty() &&
            !profile.profileCustomized &&
            profile.domain.trim().equals(FACTORY_DOMAIN, ignoreCase = true) &&
            profile.publicKey.trim().equals(
                FACTORY_PUBLIC_KEY, ignoreCase = true,
            )

    /** Migrate a stored profile; null (nothing saved) stays null. */
    fun migrate(stored: TunnelProfile?): TunnelProfile? {
        if (stored == null) return null
        return when {
            isUntouchedFactory(stored) -> stored.copy(
                domain = "",
                publicKey = "",
                profileSet = false,
                profileCustomized = false,
            )
            stored.hasUsableCredentials -> stored.copy(profileSet = true)
            // Unknown mode/transport: keep the profile (and its
            // set-ness) for editing; hasUsableCredentials=false
            // already refuses connect. Never mark it unset and
            // never downgrade it to a known mode.
            stored.configError.isNotEmpty() -> stored
            else -> stored.copy(profileSet = false)
        }
    }
}

/**
 * Unknown stored mode/transport detector (ProfileStore).
 * Empty/absent raw values are pre-field profiles and keep
 * their historical defaults; a non-empty value this build
 * does not know yields a configError code instead of a
 * silent DIRECT/UDP/VPN downgrade. Only fields relevant to
 * the profile type are judged, so a stale SSH mode on a DNS
 * profile cannot brick it.
 */
fun unknownModeError(
    profileTypeRaw: String,
    sshModeRaw: String,
    ovpnModeRaw: String,
    transportRaw: String,
    tunnelModeRaw: String,
    sshDnsTransportRaw: String,
): String {
    val type = profileTypeRaw.trim()
    if (type.isNotEmpty() &&
        ProfileType.entries.none { it.name.equals(type, true) }
    ) {
        return "unknown-profile-type"
    }
    fun known(raw: String, names: List<String>): Boolean {
        val v = raw.trim()
        return v.isEmpty() || names.any { it.equals(v, true) }
    }
    return when {
        type.equals("SSH", true) && !known(
            sshModeRaw, SshMode.entries.map { it.name },
        ) -> "unknown-ssh-mode"
        type.equals("SSH", true) &&
            sshModeRaw.trim().equals("SLOWDNS", true) &&
            sshDnsTransportRaw.trim().uppercase() !in
            listOf("", "UDP", "DOH", "DOT") ->
            "unknown-ssh-dns-transport"
        type.equals("OPENVPN", true) && !known(
            ovpnModeRaw, OvpnMode.entries.map { it.name },
        ) -> "unknown-ovpn-mode"
        // Xray/WireGuard have no DNS transport/tunnel mode:
        // stale values from a previous type must not brick them.
        !type.equals("SSH", true) &&
            !type.equals("OPENVPN", true) &&
            !type.equals("XRAY", true) &&
            !type.equals("WIREGUARD", true) && !known(
            transportRaw, Transport.entries.map { it.name },
        ) -> "unknown-transport"
        !type.equals("SSH", true) &&
            !type.equals("OPENVPN", true) &&
            !type.equals("XRAY", true) &&
            !type.equals("WIREGUARD", true) && !known(
            tunnelModeRaw, TunnelMode.entries.map { it.name },
        ) -> "unknown-tunnel-mode"
        else -> ""
    }
}

/**
 * Locked-profile edit merge, the ONE rule every edit path
 * uses (library edit + active SSH edit): secrets and the
 * locked identity (host/user/credential/config/domain/key/
 * expiry/HWID/note/icon) stay frozen; only non-secret
 * transport options merge. A blank edited field NEVER wipes
 * a stored value — locked forms legitimately show blanks
 * for hidden fields, and saving such a form must not erase
 * the proxy/payload/SNI or fail validation. (Trade-off:
 * blank cannot clear a locked option; type a replacement.)
 * sshDnsTransport/sshDnsResolver are included so SlowDNS
 * resolver choice stays editable on locked profiles.
 */
fun TunnelProfile.mergeLockedEdit(
    edited: TunnelProfile,
): TunnelProfile {
    fun keep(new: String, old: String): String =
        new.trim().ifEmpty { old }
    fun keepRaw(new: String, old: String): String =
        new.ifEmpty { old }
    fun keepPort(new: Int, old: Int): Int =
        if (new in 1..65535) new else old
    // Picking a known mode in the edit repairs a mode-class
    // configError; identity/transport errors stay refusing.
    val repaired = configError in setOf(
        "unknown-ssh-mode", "unknown-ovpn-mode",
        "unknown-ssh-dns-transport",
    )
    return copy(
        name = edited.name.trim().ifEmpty { name },
        mtu = edited.mtu,
        ovpnMode = edited.ovpnMode,
        ovpnProxyHost = keep(edited.ovpnProxyHost, ovpnProxyHost),
        ovpnProxyPort = keepPort(
            edited.ovpnProxyPort, ovpnProxyPort,
        ),
        ovpnProxyUsername = keepRaw(
            edited.ovpnProxyUsername, ovpnProxyUsername,
        ),
        ovpnProxyPassword = keepRaw(
            edited.ovpnProxyPassword, ovpnProxyPassword,
        ),
        ovpnPayload = keepRaw(edited.ovpnPayload, ovpnPayload),
        ovpnSni = keep(edited.ovpnSni, ovpnSni),
        ovpnDnsOverride = keep(
            edited.ovpnDnsOverride, ovpnDnsOverride,
        ),
        ovpnMtu = edited.ovpnMtu,
        sshMode = edited.sshMode,
        sshProxyHost = keep(edited.sshProxyHost, sshProxyHost),
        sshProxyPort = keepPort(
            edited.sshProxyPort, sshProxyPort,
        ),
        sshProxyUsername = keepRaw(
            edited.sshProxyUsername, sshProxyUsername,
        ),
        sshProxyPassword = keepRaw(
            edited.sshProxyPassword, sshProxyPassword,
        ),
        sshSocks4UserId = keepRaw(
            edited.sshSocks4UserId, sshSocks4UserId,
        ),
        sshPayload = keepRaw(edited.sshPayload, sshPayload),
        sshSni = keep(edited.sshSni, sshSni),
        sshWsHost = keep(edited.sshWsHost, sshWsHost),
        sshWsPath = keep(edited.sshWsPath, sshWsPath),
        sshDnsResolver = keep(
            edited.sshDnsResolver, sshDnsResolver,
        ),
        sshDnsTransport = edited.sshDnsTransport,
        sshUdpgwPort = edited.sshUdpgwPort.coerceIn(0, 65535),
        sshConnections = edited.sshConnections,
        // Xray/WireGuard locked whitelist (ported from the
        // Xray+WG editProfile copy): combo/proxy/payload/SNI/
        // WS/pin/verify/DNS/MTU only. Link, JSON, .conf and
        // keys (xrayConfig/wgConfig) stay frozen + hidden.
        // Blank form fields keep stored values, as above.
        xrayCombo = keep(edited.xrayCombo, xrayCombo),
        xrayProxyHost = keep(edited.xrayProxyHost, xrayProxyHost),
        xrayProxyPort = keepPort(
            edited.xrayProxyPort, xrayProxyPort,
        ),
        xrayProxyUsername = keepRaw(
            edited.xrayProxyUsername, xrayProxyUsername,
        ),
        xrayProxyPassword = keepRaw(
            edited.xrayProxyPassword, xrayProxyPassword,
        ),
        xrayProxyTls = edited.xrayProxyTls,
        xrayPayload = keepRaw(edited.xrayPayload, xrayPayload),
        xrayExpectStatus = edited.xrayExpectStatus,
        xrayOverDns = edited.xrayOverDns,
        // Blank hidden fields keep stored values (locked rule
        // above); engine/transport/record are non-secret
        // options, domain/key follow the same blank-keep rule
        // as the proxy host so a locked form cannot wipe them.
        xrayDnsEngine = keep(edited.xrayDnsEngine, xrayDnsEngine),
        xrayDnsUpstream = keep(
            edited.xrayDnsUpstream, xrayDnsUpstream,
        ),
        xrayDnsSshUsername = keepRaw(
            edited.xrayDnsSshUsername, xrayDnsSshUsername,
        ),
        xrayDnsSshPassword = keepRaw(
            edited.xrayDnsSshPassword, xrayDnsSshPassword,
        ),
        xrayDnsSshHostKeyFingerprint = keep(
            edited.xrayDnsSshHostKeyFingerprint,
            xrayDnsSshHostKeyFingerprint,
        ),
        xrayDnsDomain = keep(edited.xrayDnsDomain, xrayDnsDomain),
        xrayDnsPublicKey = keep(
            edited.xrayDnsPublicKey, xrayDnsPublicKey,
        ),
        xrayDnsResolver = keep(
            edited.xrayDnsResolver, xrayDnsResolver,
        ),
        xrayDnsTransport = keep(
            edited.xrayDnsTransport, xrayDnsTransport,
        ),
        xrayDnsRecord = keep(edited.xrayDnsRecord, xrayDnsRecord),
        xraySni = keep(edited.xraySni, xraySni),
        xrayWsHost = keep(edited.xrayWsHost, xrayWsHost),
        xrayWsPath = keep(edited.xrayWsPath, xrayWsPath),
        xrayPinnedPeerCertSha256 = keep(
            edited.xrayPinnedPeerCertSha256,
            xrayPinnedPeerCertSha256,
        ),
        xrayVerifyPeerCertByName = keep(
            edited.xrayVerifyPeerCertByName,
            xrayVerifyPeerCertByName,
        ),
        xrayDnsOverride = keep(
            edited.xrayDnsOverride, xrayDnsOverride,
        ),
        xrayMtu = edited.xrayMtu,
        wgDnsOverride = keep(edited.wgDnsOverride, wgDnsOverride),
        wgMtu = edited.wgMtu,
        configError = if (repaired) "" else configError,
    )
}

/**
 * Copy with every OTHER engine's fields cleared to defaults,
 * so a stale secret from a previous type (SSH password on a
 * DNS profile, OpenVPN config on an SSH profile, …) can
 * never ride along into storage or a .nit export. The one
 * rule used by edit paths and ProfileNit export alike.
 */
fun TunnelProfile.withoutStaleEngineFields(): TunnelProfile {
    // Shared clear-sets, applied per branch below. Xray-over-DNS
    // is the one exception: its DNS domain/key are the transport
    // identity, not stale fields, so the XRAY branch keeps them
    // while xrayOverDns is on.
    fun TunnelProfile.noOvpn() = copy(
        ovpnConfig = "", ovpnMode = OvpnMode.DIRECT,
        ovpnProxyHost = "", ovpnProxyPort = 0,
        ovpnProxyUsername = "", ovpnProxyPassword = "",
        ovpnPayload = "", ovpnSni = "",
        ovpnUsername = "", ovpnPassword = "",
        ovpnAltUsername = "", ovpnAltPassword = "",
        ovpnAlt2Username = "", ovpnAlt2Password = "",
        ovpnAlt3Username = "", ovpnAlt3Password = "",
        ovpnKeyPassword = "",
        ovpnKeyPassphrase = "", ovpnSaveCredentials = true,
        ovpnDnsOverride = "", ovpnMtu = 0,
    )
    fun TunnelProfile.noSsh() = copy(
        sshMode = SshMode.DIRECT, sshHost = "",
        sshPort = 22, sshUsername = "", sshPassword = "",
        sshPrivateKey = "", sshKeyPassphrase = "",
        sshHostKeyFingerprint = "", sshProxyHost = "",
        sshProxyPort = 0, sshProxyUsername = "",
        sshProxyPassword = "", sshSocks4UserId = "",
        sshPayload = "", sshSni = "", sshWsHost = "",
        sshWsPath = "", sshDnsDomain = "",
        sshDnsPublicKey = "", sshDnsResolver = "",
        sshDnsTransport = Transport.UDP,
        sshUdpgwPort = 0, sshConnections = 1,
    )
    fun TunnelProfile.noXray() = copy(
        xrayConfig = "", xrayCombo = "direct",
        xrayProxyHost = "", xrayProxyPort = 0,
        xrayProxyUsername = "", xrayProxyPassword = "",
        xrayProxyTls = false, xrayPayload = "",
        xrayExpectStatus = 0, xrayOverDns = false,
        xrayDnsEngine = "nitrogen", xrayDnsUpstream = "",
        xrayDnsSshUsername = "", xrayDnsSshPassword = "",
        xrayDnsSshHostKeyFingerprint = "",
        xrayDnsDomain = "",
        xrayDnsPublicKey = "", xrayDnsResolver = "",
        xrayDnsTransport = "udp", xrayDnsRecord = "auto",
        xraySni = "", xrayWsHost = "", xrayWsPath = "",
        xrayPinnedPeerCertSha256 = "",
        xrayVerifyPeerCertByName = "",
        xrayDnsOverride = "", xrayMtu = 0,
    )
    fun TunnelProfile.noWireGuard() = copy(
        wgConfig = "", wgDnsOverride = "", wgMtu = 0,
    )
    fun TunnelProfile.noDnsIdentity() = copy(
        domain = "", publicKey = "",
        smartTransport = false, quicTransport = false,
    )
    return when (profileType) {
        ProfileType.DNS -> noOvpn().noSsh().noXray().noWireGuard()
        ProfileType.OPENVPN ->
            noDnsIdentity().noSsh().noXray().noWireGuard()
        ProfileType.SSH ->
            noDnsIdentity().noOvpn().noXray().noWireGuard()
        ProfileType.XRAY -> noOvpn().noSsh().noWireGuard()
            .copy(
                domain = if (xrayOverDns) domain else "",
                publicKey = if (xrayOverDns) publicKey else "",
                // Underlay identity/options live only while
                // Xray-over-DNS is on; off = cleared to
                // defaults so no stale domain/key rides along.
                xrayDnsEngine = if (xrayOverDns) {
                    xrayDnsEngine
                } else {
                    "nitrogen"
                },
                xrayDnsDomain = if (xrayOverDns) {
                    xrayDnsDomain
                } else {
                    ""
                },
                xrayDnsPublicKey = if (xrayOverDns) {
                    xrayDnsPublicKey
                } else {
                    ""
                },
                xrayDnsResolver = if (xrayOverDns) {
                    xrayDnsResolver
                } else {
                    ""
                },
                xrayDnsTransport = if (xrayOverDns) {
                    xrayDnsTransport
                } else {
                    "udp"
                },
                xrayDnsRecord = if (xrayOverDns) {
                    xrayDnsRecord
                } else {
                    "auto"
                },
                xrayDnsUpstream = if (xrayOverDns) {
                    xrayDnsUpstream
                } else {
                    ""
                },
                xrayDnsSshUsername = if (xrayOverDns) {
                    xrayDnsSshUsername
                } else {
                    ""
                },
                xrayDnsSshPassword = if (xrayOverDns) {
                    xrayDnsSshPassword
                } else {
                    ""
                },
                xrayDnsSshHostKeyFingerprint = if (xrayOverDns) {
                    xrayDnsSshHostKeyFingerprint
                } else {
                    ""
                },
                smartTransport = false, quicTransport = false,
            )
        ProfileType.WIREGUARD ->
            noDnsIdentity().noOvpn().noSsh().noXray()
    }
}
