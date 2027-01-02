package com.trigco.nitrogen.core

import com.trigco.nitrogen.model.ProfileType
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelProfile

/**
 * Detailed connect diagnostics for the Logs tab (v0.8.92).
 *
 * One trace per connect attempt: tap -> fetch wait -> resolve ->
 * first packet / auth -> handshake -> probe -> route/DNS ->
 * connected, each stage logged with its offset from the tap and
 * the duration since the previous stage, plus a summary line on
 * connected/failed. Short English `key=value` lines only.
 *
 * Locked-safe by construction: protocol, transport and the remote
 * PORT are the only endpoint facts ever logged — never a host,
 * domain, credential, config, link or key, for locked and
 * unlocked profiles alike. DNS servers are named by IP only when
 * public or user-configured; a locked/server-pushed resolver is
 * logged as `tunnel-DNS` with no address. Everything still passes
 * through the AppLog sink sanitizer as a second line of defence.
 */
object ConnectLog {

    private var tapAtMs: Long = 0L
    private var lastMarkAtMs: Long = 0L
    private var protocol: String = ""
    private var terminal: Boolean = false
    private var attemptId: Int = 0
    private val marks = LinkedHashMap<String, Long>()

    private var fetchWaitStartMs: Long = 0L
    private var lastFetchWaitMs: Long = -1L
    private var lastFetchWaitEndMs: Long = 0L

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    /** Keep a caller detail token log-safe: no spaces/hosts. */
    private fun token(raw: String): String =
        raw.trim().lowercase()
            .replace(Regex("[^a-z0-9._=+:/@-]"), "-")
            .trim('-')
            .take(80)

    private fun detailSuffix(detail: String): String {
        val clean = detail.trim()
        return if (clean.isEmpty()) "" else " $clean"
    }

    // ---- trace lifecycle -------------------------------------------

    /**
     * Connect tap (any entry point: Home disc, server row after
     * the fetch gate, tile, shortcut, Auto/fallback retry).
     * Starts a fresh trace; a fetch wait that just finished is
     * carried into the summary so tap->connected stays honest.
     */
    @Synchronized
    fun tap(profile: TunnelProfile) {
        val (proto, transport, port) = describe(profile)
        attemptId += 1
        tapAtMs = nowMs()
        lastMarkAtMs = tapAtMs
        protocol = proto
        terminal = false
        marks.clear()
        marks["tap"] = 0L
        val fetchWait = if (lastFetchWaitMs >= 0 &&
            tapAtMs - lastFetchWaitEndMs in 0..15_000
        ) {
            lastFetchWaitMs
        } else {
            -1L
        }
        AppLog.add(
            "connect",
            "attempt=$attemptId stage=tap result=start " +
                "proto=$proto transport=$transport " +
                "remotePort=$port locked=" +
                (if (profile.locked) "yes" else "no") +
                (if (fetchWait >= 0) {
                    " fetchWaitMs=$fetchWait"
                } else {
                    ""
                }),
        )
    }

    /** Protocol/transport/remote-port only; never the host. */
    fun describe(profile: TunnelProfile): Triple<String, String, Int> =
        try {
            when (profile.profileType) {
                ProfileType.DNS -> Triple(
                    "dns",
                    profile.transport.name.lowercase(),
                    when (profile.transport) {
                        Transport.DOH -> 443
                        Transport.DOT -> 853
                        else -> 53
                    },
                )
                ProfileType.OPENVPN -> {
                    val parsed = try {
                        OpenVpnConfig.parse(
                            profile.ovpnConfig, profile.ovpnMode,
                        )
                    } catch (_: Exception) {
                        null
                    }
                    Triple(
                        "openvpn",
                        (parsed?.proto?.lowercase() ?: "udp") +
                            "+" + profile.ovpnMode.name.lowercase(),
                        parsed?.primary?.port ?: 0,
                    )
                }
                ProfileType.SSH -> Triple(
                    "ssh",
                    profile.sshMode.name.lowercase(),
                    profile.sshPort,
                )
                ProfileType.XRAY -> {
                    val link = try {
                        XrayConfig.parseAny(profile.xrayConfig.trim())
                    } catch (_: Exception) {
                        null
                    }
                    val transport = listOfNotNull(
                        link?.protocol,
                        link?.network,
                        link?.security?.takeIf { it != "none" },
                    ).joinToString("+").ifEmpty { "xray" }
                    Triple(
                        "xray",
                        token(transport) +
                            (if (profile.xrayOverDns) {
                                "+over-dns-" +
                                    token(profile.xrayDnsEngineNorm)
                            } else {
                                ""
                            }),
                        link?.port ?: 0,
                    )
                }
                ProfileType.WIREGUARD -> {
                    val cfg = try {
                        WireGuardConfig.parse(profile.wgConfig)
                    } catch (_: Exception) {
                        null
                    }
                    val endpoint = cfg?.peers?.firstOrNull()
                        ?.endpoint.orEmpty()
                    val port = endpoint.substringAfterLast(":")
                        .toIntOrNull() ?: 0
                    Triple("wireguard", "udp", port)
                }
            }
        } catch (_: Exception) {
            Triple(profile.typeLabel.lowercase(), "unknown", 0)
        }

