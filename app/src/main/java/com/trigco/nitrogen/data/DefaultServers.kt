package com.trigco.nitrogen.data

import android.content.Context
import android.util.Base64
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PortUnreachableException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import com.trigco.nitrogen.core.OpenVpnConfig
import com.trigco.nitrogen.core.ServerIdentityParser
import org.json.JSONArray
import org.json.JSONObject

/**
 * Default OpenVPN servers (v0.8.50), Play-VPN model: nothing in
 * APK/repo. Master payload (configs + shared credential) sits
 * encrypted in R2 under a worker secret; app POSTs HWID +
 * timestamp + HMAC, worker re-encrypts per-session bound to
 * HWID+timestamp (5-min window). Decrypted list is memory-only,
 * never cached/logged. Honest limit: shared credential can in
 * theory be hooked at connect on a rooted device — hence the
 * integrity gate below. Long-term: own servers + per-user auth.
 */
data class DefaultServer(
    val id: String,
    val country: String,
    val city: String,
    val proto: String,
    val host: String,
    val port: Int,
    val config: String,
    /** Member of the panel Auto pool (payload servers[].autoPool). */
    val autoPool: Boolean = false,
    val description: String = "",
    val sni: String = "",
    val payload: String = "",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    /** Panel-set flag code (ISO alpha-2) and icon spec.
     *  Carried through payload + cache (v0.8.72); before
     *  this they were dropped at parse and never showed. */
    val flag: String = "",
    val icon: String = "",
    /** Panel credential source: "inline" (config carries
     *  its own pair), "shared" (panel pairs) or "none"
     *  (cert-only config — no username/password at all,
     *  v0.8.82). App used to ignore this and always prefer
     *  inline, so a stale inline pair in a shared server
     *  was tried first. */
    val cred: String = "shared",
    /** Panel per-server pair (servers[].username/password),
     *  when the panel publishes one outside the config.
     *  Primary over the shared pairs; never logged/shown. */
    val username: String = "",
    val password: String = "",
    /** Catalogue source (payload servers[].source):
     *  "panel" = Md's default servers; "vpngate" / "vpnbook"
     *  = free public servers (VPN Gate volunteers, VPNBook)
     *  merged in by the worker (cred "none", never in the
     *  Auto pool). Absent on older payloads/caches reads as
     *  "panel". */
    val source: String = "panel",
    /** Config template ("proton"): config is synthesised
     *  from [host] at connect, so 1,007 Plus rows stay a
     *  small payload instead of 3 MB of repeated CA/key. */
    val template: String = "",
) {
    val effectiveConfig: String
        get() = if (config.isNotBlank()) config
            else if (template == "proton" && host.isNotBlank())
                ProtonTemplate.ovpnConfig(host, proto)
            else config

    val isVpnGate: Boolean
        get() = source.equals("vpngate", ignoreCase = true)

    val isVpnBook: Boolean
        get() = source.equals("vpnbook", ignoreCase = true)

    /** Any free public source (not Md's panel servers). */
    val isFreeSource: Boolean
        get() = isVpnGate || isVpnBook

    val displayName: String
        get() = if (city.isBlank() || city == country) country
            else "$country · $city"
    val isTcp: Boolean get() = proto.equals("tcp", true)

    /** Resolved flag code: panel flag > icon flag:XX >
     *  country > city (Helsinki -> FI). */
    val flagCode: String?
        get() = ServerIdentityParser.resolveFlagCode(
            flag, icon, country, city,
        )

    /** PremiumFlag country key for [flagCode], or null. */
    val flagCountryName: String?
        get() = ServerIdentityParser.countryNameForCode(flagCode)

    val effectiveIcon: String
        get() = ServerIdentityParser.effectiveIcon(icon, flagCode)
}


/**
 * Panel announcement (admin panel -> app sheet), one entry of
 * the payload `announcements[]` beside the top-level
 * `configVersion`: {id,title,body,image,icon,type,
 * configVersion,showOnce,expiry,enabled}. [type] is
 * server/feature/maintenance (unknown reads as feature).
 * [icon] is a profile-icon spec ("flag:BD", "operator:robi",
 * "resolver:cloudflare", "record:TXT", "proto:doh",
 * "custom:https://…"); blank/shield-flag is the type glyph.
 * [image] is an https banner URL. [configVersion] 0 inherits
 * the payload version. [expiry] epoch s/ms or ISO date/instant,
 * blank = never. Queue rules: [DefaultServers.announcementQueue].
 */
data class PanelAnnouncement(
    val id: String,
    val title: String,
    val body: String = "",
    val image: String = "",
    val icon: String = "shield-flag",
    val type: String = "feature",
    val configVersion: Int = 0,
    val showOnce: Boolean = true,
    val expiry: String = "",
    val enabled: Boolean = true,
) {
    val normalizedType: String
        get() = when (type.trim().lowercase()) {
            "server", "servers" -> "server"
            "maintenance", "maint", "downtime" -> "maintenance"
            else -> "feature"
        }

    fun effectiveConfigVersion(payloadConfigVersion: Int): Int =
        if (configVersion > 0) configVersion
        else payloadConfigVersion

    fun isExpired(nowMs: Long): Boolean {
        val expiryMs = parseAnnouncementExpiry(expiry)
        return expiryMs > 0L && nowMs >= expiryMs
    }
}

/**
 * Custom message for THIS device only (panel Users -> Message),
 * one entry of payload `directMessages[]`:
 * {id,title,body,icon,type,direct,configVersion,showOnce,
 * expiry,enabled,createdAt}. The worker filters by deviceHash
 * server-side, so another device's message never reaches this
 * payload, and mirrors the same rows into `announcements[]` so
 * older builds still show the sheet — this build dedupes by id
 * and shows the dedicated message sheet instead. [createdAt] is
 * epoch ms (panel Date.now()). Delivered is marked panel-side
 * on the fetch that carries it; read is reported back as
 * `readMessageIds` on the signed usage POST (see
 * [DefaultServers.ackDeviceMessageRead]).
 */
data class PanelDeviceMessage(
    val id: String,
    val title: String,
    val body: String = "",
    val actionLabel: String = "",
    val actionUrl: String = "",
    val createdAt: Long = 0L,
    val expiry: String = "",
    val icon: String = "shield-flag",
    val type: String = "message",
    val showOnce: Boolean = true,
) {
    fun isExpired(nowMs: Long): Boolean {
        val expiryMs = parseAnnouncementExpiry(expiry)
        return expiryMs > 0L && nowMs >= expiryMs
    }
}

/**
 * One user reply to a [PanelDeviceMessage], queued in the
 * device-message outbox until the signed usage POST carries it
 * as `messageReplies[]` ({id,replyId,text,ts}). [replyId] is a
 * client-generated unique id so a re-sent outbox (offline
 * retry, concurrent usage flush) dedupes panel-side.
 */
data class DeviceMessageReply(
    val id: String,
    val replyId: String,
    val text: String,
    val ts: Long,
)

fun parseAnnouncementExpiry(raw: String?): Long {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty() || value.equals("null", true)) return 0L
    value.toLongOrNull()?.let { epoch ->
        return when {
            epoch <= 0L -> 0L
            epoch < 100_000_000_000L -> epoch * 1000L
            else -> epoch
        }
    }
    try {
        return java.time.Instant.parse(value).toEpochMilli()
    } catch (_: Exception) {
    }
    try {
        return java.time.OffsetDateTime.parse(value)
            .toInstant().toEpochMilli()
    } catch (_: Exception) {
    }
    return try {
        java.time.LocalDate.parse(value).plusDays(1)
            .atStartOfDay(java.time.ZoneOffset.UTC)
            .toInstant().toEpochMilli()
    } catch (_: Exception) {
        0L
    }
}

/**
 * Per-device subscription from the panel payload (v0.8.55):
 * top-level `subscription` is null for an unassigned device,
 * `{plan,expiry,bandwidthLimitGB,usedBytes}` for an assigned
 * one (servers/dnsProfiles already filtered server-side to the
 * assignment), or `{banned:true,reason,banExpiry}` when banned
 * (servers/dnsProfiles/credentials empty server-side).
 * [expiry]/[banExpiry] are ISO date/instant strings, blank =
 * none. Enforcement is server-side; this drives UX only.
 */
data class PanelSubscription(
    val banned: Boolean = false,
    /** Panel disabled this device (separate from a timed ban):
     *  same enforcement — disconnect + Access blocked, and no
     *  default-server connect. */
    val disabled: Boolean = false,
    val reason: String = "",
    val banExpiry: String = "",
    val plan: String = "",
    val expiry: String = "",
    val bandwidthLimitGB: Double = 0.0,
    val usedBytes: Long = 0L,
) {
    /** Banned OR disabled: the one enforcement predicate every
     *  connect guard and the Access blocked sheet key off. */
    val accessBlocked: Boolean
        get() = banned || disabled

    /** Limit in bytes; 0 = unlimited. Panel GB is GiB (2^30). */
    val limitBytes: Long
        get() = if (bandwidthLimitGB > 0) {
            (bandwidthLimitGB * 1_073_741_824.0).toLong()
        } else {
            0L
        }

    /** Home card only for a real plan/expiry/limit/ban. A bare
     *  Free auto-assignment (rides every announcement payload)
     *  must not surface as a "Free · 2 KB used" card. */
    val isMeaningful: Boolean
        get() = accessBlocked || limitBytes > 0 || expiry.isNotBlank() ||
            (plan.isNotBlank() && !plan.equals("Free", ignoreCase = true))

    val limitReached: Boolean
        get() = limitBytes > 0 && usedBytes >= limitBytes

    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean {
        val expiryMs = parseAnnouncementExpiry(expiry)
        return expiryMs > 0L && nowMs >= expiryMs
    }

    /** Used fraction of the limit (0..1), null when unlimited. */
    fun usedFraction(): Float? =
        if (limitBytes > 0) {
            (usedBytes.toDouble() / limitBytes)
                .coerceIn(0.0, 1.0).toFloat()
        } else {
            null
        }
}

/** Auto pool pick strategy (payload autoPool.strategy). */
enum class AutoPoolStrategy {
    LOWEST_PING, LOAD_BALANCE, FAILOVER;

    companion object {
        /** Unknown reads as lowest-ping; _/case variants and
         *  random/weighted (load-balance) + sticky (failover)
         *  aliases accepted. */
        fun parse(raw: String?): AutoPoolStrategy =
            when (raw?.trim()?.lowercase()
                ?.replace('_', '-')?.replace(' ', '-')) {
                "load-balance", "loadbalance", "random",
                "weighted" -> LOAD_BALANCE
                "failover", "fail-over", "sticky" -> FAILOVER
                else -> LOWEST_PING
            }
    }
}

/**
 * Panel Auto pool config: top-level payload `autoPool`
 * {enabled, strategy, rotateMinutes, healthCheckSeconds};
 * members are servers flagged `autoPool: true`.
 */
data class AutoPoolConfig(
    val enabled: Boolean = false,
    val strategy: AutoPoolStrategy = AutoPoolStrategy.LOWEST_PING,
    val rotateMinutes: Int = 0,
    val healthCheckSeconds: Int = 60,
) {
    fun sanitized(): AutoPoolConfig = copy(
        rotateMinutes = rotateMinutes.coerceIn(0, 1440),
        healthCheckSeconds = healthCheckSeconds.coerceIn(15, 3600),
    )
}

/**
 * Pure Auto pool selection (unit-tested). Pings are measured ms;
 * a missing entry is unmeasured, <= 0 is measured-dead.
 */
object AutoPoolSelector {

