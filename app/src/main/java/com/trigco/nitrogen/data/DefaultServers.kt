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
) {
    val displayName: String
        get() = if (city.isBlank()) country else "$country · $city"
    val isTcp: Boolean get() = proto.equals("tcp", true)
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
    val autoPool: AutoPoolConfig = AutoPoolConfig(),
    val dnsProfiles: List<DefaultDnsProfile> = emptyList(),
    /** Panel subscription for this device; null = unassigned. */
    val subscription: PanelSubscription? = null,
    /** When this payload was fetched; 0 = unknown-age cache. */
    val fetchedAtMs: Long = 0L,
) {
    /**
     * Auto pool members: empty when the pool is disabled or
     * there are no servers; flagged servers otherwise — and if
     * enabled but none flagged, ALL servers (a forgotten flag
     * must not dead-end Auto).
     */
    fun poolServers(): List<DefaultServer> {
        if (!autoPool.enabled || servers.isEmpty()) {
            return emptyList()
        }
        return servers.filter { it.autoPool }.ifEmpty { servers }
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

    fun fetch(context: Context): DefaultServerList {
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
        conn.connectTimeout = 12_000
        conn.readTimeout = 20_000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("User-Agent", "NitrogenTunnel")
        conn.setRequestProperty("Content-Type", "application/json")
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
            conn.inputStream.bufferedReader().readText()
        } finally {
            conn.disconnect()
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
            .also { saveCache(context, it) }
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
    // background refresh replaces it. Same app key, AES-GCM,
    // app-private file — never plaintext on disk.
    private fun cacheFile(context: Context) =
        java.io.File(context.filesDir, "default-servers.cache")

    fun loadCache(context: Context): DefaultServerList? = try {
        val raw = cacheFile(context).readText()
        val parts = raw.split(".", limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE, key(),
            GCMParameterSpec(128, Base64.decode(parts[0], Base64.DEFAULT)),
        )
        parseRoot(JSONObject(String(
            cipher.doFinal(Base64.decode(parts[1], Base64.DEFAULT)),
            Charsets.UTF_8,
        )))
    } catch (_: Exception) { null }

    private fun saveCache(context: Context, list: DefaultServerList) {
        try {
            val arr = JSONArray()
            list.servers.forEach { s ->
                arr.put(JSONObject().put("id", s.id)
                    .put("country", s.country).put("city", s.city)
                    .put("proto", s.proto).put("host", s.host)
                    .put("port", s.port).put("config", s.config)
                    .put("autoPool", s.autoPool)
                    .put("description", s.description)
                    .put("sni", s.sni).put("payload", s.payload)
                    .put("proxy", JSONObject()
                        .put("host", s.proxyHost)
                        .put("port", s.proxyPort)))
            }
            val dnsArr = JSONArray()
            list.dnsProfiles.forEach { d ->
                dnsArr.put(JSONObject().put("id", d.id)
                    .put("name", d.name)
                    .put("description", d.description)
                    .put("icon", d.icon).put("domain", d.domain)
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
                .put("autoPool", JSONObject()
                    .put("enabled", list.autoPool.enabled)
                    .put("strategy", list.autoPool.strategy.name)
                    .put("rotateMinutes", list.autoPool.rotateMinutes)
                    .put("healthCheckSeconds",
                        list.autoPool.healthCheckSeconds))
                .put("dnsProfiles", dnsArr)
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
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val enc = cipher.doFinal(root.toString().toByteArray())
            cacheFile(context).writeText(
                Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." +
                    Base64.encodeToString(enc, Base64.NO_WRAP),
            )
        } catch (_: Exception) { }
    }

    private fun parseRoot(root: JSONObject): DefaultServerList {
        val arr = root.getJSONArray("servers")
        val servers = ArrayList<DefaultServer>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            servers += DefaultServer(
                id = s.getString("id"), country = s.getString("country"),
                city = s.optString("city"),
                proto = s.optString("proto", "udp"),
                host = s.optString("host"),
                port = s.optInt("port", 1194),
                config = s.getString("config"),
                autoPool = s.optBoolean("autoPool"),
                description = s.optString("description"),
                sni = s.optString("sni"),
                payload = s.optString("payload"),
                proxyHost = s.optJSONObject("proxy")
                    ?.optString("host").orEmpty(),
                proxyPort = s.optJSONObject("proxy")
                    ?.optInt("port", 0) ?: 0,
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
        val credArr = root.optJSONArray("credentials")
        val altCred = credArr?.optJSONObject(1)
        val subscription = parseSubscription(root)
        // Banned/disabled: purge every usable default config at
        // parse time, so neither the live list nor the encrypted
        // cache keeps servers, credentials or DNS profiles a
        // blocked device could still dial. The subscription
        // marker itself stays (connect guard + Access blocked
        // sheet); an unban refetch restores the catalogue.
        val blocked = subscription?.accessBlocked == true
        return DefaultServerList(
            version = root.optInt("version", 1),
            servers = if (blocked) emptyList() else servers,
            username = if (blocked) "" else root.optString("username"),
            altUsername = if (blocked) "" else
                altCred?.optString("username").orEmpty(),
            altPassword = if (blocked) "" else
                altCred?.optString("password").orEmpty(),
            password = if (blocked) "" else root.optString("password"),
            configVersion = root.optInt("configVersion", 1),
            announcements = announcements,
            autoPool = autoPool,
            dnsProfiles = if (blocked) {
                emptyList()
            } else {
                parseDnsProfiles(root)
            },
            subscription = subscription,
            fetchedAtMs = root.optLong("fetchedAtMs", 0L),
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
                domain = domain,
                publicKey = key,
                resolver = first("resolver"),
                recordTypes = records.distinct(),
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
     * Bounded: resolve once (IPv4 preferred — carriers here
     * often have no working IPv6 route, and a v6-first answer
     * used to burn the whole timeout), at most ~4.5s for a
     * fully silent host instead of the old 3x2.5s, median of
     * up to 3 samples so the shown value is stable.
     */
    fun pingMs(server: DefaultServer): Int {
        val address = try {
            val all = InetAddress.getAllByName(server.host)
            all.firstOrNull { it is Inet4Address }
                ?: all.firstOrNull()
        } catch (_: Exception) {
            null
        } ?: return -1
        return if (server.isTcp) {
            median(
                tcpSamples(address, server.port, countRefusal = false),
            )
        } else {
            val udp = udpOpenVpnSamples(address, server.port)
            if (udp.isNotEmpty()) {
                median(udp)
            } else {
                median(
                    tcpSamples(address, 443, countRefusal = true),
                )
            }
        }
    }

    private fun median(samples: List<Int>): Int =
        if (samples.isEmpty()) {
            -1
        } else {
            samples.sorted()[samples.size / 2]
        }

    /**
     * Up to 3 TCP connect RTTs. First sample gets the long
     * timeout; a silent first sample ends the probe (retrying
     * a dropped SYN three times is what made the old sweep
     * take over a minute to reach the last countries).
     */
    private fun tcpSamples(
        address: InetAddress,
        port: Int,
        countRefusal: Boolean,
    ): List<Int> {
        val samples = ArrayList<Int>()
        repeat(3) { attempt ->
            val started = System.nanoTime()
            try {
                Socket().use {
                    it.connect(
                        InetSocketAddress(address, port),
                        if (attempt == 0) 1_800 else 1_200,
                    )
                }
                samples += elapsedMs(started)
            } catch (e: ConnectException) {
                // RST: host answered, port closed.
                if (countRefusal) samples += elapsedMs(started)
                else if (samples.isEmpty()) return samples
            } catch (_: SocketTimeoutException) {
                if (samples.isEmpty()) return samples
            } catch (_: Exception) {
                if (samples.isEmpty()) return samples
            }
        }
        return samples
    }

    /**
     * OpenVPN hard-reset probe RTTs. Sends
     * P_CONTROL_HARD_RESET_CLIENT_V2 (opcode 7) and times the
     * server's reply (hard-reset-server/ACK/control, opcodes
     * 4-8). One retry on silence covers a lost packet; a
     * reply earns two more probes for a stable median.
     */
    private fun udpOpenVpnSamples(
        address: InetAddress,
        port: Int,
    ): List<Int> {
        val samples = ArrayList<Int>()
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
                var waitMs = 1_400
                var silent = 0
                while (samples.size < 3 && silent < 2) {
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
                            val rtt = elapsedMs(started)
                            samples += rtt
                            waitMs = (rtt * 3).coerceIn(500, 1_200)
                        } else {
                            silent++
                        }
                    } catch (_: PortUnreachableException) {
                        // ICMP unreachable: UDP port closed,
                        // no point waiting out more timeouts.
                        return samples
                    } catch (_: SocketTimeoutException) {
                        silent++
                        waitMs = 1_000
                    } catch (_: Exception) {
                        return samples
                    }
                }
            }
        } catch (_: Exception) {
        }
        return samples
    }

    private fun elapsedMs(startedNanos: Long): Int =
        ((System.nanoTime() - startedNanos) / 1_000_000)
            .toInt().coerceAtLeast(1)
}