    // ---- server-list fetch wait ------------------------------------

    /** A server tap is waiting on the catalogue fetch gate. */
    @Synchronized
    fun fetchWaitBegin(reason: String) {
        fetchWaitStartMs = nowMs()
        AppLog.add(
            "connect",
            "attempt=${attemptId + 1} stage=fetch-wait " +
                "result=start reason=" +
                token(reason),
        )
    }

    /** Fetch gate opened (fresh list, saved list, or timeout). */
    @Synchronized
    fun fetchWaitEnd(result: String) {
        if (fetchWaitStartMs == 0L) return
        val waited = nowMs() - fetchWaitStartMs
        fetchWaitStartMs = 0L
        lastFetchWaitMs = waited
        lastFetchWaitEndMs = nowMs()
        AppLog.add(
            "connect",
            "attempt=${attemptId + 1} stage=fetch-wait " +
                "result=${token(result)} " +
                "waitMs=$waited",
        )
    }

    // ---- stage marks ------------------------------------------------

    /**
     * Log one connect stage with offset from tap and duration
     * since the previous stage. [detail] must be built from safe
     * values only (counts, ports, stage names, durations).
     */
    @Synchronized
    fun mark(tag: String, stage: String, detail: String = "") {
        val now = nowMs()
        val at = if (tapAtMs > 0) now - tapAtMs else 0L
        val delta = if (lastMarkAtMs > 0) now - lastMarkAtMs else 0L
        lastMarkAtMs = now
        marks[token(stage)] = at
        AppLog.add(
            "connect",
            "attempt=$attemptId stage=${token(stage)} " +
                "result=ok proto=$protocol src=${token(tag)} " +
                "elapsedMs=$at stageMs=$delta" +
                detailSuffix(detail),
        )
    }

    /** Credential attempt i of n (values never logged). */
    fun credAttempt(tag: String, index: Int, total: Int) {
        mark(
            tag, "cred-attempt",
            "attempt=$index/$total credAttempts=$total",
        )
    }

    /** A fallback fired: which kind, and the stage that caused it. */
    @Synchronized
    fun fallback(kind: String, stageReason: String, detail: String = "") {
        val at = if (tapAtMs > 0) nowMs() - tapAtMs else 0L
        AppLog.add(
            "connect",
            "attempt=$attemptId stage=fallback result=fired " +
                "proto=$protocol kind=${token(kind)} " +
                "reason=${token(stageReason)} elapsedMs=$at" +
                detailSuffix(detail),
        )
    }

    // ---- route / DNS -------------------------------------------------

    /**
     * TUN route + DNS facts at establish time: routes added,
     * whether the default route goes via the tunnel, how many
     * endpoint-bypass exclusions apply (own package / excluded
     * routes), MTU, and the tunnel DNS state. DNS addresses are
     * shown only when public or user-configured (see [dnsLabel]).
     */
    @Synchronized
    fun routeDns(
        tag: String,
        routes: Int,
        defaultRoute: Boolean,
        defaultRouteV6: Boolean,
        endpointBypass: Int,
        mtu: Int,
        dnsServers: List<String>,
        dnsSource: String,
        locked: Boolean,
        userConfiguredDns: Boolean,
        durationMs: Long,
    ) {
        val now = nowMs()
        val at = if (tapAtMs > 0) now - tapAtMs else 0L
        val delta = if (lastMarkAtMs > 0) now - lastMarkAtMs else 0L
        lastMarkAtMs = now
        marks["route-dns"] = at
        val routeClass = if (defaultRoute || defaultRouteV6) {
            "full"
        } else {
            "split"
        }
        val net = when {
            defaultRoute && defaultRouteV6 -> "dual"
            defaultRouteV6 -> "v6"
            else -> "v4"
        }
        AppLog.add(
            "connect",
            "attempt=$attemptId stage=route-dns result=ok " +
                "proto=$protocol src=${token(tag)} " +
                "elapsedMs=$at stageMs=$delta routes=$routes " +
                "routeClass=$routeClass net=$net " +
                "defaultRoute=${yesNo(defaultRoute)} " +
                "defaultRouteV6=${yesNo(defaultRouteV6)} " +
                "endpointBypass=$endpointBypass mtu=$mtu " +
                "dnsActive=${yesNo(dnsServers.isNotEmpty())} " +
                "dnsCount=${dnsServers.size} " +
                "dns=${dnsLabel(dnsServers, locked, userConfiguredDns)} " +
                "dnsMode=${token(dnsSource)} " +
                "dnsResult=${if (dnsServers.isEmpty()) "none" else "ok"} " +
                "durationMs=$durationMs",
        )
    }