    /**
     * Healthy (ping > 0) by ping, then unmeasured in payload
     * order, then measured-dead. [excluded] servers are dropped
     * unless that would empty the list.
     */
    fun ranked(
        pool: List<DefaultServer>,
        pings: Map<String, Int>,
        excluded: Set<String> = emptySet(),
    ): List<DefaultServer> {
        val kept = pool.filter { it.id !in excluded }
            .ifEmpty { pool }
        val healthy = kept.filter { (pings[it.id] ?: 0) > 0 }
            .sortedBy { pings[it.id] }
        val unmeasured = kept.filter { it.id !in pings }
        val dead = kept.filter {
            it.id in pings && (pings[it.id] ?: 0) <= 0
        }
        return healthy + unmeasured + dead
    }

    /** Fastest healthy ping in the pool, or null. */
    fun bestPing(
        pool: List<DefaultServer>,
        pings: Map<String, Int>,
    ): Int? = pool.mapNotNull { pings[it.id] }
        .filter { it > 0 }.minOrNull()

    /**
     * Pick by [strategy]. FAILOVER stays on [currentId] while it
     * is healthy or unmeasured and not excluded. LOAD_BALANCE is
     * weighted random (weight = 1/ping; unmeasured counts as the
     * median healthy ping; measured-dead never draws while a
     * healthy/unmeasured server exists); [random] is injected
     * (0..1) for deterministic tests.
     */
    fun pick(
        strategy: AutoPoolStrategy,
        pool: List<DefaultServer>,
        pings: Map<String, Int>,
        excluded: Set<String> = emptySet(),
        currentId: String? = null,
        random: Double = Math.random(),
    ): DefaultServer? {
        if (pool.isEmpty()) return null
        val ranked = ranked(pool, pings, excluded)
        return when (strategy) {
            AutoPoolStrategy.LOWEST_PING -> ranked.first()
            AutoPoolStrategy.FAILOVER -> {
                val current = pool.firstOrNull {
                    it.id == currentId && it.id !in excluded &&
                        ((pings[it.id] ?: 1) > 0)
                }
                current ?: ranked.first()
            }
            AutoPoolStrategy.LOAD_BALANCE -> {
                val alive = ranked.filter {
                    it.id !in pings || (pings[it.id] ?: 0) > 0
                }
                val candidates = alive.ifEmpty { ranked }
                val healthyPings = candidates
                    .mapNotNull { pings[it.id] }
                    .filter { it > 0 }.sorted()
                val median = if (healthyPings.isEmpty()) {
                    100.0
                } else {
                    healthyPings[healthyPings.size / 2].toDouble()
                }
                // Pool order keeps the draw deterministic.
                val ordered = pool.filter { it in candidates }
                val weights = ordered.map { server ->
                    val ping = pings[server.id]
                    if (ping != null && ping > 0) {
                        1.0 / ping
                    } else {
                        1.0 / median
                    }
                }
                val total = weights.sum()
                var roll = random.coerceIn(0.0, 0.999999) * total
                for (i in ordered.indices) {
                    roll -= weights[i]
                    if (roll < 0) return ordered[i]
                }
                ordered.last()
            }
        }
    }
}

/**
 * Default DNS profile from the panel payload (`dnsProfiles[]`).
 * Domain/key are connect-only secrets: the UI shows icon, name
 * and description only, never the domain or key.
 */
data class DefaultDnsProfile(
    val id: String,
    val name: String,
    val description: String,
    val icon: String,
    val domain: String,
    val publicKey: String,
    val resolver: String = "",
    val recordTypes: List<String> = emptyList(),
    /** Panel flag/place (v0.8.73): carried for every engine,
     *  not just OpenVPN; name is the last-resort fallback. */
    val flag: String = "",
    val country: String = "",
    val city: String = "",
) {
    val flagCode: String?
        get() = ServerIdentityParser.resolveFlagCode(
            flag, icon, country, city, name,
        )
    val flagCountryName: String?
        get() = ServerIdentityParser.countryNameForCode(flagCode)
    val effectiveIcon: String
        get() = ServerIdentityParser.effectiveIcon(icon, flagCode)
}

/**
 * Default SSH profile from the panel payload (`sshProfiles[]`).
 * Host/user/credential/payload are connect-only secrets: the UI
 * shows icon, name, description and mode label only.
 */
data class DefaultSshProfile(
    val id: String,
    val name: String,
    val description: String,
    val icon: String,
    val mode: String,
    val host: String,
    val port: Int,
    val username: String,
    val password: String,
    val privateKey: String = "",
    val keyPassphrase: String = "",
    val hostKeyFingerprint: String = "",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    /** SOCKS4 userid; "" = proxy username at dial time. */
    val socks4UserId: String = "",
    val payload: String = "",
    val sni: String = "",
    val wsHost: String = "",
    val wsPath: String = "",
    val dnsDomain: String = "",
    val dnsPublicKey: String = "",
    val dnsResolver: String = "",
    val dnsTransport: String = "UDP",
    val udpgwPort: Int = 0,
    val connections: Int = 1,
    /** Panel flag/place (v0.8.73): carried for every engine,
     *  not just OpenVPN; name is the last-resort fallback. */
    val flag: String = "",
    val country: String = "",
    val city: String = "",
) {
    val flagCode: String?
        get() = ServerIdentityParser.resolveFlagCode(
            flag, icon, country, city, name,
        )
    val flagCountryName: String?
        get() = ServerIdentityParser.countryNameForCode(flagCode)
    val effectiveIcon: String
        get() = ServerIdentityParser.effectiveIcon(icon, flagCode)
}

/** Panel Xray profile (`xrayProfiles[]`): link/JSON + combo fields
 *  are connect-only secrets; UI shows icon/name/description only. */
data class DefaultXrayProfile(
    val id: String,
    val name: String,
    val description: String,
    val icon: String,
    val config: String,
    val combo: String = "direct",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val proxyTls: Boolean = false,
    val payload: String = "",
    val expectStatus: Int = 0,
    val overDns: Boolean = false,
    /** DNS underlay: "direct" | "nitrogen" | "dnstt"
     *  (connect-only secrets below, locked UI like the link
     *  itself). Canonical after parse: direct <=> overDns
     *  false, nitrogen/dnstt <=> overDns true. The default
     *  stays "nitrogen" so a legacy overDns=true construction
     *  without an engine still means Nitrogen. */
    val dnsEngine: String = "nitrogen",
    val dnsDomain: String = "",
    val dnsPublicKey: String = "",
    /** "" = auto (DNSTT 8.8.8.8; Nitrogen profile rotation). */
    val dnsResolver: String = "",
    /** "udp" | "doh" | "dot". */
    val dnsTransport: String = "udp",
    /** "auto" or one record name; DNSTT forces TXT. */
    val dnsRecord: String = "auto",
    /** DNSTT upstream: "raw" | "socks5" | "ssh" ("" = raw). */
    val dnsUpstream: String = "",
    /** SSH-upstream SlowDNS account (connect-only secret). */
    val dnsSshUsername: String = "",
    val dnsSshPassword: String = "",
    val dnsSshHostKeyFingerprint: String = "",
    val sni: String = "",
    val wsHost: String = "",
    val wsPath: String = "",
    val pinnedPeerCertSha256: String = "",
    val verifyPeerCertByName: String = "",
    /** Panel flag/place (v0.8.73): carried for every engine,
     *  not just OpenVPN; name is the last-resort fallback. */
    val flag: String = "",
    val country: String = "",
    val city: String = "",
) {
    val flagCode: String?
        get() = ServerIdentityParser.resolveFlagCode(
            flag, icon, country, city, name,
        )
    val flagCountryName: String?
        get() = ServerIdentityParser.countryNameForCode(flagCode)
    val effectiveIcon: String
        get() = ServerIdentityParser.effectiveIcon(icon, flagCode)
}

/**
 * Panel Xray subscription (`xraySubscriptions[]`): either a
 * subscription [url] the app fetches (token = connect-only
 * secret, locked UI, Keystore-encrypted store) or inline
 * [links] the panel pushes directly. [customHeaders] may carry
 * auth and is treated as secret everywhere.
 */
data class DefaultXraySubscription(
    val id: String,
    val name: String,
    val description: String = "",
    val icon: String = "",
    val url: String = "",
    val links: List<String> = emptyList(),
    val userAgent: String = "",
    val customHeaders: String = "",
    val updateIntervalHours: Long = 24,
    /**
     * Inline server count from payload metadata; -1 when the
     * count is unknown until the subscription URL is fetched
     * (UI shows loading, never a fake 0).
     */
    val linkCount: Int = -1,
)

/** Panel WireGuard profile (`wireguardProfiles[]`): the panel
 *  server's own client config, delivered locked inside the
 *  encrypted payload and cached Keystore-encrypted — private
 *  key/address/endpoint are never shown or exportable in the
 *  app. [config] is the full .conf; the fields mirror it so a
 *  fields-only payload still assembles a connectable config. */
data class DefaultWireGuardProfile(
    val id: String,
    val name: String,
    val description: String,
    val icon: String,
    val config: String = "",
    val privateKey: String = "",
    val address: String = "",
    val presharedKey: String = "",
    val serverPublicKey: String = "",
    val endpoint: String = "",
    val allowedIps: String = "0.0.0.0/0, ::/0",
    val dns: String = "",
    val mtu: Int = 0,
    val keepalive: Int = 0,
    val provisionUrl: String = "",
    /** Panel flag/place (v0.8.73): carried for every engine,
     *  not just OpenVPN; name is the last-resort fallback. */
    val flag: String = "",
    val country: String = "",
    val city: String = "",
) {
    val flagCode: String?
        get() = ServerIdentityParser.resolveFlagCode(
            flag, icon, country, city, name,
        )
    val flagCountryName: String?
        get() = ServerIdentityParser.countryNameForCode(flagCode)
    val effectiveIcon: String
        get() = ServerIdentityParser.effectiveIcon(icon, flagCode)
}

/**
 * Payload count metadata (panel `counts`): header numbers are
 * correct the instant the payload lands, before subscription
 * URL fetches/pings finish. -1 = not sent by an older panel.
 */
data class PanelCounts(
    val servers: Int = -1,
    val dnsProfiles: Int = -1,
    val sshProfiles: Int = -1,
    val xrayProfiles: Int = -1,
    val xraySubscriptions: Int = -1,
    val xraySubscriptionLinks: Int = -1,
    val wireguardProfiles: Int = -1,
    /** VPN Gate subset of [servers]; -1 = not sent. */
    val vpnGate: Int = -1,
    /** VPNBook subset of [servers]; -1 = not sent. */
    val vpnBook: Int = -1,
)

data class DefaultServerList(
    val version: Int,
    val servers: List<DefaultServer>,
    val username: String,
    val password: String,
    val altUsername: String = "",
    val altPassword: String = "",
    /** Panel config version; bumped on every panel publish. */
    val configVersion: Int = 1,
    val announcements: List<PanelAnnouncement> = emptyList(),
    /** Unread custom messages for this device only. */
    val deviceMessages: List<PanelDeviceMessage> = emptyList(),
    /** Panel-deleted message ids: suppress any cached copy. */
    val revokedDeviceMessageIds: List<String> = emptyList(),
    val autoPool: AutoPoolConfig = AutoPoolConfig(),
    val dnsProfiles: List<DefaultDnsProfile> = emptyList(),
    val sshProfiles: List<DefaultSshProfile> = emptyList(),
    val xrayProfiles: List<DefaultXrayProfile> = emptyList(),
    val xraySubscriptions: List<DefaultXraySubscription> =
        emptyList(),
    val wireguardProfiles: List<DefaultWireGuardProfile> = emptyList(),
    /** Panel subscription for this device; null = unassigned. */
    val subscription: PanelSubscription? = null,
    /** When this payload was fetched; 0 = unknown-age cache. */
    val fetchedAtMs: Long = 0L,
    /** Panel publish time (ms); 0 = older panel/cache. */
    val updatedAtMs: Long = 0L,
    val counts: PanelCounts = PanelCounts(),
) {
    /**
     * Auto pool members: empty when the pool is disabled or
     * there are no servers; flagged servers otherwise — and if
     * enabled but none flagged, all PANEL servers (a forgotten
     * flag must not dead-end Auto). Free public servers
     * (VPN Gate / VPNBook) are never auto-picked, flagged or
     * not: Auto is the panel pool promise, and a public
     * operator (VPN Gate keeps logs 2 weeks) must be an
     * explicit tap, never a silent pick.
     */
    fun poolServers(): List<DefaultServer> {
        if (!autoPool.enabled || servers.isEmpty()) {
            return emptyList()
        }
        return servers.filter { it.autoPool && !it.isFreeSource }
            .ifEmpty { servers.filter { !it.isFreeSource } }
    }

    /** Cached payload old enough that connect must refetch first. */
    fun isStale(nowMs: Long = System.currentTimeMillis()): Boolean =
        fetchedAtMs <= 0L || nowMs - fetchedAtMs > STALE_AFTER_MS

    companion object {
        const val STALE_AFTER_MS = 6L * 60 * 60 * 1000
    }
}

object DeviceIntegrity {
    fun tampered(): Boolean {
        if (android.os.Debug.isDebuggerConnected()) return true
        if (android.os.Build.TAGS?.contains("test-keys") == true) {
            return true
        }
        val suPaths = listOf(
            "/system/bin/su", "/system/xbin/su", "/sbin/su",
            "/data/local/xbin/su", "/data/local/bin/su",
            "/system/app/Superuser.apk", "/data/adb/magisk",
        )
        if (suPaths.any { java.io.File(it).exists() }) return true
        return try {
            val maps = java.io.File("/proc/self/maps").readText()
            maps.contains("frida") || maps.contains("gum-js-loop")
        } catch (_: Exception) {
            false
        }
    }
}

object DefaultServers {
    const val MANIFEST_URL =
        "https://apk.nitrogen.bond/ovpn-servers.json"

    /** "tcp-client"/"TCP"/"tcp4-client" -> tcp, udp* -> udp. */
    internal fun normalizeProtoLabel(raw: String): String =
        when {
            raw.trim().lowercase().startsWith("tcp") -> "tcp"
            raw.trim().lowercase().startsWith("udp") -> "udp"
            else -> ""
        }

    /**
     * Opposite-proto sibling for a failed Direct connect:
     * same city first (Denver TCP -> Denver UDP), then same
     * country. Null when no sibling — never invent one.
     */
    fun fallbackFor(
        server: DefaultServer,
        servers: List<DefaultServer>,
    ): DefaultServer? {
        val wantTcp = !server.isTcp
        // Never effectiveConfig here: it synthesises the
        // full template config (CA + tls-crypt) per row, so
        // scanning 1,900 rows built 1,900 configs to pick
        // one sibling. Blank config + template host is the
        // same "dialable" fact, free.
        val candidates = servers.filter {
            it.id != server.id && it.isTcp == wantTcp &&
                (it.config.isNotBlank() ||
                    (it.template.isNotBlank() &&
                        it.host.isNotBlank())) &&
                it.country.equals(server.country, true)
        }
        if (server.host.isNotBlank()) {
            candidates.firstOrNull {
                it.host.equals(server.host, true)
            }?.let { return it }
        }
        if (server.city.isNotBlank()) {
            candidates.firstOrNull {
                it.city.equals(server.city, true)
            }?.let { return it }
        }
        return candidates.firstOrNull()
    }