    /** DNS resolution probe through the tunnel: result + time. */
    fun dnsProbe(tag: String, result: String, ms: Long, detail: String = "") {
        // dnsResult mirrors result so the DNS leg is greppable
        // even when the overall stage result differs.
        mark(
            tag, "dns-probe",
            "dnsResult=${token(result)} dnsMs=$ms" +
                detailSuffix(detail),
        )
    }

    private fun yesNo(value: Boolean): String =
        if (value) "yes" else "no"

    /**
     * Log-safe DNS label: the IP itself only for a public
     * resolver or one the user typed; anything else (locked
     * server DNS, pushed/private resolver) is `tunnel-DNS`.
     */
    fun dnsLabel(
        servers: List<String>,
        locked: Boolean,
        userConfigured: Boolean,
    ): String {
        if (servers.isEmpty()) return "none"
        return servers.map { server ->
            val ip = server.trim().trim('[', ']')
            when {
                !isIpLiteral(ip) -> "tunnel-DNS"
                // User-typed DNS shows only unlocked: a locked
                // profile's resolver is server identity.
                userConfigured && !locked -> ip
                isPublicIp(ip) -> ip
                else -> "tunnel-DNS"
            }
        }.distinct().joinToString(",")
    }

    fun isIpLiteral(value: String): Boolean {
        val v = value.trim().trim('[', ']')
        if (v.contains(':')) {
            return v.all { it.isDigit() || it in 'a'..'f' ||
                it in 'A'..'F' || it == ':' || it == '.' } &&
                v.count { it == ':' } >= 2
        }
        val parts = v.split('.')
        return parts.size == 4 && parts.all {
            it.isNotEmpty() && it.all(Char::isDigit) &&
                (it.toIntOrNull() ?: 999) in 0..255
        }
    }

    /** Globally routable (not private/loopback/link-local/CGNAT). */
    fun isPublicIp(value: String): Boolean {
        val v = value.trim().trim('[', ']').lowercase()
        if (v.contains(':')) {
            return !(v == "::1" || v.startsWith("fe8") ||
                v.startsWith("fe9") || v.startsWith("fea") ||
                v.startsWith("feb") || v.startsWith("fc") ||
                v.startsWith("fd") || v.startsWith("::"))
        }
        val p = v.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        val (a, b) = p[0] to p[1]
        return when {
            a == 10 || a == 127 || a == 0 -> false
            a == 172 && b in 16..31 -> false
            a == 192 && b == 168 -> false
            a == 169 && b == 254 -> false
            a == 100 && b in 64..127 -> false
            a >= 224 -> false
            else -> true
        }
    }

    // ---- ping sweep ---------------------------------------------------

    fun pingSweepStart(kind: String, groups: Int, servers: Int) {
        AppLog.add(
            "ping",
            "stage=ping-sweep result=start kind=${token(kind)} " +
                "groups=$groups servers=$servers",
        )
    }

    fun pingSweepDone(
        kind: String,
        groups: Int,
        results: Int,
        ok: Int,
        dead: Int,
        durationMs: Long,
        cancelled: Boolean = false,
    ) {
        AppLog.add(
            "ping",
            "stage=ping-sweep result=" +
                (if (cancelled) "cancelled" else "done") +
                " kind=${token(kind)} groups=$groups " +
                "results=$results ok=$ok dead=$dead " +
                "durationMs=$durationMs",
        )
    }

    // ---- terminal summary ---------------------------------------------

    private fun stageDurations(): String {
        if (marks.size < 2) return ""
        val entries = marks.entries.toList()
        val parts = mutableListOf<String>()
        for (i in 1 until entries.size) {
            parts += "${entries[i].key}:" +
                (entries[i].value - entries[i - 1].value)
        }
        return " stageDurationsMs=" + parts.joinToString(",")
    }

    /** Connected summary: total tap->connected + stage split. */
    @Synchronized
    fun connected(tag: String, detail: String = "") {
        if (terminal) return
        terminal = true
        val total = if (tapAtMs > 0) nowMs() - tapAtMs else 0L
        marks["connected"] = total
        val fetchWait = if (lastFetchWaitMs >= 0 &&
            tapAtMs - lastFetchWaitEndMs in 0..15_000
        ) {
            " fetchWaitMs=$lastFetchWaitMs"
        } else {
            ""
        }
        AppLog.add(
            "connect",
            "attempt=$attemptId stage=connected result=ok " +
                "proto=$protocol elapsedMs=$total " +
                "totalMs=$total" + fetchWait +
                stageDurations() + detailSuffix(detail),
        )
    }

    /** Failed summary: stage + reason class only, never raw text. */
    @Synchronized
    fun failed(tag: String, stage: String, reason: String) {
        if (terminal) return
        terminal = true
        val total = if (tapAtMs > 0) nowMs() - tapAtMs else 0L
        marks["failed"] = total
        AppLog.add(
            "connect",
            "attempt=$attemptId stage=failed result=error " +
                "proto=$protocol failedStage=${token(stage)} " +
                "reason=${token(reason)} elapsedMs=$total " +
                "totalMs=$total" +
                stageDurations(),
        )
    }
}