    /**
     * Credential pairs from every payload shape the panel
     * has shipped: credentials[] (authoritative, in order),
     * a single credentials{} object, and/or the legacy
     * top-level username/password mirror. Complete pairs
     * only, de-duplicated, order preserved. Primary is the
     * first, alt the second distinct pair — previously a
     * payload with credentials[] but no top-level mirror
     * dialled with a BLANK primary and only the second
     * pair as alt.
     */
    internal fun credentialPairs(
        root: JSONObject,
    ): List<Pair<String, String>> {
        val pairs = mutableListOf<Pair<String, String>>()
        fun add(user: String, pass: String) {
            if (user.isNotBlank() && pass.isNotBlank() &&
                (user to pass) !in pairs
            ) {
                pairs += user to pass
            }
        }
        fun addObj(o: JSONObject?) {
            if (o == null) return
            add(
                o.optString("username")
                    .ifBlank { o.optString("user") },
                o.optString("password")
                    .ifBlank { o.optString("pass") },
            )
        }
        val arr = root.optJSONArray("credentials")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                addObj(arr.optJSONObject(i))
            }
        } else {
            addObj(root.optJSONObject("credentials"))
        }
        add(root.optString("username"), root.optString("password"))
        return pairs
    }

    private fun key(): SecretKeySpec {
        val parts = listOf(
            "nitro", "gen-de", "fault-", "server", "s-v1:",
            "7f3a", "c91e", "-ovpn", "-lock", "ed-42",
        )
        return SecretKeySpec(
            MessageDigest.getInstance("SHA-256").digest(
                parts.joinToString("").toByteArray(Charsets.UTF_8),
            ),
            "AES",
        )
    }

    /**
     * Panel request signature: HMAC-SHA256(app key, "hwid.ts")
     * hex — the same signature ovpn-servers and usage.json
     * verify server-side.
     */
    fun hmacHex(hwid: String, ts: Long): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key())
        return mac.doFinal("$hwid.$ts".toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    // Single-flight: launch, foreground, Servers-open and the
    // 60s poll can all ask at once. One network fetch serves
    // them all (result reused for 3s); without this, parallel
    // fetches of the big payload raced and an older response
    // could overwrite a newer cache — a publish then looked
    // like it "loaded after a while".
    private val fetchLock = Any()
    @Volatile private var lastFetchAtMs = 0L
    @Volatile private var lastFetchResult: DefaultServerList? = null
    @Volatile private var lastFetchFailAtMs = 0L
    @Volatile private var lastFetchError: Exception? = null

    fun fetch(context: Context): DefaultServerList =
        synchronized(fetchLock) {
            val now = System.currentTimeMillis()
            val recent = lastFetchResult
            if (recent != null && now - lastFetchAtMs < 30_000) {
                recent
            } else if (lastFetchError != null &&
                now - lastFetchFailAtMs < 10_000
            ) {
                // Coalesce queued callers after a failure:
                // one dead network must not stack serial
                // full-timeout attempts.
                throw lastFetchError!!
            } else {
                try {
                    fetchLocked(context).also {
                        lastFetchResult = it
                        lastFetchAtMs =
                            System.currentTimeMillis()
                        lastFetchError = null
                    }
                } catch (e: Exception) {
                    lastFetchError = e
                    lastFetchFailAtMs =
                        System.currentTimeMillis()
                    throw e
                }
            }
        }

    private fun fetchLocked(context: Context): DefaultServerList {
        if (DeviceIntegrity.tampered()) {
            throw IllegalStateException(
                "Default servers are unavailable on rooted or " +
                    "hooked devices. Manual .ovpn import works.",
            )
        }
        val hwid = DeviceHwid.current(context)
        val ts = System.currentTimeMillis() / 1000
        val sig = hmacHex(hwid, ts)
        val conn = URL(MANIFEST_URL).openConnection()
            as HttpURLConnection
        conn.connectTimeout = 8_000
        conn.readTimeout = 15_000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("User-Agent", "NitrogenTunnel")
        conn.setRequestProperty("Content-Type", "application/json")
        // Never a cached payload: a panel publish must land on
        // the very next fetch (worker also sends no-store).
        conn.useCaches = false
        conn.setRequestProperty(
            "Cache-Control", "no-cache, no-store",
        )
        conn.setRequestProperty("Pragma", "no-cache")
        val body = try {
            conn.outputStream.use {
                it.write(
                    JSONObject().put("hwid", hwid).put("ts", ts)
                        .put("sig", sig).toString().toByteArray(),
                )
            }
            if (conn.responseCode != 200) {
                throw IllegalStateException(
                    "Server list unavailable " +
                        "(${conn.responseCode}).",
                )
            }
            // Bounded read: a broken/hostile endpoint must
            // not OOM the app (170 configs fit far under this).
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0
            conn.inputStream.use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > 16 * 1024 * 1024) {
                        throw IllegalStateException(
                            "Server list too large.",
                        )
                    }
                    out.write(buffer, 0, read)
                }
            }
            out.toString(Charsets.UTF_8.name())
        } catch (e: Exception) {
            // Error path only: success keeps the connection
            // in the pool for the next fetch (keep-alive).
            conn.disconnect()
            throw e
        }
        val sessionKey = SecretKeySpec(
            MessageDigest.getInstance("SHA-256").digest(
                (key().encoded.joinToString("") {
                    "%02x".format(it)
                } + ":" + hwid + ":" + ts).toByteArray(),
            ),
            "AES",
        )
        return decode(body, sessionKey)
            .copy(fetchedAtMs = System.currentTimeMillis())
            .also { fresh ->
                // Cache write (encrypt + file IO for the
                // whole catalogue) off the fetch path: a
                // connect waiting on this fetch must not
                // also wait for the disk.
                Thread({ saveCache(context, fresh) },
                    "default-servers-cache")
                    .apply { isDaemon = true }.start()
            }
    }

    fun decode(
        manifestJson: String,
        decryptKey: SecretKeySpec,
    ): DefaultServerList {
        val manifest = JSONObject(manifestJson)
        val iv = Base64.decode(
            manifest.getString("iv"), Base64.DEFAULT,
        )
        val data = Base64.decode(
            manifest.getString("data"), Base64.DEFAULT,
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, decryptKey,
            GCMParameterSpec(128, iv),
        )
        return parseRoot(JSONObject(
            String(cipher.doFinal(data), Charsets.UTF_8),
        ))
    }

    // Encrypted local cache (v0.8.51): instant list on open,
    // background refresh replaces it. Keystore-backed
    // (CredentialCipher) — NOT the in-APK app key, so a copied
    // cache file cannot be decrypted offline with the APK.
    // Legacy app-key cache (iv.data) still loads once and is
    // rewritten in the new form on the next fetch.
    private fun cacheFile(context: Context) =
        java.io.File(context.filesDir, "default-servers.cache")

    fun loadCache(context: Context): DefaultServerList? = try {
        val raw = cacheFile(context).readText()
        if (raw.startsWith("enc:v1:")) {
            val plain = CredentialCipher.decrypt(raw)
            if (plain.isEmpty()) null
            else parseRoot(JSONObject(plain))
        } else {
            val parts = raw.split(".", limit = 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE, key(),
                GCMParameterSpec(
                    128,
                    Base64.decode(parts[0], Base64.DEFAULT),
                ),
            )
            parseRoot(JSONObject(String(
                cipher.doFinal(
                    Base64.decode(parts[1], Base64.DEFAULT),
                ),
                Charsets.UTF_8,
            )))
        }
    } catch (_: Exception) { null }

    private fun saveCache(context: Context, list: DefaultServerList) {
        try {
            cacheFile(context).writeText(
                CredentialCipher.encrypt(cacheJson(list).toString()),
            )
        } catch (_: Exception) { }
    }

    /** Cache payload JSON; parseRoot(cacheJson(list)) must
     *  round-trip every field the rows/connect need,
     *  flag/country/city included (v0.8.73). */
    internal fun cacheJson(list: DefaultServerList): JSONObject {
        val arr = JSONArray()
        list.servers.forEach { s ->
            arr.put(JSONObject().put("id", s.id)
                .put("country", s.country).put("city", s.city)
                .put("proto", s.proto).put("host", s.host)
                .put("port", s.port).put("config", s.config)
                .put("autoPool", s.autoPool)
                .put("description", s.description)
                .put("sni", s.sni).put("payload", s.payload)
                .put("flag", s.flag).put("icon", s.icon)
                .put("cred", s.cred)
                .put("template", s.template)
                .put("source", s.source)
                .put("username", s.username)
                .put("password", s.password)
                .put("proxy", JSONObject()
                    .put("host", s.proxyHost)
                    .put("port", s.proxyPort)))
        }
        val dnsArr = JSONArray()
        list.dnsProfiles.forEach { d ->
            dnsArr.put(JSONObject().put("id", d.id)
                .put("name", d.name)
                .put("description", d.description)
                .put("icon", d.icon).put("flag", d.flag)
                .put("country", d.country).put("city", d.city)
                .put("domain", d.domain)
                .put("publicKey", d.publicKey)
                .put("resolver", d.resolver)
                .put("recordTypes", JSONArray(d.recordTypes)))
        }
        val root = JSONObject().put("version", list.version)
            .put("servers", arr).put("username", list.username)
            .put("password", list.password)
            .put("credentials", JSONArray()
                .put(JSONObject().put("username", list.username)
                    .put("password", list.password))
                .put(JSONObject().put("username", list.altUsername)
                    .put("password", list.altPassword)))
            .put("configVersion", list.configVersion)
            .put("announcements", JSONArray().also { ja ->
                list.announcements.forEach { a -> ja.put(
                    JSONObject().put("id", a.id)
                        .put("title", a.title)
                        .put("body", a.body)
                        .put("image", a.image)
                        .put("icon", a.icon)
                        .put("type", a.type)
                        .put("configVersion", a.configVersion)
                        .put("showOnce", a.showOnce)
                        .put("expiry", a.expiry)
                        .put("enabled", a.enabled)) }
            })
            .put("directMessages", JSONArray().also { ja ->
                list.deviceMessages.forEach { m -> ja.put(
                    JSONObject().put("id", m.id)
                        .put("title", m.title)
                        .put("body", m.body)
                        .put("actionLabel", m.actionLabel)
                        .put("actionUrl", m.actionUrl)
                        .put("createdAt", m.createdAt)
                        .put("expiry", m.expiry)
                        .put("icon", m.icon)
                        .put("type", m.type)
                        .put("showOnce", m.showOnce)) }
            })
            .put("revokedDeviceMessageIds",
                JSONArray(list.revokedDeviceMessageIds))
            .put("autoPool", JSONObject()
                .put("enabled", list.autoPool.enabled)
                .put("strategy", list.autoPool.strategy.name)
                .put("rotateMinutes", list.autoPool.rotateMinutes)
                .put("healthCheckSeconds",
                    list.autoPool.healthCheckSeconds))
            .put("dnsProfiles", dnsArr)
            .put("sshProfiles", JSONArray().also { ja ->
                list.sshProfiles.forEach { sp -> ja.put(
                    JSONObject().put("id", sp.id)
                        .put("name", sp.name)
                        .put("description", sp.description)
                        .put("icon", sp.icon)
                        .put("flag", sp.flag)
                        .put("country", sp.country)
                        .put("city", sp.city)
                        .put("mode", sp.mode)
                        .put("host", sp.host)
                        .put("port", sp.port)
                        .put("username", sp.username)
                        .put("password", sp.password)
                        .put("privateKey", sp.privateKey)
                        .put("keyPassphrase", sp.keyPassphrase)
                        .put("hostKeyFingerprint", sp.hostKeyFingerprint)
                        .put("proxyHost", sp.proxyHost)
                        .put("proxyPort", sp.proxyPort)
                        .put("proxyUsername", sp.proxyUsername)
                        .put("proxyPassword", sp.proxyPassword)
                        .put("socks4UserId", sp.socks4UserId)
                        .put("payload", sp.payload)
                        .put("sni", sp.sni)
                        .put("wsHost", sp.wsHost)
                        .put("wsPath", sp.wsPath)
                        .put("dnsDomain", sp.dnsDomain)
                        .put("dnsPublicKey", sp.dnsPublicKey)
                        .put("dnsResolver", sp.dnsResolver)
                        .put("dnsTransport", sp.dnsTransport)
                        .put("udpgwPort", sp.udpgwPort)
                        .put("connections", sp.connections)) }
            })
            .put("xrayProfiles", JSONArray().also { ja ->
                list.xrayProfiles.forEach { xp -> ja.put(
                    JSONObject().put("id", xp.id).put("name", xp.name)
                        .put("description", xp.description)
                        .put("icon", xp.icon).put("flag", xp.flag)
                        .put("country", xp.country)
                        .put("city", xp.city)
                        .put("config", xp.config)
                        .put("combo", xp.combo)
                        .put("proxyHost", xp.proxyHost)
                        .put("proxyPort", xp.proxyPort)
                        .put("proxyUsername", xp.proxyUsername)
                        .put("proxyPassword", xp.proxyPassword)
                        .put("proxyTls", xp.proxyTls)
                        .put("payload", xp.payload)
                        .put("expectStatus", xp.expectStatus)
                        .put("overDns", xp.overDns)
                        // Canonical panel form: inactive is
                        // "direct", never nitrogen+overDns=false
                        // (that would reparse as over-DNS on).
                        .put(
                            "dnsEngine",
                            when {
                                !xp.overDns -> "direct"
                                xp.dnsEngine.trim().lowercase() in
                                    setOf("nitrogen", "dnstt") ->
                                    xp.dnsEngine.trim().lowercase()
                                else -> "nitrogen"
                            },
                        )
                        .put("dnsDomain", xp.dnsDomain)
                        .put("dnsPublicKey", xp.dnsPublicKey)
                        .put("dnsResolver", xp.dnsResolver)
                        .put("dnsTransport", xp.dnsTransport)
                        .put("dnsRecord", xp.dnsRecord)
                        .put("sni", xp.sni).put("wsHost", xp.wsHost)
                        .put("wsPath", xp.wsPath)
                        .put("pinnedPeerCertSha256", xp.pinnedPeerCertSha256)
                        .put("verifyPeerCertByName", xp.verifyPeerCertByName)) }
            })
            .put("xraySubscriptions", JSONArray().also { ja ->
                list.xraySubscriptions.forEach { xs -> ja.put(
                    JSONObject().put("id", xs.id)
                        .put("name", xs.name)
                        .put("description", xs.description)
                        .put("icon", xs.icon)
                        .put("url", xs.url)
                        .put("links", JSONArray(xs.links))
                        .put("userAgent", xs.userAgent)
                        .put("customHeaders", xs.customHeaders)
                        .put(
                            "updateIntervalHours",
                            xs.updateIntervalHours,
                        )
                        .put("linkCount", xs.linkCount)) }
            })
            .put("wireguardProfiles", JSONArray().also { ja ->
                list.wireguardProfiles.forEach { wp -> ja.put(
                    JSONObject().put("id", wp.id).put("name", wp.name)
                        .put("description", wp.description)
                        .put("icon", wp.icon).put("flag", wp.flag)
                        .put("country", wp.country)
                        .put("city", wp.city)
                        .put("config", wp.config)
                        .put("privateKey", wp.privateKey)
                        .put("address", wp.address)
                        .put("presharedKey", wp.presharedKey)
                        .put("serverPublicKey", wp.serverPublicKey)
                        .put("endpoint", wp.endpoint)
                        .put("allowedIps", wp.allowedIps)
                        .put("dns", wp.dns).put("mtu", wp.mtu)
                        .put("keepalive", wp.keepalive)
                        .put("provisionUrl", wp.provisionUrl)) }
            })
            .put("subscription", list.subscription?.let { sub ->
                JSONObject().put("banned", sub.banned)
                    .put("disabled", sub.disabled)
                    .put("reason", sub.reason)
                    .put("banExpiry", sub.banExpiry)
                    .put("plan", sub.plan)
                    .put("expiry", sub.expiry)
                    .put("bandwidthLimitGB",
                        sub.bandwidthLimitGB)
                    .put("usedBytes", sub.usedBytes)
            } ?: JSONObject.NULL)
            .put("fetchedAtMs", list.fetchedAtMs)
            .put("updatedAt", list.updatedAtMs)
            .put("counts", JSONObject()
                .put("servers", list.counts.servers)
                .put("dnsProfiles", list.counts.dnsProfiles)
                .put("sshProfiles", list.counts.sshProfiles)
                .put("xrayProfiles", list.counts.xrayProfiles)
                .put(
                    "xraySubscriptions",
                    list.counts.xraySubscriptions,
                )
                .put(
                    "xraySubscriptionLinks",
                    list.counts.xraySubscriptionLinks,
                )
                .put(
                    "wireguardProfiles",
                    list.counts.wireguardProfiles,
                )
                .put("vpnGate", list.counts.vpnGate)
                .put("vpnBook", list.counts.vpnBook))
        return root
    }

    /**
     * App-visible label scrub (Md 2027-01-02): source names
     * and provider server codes never show in the app, even
     * from an older cached payload. Country + city only.
     */
    private val cleanLabelRegexes = listOf(
        Regex(
            "\\s*·\\s*Proton\\s+[A-Z]{2}[A-Z0-9-]*#\\d+",
            RegexOption.IGNORE_CASE,
        ) to "",
        Regex(
            "\\bProton VPN\\b\\s*·?\\s*",
            RegexOption.IGNORE_CASE,
        ) to "",
        Regex("\\bVPN ?Gate\\b\\s*", RegexOption.IGNORE_CASE) to "",
        Regex("\\bVPNBook\\b\\s*", RegexOption.IGNORE_CASE) to "",
        Regex(
            "^Free\\s+(\\d+)(\\s*·\\s*(TCP|UDP)\\s*\\d+)?$",
            RegexOption.IGNORE_CASE,
        ) to "$1",
    )

    private val cleanLabelSpaceRegex = Regex("\\s{2,}")

    internal fun cleanServerLabel(raw: String): String =
        cleanLabelRegexes.fold(raw) { acc, (regex, repl) ->
            acc.replace(regex, repl)
        }
        .replace(cleanLabelSpaceRegex, " ").trim()
        .trimEnd('·', '-', ' ')

    internal fun parseRoot(root: JSONObject): DefaultServerList {
        val arr = root.optJSONArray("servers") ?: JSONArray()
        val servers = ArrayList<DefaultServer>(arr.length())
        for (i in 0 until arr.length()) {
            // One malformed entry must not kill the whole
            // catalogue (strict getString did exactly that).
            val s = arr.optJSONObject(i) ?: continue
            val config = s.optString("config")
            val id = s.optString("id")
            val template = s.optString("template")
                .trim().lowercase()
            val hostLabel = s.optString("host")
            if (id.isBlank() || (config.isBlank() &&
                    !(template == "proton" &&
                        hostLabel.isNotBlank()))) continue
            // Config is the dial truth: panel proto/host/port
            // are labels that can drift from the .ovpn (a
            // "tcp" label on a UDP config, or vice versa).
            val parsedConfig = if (config.isBlank()) null
                else runCatching {
                    OpenVpnConfig.parse(config)
                }.getOrNull()
            val proto = parsedConfig?.proto
                ?: normalizeProtoLabel(s.optString("proto"))
                    .ifEmpty { "udp" }
            servers += DefaultServer(
                id = id,
                country = s.optString("country")
                    .ifBlank { s.optString("city") }
                    .ifBlank { "Unknown" },
                city = cleanServerLabel(s.optString("city")),
                proto = proto,
                host = s.optString("host").ifBlank {
                    parsedConfig?.primary?.host.orEmpty()
                },
                port = s.optInt("port", 0).takeIf { it > 0 }
                    ?: parsedConfig?.primary?.port ?: 1194,
                config = config,
                autoPool = s.optBoolean("autoPool"),
                description = cleanServerLabel(
                    s.optString("description"),
                ),
                sni = s.optString("sni"),
                payload = s.optString("payload"),
                proxyHost = s.optJSONObject("proxy")
                    ?.optString("host").orEmpty(),
                proxyPort = s.optJSONObject("proxy")
                    ?.optInt("port", 0) ?: 0,
                flag = s.optString("flag"),
                icon = s.optString("icon"),
                // Cert-only config shape wins over the panel
                // label: a VPN Gate/OpenGW file stored with
                // cred "shared" (or absent) is still "none" —
                // injecting the shared pair broke its login.
                // Auth configs keep the shared default so the
                // existing catalogue is unchanged.
                cred = run {
                    val raw = s.optString("cred", "shared")
                        .lowercase().trim()
                    when {
                        parsedConfig?.isCertOnly == true ->
                            "none"
                        raw == "inline" -> "inline"
                        raw in setOf(
                            "none", "cert", "cert-only",
                            "certonly",
                        ) -> "none"
                        else -> "shared"
                    }
                },
                username = s.optString("username"),
                source = s.optString("source", "panel")
                    .trim().lowercase().ifBlank { "panel" },
                template = template,
                password = s.optString("password"),
            )
        }
        val annArr = root.optJSONArray("announcements")
        val announcements = ArrayList<PanelAnnouncement>()
        if (annArr != null) {
            for (i in 0 until annArr.length()) {
                val a = annArr.optJSONObject(i) ?: continue
                val title = a.optString("title")
                if (title.isBlank()) continue
                announcements += PanelAnnouncement(
                    id = a.optString("id").ifBlank { "ann-$i" },
                    title = title,
                    body = a.optString("body"),
                    image = a.optString("image"),
                    icon = a.optString("icon", "shield-flag"),
                    type = a.optString("type", "feature"),
                    configVersion = a.optInt("configVersion", 0),
                    showOnce = a.optBoolean("showOnce", true),
                    expiry = a.optString("expiry"),
                    enabled = a.optBoolean("enabled", true),
                )
            }
        }
        val deviceMessages = parseDeviceMessages(root)
        val directIds = deviceMessages.map { it.id }.toSet()
        val revokedIds = ArrayList<String>()
        root.optJSONArray("revokedDeviceMessageIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i).trim()
                    .takeIf { it.isNotEmpty() }?.let { revokedIds += it }
            }
        }
        val poolObj = root.optJSONObject("autoPool")
        val autoPool = if (poolObj == null) {
            AutoPoolConfig()
        } else {
            AutoPoolConfig(
                enabled = poolObj.optBoolean("enabled"),
                strategy = AutoPoolStrategy.parse(
                    poolObj.optString("strategy"),
                ),
                rotateMinutes = poolObj.optInt("rotateMinutes", 0),
                healthCheckSeconds =
                    poolObj.optInt("healthCheckSeconds", 60),
            ).sanitized()
        }
        val credPairs = credentialPairs(root)
        val primaryCred = credPairs.firstOrNull()
        val altCred = credPairs.getOrNull(1)
        val subscription = parseSubscription(root)
        // Banned/disabled/expired/limit-reached: purge every
        // usable default config at parse time, so neither the
        // live list nor the encrypted cache keeps servers,
        // credentials or profiles a blocked device could still
        // dial. The subscription marker itself stays (connect
        // guard + Access blocked sheet); an unban/renewal
        // refetch restores the catalogue. (Server-side
        // filtering is the real enforcement; this stops the
        // cached catalogue outliving the assignment.)
        val blocked = subscription?.let {
            it.accessBlocked || it.isExpired() ||
                it.limitReached
        } == true
        return DefaultServerList(
            version = root.optInt("version", 1),
            servers = if (blocked) emptyList() else servers,
            username = if (blocked) "" else
                primaryCred?.first.orEmpty(),
            altUsername = if (blocked) "" else
                altCred?.first.orEmpty(),
            altPassword = if (blocked) "" else
                altCred?.second.orEmpty(),
            password = if (blocked) "" else
                primaryCred?.second.orEmpty(),
            configVersion = root.optInt("configVersion", 1),
            announcements = announcements.filter {
                it.id !in directIds
            },
            // Kept even when banned/disabled: the message may be
            // the explanation (servers/credentials stay purged).
            deviceMessages = deviceMessages,
            revokedDeviceMessageIds = revokedIds,
            autoPool = autoPool,
            dnsProfiles = if (blocked) {
                emptyList()
            } else {
                parseDnsProfiles(root)
            },
            sshProfiles = if (blocked) {
                emptyList()
            } else {
                parseSshProfiles(root)
            },
            xrayProfiles = if (blocked) emptyList() else parseXrayProfiles(root),
            xraySubscriptions = if (blocked) {
                emptyList()
            } else {
                parseXraySubscriptions(root)
            },
            wireguardProfiles = if (blocked) emptyList() else parseWireGuardProfiles(root),
            subscription = subscription,
            fetchedAtMs = root.optLong("fetchedAtMs", 0L),
            // Panel sends ms now, seconds before: normalise.
            updatedAtMs = root.optLong("updatedAt", 0L).let {
                if (it in 1..9_999_999_999L) it * 1000 else it
            },
            counts = root.optJSONObject("counts")?.let { c ->
                PanelCounts(
                    servers = c.optInt("servers", -1),
                    dnsProfiles = c.optInt("dnsProfiles", -1),
                    sshProfiles = c.optInt("sshProfiles", -1),
                    xrayProfiles = c.optInt("xrayProfiles", -1),
                    xraySubscriptions =
                        c.optInt("xraySubscriptions", -1),
                    xraySubscriptionLinks =
                        c.optInt("xraySubscriptionLinks", -1),
                    wireguardProfiles =
                        c.optInt("wireguardProfiles", -1),
                    vpnGate = c.optInt("vpnGate", -1),
                    vpnBook = c.optInt("vpnBook", -1),
                )
            } ?: PanelCounts(),
        )
    }

    /**
     * Panel `subscription`: absent/null (unassigned device) or
     * an object. Tolerant of numeric strings; a banned object
     * may carry only banned/reason/banExpiry.
     */
    private fun parseSubscription(
        root: JSONObject,
    ): PanelSubscription? {
        // Top-level blocked/disabled/banned flags (panel may put
        // enforcement outside `subscription`) merge in below.
        fun flag(obj: JSONObject?, key: String): Boolean {
            if (obj == null) return false
            if (obj.optBoolean(key)) return true
            return obj.optString(key).trim().lowercase() in
                setOf("true", "1", "yes")
        }
        val rootBlocked = flag(root, "banned") ||
            flag(root, "blocked") || flag(root, "disabled")
        val sub = root.optJSONObject("subscription")
        if (sub == null) {
            return if (rootBlocked) {
                PanelSubscription(
                    banned = true,
                    reason = root.optString("reason")
                        .ifBlank { root.optString("blockedReason") },
                    banExpiry = root.optString("banExpiry"),
                )
            } else {
                null
            }
        }
        fun num(key: String): Double =
            sub.optDouble(key, Double.NaN).takeIf { !it.isNaN() }
                ?: sub.optString(key).toDoubleOrNull() ?: 0.0
        val status = listOf("status", "state")
            .firstNotNullOfOrNull {
                sub.optString(it).trim().lowercase()
                    .takeIf(String::isNotBlank)
            }.orEmpty()
        return PanelSubscription(
            banned = flag(sub, "banned") || flag(sub, "blocked") ||
                status in setOf("banned", "blocked", "suspended") ||
                rootBlocked,
            disabled = flag(sub, "disabled") ||
                status in setOf("disabled", "inactive"),
            reason = sub.optString("reason")
                .ifBlank { root.optString("reason") },
            banExpiry = sub.optString("banExpiry")
                .ifBlank { root.optString("banExpiry") },
            plan = sub.optString("plan"),
            expiry = sub.optString("expiry"),
            bandwidthLimitGB = num("bandwidthLimitGB")
                .coerceAtLeast(0.0),
            usedBytes = num("usedBytes").toLong()
                .coerceAtLeast(0L),
        )
    }

    // ---- announcement queue + seen-state ----

    fun announcementQueue(
        list: DefaultServerList,
        storedConfigVersion: Int,
        dismissedIds: Set<String>,
        sessionShownIds: Set<String>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<PanelAnnouncement> {
        val seen = HashSet<String>()
        return list.announcements.filter { a ->
            if (!a.enabled || a.title.isBlank()) {
                return@filter false
            }
            if (a.isExpired(nowMs)) return@filter false
            if (a.id in sessionShownIds) return@filter false
            if (!seen.add(a.id)) return@filter false
            if (!a.showOnce) return@filter true
            if (a.id in dismissedIds) return@filter false
            val effective =
                a.effectiveConfigVersion(list.configVersion)
            effective == 0 || effective > storedConfigVersion
        }
    }

    private fun annPrefs(context: Context) =
        context.getSharedPreferences("panel_announce", 0)

    fun announcementSeenState(
        context: Context,
    ): Pair<Int, Set<String>> {
        val prefs = annPrefs(context)
        return prefs.getInt("seen_config_version", 0) to
            (prefs.getStringSet("seen_ids", emptySet())
                ?: emptySet()).toSet()
    }

    fun rememberAnnouncementDismissed(
        context: Context, id: String,
    ) {
        val prefs = annPrefs(context)
        val ids = (prefs.getStringSet("seen_ids", emptySet())
            ?: emptySet()).toMutableSet()
        ids += id
        prefs.edit()
            .putStringSet("seen_ids", ids.toList().takeLast(100).toSet())
            .apply()
    }

    fun advanceAnnouncementConfigVersion(
        context: Context, version: Int,
    ) {
        val prefs = annPrefs(context)
        val stored = prefs.getInt("seen_config_version", 0)
        if (version > stored) {
            prefs.edit()
                .putInt("seen_config_version", version).apply()
        }
    }

    private fun parseDeviceMessages(
        root: JSONObject,
    ): List<PanelDeviceMessage> {
        val arr = root.optJSONArray("directMessages")
            ?: root.optJSONArray("deviceMessages")
            ?: return emptyList()
        val out = ArrayList<PanelDeviceMessage>()
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val id = m.optString("id").trim()
            val title = m.optString("title").trim()
            if (id.isEmpty() || title.isEmpty() ||
                !seen.add(id)
            ) {
                continue
            }
            val url = m.optString("actionUrl").trim()
            val safeUrl = if (url.startsWith("https://") &&
                url.length <= 500
            ) {
                url
            } else {
                ""
            }
            out += PanelDeviceMessage(
                id = id,
                title = title.take(120),
                body = m.optString("body").take(2000),
                actionLabel = if (safeUrl.isEmpty()) {
                    ""
                } else {
                    m.optString("actionLabel").trim().take(40)
                        .ifBlank { "Open" }
                },
                actionUrl = safeUrl,
                createdAt = m.optLong("createdAt", 0L),
                expiry = m.optString("expiry"),
                icon = m.optString("icon", "shield-flag"),
                type = m.optString("type", "message"),
                showOnce = m.optBoolean("showOnce", true),
            )
        }
        return out.sortedBy { it.createdAt }
    }

    /**
     * Eligible device messages in payload order: not expired,
     * not revoked panel-side, not already read on this device,
     * not already shown this session. Pure; unit-tested.
     */
    fun deviceMessageQueue(
        list: DefaultServerList,
        readIds: Set<String>,
        sessionShownIds: Set<String>,
        nowMs: Long = System.currentTimeMillis(),
    ): List<PanelDeviceMessage> {
        val revoked = list.revokedDeviceMessageIds.toSet()
        return list.deviceMessages.filter { m ->
            m.title.isNotBlank() && !m.isExpired(nowMs) &&
                m.id !in revoked &&
                (!m.showOnce || m.id !in readIds) &&
                m.id !in sessionShownIds
        }
    }

    // ---- device-message read-state + ack outbox ----
    // Read ids persist locally so a message never re-shows while
    // its read ack is still in flight; pending acks persist so
    // delivered/read reaches the panel after an offline dismiss
    // or an app kill. Read supersedes a queued delivered.

    private fun msgPrefs(context: Context) =
        context.getSharedPreferences("panel_device_msg", 0)

    fun deviceMessageReadIds(context: Context): Set<String> =
        (msgPrefs(context).getStringSet("read_ids", emptySet())
            ?: emptySet()).toSet()

    fun rememberDeviceMessageRead(
        context: Context, id: String, showOnce: Boolean = true,
    ) {
        if (showOnce) {
            val prefs = msgPrefs(context)
            val ids = (prefs.getStringSet("read_ids", emptySet())
                ?: emptySet()).toMutableSet()
            ids += id
            prefs.edit()
                .putStringSet(
                    "read_ids", ids.toList().takeLast(100).toSet(),
                )
                .apply()
        }
        queueDeviceMessageAck(context, id, "read")
    }

    /** Read ids still owed to the panel (usage POST payload). */
    fun pendingReadMessageIds(context: Context): List<String> =
        (msgPrefs(context).getStringSet("pending_acks", emptySet())
            ?: emptySet())
            .filter { it.endsWith(":read") }
            .map { it.removeSuffix(":read") }

    fun clearReadMessageAcks(
        context: Context, ids: Collection<String>,
    ) {
        if (ids.isEmpty()) return
        val prefs = msgPrefs(context)
        val left = (prefs.getStringSet("pending_acks", emptySet())
            ?: emptySet()).toMutableSet()
        ids.forEach { left.remove("$it:read") }
        prefs.edit().putStringSet("pending_acks", left).apply()
    }

    // ---- device-message reactions + replies outbox ----
    // Selected reaction per message id persists ("reactions",
    // msgId -> emoji) so reopening a sheet shows it; the owed
    // copy ("pending_reactions", latest per message wins, empty
    // emoji = removal) and queued replies ("pending_replies",
    // JSON array) flush on the same signed usage POST as the
    // read acks and clear only on HTTP 200.

    private val msgOutboxLock = Any()

    private fun msgJsonObject(
        prefs: android.content.SharedPreferences, key: String,
    ): JSONObject = try {
        JSONObject(prefs.getString(key, null) ?: "{}")
    } catch (_: Exception) {
        JSONObject()
    }

    /** Emoji this device reacted with, "" when none. */
    fun deviceMessageReaction(
        context: Context, id: String,
    ): String = synchronized(msgOutboxLock) {
        msgJsonObject(msgPrefs(context), "reactions")
            .optString(id)
    }

    /**
     * Records [emoji] as this device's reaction to message
     * [id] ("" removes it) and queues it for the panel,
     * replacing any still-pending reaction for that message.
     */
    fun queueDeviceMessageReaction(
        context: Context, id: String, emoji: String,
    ) {
        if (id.isBlank()) return
        synchronized(msgOutboxLock) {
            val prefs = msgPrefs(context)
            val selected = msgJsonObject(prefs, "reactions")
            if (emoji.isEmpty()) selected.remove(id)
            else selected.put(id, emoji)
            // Bound the store; oldest messages lose their
            // remembered reaction first (arbitrary order).
            while (selected.length() > 100) {
                val keys = selected.keys()
                var dropped = false
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (key != id) {
                        selected.remove(key)
                        dropped = true
                        break
                    }
                }
                if (!dropped) break
            }
            val pending = msgJsonObject(prefs, "pending_reactions")
            pending.put(id, emoji)
            prefs.edit()
                .putString("reactions", selected.toString())
                .putString("pending_reactions", pending.toString())
                .apply()
        }
    }

    /** Reactions still owed to the panel (msgId -> emoji). */
    fun pendingMessageReactions(
        context: Context,
    ): Map<String, String> = synchronized(msgOutboxLock) {
        val pending = msgJsonObject(
            msgPrefs(context), "pending_reactions",
        )
        val out = LinkedHashMap<String, String>()
        val keys = pending.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            out[key] = pending.optString(key)
        }
        out
    }

    /**
     * Queues a reply to message [id] (trimmed, capped at 500
     * chars) and returns its unique client id, or "" when the
     * text is empty and nothing was queued.
     */
    fun queueDeviceMessageReply(
        context: Context, id: String, text: String,
    ): String {
        val clean = text.trim().take(500)
        if (id.isBlank() || clean.isEmpty()) return ""
        val reply = DeviceMessageReply(
            id = id,
            replyId = java.util.UUID.randomUUID().toString(),
            text = clean,
            ts = System.currentTimeMillis(),
        )
        synchronized(msgOutboxLock) {
            val prefs = msgPrefs(context)
            val queued = pendingMessageRepliesLocked(prefs)
                .takeLast(49) + reply
            prefs.edit().putString(
                "pending_replies",
                JSONArray().apply {
                    queued.forEach { r ->
                        put(
                            JSONObject()
                                .put("id", r.id)
                                .put("replyId", r.replyId)
                                .put("text", r.text)
                                .put("ts", r.ts),
                        )
                    }
                }.toString(),
            ).apply()
        }
        return reply.replyId
    }

    private fun pendingMessageRepliesLocked(
        prefs: android.content.SharedPreferences,
    ): List<DeviceMessageReply> {
        val arr = try {
            JSONArray(prefs.getString("pending_replies", null)
                ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
        val out = ArrayList<DeviceMessageReply>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val replyId = o.optString("replyId")
            val text = o.optString("text")
            if (replyId.isBlank() || text.isBlank()) continue
            out += DeviceMessageReply(
                id = o.optString("id"),
                replyId = replyId,
                text = text,
                ts = o.optLong("ts"),
            )
        }
        return out
    }

    /** Replies still owed to the panel, oldest first. */
    fun pendingMessageReplies(
        context: Context,
    ): List<DeviceMessageReply> = synchronized(msgOutboxLock) {
        pendingMessageRepliesLocked(msgPrefs(context))
    }

    /**
     * Drops exactly the outbox entries a successful (HTTP 200)
     * usage POST carried. A reaction queued again while that
     * POST was in flight has a different value and survives;
     * replies clear by [DeviceMessageReply.replyId].
     */
    fun clearMessageOutbox(
        context: Context,
        readIds: Collection<String>,
        reactions: Map<String, String>,
        replies: List<DeviceMessageReply>,
    ) {
        if (readIds.isEmpty() && reactions.isEmpty() &&
            replies.isEmpty()
        ) {
            return
        }
        synchronized(msgOutboxLock) {
            val prefs = msgPrefs(context)
            val edit = prefs.edit()
            if (readIds.isNotEmpty()) {
                val left = (prefs.getStringSet(
                    "pending_acks", emptySet(),
                ) ?: emptySet()).toMutableSet()
                readIds.forEach { left.remove("$it:read") }
                edit.putStringSet("pending_acks", left)
            }
            if (reactions.isNotEmpty()) {
                val pending = msgJsonObject(
                    prefs, "pending_reactions",
                )
                reactions.forEach { (id, emoji) ->
                    if (pending.optString(id, "\u0000") == emoji) {
                        pending.remove(id)
                    }
                }
                edit.putString(
                    "pending_reactions", pending.toString(),
                )
            }
            if (replies.isNotEmpty()) {
                val sent = replies.map { it.replyId }.toSet()
                val left = pendingMessageRepliesLocked(prefs)
                    .filter { it.replyId !in sent }
                edit.putString(
                    "pending_replies",
                    JSONArray().apply {
                        left.forEach { r ->
                            put(
                                JSONObject()
                                    .put("id", r.id)
                                    .put("replyId", r.replyId)
                                    .put("text", r.text)
                                    .put("ts", r.ts),
                            )
                        }
                    }.toString(),
                )
            }
            edit.apply()
        }
    }

    fun queueDeviceMessageAck(
        context: Context, id: String, status: String,
    ) {
        val prefs = msgPrefs(context)
        val pending = (prefs.getStringSet("pending_acks", emptySet())
            ?: emptySet()).toMutableSet()
        if (status == "read") pending.remove("$id:delivered")
        if ("$id:read" !in pending) pending += "$id:$status"
        prefs.edit().putStringSet("pending_acks", pending).apply()
    }

    /**
     * Blocking; call on IO. Reports read ids on the signed
     * usage POST — the panel's read channel for direct
     * messages (`readMessageIds`, same HMAC as usage). Zero
     * deltas: counters are untouched. True when recorded.
     */
    fun ackDeviceMessageRead(
        context: Context, ids: List<String>,
    ): Boolean = postDeviceMessageOutbox(
        context, ids, emptyMap(), emptyList(),
    )

    /**
     * Blocking; call on IO. One signed usage POST carrying
     * every owed direct-message entry: `readMessageIds`,
     * `messageReactions` ([{id,emoji}], empty emoji removes)
     * and `messageReplies` ([{id,replyId,text,ts}]). Zero
     * deltas: counters are untouched. True only on HTTP 200.
     */
    fun postDeviceMessageOutbox(
        context: Context,
        readIds: List<String>,
        reactions: Map<String, String>,
        replies: List<DeviceMessageReply>,
    ): Boolean {
        if (readIds.isEmpty() && reactions.isEmpty() &&
            replies.isEmpty()
        ) {
            return true
        }
        val hwid = DeviceHwid.current(context)
        if (hwid.isBlank()) return false
        val ts = System.currentTimeMillis() / 1000
        val body = JSONObject().put("hwid", hwid).put("ts", ts)
            .put("sig", hmacHex(hwid, ts))
            .put("up", 0).put("down", 0)
            .put("readMessageIds", JSONArray(readIds))
            .put(
                "messageReactions",
                JSONArray().apply {
                    reactions.forEach { (id, emoji) ->
                        put(
                            JSONObject()
                                .put("id", id)
                                .put("emoji", emoji),
                        )
                    }
                },
            )
            .put(
                "messageReplies",
                JSONArray().apply {
                    replies.forEach { r ->
                        put(
                            JSONObject()
                                .put("id", r.id)
                                .put("replyId", r.replyId)
                                .put("text", r.text)
                                .put("ts", r.ts),
                        )
                    }
                },
            )
            .toString()
        return try {
            val conn = URL(
                "https://apk.nitrogen.bond/usage.json",
            ).openConnection() as HttpURLConnection
            conn.connectTimeout = 12_000
            conn.readTimeout = 20_000
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("User-Agent", "NitrogenTunnel")
            conn.setRequestProperty(
                "Content-Type", "application/json",
            )
            try {
                conn.outputStream.use {
                    it.write(body.toByteArray(Charsets.UTF_8))
                }
                conn.responseCode == 200
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Blocking; call on IO. Flushes the whole persisted
     * direct-message outbox (read acks + reactions + replies)
     * in one POST; entries clear only on HTTP 200, so an
     * offline react/reply/dismiss reaches the panel on the
     * next launch or flush.
     */
    fun flushDeviceMessageAcks(context: Context) {
        val ids = pendingReadMessageIds(context)
        val reactions = pendingMessageReactions(context)
        val replies = pendingMessageReplies(context)
        if (ids.isEmpty() && reactions.isEmpty() &&
            replies.isEmpty()
        ) {
            return
        }
        if (postDeviceMessageOutbox(
                context, ids, reactions, replies,
            )
        ) {
            clearMessageOutbox(context, ids, reactions, replies)
        }
    }

    /**
     * Panel `dnsProfiles[]`: tolerant of field naming
     * (name/title, description/desc, publicKey/key, records as
     * array or CSV). Entries without a usable domain+key are
     * dropped, never shown as dead rows.
     */
    private fun parseDnsProfiles(
        root: JSONObject,
    ): List<DefaultDnsProfile> {
        val arr = root.optJSONArray("dnsProfiles")
            ?: root.optJSONArray("dns_profiles")
            ?: return emptyList()
        val out = ArrayList<DefaultDnsProfile>(arr.length())
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            fun first(vararg keys: String): String =
                keys.firstNotNullOfOrNull { k ->
                    d.optString(k).trim().takeIf { it.isNotEmpty() }
                }.orEmpty()
            val domain = first("domain", "host")
            val key = first("publicKey", "public_key", "key")
            if (domain.isEmpty() || key.isEmpty()) continue
            val records = mutableListOf<String>()
            val recArr = d.optJSONArray("recordTypes")
                ?: d.optJSONArray("records")
            if (recArr != null) {
                for (j in 0 until recArr.length()) {
                    recArr.optString(j).trim().uppercase()
                        .takeIf { it.isNotEmpty() }?.let { records += it }
                }
            } else {
                first("recordTypes", "records").split(",")
                    .map { it.trim().uppercase() }
                    .filter { it.isNotEmpty() }
                    .forEach { records += it }
            }
            out += DefaultDnsProfile(
                id = first("id").ifEmpty { "dns-$i" },
                name = first("name", "title").ifEmpty { "DNS server" },
                description = first(
                    "description", "desc", "subtitle",
                ),
                icon = first("icon"),
                flag = first("flag"),
                country = first("country"),
                city = first("city"),
                domain = domain,
                publicKey = key,
                resolver = first("resolver"),
                recordTypes = records.distinct(),
            )
        }
        return out
    }

    /**
     * Panel `sshProfiles[]`: locked SSH servers. Tolerant key
     * spellings like dnsProfiles; entries without host/user or
     * any credential are dropped, never shown half-usable.
     */
    private fun parseSshProfiles(
        root: JSONObject,
    ): List<DefaultSshProfile> {
        val arr = root.optJSONArray("sshProfiles")
            ?: root.optJSONArray("ssh_profiles")
            ?: return emptyList()
        val out = ArrayList<DefaultSshProfile>(arr.length())
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            fun first(vararg keys: String): String =
                keys.firstNotNullOfOrNull { k ->
                    d.optString(k).takeIf { it.isNotBlank() }
                }.orEmpty()
            fun num(vararg keys: String): Int =
                keys.firstNotNullOfOrNull { k ->
                    d.optInt(k, 0).takeIf { it != 0 }
                } ?: 0
            val host = first("host", "server", "address").trim()
            val username = first("username", "user").trim()
            val password = first("password", "pass")
            val privateKey = first("privateKey", "private_key", "key")
            if (host.isEmpty() || username.isEmpty() ||
                (password.isEmpty() && privateKey.isBlank())
            ) {
                continue
            }
            val dnsTransportRaw = first(
                "dnsTransport", "dns_transport",
            ).trim()
            if (com.trigco.nitrogen.core.SshConfig
                    .parseDnsTransport(dnsTransportRaw) == null
            ) {
                continue // unknown transport: reject, never guess
            }
            // Unknown/blank panel mode refuses the entry
            // (aliases like ssl/ws-tls/socks4 accepted via
            // modeFromName); never downgrade to DIRECT.
            val modeRaw = first("mode").trim()
            if (com.trigco.nitrogen.core.SshConfig
                    .modeFromName(modeRaw) == null
            ) {
                continue
            }
            val fingerprint = first(
                "hostKeyFingerprint", "fingerprint",
                "host_key_fingerprint",
            ).trim()
            if (!com.trigco.nitrogen.core.SshConfig
                    .isValidFingerprint(fingerprint)
            ) {
                continue // bad pin: drop, never fall to TOFU
            }
            val proxy = d.optJSONObject("proxy")
            out += DefaultSshProfile(
                id = first("id").ifEmpty { "ssh-$i" },
                name = first("name", "title").ifEmpty { "SSH server" },
                description = first(
                    "description", "desc", "subtitle",
                ),
                icon = first("icon"),
                mode = modeRaw,
                host = host,
                port = num("port").takeIf { it in 1..65535 } ?: 22,
                username = username,
                password = password,
                privateKey = privateKey,
                keyPassphrase = first(
                    "keyPassphrase", "passphrase",
                ),
                hostKeyFingerprint = com.trigco.nitrogen.core
                    .SshConfig.normalizeFingerprint(fingerprint),
                proxyHost = first("proxyHost", "proxy_host")
                    .ifEmpty { proxy?.optString("host").orEmpty() }
                    .trim(),
                proxyPort = num("proxyPort", "proxy_port")
                    .takeIf { it in 1..65535 }
                    ?: proxy?.optInt("port", 0) ?: 0,
                proxyUsername = first(
                    "proxyUsername", "proxy_username",
                ),
                proxyPassword = first(
                    "proxyPassword", "proxy_password",
                ),
                socks4UserId = first(
                    "socks4UserId", "socks4_user_id",
                    "socks4Userid", "socks4_userid",
                ).ifEmpty {
                    proxy?.optString("socks4UserId").orEmpty()
                        .ifEmpty {
                            proxy?.optString("socks4_user_id")
                                .orEmpty()
                        }
                },
                payload = first("payload"),
                sni = first("sni").trim(),
                wsHost = first("wsHost", "ws_host").trim(),
                wsPath = first("wsPath", "ws_path").trim(),
                dnsDomain = first("dnsDomain", "dns_domain").trim(),
                dnsPublicKey = first(
                    "dnsPublicKey", "dns_public_key",
                ).trim(),
                dnsResolver = first("dnsResolver", "dns_resolver")
                    .trim(),
                dnsTransport = first(
                    "dnsTransport", "dns_transport",
                ).trim().ifEmpty { "UDP" },
                udpgwPort = num("udpgwPort", "udpgw_port")
                    .coerceIn(0, 65535),
                connections = num("connections")
                    .takeIf { it == 2 || it == 4 } ?: 1,
                flag = first("flag"),
                country = first("country"),
                city = first("city"),
            )
        }
        return out
    }

    private fun parseXrayProfiles(root: JSONObject): List<DefaultXrayProfile> {
        val arr = root.optJSONArray("xrayProfiles")
            ?: root.optJSONArray("xray_profiles") ?: return emptyList()
        val out = ArrayList<DefaultXrayProfile>(arr.length())
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            fun first(vararg keys: String): String =
                keys.firstNotNullOfOrNull { k -> d.optString(k).takeIf { it.isNotBlank() } }.orEmpty()
            val config = first("config", "link", "url")
            if (config.isBlank()) continue
            val combo = first("combo", "mode").ifEmpty { "direct" }
            if (combo !in setOf("direct","ws-payload","payload","proxy-connect",
                    "ws-proxy","proxy-payload","ws-proxy-payload","socks5",
                    "ws-socks5","socks4")) continue // unknown combo: reject
            // Xray-over-DNS underlay. Panel dnsEngine is
            // direct|nitrogen|dnstt and wins over the legacy
            // overDns bool: direct => overDns false,
            // nitrogen/dnstt => overDns true. No dnsEngine
            // (legacy payload): overDns true => nitrogen,
            // false => direct. Unknown engine / transport /
            // record rejects the profile, like an unknown
            // combo — never a silent downgrade.
            val dnsEngineRaw = first("dnsEngine", "dns_engine")
                .trim().lowercase()
            if (dnsEngineRaw !in
                setOf("", "direct", "nitrogen", "dnstt")
            ) {
                continue
            }
            val overDns = when (dnsEngineRaw) {
                "direct" -> false
                "nitrogen", "dnstt" -> true
                else -> d.optBoolean("overDns", false)
            }
            val dnsEngine = when (dnsEngineRaw) {
                "nitrogen", "dnstt" -> dnsEngineRaw
                "direct" -> "direct"
                else -> if (overDns) "nitrogen" else "direct"
            }
            val dnsTransport = first(
                "dnsTransport", "dns_transport",
            ).trim().lowercase().ifEmpty { "udp" }
            if (dnsTransport !in setOf("udp", "doh", "dot")) {
                continue
            }
            val dnsRecord = first("dnsRecord", "dns_record")
                .trim().lowercase().ifEmpty { "auto" }
            if (dnsRecord != "auto" &&
                dnsRecord.uppercase() !in
                com.trigco.nitrogen.model.RecordTypes.all
                    .map { it.name }
            ) {
                continue
            }
            val dnsUpstream = first(
                "dnsUpstream", "dns_upstream",
            ).trim().lowercase()
            if (dnsUpstream !in
                setOf("", "raw", "socks5", "ssh")
            ) {
                continue // unknown upstream: reject, no silent raw
            }
            out += DefaultXrayProfile(
                id = first("id").ifEmpty { "xray-$i" },
                name = first("name", "title").ifEmpty { "Xray server" },
                description = first("description", "desc", "subtitle"),
                icon = first("icon"),
                config = config,
                combo = combo,
                proxyHost = first("proxyHost", "proxy_host").trim(),
                proxyPort = d.optInt("proxyPort", 0).coerceIn(0, 65535),
                proxyUsername = first("proxyUsername", "proxy_username"),
                proxyPassword = first("proxyPassword", "proxy_password"),
                proxyTls = d.optBoolean("proxyTls", false),
                payload = first("payload"),
                expectStatus = d.optInt("expectStatus", 0),
                overDns = overDns,
                dnsEngine = dnsEngine,
                dnsDomain = first("dnsDomain", "dns_domain").trim(),
                dnsPublicKey = first(
                    "dnsPublicKey", "dns_public_key",
                ).trim(),
                dnsResolver = first(
                    "dnsResolver", "dns_resolver",
                ).trim(),
                dnsTransport = dnsTransport,
                dnsRecord = dnsRecord,
                dnsUpstream = dnsUpstream,
                dnsSshUsername = first(
                    "dnsSshUsername", "dns_ssh_username",
                ),
                dnsSshPassword = first(
                    "dnsSshPassword", "dns_ssh_password",
                ),
                dnsSshHostKeyFingerprint = first(
                    "dnsSshHostKeyFingerprint",
                ).trim(),
                sni = first("sni").trim(),
                wsHost = first("wsHost", "ws_host").trim(),
                wsPath = first("wsPath", "ws_path").trim(),
                pinnedPeerCertSha256 = first(
                    "pinnedPeerCertSha256", "pinSHA256",
                ).trim(),
                verifyPeerCertByName = first(
                    "verifyPeerCertByName",
                ).trim(),
                flag = first("flag"),
                country = first("country"),
                city = first("city"),
            )
        }
        return out
    }

    private fun parseXraySubscriptions(
        root: JSONObject,
    ): List<DefaultXraySubscription> {
        val arr = root.optJSONArray("xraySubscriptions")
            ?: root.optJSONArray("xray_subscriptions")
            ?: return emptyList()
        val out = ArrayList<DefaultXraySubscription>(arr.length())
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            fun first(vararg keys: String): String =
                keys.firstNotNullOfOrNull { k ->
                    d.optString(k).takeIf { it.isNotBlank() }
                }.orEmpty()
            val url = first("url", "subscriptionUrl", "subUrl")
            val links = ArrayList<String>()
            d.optJSONArray("links")?.let { ja ->
                for (j in 0 until ja.length()) {
                    ja.optString(j).trim()
                        .takeIf { it.isNotEmpty() }
                        ?.let { links += it }
                }
            }
            // Inline base64/plain body is also accepted.
            first("body", "content").takeIf { it.isNotBlank() }
                ?.let { links += it }
            if (url.isBlank() && links.isEmpty()) continue
            // A non-https panel URL is dropped, never fetched
            // in clear (loopback/LAN http stays allowed).
            if (url.isNotBlank() &&
                com.trigco.nitrogen.core.XraySubscription
                    .validateUrl(url) != null
            ) {
                continue
            }
            out += DefaultXraySubscription(
                id = first("id").ifEmpty { "xray-sub-$i" },
                name = first("name", "title")
                    .ifEmpty { "Xray subscription" },
                description = first("description", "desc"),
                icon = first("icon"),
                url = url,
                links = links,
                userAgent = first("userAgent", "user_agent"),
                customHeaders = first(
                    "customHeaders", "headers",
                ),
                updateIntervalHours = d.optLong(
                    "updateIntervalHours", 24,
                ).coerceIn(0, 24 * 30),
                linkCount = when {
                    links.isNotEmpty() -> links.size
                    d.isNull("linkCount") -> -1
                    else -> d.optInt("linkCount", -1)
                },
            )
        }
        return out
    }

    private fun parseWireGuardProfiles(root: JSONObject): List<DefaultWireGuardProfile> {
        val arr = root.optJSONArray("wireguardProfiles")
            ?: root.optJSONArray("wireguard_profiles") ?: return emptyList()
        val out = ArrayList<DefaultWireGuardProfile>(arr.length())
        for (i in 0 until arr.length()) {
            val d = arr.optJSONObject(i) ?: continue
            fun first(vararg keys: String): String =
                keys.firstNotNullOfOrNull { k -> d.optString(k).takeIf { it.isNotBlank() } }.orEmpty()
            val config = first("config", "conf")
            // Fields mirror the .conf; fill any the panel left
            // blank from the .conf itself (older payloads).
            fun conf(key: String, multi: Boolean = false): String =
                if (config.isBlank()) "" else if (multi) {
                    com.trigco.nitrogen.core.WireGuardConfig
                        .confValues(config, key)
                } else {
                    com.trigco.nitrogen.core.WireGuardConfig
                        .confValue(config, key)
                }
            val privateKey = first("privateKey", "private_key")
                .trim().ifEmpty { conf("PrivateKey") }
            val address = first("address", "addresses")
                .trim().ifEmpty { conf("Address", multi = true) }
            val presharedKey = first("presharedKey", "preshared_key")
                .trim().ifEmpty { conf("PresharedKey") }
            val serverPublicKey = first("serverPublicKey", "publicKey", "public_key")
                .trim().ifEmpty { conf("PublicKey") }
            val endpoint = first("endpoint").trim()
                .ifEmpty { conf("Endpoint") }
            val fieldsComplete = privateKey.isNotBlank() &&
                address.isNotBlank() &&
                serverPublicKey.isNotBlank() && endpoint.isNotBlank()
            if (!fieldsComplete &&
                !(config.contains("[Interface]") &&
                    config.contains("[Peer]"))
            ) continue
            out += DefaultWireGuardProfile(
                id = first("id").ifEmpty { "wg-$i" },
                name = cleanServerLabel(
                    first("name", "title"),
                ).ifEmpty { "WireGuard server" },
                description = cleanServerLabel(
                    first("description", "desc", "subtitle"),
                ),
                icon = first("icon"),
                config = config,
                privateKey = privateKey,
                address = address,
                presharedKey = presharedKey,
                serverPublicKey = serverPublicKey,
                endpoint = endpoint,
                allowedIps = first("allowedIps", "allowed_ips")
                    .ifEmpty { conf("AllowedIPs", multi = true) }
                    .ifEmpty { "0.0.0.0/0, ::/0" },
                dns = first("dns").trim()
                    .ifEmpty { conf("DNS", multi = true) },
                mtu = d.optInt("mtu", 0).takeIf { it > 0 }
                    ?: conf("MTU").toIntOrNull() ?: 0,
                keepalive = d.optInt("keepalive", 0)
                    .takeIf { it > 0 }
                    ?: conf("PersistentKeepalive").toIntOrNull()
                    ?: 0,
                provisionUrl = first("provisionUrl", "provision_url").trim(),
                flag = first("flag"),
                country = first("country"),
                city = first("city"),
            )
        }
        return out
    }

    /**
     * Real measured ping in ms, -1 when the host does not
     * answer at all. Blocking; call on IO.
     *
     * The old probe TCP-connected to port 443 for every UDP
     * server: most OpenVPN hosts listen on UDP only, so the
     * connect was refused/dropped, every sample failed, and
     * the row stayed on "… ms" forever (USA's 53 cities).
     * Now a UDP server gets a real OpenVPN probe — a
     * P_CONTROL_HARD_RESET_CLIENT_V2 to its own port, RTT to
     * the server's hard-reset/ACK reply — and only if that
     * stays silent (tls-auth servers drop unauthenticated
     * resets) falls back to a TCP 443 probe of the same host,
     * where a RST refusal also counts: the refusal packet's
     * round trip is a measured host RTT (tcping semantics).
     * A TCP server is probed on its own port, refusal there
     * means the service is down, so it reads dead (-1).
     *
     * Bounded (v0.8.91): DNS capped ~1.5s (IPv4 preferred —
     * carriers here often have no working IPv6 route), one
     * sample publishes, UDP waits 900+700ms then a 1.2s TCP
     * fallback — a fully silent host costs ~2.8s + DNS
     * instead of ~4.2s + unbounded DNS, and group probes
     * try a second host before reading dead.
     */
    /**
     * WireGuard host ping: WG silently drops non-handshake
     * UDP, so like the silent-UDP OpenVPN fallback this is a
     * TCP/443 host-RTT probe (refusal counts). Endpoint is
     * probed internally, never shown or logged.
     */
    fun pingWireGuardMs(
        profile: DefaultWireGuardProfile,
    ): Int {
        val host = wgEndpointHost(profile.endpoint)
            ?: return -1
        val address = resolveCapped(host) ?: return -1
        return tcpSample(address, 443, countRefusal = true)
    }

    /** Group ping: first host, and only when it stays
     *  silent a second distinct host in the same group
     *  before the group reads dead (v0.8.91 — one dead
     *  hostname used to dash a whole city). */
    fun pingWireGuardGroupMs(
        group: List<DefaultWireGuardProfile>,
    ): Int {
        val seen = HashSet<String>()
        var tried = 0
        for (profile in group) {
            val host = wgEndpointHost(profile.endpoint)
                ?: continue
            if (!seen.add(host.lowercase())) continue
            tried++
            val ms = pingWireGuardMs(profile)
            if (ms > 0 || tried >= 2) return ms
        }
        return -1
    }

    private fun wgEndpointHost(endpoint: String): String? {
        val ep = endpoint.trim()
        val host = when {
            ep.startsWith("[") ->
                ep.substringAfter("[").substringBefore("]")
            else -> ep.substringBeforeLast(":")
        }.trim()
        return host.ifBlank { null }
    }

    fun pingMs(server: DefaultServer): Int {
        val address = resolveCapped(server.host)
            ?: return -1
        return if (server.isTcp) {
            tcpSample(address, server.port, countRefusal = false)
        } else {
            val udp = udpOpenVpnSample(address, server.port)
            if (udp > 0) {
                udp
            } else {
                tcpSample(address, 443, countRefusal = true)
            }
        }
    }

    /** Group ping with second-host rescue, as above. */
    fun pingGroupMs(group: List<DefaultServer>): Int {
        val seen = HashSet<String>()
        var tried = 0
        for (server in group) {
            if (!seen.add(server.host.lowercase())) continue
            tried++
            val ms = pingMs(server)
            if (ms > 0 || tried >= 2) return ms
        }
        return -1
    }

    // DNS has no timeout of its own: one stuck resolver
    // lookup used to hold a sweep permit indefinitely.
    // Resolve on a shared daemon pool, cap the wait at
    // ~1.5s; a late answer is discarded (the lookup thread
    // itself may linger in the resolver, bounded by the
    // sweep's own concurrency).
    private val dnsPool =
        java.util.concurrent.Executors.newCachedThreadPool {
            Thread(it, "ping-dns").apply { isDaemon = true }
        }

    private fun resolveCapped(host: String): InetAddress? {
        if (host.isBlank()) return null
        val future = dnsPool.submit<InetAddress?> {
            try {
                val all = InetAddress.getAllByName(host)
                all.firstOrNull { it is Inet4Address }
                    ?: all.firstOrNull()
            } catch (_: Exception) {
                null
            }
        }
        return try {
            future.get(
                1_500, java.util.concurrent.TimeUnit.MILLISECONDS,
            )
        } catch (_: Exception) {
            future.cancel(true)
            null
        }
    }

    /**
     * One TCP connect RTT (v0.8.91: first sample publishes;
     * the old median-of-3 tripled every group's sweep time
     * for a stability the jitter guard in the UI already
     * provides). 1.2s cap; refusal counts only where the
     * caller says a RST is a measured host RTT.
     */
    private fun tcpSample(
        address: InetAddress,
        port: Int,
        countRefusal: Boolean,
    ): Int {
        val started = System.nanoTime()
        return try {
            Socket().use {
                it.connect(
                    InetSocketAddress(address, port), 1_200,
                )
            }
            elapsedMs(started)
        } catch (_: ConnectException) {
            if (countRefusal) elapsedMs(started) else -1
        } catch (_: Exception) {
            -1
        }
    }

    /**
     * OpenVPN hard-reset probe RTT. Sends
     * P_CONTROL_HARD_RESET_CLIENT_V2 (opcode 7) and times the
     * server's reply (hard-reset-server/ACK/control, opcodes
     * 4-8). One retry on silence covers a lost packet;
     * waits are 900ms then 700ms (was 1400 + 1000, plus two
     * median samples after a reply).
     */
    private fun udpOpenVpnSample(
        address: InetAddress,
        port: Int,
    ): Int {
        try {
            DatagramSocket().use { socket ->
                socket.connect(address, port)
                val session = ByteArray(8)
                java.security.SecureRandom().nextBytes(session)
                // opcode/key-id, session id, ack-array length 0,
                // message packet-id 0.
                val probe = ByteArray(14)
                probe[0] = (7 shl 3).toByte()
                session.copyInto(probe, 1)
                var packetId = 0
                for (waitMs in intArrayOf(900, 700)) {
                    probe[10] = 0
                    probe[11] = (packetId ushr 16).toByte()
                    probe[12] = (packetId ushr 8).toByte()
                    probe[13] = packetId.toByte()
                    packetId++
                    val started = System.nanoTime()
                    try {
                        socket.soTimeout = waitMs
                        socket.send(
                            DatagramPacket(
                                probe, probe.size, address, port,
                            ),
                        )
                        val buf = ByteArray(256)
                        val reply = DatagramPacket(buf, buf.size)
                        socket.receive(reply)
                        val opcode = if (reply.length > 0) {
                            (buf[0].toInt() and 0xFF) ushr 3
                        } else {
                            -1
                        }
                        if (opcode in 4..8) {
                            return elapsedMs(started)
                        }
                    } catch (_: PortUnreachableException) {
                        // ICMP unreachable: UDP port closed,
                        // no point waiting out more timeouts.
                        return -1
                    } catch (_: SocketTimeoutException) {
                        // Silent: one shorter retry, then the
                        // caller's TCP fallback.
                    } catch (_: Exception) {
                        return -1
                    }
                }
            }
        } catch (_: Exception) {
        }
        return -1
    }

    private fun elapsedMs(startedNanos: Long): Int =
        ((System.nanoTime() - startedNanos) / 1_000_000)
            .toInt().coerceAtLeast(1)
}
