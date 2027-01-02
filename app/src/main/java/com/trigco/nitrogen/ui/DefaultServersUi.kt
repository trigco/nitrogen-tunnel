package com.trigco.nitrogen.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.data.DefaultDnsProfile
import com.trigco.nitrogen.data.DefaultSshProfile
import com.trigco.nitrogen.data.DefaultWireGuardProfile
import com.trigco.nitrogen.data.DefaultXrayProfile
import com.trigco.nitrogen.data.DefaultServer
import com.trigco.nitrogen.data.DefaultServerList
import com.trigco.nitrogen.data.AutoPoolSelector
import com.trigco.nitrogen.data.AutoPoolStrategy
import com.trigco.nitrogen.core.ConnectLog
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.model.OvpnMode
import com.trigco.nitrogen.ui.theme.NitrogenFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Connect options chosen in the server sheet (v0.8.52). */
data class DefaultConnectOptions(
    val mode: OvpnMode,
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    val proxyUsername: String = "",
    val proxyPassword: String = "",
    val payload: String = "",
    val sni: String = "",
)

private val SEARCH_ALIASES = mapOf(
    "usa" to "united states", "us" to "united states",
    "america" to "united states", "newyork" to "new york",
    "ny" to "new york", "uk" to "united kingdom",
    "britain" to "united kingdom", "england" to "united kingdom",
    "bd" to "bangladesh", "uae" to "united arab emirates",
    "dubai" to "united arab emirates", "korea" to "south korea",
    "sg" to "singapore", "in" to "india", "pk" to "pakistan",
    "jp" to "japan", "de" to "germany", "fr" to "france",
    "ca" to "canada", "au" to "australia", "nl" to "netherlands",
    "holland" to "netherlands",
)

internal fun matches(server: DefaultServer, rawQuery: String): Boolean {
    val q = rawQuery.trim().lowercase().replace("-", " ")
    if (q.isBlank()) return true
    val expanded = SEARCH_ALIASES[q] ?: SEARCH_ALIASES[q.replace(" ", "")] ?: q
    // Search is country + city only: source names are not
    // shown in the app and do not match either (Md
    // 2027-01-02).
    val hay = (server.country + " " + server.city).lowercase()
    return expanded.split(" ").all { it in hay } ||
        q.replace(" ", "") in hay.replace(" ", "")
}

// Ping cache group keys (v0.8.91): a city's ping is cached
// under its group as well as per server id, so a publish
// that churns ids inherits the measured value instead of
// restarting every row on "… ms". "~" and the prefs
// separators , : are stripped from names.
private val pingKeyPartRegex = Regex("[,:~]")

/** Measured ping stays fresh 15 min; older = re-probe. */
private const val PING_TTL_MS = 15 * 60_000L

private fun parsePingTimestamps(raw: String): MutableMap<String, Long> =
    raw.split(",").mapNotNull { pair ->
        val kv = pair.split(":")
        if (kv.size == 2) {
            kv[1].toLongOrNull()?.let { kv[0] to it }
        } else {
            null
        }
    }.toMap().toMutableMap()

private fun pingKeyPart(raw: String): String =
    raw.lowercase().replace(pingKeyPartRegex, " ").trim()

private fun ovpnPingGroupKey(server: DefaultServer): String =
    "g~" + pingKeyPart(server.country) + "~" +
        pingKeyPart(server.city) + "~" +
        pingKeyPart(server.proto)

private fun wgPingGroupKey(
    profile: DefaultWireGuardProfile,
): String =
    "w~" + pingKeyPart(profile.country) + "~" +
        pingKeyPart(profile.city)

/**
 * Default server browser (v0.8.52 redesign): clean grouped M3
 * Expressive country list, cities expand inside, Recent and
 * Favorites as their own tonal section, alias search, ping
 * always shown (real median, cached, background refresh),
 * mode/proxy/SNI/payload in the connect sheet — nothing fixed
 * over the scrolling list. Selecting a server is ephemeral.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DefaultServersScreen(
    onBack: () -> Unit,
    // Latest payload already in app state (launch/foreground
    // fetch): tabs/counts render from it on the first frame
    // instead of waiting for this screen's own fetch.
    initialList: DefaultServerList? = null,
    onConnect: (DefaultServerList, DefaultServer, DefaultConnectOptions) -> Unit,
    onListRefreshed: (DefaultServerList) -> Unit = {},
    onConnectAuto: (
        DefaultServerList, DefaultConnectOptions, Map<String, Int>,
    ) -> Unit = { _, _, _ -> },
    onConnectDns: (DefaultDnsProfile) -> Unit = {},
    onConnectSsh: (DefaultSshProfile) -> Unit = {},
    onConnectXray: (DefaultXrayProfile) -> Unit = {},
    onConnectXraySubscription: (
        com.trigco.nitrogen.core.XraySubscription.Server,
        Boolean,
    ) -> Unit = { _, _ -> },
    onConnectWireGuard: (DefaultWireGuardProfile) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember {
        context.getSharedPreferences("default-servers", Context.MODE_PRIVATE)
    }
    var list by remember {
        // Newer of disk cache vs in-memory app state, by
        // publish identity — first frame, no load wait.
        // App state already holds a list: skip the sync
        // disk-cache decrypt+parse on Main (3,500 rows).
        val cached = if (initialList != null) {
            null
        } else {
            DefaultServers.loadCache(context)
        }
        val seed = listOfNotNull(cached, initialList).maxWithOrNull(
            compareBy<DefaultServerList> { it.configVersion }
                .thenBy { it.updatedAtMs }
                .thenBy { it.fetchedAtMs },
        )
        mutableStateOf(seed)
    }
    var error by remember { mutableStateOf<String?>(null) }
    // 0 = OpenVPN servers, 1 = DNS profiles (panel dnsProfiles[]).
    var tab by remember { mutableStateOf(0) }
    // Stale cache: shown instantly, banner says so, and connect
    // refetches first instead of dialing with old config/creds.
    var stale by remember {
        mutableStateOf(list?.isStale() ?: false)
    }
    var refreshing by remember { mutableStateOf(false) }
    // True once a FRESH payload landed this visit: only then
    // may panel subscriptions missing from the list be
    // removed (cache may predate a publish).
    var listFresh by remember { mutableStateOf(false) }
    // Live subscription server total from the Xray section.
    var subServerCount by remember { mutableStateOf(0) }
    var refreshFailed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // Countries whose full server list is shown (default:
    // first 40 rows, a country can hold hundreds).
    var showAllCountries by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    var expandedWg by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var sheetServer by remember { mutableStateOf<DefaultServer?>(null) }
    var showAutoSheet by remember { mutableStateOf(false) }
    val pingAt = remember {
        parsePingTimestamps(prefs.getString("pingsAt", "")!!)
    }
    val pings = remember {
        mutableStateMapOf<String, Int>().apply {
            val nowMs = System.currentTimeMillis()
            prefs.getString("pings", "")!!.split(",")
                .forEach { pair ->
                    val kv = pair.split(":")
                    // Cached dead (-1) is NOT restored: it
                    // used to dash rows forever with no TTL.
                    // Measured values expire after PING_TTL_MS
                    // (legacy entries seed their timestamp now).
                    if (kv.size == 2) kv[1].toIntOrNull()
                        ?.takeIf { it > 0 }?.let { ms ->
                            val at = pingAt[kv[0]] ?: nowMs
                            if (nowMs - at <= PING_TTL_MS) {
                                pingAt[kv[0]] = at
                                put(kv[0], ms)
                            }
                        }
                }
        }
    }
    var favorites by remember {
        mutableStateOf(prefs.getStringSet("favorites", emptySet())!!.toSet())
    }
    var recents by remember {
        mutableStateOf(
            prefs.getString("recents", "")!!.split(",")
                .filter { it.isNotBlank() },
        )
    }

    var pingJob by remember { mutableStateOf<Job?>(null) }
    // Connect tap queued while a refresh is in flight —
    // never dropped (v0.8.91: tapping during refresh used
    // to do nothing at all).
    var pendingConnect by remember {
        mutableStateOf<((DefaultServerList) -> Unit)?>(null)
    }

    val wgPingAt = remember {
        parsePingTimestamps(prefs.getString("wgPingsAt", "")!!)
    }
    val wgPings = remember {
        mutableStateMapOf<String, Int>().apply {
            val nowMs = System.currentTimeMillis()
            prefs.getString("wgPings", "")!!.split(",")
                .forEach { kv ->
                    val parts = kv.split(":")
                    if (parts.size == 2) {
                        parts[1].toIntOrNull()
                            ?.takeIf { it > 0 }?.let { ms ->
                                val at = wgPingAt[parts[0]]
                                    ?: nowMs
                                if (nowMs - at <= PING_TTL_MS) {
                                    wgPingAt[parts[0]] = at
                                    put(parts[0], ms)
                                }
                            }
                    }
                }
        }
    }
    var wgPingJob by remember { mutableStateOf<Job?>(null) }
    var lastWgSweepAt by remember { mutableStateOf(0L) }
    var lastWgSweepIds by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    // One shared probe budget for OpenVPN + WireGuard
    // sweeps (was 40+40 in flight, contending on the
    // carrier and each other's timeouts).
    val pingGate = remember { Semaphore(24) }
    fun pingWireGuard(
        profiles: List<com.trigco.nitrogen.data
            .DefaultWireGuardProfile>,
        force: Boolean = false,
    ) {
        if (profiles.isEmpty()) return
        // Seed from the group cache first: new ids in a
        // measured city show its ping instantly.
        val grouped = profiles.groupBy { wgPingGroupKey(it) }
        grouped.forEach { (key, group) ->
            val best = (listOfNotNull(wgPings[key]) +
                group.mapNotNull { wgPings[it.id] })
                .filter { it > 0 }.minOrNull()
            if (best != null) {
                wgPings[key] = best
                group.forEach {
                    if (wgPings[it.id] == null) {
                        wgPings[it.id] = best
                    }
                }
            }
        }
        val ids = profiles.map { it.id }.toSet()
        val nowMs = System.currentTimeMillis()
        if (!force && ids == lastWgSweepIds &&
            nowMs - lastWgSweepAt < 90_000
        ) {
            return
        }
        lastWgSweepIds = ids
        lastWgSweepAt = nowMs
        wgPingJob?.cancel()
        // Visible first (expanded/search), then unmeasured,
        // alphabetical inside each tier — the order rows
        // actually appear in, not payload order.
        fun tier(
            group: List<DefaultWireGuardProfile>,
        ): Int {
            val first = group.first()
            val q = query.trim().lowercase()
            return when {
                expandedWg == first.country ||
                    (q.isNotBlank() && group.any {
                        q in (it.country + " " + it.city +
                            " " + it.name).lowercase()
                    }) -> 0
                group.any { wgPings[it.id] == null } -> 1
                group.any { (wgPings[it.id] ?: 0) <= 0 } -> 2
                else -> 3
            }
        }
        val allGroups = grouped.entries
            .sortedWith(
                compareBy(
                    { tier(it.value) },
                    { it.value.first().country.lowercase() },
                    { it.value.first().city.lowercase() },
                ),
            )
        // TTL: fresh measured groups (non-visible) are not
        // re-probed; visible/unmeasured/dead/stale are.
        val groups = if (force) {
            allGroups
        } else {
            allGroups.filter { (key, group) ->
                tier(group) == 0 ||
                    (wgPings[key] ?: 0) <= 0 ||
                    System.currentTimeMillis() -
                    (wgPingAt[key] ?: 0L) > PING_TTL_MS
            }
        }
        ConnectLog.pingSweepStart(
            "wireguard", groups.size,
            groups.sumOf { it.value.size },
        )
        wgPingJob = scope.launch {
            val sweepStartMs = System.currentTimeMillis()
            var sweepResults = 0
            var sweepOk = 0
            // Batched flush/persist like OpenVPN (was: a
            // full prefs rewrite per result on Main).
            val pending =
                ArrayDeque<Triple<List<String>, String, Int>>()
            var lastFlushAt = 0L
            var lastPersistAt = 0L
            fun persist() {
                lastPersistAt = System.currentTimeMillis()
                val kept = wgPings.entries.filter {
                    it.value > 0 &&
                        (it.key in ids ||
                            it.key.startsWith("w~"))
                }
                prefs.edit()
                    .putString(
                        "wgPings",
                        kept.joinToString(",") {
                            "${it.key}:${it.value}"
                        },
                    )
                    .putString(
                        "wgPingsAt",
                        kept.joinToString(",") {
                            "${it.key}:" +
                                (wgPingAt[it.key]
                                    ?: System.currentTimeMillis())
                        },
                    )
                    .apply()
            }
            fun flush(forcePersist: Boolean = false) {
                if (pending.isEmpty()) {
                    if (forcePersist) persist()
                    return
                }
                lastFlushAt = System.currentTimeMillis()
                while (pending.isNotEmpty()) {
                    val (groupIds, key, ms) =
                        pending.removeFirst()
                    if (ms > 0) {
                        wgPings[key] = ms
                        val at = System.currentTimeMillis()
                        wgPingAt[key] = at
                        groupIds.forEach { wgPingAt[it] = at }
                    }
                    groupIds.forEach { id ->
                        val old = wgPings[id]
                        if (ms > 0 || old == null) {
                            wgPings[id] = ms
                        }
                    }
                }
                if (forcePersist ||
                    System.currentTimeMillis() -
                    lastPersistAt >= 5_000
                ) {
                    persist()
                }
            }
            try {
                val results =
                    Channel<Triple<List<String>, String, Int>>(
                        Channel.UNLIMITED,
                    )
                val producer = launch {
                    try {
                        coroutineScope {
                            groups.map { (key, group) ->
                                async(Dispatchers.IO) {
                                    pingGate.withPermit {
                                        val ms = DefaultServers
                                            .pingWireGuardGroupMs(
                                                group,
                                            )
                                        results.trySend(
                                            Triple(
                                                group.map {
                                                    it.id
                                                },
                                                key,
                                                ms,
                                            ),
                                        )
                                    }
                                }
                            }.awaitAll()
                        }
                    } finally {
                        results.close()
                    }
                }
                for (result in results) {
                    sweepResults += 1
                    if (result.third > 0) sweepOk += 1
                    pending.addLast(result)
                    if (pending.size >= 10 ||
                        System.currentTimeMillis() -
                        lastFlushAt >= 150
                    ) {
                        flush()
                    }
                }
                producer.join()
                flush(forcePersist = true)
            } finally {
                flush(forcePersist = true)
                ConnectLog.pingSweepDone(
                    "wireguard", groups.size, sweepResults,
                    sweepOk, sweepResults - sweepOk,
                    System.currentTimeMillis() - sweepStartMs,
                    cancelled = sweepResults < groups.size,
                )
            }
        }
    }
    // Last sweep identity: the cached-list sweep, the fresh
    // list landing seconds later, and a connect-time refetch
    // must not each cancel and restart the sweep from the
    // first country — that restart loop (plus chunk barriers)
    // is why late-alphabet countries like USA sat on "… ms"
    // forever. Same id set within 90s = sweep already covers
    // it; only the refresh button forces a new one.
    var lastSweepIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var lastSweepAt by remember { mutableStateOf(0L) }
    fun pingAll(servers: List<DefaultServer>, force: Boolean = false) {
        if (servers.isEmpty()) return
        // One probe per city+proto, shared by its servers:
        // all-Plus scope is ~1,900 rows and probing every
        // hostname would hammer the carrier; the city ping
        // is the honest best-server signal for the header.
        // Seed from the group cache first so churned ids
        // inherit a measured city ping instantly.
        val grouped = servers.groupBy { ovpnPingGroupKey(it) }
        grouped.forEach { (key, group) ->
            val best = (listOfNotNull(pings[key]) +
                group.mapNotNull { pings[it.id] })
                .filter { it > 0 }.minOrNull()
            if (best != null) {
                pings[key] = best
                group.forEach {
                    if (pings[it.id] == null) {
                        pings[it.id] = best
                    }
                }
            }
        }
        val ids = servers.map { it.id }.toSet()
        val nowMs = System.currentTimeMillis()
        if (!force && ids == lastSweepIds &&
            nowMs - lastSweepAt < 90_000
        ) {
            return
        }
        lastSweepIds = ids
        lastSweepAt = nowMs
        pingJob?.cancel()
        // Visible first (favorites/recents/expanded/search),
        // then unmeasured, then in-session dead, then
        // measured refresh — alphabetical (UI order) inside
        // each tier, not payload order.
        fun tier(group: List<DefaultServer>): Int {
            val first = group.first()
            return when {
                group.any {
                    it.id in favorites || it.id in recents
                } || expanded == first.country ||
                    (query.isNotBlank() &&
                        group.any { matches(it, query) }) -> 0
                group.any { pings[it.id] == null } -> 1
                group.any { (pings[it.id] ?: 0) <= 0 } -> 2
                else -> 3
            }
        }
        val allGroups = grouped.entries.sortedWith(
            compareBy(
                { tier(it.value) },
                { it.value.first().country.lowercase() },
                { it.value.first().city.lowercase() },
                { it.value.first().proto.lowercase() },
            ),
        )
        val groups = if (force) {
            allGroups
        } else {
            allGroups.filter { (key, group) ->
                tier(group) == 0 ||
                    (pings[key] ?: 0) <= 0 ||
                    System.currentTimeMillis() -
                    (pingAt[key] ?: 0L) > PING_TTL_MS
            }
        }
        ConnectLog.pingSweepStart(
            "openvpn", groups.size,
            groups.sumOf { it.value.size },
        )
        pingJob = scope.launch {
            val sweepStartMs = System.currentTimeMillis()
            var sweepResults = 0
            var sweepOk = 0
            // Shared 24-probe budget with WireGuard, no
            // chunk barrier: one silent host no longer
            // stalls the next servers, and results apply on
            // Main in throttled batches (10 results or
            // 150ms) so the list never stutters.
            val pending =
                ArrayDeque<Triple<List<String>, String, Int>>()
            var lastFlushAt = 0L
            var lastPersistAt = 0L
            fun persist() {
                lastPersistAt = System.currentTimeMillis()
                // Positives only: a persisted -1 dashed rows
                // forever on the next open (no TTL). Dead is
                // an in-session fact; next visit re-probes.
                val kept = pings.entries.filter {
                    it.value > 0 &&
                        (it.key in ids ||
                            it.key.startsWith("g~"))
                }
                prefs.edit()
                    .putString(
                        "pings",
                        kept.joinToString(",") {
                            "${it.key}:${it.value}"
                        },
                    )
                    .putString(
                        "pingsAt",
                        kept.joinToString(",") {
                            "${it.key}:" +
                                (pingAt[it.key]
                                    ?: System.currentTimeMillis())
                        },
                    )
                    .apply()
            }
            fun flush(forcePersist: Boolean = false) {
                if (pending.isEmpty()) {
                    if (forcePersist) persist()
                    return
                }
                lastFlushAt = System.currentTimeMillis()
                while (pending.isNotEmpty()) {
                    val (groupIds, key, ms) =
                        pending.removeFirst()
                    if (ms > 0) {
                        pings[key] = ms
                        val at = System.currentTimeMillis()
                        pingAt[key] = at
                        groupIds.forEach { pingAt[it] = at }
                    }
                    groupIds.forEach { id ->
                        val old = pings[id]
                        when {
                            ms > 0 -> {
                                // Keep the shown value stable:
                                // ignore small jitter around
                                // the cached value.
                                if (old == null || old <= 0 ||
                                    kotlin.math.abs(ms - old) >
                                    maxOf(12, old / 6)
                                ) {
                                    pings[id] = ms
                                }
                            }
                            // Measured dead this session
                            // (second host tried too): dash.
                            // A previous real value stays
                            // (last measured, next sweep
                            // re-checks it).
                            old == null -> pings[id] = -1
                        }
                    }
                }
                // Persist as results land, not only at the end:
                // leaving the screen mid-sweep used to throw
                // away every measurement, so the next visit
                // started from "… ms" all over again.
                if (forcePersist ||
                    System.currentTimeMillis() - lastPersistAt >= 5_000
                ) {
                    persist()
                }
            }
            try {
                val results =
                    Channel<Triple<List<String>, String, Int>>(
                        Channel.UNLIMITED,
                    )
                val producer = launch {
                    try {
                        coroutineScope {
                            groups.map { (key, group) ->
                                async(Dispatchers.IO) {
                                    pingGate.withPermit {
                                        val ms = DefaultServers
                                            .pingGroupMs(group)
                                        results.trySend(
                                            Triple(
                                                group.map { it.id },
                                                key,
                                                ms,
                                            ),
                                        )
                                    }
                                }
                            }.awaitAll()
                        }
                    } finally {
                        results.close()
                    }
                }
                for (result in results) {
                    sweepResults += 1
                    if (result.third > 0) sweepOk += 1
                    pending.addLast(result)
                    if (pending.size >= 10 ||
                        System.currentTimeMillis() - lastFlushAt >= 150
                    ) {
                        flush()
                    }
                }
                producer.join()
                flush(forcePersist = true)
            } finally {
                // Cancelled (left screen / forced restart):
                // keep whatever already measured.
                flush(forcePersist = true)
                ConnectLog.pingSweepDone(
                    "openvpn", groups.size, sweepResults,
                    sweepOk, sweepResults - sweepOk,
                    System.currentTimeMillis() - sweepStartMs,
                    cancelled = sweepResults < groups.size,
                )
            }
        }
    }

    fun load() {
        if (refreshing) return
        error = null
        refreshing = true
        scope.launch {
            try {
                val fresh = withContext(Dispatchers.IO) {
                    DefaultServers.fetch(context)
                }
                list = fresh
                listFresh = true
                refreshing = false
                onListRefreshed(fresh)
                stale = false
                refreshFailed = false
                pingAll(fresh.servers)
                pingWireGuard(fresh.wireguardProfiles)
                pendingConnect?.let { queued ->
                    pendingConnect = null
                    queued(fresh)
                }
            } catch (e: Exception) {
                refreshing = false
                if (list == null) {
                    error = com.trigco.nitrogen.core.SafeError.userMessage(
                        e, "Server list failed to load. Retry.",
                    )
                } else {
                    // Cached list stays visible but is marked
                    // stale; connect will refetch before dialing.
                    stale = true
                    refreshFailed = true
                }
                // A tap queued during the refresh still
                // connects, on the saved list.
                pendingConnect?.let { queued ->
                    pendingConnect = null
                    list?.let(queued)
                }
            }
        }
    }

    /**
     * Connect gate (v0.8.91): a cache under 24h connects
     * immediately (refresh continues in background) instead
     * of waiting out a full catalogue fetch; an older/unknown
     * cache waits at most ~3s for the fresh payload, then
     * connects on the saved list rather than hanging. A tap
     * during any refresh is queued, never dropped.
     */
    fun ensureFreshThen(action: (DefaultServerList) -> Unit) {
        val current = list
        if (current == null) return
        val ageMs = if (current.fetchedAtMs > 0) {
            System.currentTimeMillis() - current.fetchedAtMs
        } else {
            Long.MAX_VALUE
        }
        if (ageMs < 24L * 60 * 60 * 1000) {
            if (stale || current.isStale()) load()
            ConnectLog.fetchWaitBegin("fresh-cache")
            ConnectLog.fetchWaitEnd("no-wait")
            action(current)
            return
        }
        if (refreshing) {
            ConnectLog.fetchWaitBegin("refresh-running")
            pendingConnect = { fresh ->
                ConnectLog.fetchWaitEnd("refresh-done")
                action(fresh)
            }
            return
        }
        ConnectLog.fetchWaitBegin("stale-cache")
        refreshing = true
        refreshFailed = false
        scope.launch {
            val fresh = try {
                withTimeoutOrNull(3_000) {
                    withContext(Dispatchers.IO) {
                        DefaultServers.fetch(context)
                    }
                }
            } catch (_: Exception) {
                null
            }
            refreshing = false
            if (fresh != null) {
                list = fresh
                listFresh = true
                stale = false
                pingAll(fresh.servers)
                pingWireGuard(fresh.wireguardProfiles)
                ConnectLog.fetchWaitEnd("fresh-list")
                action(fresh)
            } else {
                // Fetch slow/failed: dial the saved list
                // now; the banner already says it is saved.
                stale = true
                refreshFailed = true
                ConnectLog.fetchWaitEnd("saved-list")
                action(current)
            }
            pendingConnect?.let { queued ->
                pendingConnect = null
                queued(list ?: current)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (listFresh) load()
    }
    LaunchedEffect(Unit) {
        // Cached list + cached ping show instantly and the
        // sweep starts on the cached list; when the fresh
        // list lands, pingAll's same-set guard keeps that
        // sweep running (no restart jank), while a changed
        // server set starts a sweep with the new, still
        // unmeasured servers first.
        val cached = list
        if (cached != null) {
            pingAll(cached.servers)
            // WireGuard sweep starts in the background on
            // open too (was: only on tab tap, so the WG tab
            // opened on all "… ms").
            pingWireGuard(cached.wireguardProfiles)
        }
        load()
    }

    fun toggleFavorite(server: DefaultServer) {
        favorites = if (server.id in favorites) {
            favorites - server.id
        } else {
            favorites + server.id
        }
        prefs.edit().putStringSet("favorites", favorites).apply()
    }

    // Tabs are INSTANT and stable: all five render on the
    // first frame from cache/state, never pop in after the
    // server list loads (Md: Xray/WireGuard appeared late
    // after OpenVPN). A section with nothing published shows
    // its empty/skeleton state inside the tab instead of
    // hiding the tab and shifting the segmented control.
    val effectiveTab = tab
    val serverTabs = listOf(
        Triple(0, "OpenVPN", NitrogenIcons.Globe),
        Triple(1, "DNS", NitrogenIcons.Shield),
        Triple(2, "SSH", NitrogenIcons.Lock),
        Triple(3, "Xray", NitrogenIcons.Bolt),
        Triple(4, "WireGuard", NitrogenIcons.Shield),
    )

    // Heavy list derivations remembered (v0.8.91): with
    // ~3,500 rows these filter/group/sort passes ran inside
    // the LazyColumn builder on every ping-flush
    // recomposition. Keyed on list+query only — ping
    // updates no longer redo them.
    val ovpnFiltered = remember(list, query) {
        list?.servers?.filter { matches(it, query) }.orEmpty()
    }
    val ovpnById = remember(list) {
        list?.servers?.associateBy { it.id }.orEmpty()
    }
    val ovpnPool = remember(list) {
        list?.poolServers().orEmpty()
    }
    val ovpnByCountry = remember(ovpnFiltered) {
        ovpnFiltered.groupBy { it.country }.toSortedMap()
    }
    val wgFilteredAll = remember(list, query) {
        list?.wireguardProfiles?.filter {
            query.isBlank() ||
                query.trim().lowercase() in
                (it.country + " " + it.city +
                    " " + it.name).lowercase()
        }.orEmpty()
    }
    val wgByCountry = remember(wgFilteredAll) {
        wgFilteredAll.groupBy {
            it.country.ifBlank {
                it.name.substringBefore(" ·")
            }
        }.toSortedMap()
    }
    val countryCount = remember(list) {
        list?.servers?.map { it.country }?.distinct()?.size ?: 0
    }

    // App font everywhere on this page (v0.8.53): pin the
    // brand family at the root so no text falls back to the
    // system font, styled or not.
    CompositionLocalProvider(
        LocalTextStyle provides TextStyle(
            fontFamily = NitrogenFontFamily,
            fontWeight = FontWeight.Normal,
        ),
    ) {
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        // Header + search are list items (v0.8.53): they scroll
        // away with the content instead of overlaying/clipping
        // the rows underneath.
        LazyColumn(
            Modifier.fillMaxSize().statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            item(key = "header") {
                Column(Modifier.padding(bottom = 9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(
                                NitrogenIcons.Close,
                                contentDescription = "Back",
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            NitrogenText(
                                "Servers",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                            )
                            NitrogenText(
                                list?.let {
                                    // Xray total includes
                                    // subscription servers (live
                                    // count, else payload metadata)
                                    // — profiles alone read "0"
                                    // when only a subscription was
                                    // published. While a refresh
                                    // runs, 0 is "Loading…", never
                                    // a real-looking zero.
                                    val xrayTotal =
                                        it.xrayProfiles.size +
                                            maxOf(
                                                subServerCount,
                                                it.counts
                                                    .xraySubscriptionLinks
                                                    .coerceAtLeast(0),
                                            )
                                    fun label(
                                        n: Int,
                                        noun: String,
                                    ) = if (n == 0 && refreshing) {
                                        "Loading $noun…"
                                    } else {
                                        "$n $noun"
                                    }
                                    if (effectiveTab == 1) {
                                        label(
                                            it.dnsProfiles.size,
                                            "DNS servers",
                                        )
                                    } else if (effectiveTab == 2) {
                                        label(
                                            it.sshProfiles.size,
                                            "SSH servers",
                                        )
                                    } else if (effectiveTab == 3) {
                                        label(
                                            xrayTotal,
                                            "Xray servers",
                                        )
                                    } else if (effectiveTab == 4) {
                                        label(
                                            it.wireguardProfiles.size,
                                            "WireGuard servers",
                                        )
                                    } else {
                                        "${it.servers.size} servers · " +
                                            "$countryCount countries" +
                                            if (refreshing) {
                                                " · Updating…"
                                            } else {
                                                ""
                                            }
                                    }
                                } ?: when (effectiveTab) {
                                    1 -> "Loading DNS servers…"
                                    2 -> "Loading SSH servers…"
                                    3 -> "Loading Xray servers…"
                                    4 ->
                                        "Loading WireGuard servers…"
                                    else -> "Loading servers…"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = {
                                list?.let {
                                    pingAll(it.servers, force = true)
                                    pingWireGuard(
                                        it.wireguardProfiles,
                                        force = true,
                                    )
                                }
                            },
                        ) {
                            Icon(
                                NitrogenIcons.Speed,
                                contentDescription = "Refresh ping",
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    if (serverTabs.size > 1) {
                        ExpressiveSegmented(
                            options = serverTabs.map { it.second },
                            selectedIndex = serverTabs
                                .indexOfFirst {
                                    it.first == effectiveTab
                                }.coerceAtLeast(0),
                            onSelect = {
                                tab = serverTabs[it].first
                                if (tab == 4) {
                                    list?.let { l ->
                                        pingWireGuard(
                                            l.wireguardProfiles,
                                        )
                                    }
                                }
                            },
                            icons = serverTabs.map { it.third },
                        )
                    }
                    // Background refresh of a fresh cache is
                    // silent; banner only for stale/failed.
                    val showStaleBanner = list != null &&
                        (stale || refreshFailed)
                    if (showStaleBanner) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = colors.secondaryContainer,
                            contentColor = colors.onSecondaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(
                                    horizontal = 14.dp,
                                    vertical = 10.dp,
                                ),
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                Icon(
                                    NitrogenIcons.Info,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                NitrogenText(
                                    when {
                                        refreshing ->
                                            "Refreshing server list…"
                                        refreshFailed ->
                                            "Showing saved list — " +
                                                "refresh failed. " +
                                                "Connect uses the saved list."
                                        else ->
                                            "Showing saved list — " +
                                                "refreshing in background."
                                    },
                                    style = MaterialTheme
                                        .typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f),
                                )
                                if (refreshFailed && !refreshing) {
                                    FilterChip(
                                        selected = false,
                                        onClick = { load() },
                                        label = { NitrogenText("Retry") },
                                    )
                                }
                            }
                        }
                    }
                    // No tab and no banner: the 12dp above is
                    // already the header-to-search gap.
                    Spacer(
                        Modifier.height(
                            if (serverTabs.size > 1 || showStaleBanner) {
                                10.dp
                            } else {
                                0.dp
                            },
                        ),
                    )
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = {
                            NitrogenText(
                                when (effectiveTab) {
                                    1 -> "Search DNS server"
                                    2 -> "Search SSH server"
                                    3 -> "Search Xray server"
                                    4 -> "Search WireGuard server"
                                    else -> "Search country or city"
                                },
                            )
                        },
                        leadingIcon = {
                            Icon(
                                NitrogenIcons.Search,
                                contentDescription = null,
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            val current = list
            when {
                error != null && current == null -> item(key = "error") {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Spacer(Modifier.height(24.dp))
                        NitrogenText(error!!, color = colors.error)
                        FilterChip(
                            selected = false,
                            onClick = { load() },
                            label = { NitrogenText("Retry") },
                        )
                    }
                }
                current == null -> items(7, key = { "skel$it" }) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = colors.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().height(68.dp),
                    ) {}
                }
                current.subscription?.accessBlocked == true ->
                    item(key = "blocked") {
                        // Banned/disabled payload: no server rows,
                        // no connect path from this screen at all.
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = colors.errorContainer,
                            contentColor = colors.onErrorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                Modifier.padding(18.dp),
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                Icon(
                                    NitrogenIcons.Lock,
                                    contentDescription = null,
                                    modifier = Modifier.size(30.dp),
                                )
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    NitrogenText(
                                        "Access blocked",
                                        style = MaterialTheme
                                            .typography.titleMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                    NitrogenText(
                                        current.subscription?.reason
                                            ?.takeIf { it.isNotBlank() }
                                            ?: "This device is blocked " +
                                            "by your provider. Default " +
                                            "servers cannot connect.",
                                        style = MaterialTheme
                                            .typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                effectiveTab == 3 -> {
                    item(key = "xray-subscriptions") {
                        XraySubscriptionSection(
                            panelSubscriptions =
                                current.xraySubscriptions,
                            onConnect = onConnectXraySubscription,
                            panelAuthoritative = listFresh,
                            panelLoading = refreshing,
                            onServerCount = {
                                subServerCount = it
                            },
                        )
                    }
                    // Xray profiles: icon/name/description/combo
                    // only — link/JSON/proxy stay hidden.
                    val xrayFiltered = current.xrayProfiles.filter {
                        query.isBlank() ||
                            query.trim().lowercase() in
                            (it.name + " " + it.description)
                                .lowercase()
                    }
                    if (xrayFiltered.isEmpty() &&
                        refreshing && query.isBlank()
                    ) {
                        items(5, key = { "xray-skel$it" }) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = colors.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                                    .height(68.dp),
                            ) {}
                        }
                    } else if (xrayFiltered.isEmpty()) {
                        item(key = "xray-empty") {
                            LockedServersEmpty(
                                NitrogenIcons.Bolt,
                                "No panel Xray server matches",
                            )
                        }
                    } else {
                        items(
                            xrayFiltered,
                            key = { "xray-" + it.id },
                        ) { xray ->
                            LockedProfileRow(
                                icon = xray.icon,
                                flagCountryName =
                                    xray.flagCountryName,
                                fallbackIcon = NitrogenIcons.Bolt,
                                name = xray.name,
                                subtitle = listOf(
                                    xray.description,
                                    "Xray · " +
                                        xrayComboLabel(xray.combo),
                                ).filter { it.isNotBlank() }
                                    .joinToString(" · "),
                                first = xray == xrayFiltered.first(),
                                last = xray == xrayFiltered.last(),
                            ) {
                                ensureFreshThen { fresh ->
                                    fresh.xrayProfiles
                                        .firstOrNull { it.id == xray.id }
                                        ?.let(onConnectXray)
                                }
                            }
                        }
                    }
                }
                effectiveTab == 4 -> {
                    // WireGuard profiles: icon/name/description
                    // only — .conf/keys/endpoint stay hidden.
                    val wgFiltered = wgFilteredAll
                    if (wgFiltered.isEmpty() &&
                        refreshing && query.isBlank()
                    ) {
                        items(5, key = { "wg-skel$it" }) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = colors.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                                    .height(68.dp),
                            ) {}
                        }
                    } else if (wgFiltered.isEmpty()) {
                        item(key = "wg-empty") {
                            LockedServersEmpty(
                                NitrogenIcons.Shield,
                                "No WireGuard server matches",
                            )
                        }
                    } else {
                        // Grouped by country like OpenVPN:
                        // country tap connects its first
                        // (best-listed) server, chevron
                        // expands for manual city pick.
                        wgByCountry
                            .forEach { (country, servers) ->
                                item(key = "wg-c-" + country) {
                                    val isOpen =
                                        expandedWg == country ||
                                            query.isNotBlank()
                                    Column(
                                        Modifier.animateItem(),
                                        verticalArrangement =
                                            Arrangement.spacedBy(3.dp),
                                    ) {
                                        CountryHeader(
                                            country = country,
                                            flagCountry = servers
                                                .firstNotNullOfOrNull {
                                                    it.flagCountryName
                                                },
                                            count = servers.size,
                                            cities = servers
                                                .map { it.city }
                                                .distinct().size,
                                            ping = servers
                                                .mapNotNull {
                                                    wgPings[it.id]
                                                }
                                                .filter { it > 0 }
                                                .minOrNull()
                                                ?: if (servers.all {
                                                    wgPings[it.id] !=
                                                        null
                                                }) -1 else null,
                                            protocol = "UDP",
                                            expanded = isOpen,
                                            single =
                                                servers.size == 1,
                                            onClick = {
                                                val wg = servers
                                                    .minByOrNull {
                                                        wgPings[it.id]
                                                            ?.takeIf {
                                                                p -> p > 0
                                                            }
                                                            ?: Int.MAX_VALUE
                                                    } ?: servers[0]
                                                ensureFreshThen { fresh ->
                                                    fresh
                                                        .wireguardProfiles
                                                        .firstOrNull {
                                                            it.id == wg.id
                                                        }
                                                        ?.let(
                                                            onConnectWireGuard,
                                                        )
                                                }
                                            },
                                            onToggle = {
                                                expandedWg =
                                                    if (expandedWg ==
                                                        country
                                                    ) {
                                                        null
                                                    } else {
                                                        country
                                                    }
                                            },
                                        )
                                        AnimatedVisibility(
                                            visible = isOpen &&
                                                servers.size > 1,
                                            enter = expandVertically(
                                                spring(
                                                    dampingRatio = 0.85f,
                                                    stiffness = 380f,
                                                ),
                                            ) + fadeIn(),
                                            exit = shrinkVertically(
                                                spring(
                                                    dampingRatio = 0.9f,
                                                    stiffness = 420f,
                                                ),
                                            ) + fadeOut(),
                                        ) {
                                            Column(
                                                verticalArrangement =
                                                    Arrangement
                                                        .spacedBy(3.dp),
                                            ) {
                                                val shown = if (
                                                    country in
                                                        showAllCountries ||
                                                    query.isNotBlank()
                                                ) {
                                                    servers
                                                } else {
                                                    servers.take(40)
                                                }
                                                shown.forEachIndexed { idx, wg ->
                                                    LockedProfileRow(
                                                        icon = wg.icon,
                                                        flagCountryName =
                                                            wg.flagCountryName,
                                                        fallbackIcon =
                                                            NitrogenIcons
                                                                .Shield,
                                                        name = wg.city
                                                            .ifBlank {
                                                                wg.name
                                                            },
                                                        subtitle =
                                                            wg.description,
                                                        protocol = "UDP",
                                                        ping =
                                                            wgPings[wg.id],
                                                        showPing = true,
                                                        first = false,
                                                        last = idx ==
                                                            shown.lastIndex &&
                                                            shown.size ==
                                                            servers.size,
                                                    ) {
                                                        ensureFreshThen { fresh ->
                                                            fresh
                                                                .wireguardProfiles
                                                                .firstOrNull {
                                                                    it.id ==
                                                                        wg.id
                                                                }
                                                                ?.let(
                                                                    onConnectWireGuard,
                                                                )
                                                        }
                                                    }
                                                }
                                                if (shown.size <
                                                    servers.size
                                                ) {
                                                    Surface(
                                                        onClick = {
                                                            showAllCountries =
                                                                showAllCountries +
                                                                country
                                                        },
                                                        shape =
                                                            RoundedCornerShape(
                                                                topStart = 6.dp,
                                                                topEnd = 6.dp,
                                                                bottomStart = 20.dp,
                                                                bottomEnd = 20.dp,
                                                            ),
                                                        color = colors
                                                            .surfaceContainerLow,
                                                        modifier =
                                                            Modifier
                                                                .fillMaxWidth(),
                                                    ) {
                                                        NitrogenText(
                                                            "Show all " +
                                                                "${servers.size} servers",
                                                            style =
                                                                MaterialTheme
                                                                    .typography
                                                                    .labelLarge,
                                                            fontWeight =
                                                                FontWeight
                                                                    .Bold,
                                                            color =
                                                                colors.primary,
                                                            modifier =
                                                                Modifier
                                                                    .padding(
                                                                        horizontal = 14.dp,
                                                                        vertical = 12.dp,
                                                                    ),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        Spacer(
                                            Modifier.height(9.dp),
                                        )
                                    }
                                }
                            }
                    }
                }
                effectiveTab == 2 -> {
                    // SSH profiles: icon/name/description/mode
                    // only — host/user/credential/payload stay
                    // hidden (locked slot).
                    val sshFiltered = current.sshProfiles.filter {
                        query.isBlank() ||
                            query.trim().lowercase() in
                            (it.name + " " + it.description)
                                .lowercase()
                    }
                    if (sshFiltered.isEmpty() &&
                        refreshing && query.isBlank()
                    ) {
                        items(5, key = { "ssh-skel$it" }) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = colors.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                                    .height(68.dp),
                            ) {}
                        }
                    } else if (sshFiltered.isEmpty()) {
                        item(key = "ssh-empty") {
                            Column(
                                Modifier.fillMaxWidth()
                                    .padding(top = 24.dp),
                                horizontalAlignment =
                                    Alignment.CenterHorizontally,
                                verticalArrangement =
                                    Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    NitrogenIcons.Lock,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp),
                                )
                                NitrogenText(
                                    "No SSH server matches",
                                    style = MaterialTheme
                                        .typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                                NitrogenText(
                                    "Try a different search.",
                                    style = MaterialTheme
                                        .typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        items(
                            sshFiltered,
                            key = { "ssh-" + it.id },
                        ) { ssh ->
                            SshRow(
                                ssh = ssh,
                                first = ssh == sshFiltered.first(),
                                last = ssh == sshFiltered.last(),
                            ) {
                                ensureFreshThen { fresh ->
                                    fresh.sshProfiles
                                        .firstOrNull { it.id == ssh.id }
                                        ?.let(onConnectSsh)
                                }
                            }
                        }
                    }
                }
                effectiveTab == 1 -> {
                    // DNS profiles: icon/name/description only —
                    // domain and key stay hidden (locked slot).
                    val dnsFiltered = current.dnsProfiles.filter {
                        query.isBlank() ||
                            query.trim().lowercase() in
                            (it.name + " " + it.description)
                                .lowercase()
                    }
                    if (dnsFiltered.isEmpty() &&
                        refreshing && query.isBlank()
                    ) {
                        items(5, key = { "dns-skel$it" }) {
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = colors.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                                    .height(68.dp),
                            ) {}
                        }
                    } else if (dnsFiltered.isEmpty()) {
                        item(key = "dns-empty") {
                            Column(
                                Modifier.fillMaxWidth()
                                    .padding(top = 24.dp),
                                horizontalAlignment =
                                    Alignment.CenterHorizontally,
                                verticalArrangement =
                                    Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    NitrogenIcons.Shield,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp),
                                )
                                // Tab is hidden when there are
                                // no DNS profiles at all, so this
                                // empty state is search-only.
                                NitrogenText(
                                    "No DNS server matches",
                                    style = MaterialTheme
                                        .typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                                NitrogenText(
                                    "Try a different search.",
                                    style = MaterialTheme
                                        .typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        items(
                            dnsFiltered,
                            key = { "dns-" + it.id },
                        ) { dns ->
                            DnsRow(
                                dns = dns,
                                first = dns == dnsFiltered.first(),
                                last = dns == dnsFiltered.last(),
                            ) {
                                ensureFreshThen { fresh ->
                                    fresh.dnsProfiles
                                        .firstOrNull { it.id == dns.id }
                                        ?.let(onConnectDns)
                                }
                            }
                        }
                    }
                }
                else -> {
                    val filtered = ovpnFiltered
                    val byId = ovpnById
                    val pool = ovpnPool
                    val q = query.trim().lowercase()
                    // Auto is the panel pool: hidden in a
                    // free-source view, where it would never
                    // dial a server from the list browsed.
                    if (pool.isNotEmpty() &&
                        (q.isBlank() || "auto".startsWith(q))
                    ) {
                        item(key = "auto") {
                            val best = AutoPoolSelector
                                .ranked(pool, pings).firstOrNull()
                            val bestPing = AutoPoolSelector
                                .bestPing(pool, pings)
                                ?: if (pool.all {
                                    pings[it.id] != null
                                }) {
                                    -1
                                } else {
                                    null
                                }
                            // Tonal primary container, calm —
                            // never a saturated block.
                            Surface(
                                onClick = { showAutoSheet = true },
                                shape = RoundedCornerShape(24.dp),
                                color = colors.primaryContainer,
                                contentColor =
                                    colors.onPrimaryContainer,
                                modifier = Modifier.fillMaxWidth()
                                    .animateItem(),
                            ) {
                                Row(
                                    Modifier.padding(
                                        horizontal = 14.dp,
                                        vertical = 12.dp,
                                    ),
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                ) {
                                    if (best != null) {
                                        ServerFlagDisc(best, 48.dp)
                                    } else {
                                        ProfileIcon(
                                            icon =
                                                "default-shield-flag",
                                            size = 48.dp,
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        NitrogenText(
                                            "Auto",
                                            style = MaterialTheme
                                                .typography.titleMedium,
                                            fontWeight =
                                                FontWeight.ExtraBold,
                                            maxLines = 1,
                                            overflow =
                                                TextOverflow.Ellipsis,
                                        )
                                        NitrogenText(
                                            autoStrategyLabel(
                                                current.autoPool
                                                    .strategy,
                                            ) + " · ${pool.size} " +
                                                "servers" +
                                                (best?.let {
                                                    " · best " +
                                                        it.displayName
                                                } ?: ""),
                                            style = MaterialTheme
                                                .typography.bodySmall,
                                            color = colors
                                                .onPrimaryContainer
                                                .copy(alpha = 0.8f),
                                            maxLines = 1,
                                            overflow =
                                                TextOverflow.Ellipsis,
                                        )
                                    }
                                    PingText(bestPing)
                                    Spacer(Modifier.width(10.dp))
                                    Icon(
                                        NitrogenIcons.Power,
                                        contentDescription = "Connect",
                                        tint = colors
                                            .onPrimaryContainer,
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }
                    }
                    if (query.isBlank()) {
                        // Quick sections follow the source
                        // chips. Fastest stays the literal
                        // lowest ping of the visible source:
                        // on All a free public server can win
                        // it (badge + sheet description make
                        // the pick explicit); on Default or a
                        // free-source chip it is fastest
                        // within that source.
                        val visibleIds = filtered
                            .map { it.id }.toSet()
                        val fastest = pings.entries
                            .filter {
                                it.value > 0 &&
                                    it.key in visibleIds
                            }
                            .minByOrNull { it.value }
                            ?.let { byId[it.key] }
                        val favs = favorites.mapNotNull { byId[it] }
                        val recentServers =
                            recents.mapNotNull { byId[it] }
                        if (fastest != null || favs.isNotEmpty() ||
                            recentServers.isNotEmpty()
                        ) {
                            item(
                                key = "quick",
                            ) {
                                // Calm tonal container (v0.8.53),
                                // never a saturated block.
                                Surface(
                                    shape = RoundedCornerShape(24.dp),
                                    color = colors.surfaceContainerLow,
                                    contentColor = colors.onSurface,
                                    modifier = Modifier.fillMaxWidth()
                                        .animateItem(),
                                ) {
                                    Column(
                                        Modifier.padding(10.dp),
                                        verticalArrangement =
                                            Arrangement.spacedBy(3.dp),
                                    ) {
                                        if (fastest != null) {
                                            SectionLabel("Fastest")
                                            ServerRow(
                                                fastest,
                                                pings[fastest.id],
                                                fastest.id in favorites,
                                                grouped = true,
                                                first = true,
                                                last = true,
                                                tonal = true,
                                                onFavorite = {
                                                    toggleFavorite(fastest)
                                                },
                                            ) { sheetServer = fastest }
                                        }
                                        if (favs.isNotEmpty()) {
                                            SectionLabel("Favorites")
                                            favs.forEachIndexed { i, server ->
                                                ServerRow(
                                                    server,
                                                    pings[server.id],
                                                    true,
                                                    grouped = true,
                                                    first = i == 0,
                                                    last = i == favs.lastIndex,
                                                    tonal = true,
                                                    onFavorite = {
                                                        toggleFavorite(server)
                                                    },
                                                ) { sheetServer = server }
                                            }
                                        }
                                        if (recentServers.isNotEmpty()) {
                                            SectionLabel("Recent")
                                            recentServers
                                                .forEachIndexed { i, server ->
                                                    ServerRow(
                                                        server,
                                                        pings[server.id],
                                                        server.id in favorites,
                                                        grouped = true,
                                                        first = i == 0,
                                                        last = i ==
                                                            recentServers
                                                                .lastIndex,
                                                        tonal = true,
                                                        onFavorite = {
                                                            toggleFavorite(
                                                                server,
                                                            )
                                                        },
                                                    ) {
                                                        sheetServer = server
                                                    }
                                                }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                        item(key = "all-label") {
                            NitrogenText(
                                "All countries",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(
                                    top = 2.dp, bottom = 6.dp,
                                ),
                            )
                        }
                    }
                    if (filtered.isEmpty()) {
                        item(
                            key = "ovpn-empty",
                        ) {
                            Column(
                                Modifier.fillMaxWidth()
                                    .padding(top = 24.dp),
                                horizontalAlignment =
                                    Alignment.CenterHorizontally,
                                verticalArrangement =
                                    Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    NitrogenIcons.Globe,
                                    contentDescription = null,
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(36.dp),
                                )
                                NitrogenText(
                                    "No server matches",
                                    style = MaterialTheme
                                        .typography.titleSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                )
                                NitrogenText(
                                    "Try a different search.",
                                    style = MaterialTheme
                                        .typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    // True M3 grouped list: each country is one
                    // connected group (3dp gaps, connected
                    // radius), groups separated by space.
                    // Keys carry the source filter so switching
                    // chips never reuses a group item (expanded
                    // state/animation) from the other source.
                    ovpnByCountry
                        .forEach { (country, servers) ->
                            item(
                                key = "c-" + country,
                            ) {
                                val isOpen = expanded == country ||
                                    query.isNotBlank()
                                Column(
                                    Modifier.animateItem(),
                                    verticalArrangement =
                                        Arrangement.spacedBy(3.dp),
                                ) {
                                    CountryHeader(
                                        country = country,
                                        flagCountry = servers
                                            .firstNotNullOfOrNull {
                                                it.flagCountryName
                                            },
                                        count = servers.size,
                                        cities = servers
                                            .map { it.city }
                                            .distinct().size,
                                        // Best city ping; once
                                        // every city is measured
                                        // dead the header settles
                                        // on "— ms", not "… ms".
                                        ping = servers
                                            .mapNotNull { pings[it.id] }
                                            .filter { it > 0 }
                                            .minOrNull()
                                            ?: if (servers.all {
                                                pings[it.id] != null
                                            }) {
                                                -1
                                            } else {
                                                null
                                            },
                                        protocol = servers.firstOrNull()
                                            ?.proto?.uppercase(),
                                        expanded = isOpen,
                                        single = servers.size == 1,
                                        // Whole group is one
                                        // free source (incl. the
                                        // single-server tap-
                                        // straight-to-sheet
                                        // case): badge it here
                                        // too. Mixed groups
                                        // badge per row only;
                                        // a group mixing both
                                        // free sources reads
                                        // plain "Free".
                                        // Country tap connects
                                        // its best (lowest-ping)
                                        // server; the chevron
                                        // expands for manual
                                        // city/server pick.
                                        onClick = {
                                            sheetServer = servers
                                                .minByOrNull {
                                                    pings[it.id]
                                                        ?.takeIf { ms ->
                                                            ms > 0
                                                        } ?: Int.MAX_VALUE
                                                } ?: servers[0]
                                        },
                                        onToggle = {
                                            expanded =
                                                if (expanded == country) {
                                                    null
                                                } else {
                                                    country
                                                }
                                        },
                                    )
                                    AnimatedVisibility(
                                        visible = isOpen &&
                                            servers.size > 1,
                                        enter = expandVertically(
                                            spring(
                                                dampingRatio = 0.85f,
                                                stiffness = 380f,
                                            ),
                                        ) + fadeIn(),
                                        exit = shrinkVertically(
                                            spring(
                                                dampingRatio = 0.9f,
                                                stiffness = 420f,
                                            ),
                                        ) + fadeOut(),
                                    ) {
                                        Column(
                                            verticalArrangement =
                                                Arrangement.spacedBy(3.dp),
                                        ) {
                                            val shown = if (
                                                country in
                                                    showAllCountries ||
                                                query.isNotBlank()
                                            ) {
                                                servers
                                            } else {
                                                servers.take(40)
                                            }
                                            shown.forEachIndexed { idx, server ->
                                                ServerRow(
                                                    server,
                                                    pings[server.id],
                                                    server.id in favorites,
                                                    grouped = true,
                                                    last = idx ==
                                                        shown.lastIndex &&
                                                        shown.size ==
                                                        servers.size,
                                                    cityOnly = true,
                                                    onFavorite = {
                                                        toggleFavorite(server)
                                                    },
                                                ) { sheetServer = server }
                                            }
                                            if (shown.size <
                                                servers.size
                                            ) {
                                                Surface(
                                                    onClick = {
                                                        showAllCountries =
                                                            showAllCountries +
                                                            country
                                                    },
                                                    shape =
                                                        RoundedCornerShape(
                                                            topStart = 6.dp,
                                                            topEnd = 6.dp,
                                                            bottomStart = 20.dp,
                                                            bottomEnd = 20.dp,
                                                        ),
                                                    color = colors
                                                        .surfaceContainerLow,
                                                    modifier = Modifier
                                                        .fillMaxWidth(),
                                                ) {
                                                    NitrogenText(
                                                        "Show all " +
                                                            "${servers.size} servers",
                                                        style = MaterialTheme
                                                            .typography
                                                            .labelLarge,
                                                        fontWeight =
                                                            FontWeight.Bold,
                                                        color = colors.primary,
                                                        modifier = Modifier
                                                            .padding(
                                                                horizontal = 14.dp,
                                                                vertical = 12.dp,
                                                            ),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(9.dp))
                                }
                            }
                        }
                }
            }
        }
    }
    }

    if (showAutoSheet) {
        val current = list
        val pool = current?.poolServers().orEmpty()
        val best = AutoPoolSelector.ranked(pool, pings).firstOrNull()
        if (current != null && best != null) {
            ConnectSheet(
                server = best,
                ping = AutoPoolSelector.bestPing(pool, pings)
                    ?: if (pool.all { pings[it.id] != null }) {
                        -1
                    } else {
                        null
                    },
                autoPoolSize = pool.size,
                autoStrategy = autoStrategyLabel(
                    current.autoPool.strategy,
                ),
                autoHasTcp = pool.any { it.isTcp },
                onDismiss = { showAutoSheet = false },
                onConnect = { options ->
                    showAutoSheet = false
                    onConnectAuto(current, options, pings.toMap())
                },
            )
        } else {
            showAutoSheet = false
        }
    }

    sheetServer?.let { server ->
        ConnectSheet(
            server = server,
            ping = pings[server.id],
            onDismiss = { sheetServer = null },
            onConnect = { options ->
                sheetServer = null
                // Stale cache refetches before connect; the
                // fresh config + credential pair is what dials.
                ensureFreshThen { fresh ->
                    val freshServer = fresh.servers
                        .firstOrNull { it.id == server.id }
                        ?: server
                    recents = (listOf(freshServer.id) + recents)
                        .distinct().take(8)
                    prefs.edit().putString(
                        "recents", recents.joinToString(","),
                    ).apply()
                    onConnect(fresh, freshServer, options)
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectSheet(
    server: DefaultServer,
    ping: Int?,
    onDismiss: () -> Unit,
    onConnect: (DefaultConnectOptions) -> Unit,
    // Auto pool generalisation: autoPoolSize 0 = plain server
    // sheet; otherwise [server] is only the best pool server
    // shown in the header and non-Direct modes validate that
    // the pool has a TCP member.
    autoPoolSize: Int = 0,
    autoStrategy: String = "",
    autoHasTcp: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val prefs = remember {
        context.getSharedPreferences("default-servers", Context.MODE_PRIVATE)
    }
    var mode by remember {
        mutableStateOf(
            runCatching {
                OvpnMode.valueOf(prefs.getString("mode", "DIRECT")!!)
            }.getOrDefault(OvpnMode.DIRECT),
        )
    }
    var proxyHost by remember {
        mutableStateOf(prefs.getString("proxyHost", "")!!.ifBlank { server.proxyHost })
    }
    var proxyPort by remember {
        mutableStateOf(prefs.getString("proxyPort", "")!!.ifBlank { if (server.proxyPort > 0) server.proxyPort.toString() else "" })
    }
    var proxyUser by remember {
        mutableStateOf(prefs.getString("proxyUser", "")!!)
    }
    var proxyPass by remember {
        mutableStateOf(prefs.getString("proxyPass", "")!!)
    }
    var payload by remember {
        mutableStateOf(prefs.getString("payload", "")!!.ifBlank { server.payload })
    }
    var sni by remember { mutableStateOf(prefs.getString("sni", "")!!.ifBlank { server.sni }) }
    var notice by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Same disc as the rows/Auto card: explicit
                // icon + flag badge, else the flag itself.
                ServerFlagDisc(server, 52.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    NitrogenText(
                        if (autoPoolSize > 0) {
                            "Auto"
                        } else {
                            server.displayName
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    NitrogenText(
                        if (autoPoolSize > 0) {
                            "$autoStrategy · $autoPoolSize servers" +
                                when {
                                    ping == null ->
                                        " · measuring ping…"
                                    ping > 0 -> " · best $ping ms"
                                    else -> " · no ping reply"
                                }
                        } else {
                            when {
                                ping == null -> "Measuring ping…"
                                ping > 0 ->
                                    "$ping ms · " +
                                        server.proto.uppercase()
                                else ->
                                    "No ping reply · " +
                                        server.proto.uppercase()
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (autoPoolSize == 0 && server.isFreeSource &&
                server.description.isNotBlank()
            ) {
                // Full source description where the connect
                // decision is made: on the row it would
                // truncate away the operator-log warning and
                // repeat on every free server.
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.secondaryContainer,
                    contentColor = colors.onSecondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(
                            horizontal = 14.dp,
                            vertical = 10.dp,
                        ),
                        verticalAlignment =
                            Alignment.CenterVertically,
                    ) {
                        Icon(
                            NitrogenIcons.Info,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        NitrogenText(
                            server.description,
                            style = MaterialTheme
                                .typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            NitrogenText(
                "Connection mode",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
            )
            OvpnMode.entries.chunked(2).forEach { rowModes ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    rowModes.forEach { entry ->
                        FilterChip(
                            selected = mode == entry,
                            onClick = { mode = entry; notice = null },
                            label = { NitrogenText(ovpnModeLabel(entry), maxLines = 1) },
                            modifier = Modifier.weight(1f).height(44.dp),
                        )
                    }
                }
            }
            if (mode != OvpnMode.DIRECT) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = proxyHost,
                        onValueChange = { proxyHost = it },
                        label = { NitrogenText(if (mode == OvpnMode.SSL_SNI) "SSL proxy host" else "Proxy host") },
                        singleLine = true,
                        modifier = Modifier.weight(2f).height(64.dp),
                    )
                    OutlinedTextField(
                        value = proxyPort,
                        onValueChange = {
                            proxyPort = it.filter { c -> c.isDigit() }
                        },
                        label = { NitrogenText("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                        ),
                        modifier = Modifier.weight(1f).height(64.dp),
                    )
                }
                if (mode != OvpnMode.SSL_SNI) Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = proxyUser,
                        onValueChange = { proxyUser = it },
                        label = { NitrogenText("Proxy username") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).height(64.dp),
                    )
                    SecretTextField(
                        value = proxyPass,
                        onValueChange = { proxyPass = it },
                        label = "Proxy password",
                        secretName = "proxy password",
                        identityKey = server.id + "|" + autoPoolSize,
                        modifier = Modifier.weight(1f).height(64.dp),
                    )
                }
            }
            if (mode == OvpnMode.HTTP_PROXY || mode == OvpnMode.SSL_SNI) {
                OutlinedTextField(
                    value = payload,
                    onValueChange = { payload = it },
                    label = { NitrogenText("Payload (optional)") },
                    placeholder = {
                        NitrogenText("[host_port] [crlf][crlf]")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (mode == OvpnMode.SSL_SNI) {
                OutlinedTextField(
                    value = sni,
                    onValueChange = { sni = it },
                    label = { NitrogenText("SNI host") },
                    placeholder = { NitrogenText("example.com") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (notice != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    NitrogenText(
                        notice!!,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            Button(
                onClick = {
                    if (mode != OvpnMode.DIRECT &&
                        autoPoolSize > 0 && !autoHasTcp
                    ) {
                        notice = "${ovpnModeLabel(mode)} needs a TCP " +
                            "server — the Auto pool has none. " +
                            "Pick Direct mode or a TCP server."
                        return@Button
                    }
                    if (mode != OvpnMode.DIRECT &&
                        autoPoolSize == 0 && !server.isTcp
                    ) {
                        notice = "${ovpnModeLabel(mode)} needs a TCP " +
                            "server — ${server.displayName} is UDP. " +
                            "Pick a TCP server or Direct mode."
                        return@Button
                    }
                    if ((mode == OvpnMode.HTTP_PROXY ||
                            mode == OvpnMode.SOCKS5) &&
                        (proxyHost.isBlank() ||
                            proxyPort.toIntOrNull() == null)
                    ) {
                        notice = "Enter the proxy host and port " +
                            "for this mode."
                        return@Button
                    }
                    if (mode == OvpnMode.SSL_SNI && sni.isBlank()) {
                        notice = "Enter the SNI host for SSL / SNI mode."
                        return@Button
                    }
                    prefs.edit()
                        .putString("mode", mode.name)
                        .putString("proxyHost", proxyHost.trim())
                        .putString("proxyPort", proxyPort)
                        .putString("proxyUser", proxyUser)
                        .putString("proxyPass", proxyPass)
                        .putString("payload", payload)
                        .putString("sni", sni.trim())
                        .apply()
                    onConnect(
                        DefaultConnectOptions(
                            mode = mode,
                            proxyHost = proxyHost.trim(),
                            proxyPort = proxyPort.toIntOrNull() ?: 0,
                            proxyUsername = proxyUser,
                            proxyPassword = proxyPass,
                            payload = payload,
                            sni = sni.trim(),
                        ),
                    )
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Icon(NitrogenIcons.Power, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                NitrogenText("Connect", fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

private fun autoStrategyLabel(
    strategy: AutoPoolStrategy,
): String = when (strategy) {
    AutoPoolStrategy.LOWEST_PING -> "Lowest ping"
    AutoPoolStrategy.LOAD_BALANCE -> "Load balance"
    AutoPoolStrategy.FAILOVER -> "Failover"
}

@Composable
private fun SectionLabel(text: String) {
    NitrogenText(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.ExtraBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
    )
}

/**
 * UDP/TCP tag as its own tonal pill (Md 2027-01-02: the
 * plain text blended into the name/ping line). UDP =
 * primary container, TCP = secondary container, so the
 * transport reads at a glance in both themes.
 */
@Composable
private fun ProtoTag(protocol: String) {
    val colors = MaterialTheme.colorScheme
    val tcp = protocol.equals("tcp", ignoreCase = true)
    Surface(
        shape = RoundedCornerShape(50),
        color = if (tcp) colors.secondaryContainer
            else colors.primaryContainer,
        contentColor = if (tcp) colors.onSecondaryContainer
            else colors.onPrimaryContainer,
    ) {
        NitrogenText(
            protocol.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(
                horizontal = 7.dp, vertical = 2.dp,
            ),
        )
    }
}

@Composable
private fun PingText(ping: Int?, protocol: String? = null) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        val bars = when {
            ping == null || ping <= 0 -> 0
            ping < 90 -> 4
            ping < 180 -> 3
            ping < 320 -> 2
            else -> 1
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            repeat(4) { i ->
                Box(
                    Modifier.width(3.dp).height((5 + i * 3).dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(2.dp),
                        color = if (i < bars) {
                            colors.primary
                        } else {
                            colors.outline.copy(alpha = 0.35f)
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {}
                }
            }
        }
        Spacer(Modifier.width(6.dp))
        NitrogenText(
            ping?.let { if (it > 0) "$it ms" else "— ms" } ?: "… ms",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        if (!protocol.isNullOrBlank()) {
            Spacer(Modifier.width(7.dp))
            ProtoTag(protocol)
        }
    }
}

/**
 * Server disc honouring the panel flag/icon contract for
 * EVERY engine (v0.8.73; before, only OpenVPN rows did and
 * SSH/Xray/WireGuard/DNS fell back to a glyph): an explicit
 * custom/operator/resolver/record/proto icon renders as
 * the profile disc with the resolved flag as badge;
 * otherwise the resolved country flag fills the disc
 * edge-to-edge; otherwise a calm tonal glyph disc (panel
 * glyph name, else the engine fallback). No emoji, no
 * letter avatar, ever.
 */
@Composable
private fun ServerFlagDisc(
    icon: String,
    flagCountryName: String?,
    fallbackIcon: androidx.compose.ui.graphics.vector.ImageVector,
    size: androidx.compose.ui.unit.Dp = 44.dp,
) {
    val colors = MaterialTheme.colorScheme
    when {
        com.trigco.nitrogen.core.ServerIdentityParser
            .isExplicitIcon(icon) -> ProfileIcon(
            icon = icon.trim(),
            size = size,
            flagCountryName = flagCountryName,
        )
        flagCountryName != null -> PremiumFlag(
            country = flagCountryName,
            size = size,
        )
        else -> Surface(
            shape = RoundedCornerShape(size * 0.32f),
            color = colors.primaryContainer,
            contentColor = colors.onPrimaryContainer,
            modifier = Modifier.size(size),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    dnsIcon(icon).takeIf {
                        it != NitrogenIcons.Shield
                    } ?: fallbackIcon,
                    contentDescription = null,
                    modifier = Modifier.size(size * 0.5f),
                )
            }
        }
    }
}

@Composable
private fun ServerFlagDisc(
    server: DefaultServer,
    size: androidx.compose.ui.unit.Dp = 44.dp,
) = ServerFlagDisc(
    icon = server.icon,
    flagCountryName = server.flagCountryName,
    fallbackIcon = NitrogenIcons.Globe,
    size = size,
)

@Composable
private fun ServerRow(
    server: DefaultServer,
    ping: Int?,
    favorite: Boolean,
    grouped: Boolean = false,
    first: Boolean = false,
    last: Boolean = true,
    tonal: Boolean = false,
    cityOnly: Boolean = false,
    onFavorite: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    // Surface(onClick) clips the press ripple to the shape —
    // Modifier.clickable outside Surface painted square
    // corners on press (v0.8.53).
    Surface(
        onClick = onClick,
        shape = if (grouped) {
            RoundedCornerShape(
                topStart = if (first) 20.dp else 6.dp,
                topEnd = if (first) 20.dp else 6.dp,
                bottomStart = if (last) 20.dp else 6.dp,
                bottomEnd = if (last) 20.dp else 6.dp,
            )
        } else {
            RoundedCornerShape(18.dp)
        },
        color = if (tonal) {
            colors.surfaceContainerLowest
        } else {
            colors.surfaceContainerLow
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ServerFlagDisc(server)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    if (cityOnly && server.city.isNotBlank()) {
                        if (server.city.all { it.isDigit() }) {
                            "Free " + server.city
                        } else {
                            server.city
                        }
                    } else {
                        server.displayName
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PingText(ping, server.proto.uppercase())
            }
            IconButton(onClick = onFavorite) {
                Icon(
                    if (favorite) {
                        NitrogenIcons.Star
                    } else {
                        NitrogenIcons.StarOutline
                    },
                    contentDescription = "Favorite",
                    tint = if (favorite) {
                        colors.primary
                    } else {
                        colors.onSurfaceVariant
                    },
                )
            }
            Icon(
                NitrogenIcons.Power,
                contentDescription = "Connect",
                tint = colors.primary,
            )
        }
    }
}

@Composable
private fun CountryHeader(
    country: String,
    flagCountry: String? = null,
    count: Int,
    ping: Int?,
    protocol: String? = null,
    expanded: Boolean,
    single: Boolean,
    cities: Int = count,
    onClick: () -> Unit,
    onToggle: () -> Unit = onClick,
) {
    val colors = MaterialTheme.colorScheme
    val rotation by animateFloatAsState(
        targetValue = if (expanded && !single) 90f else 0f,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 380f),
        label = "chevron",
    )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(
            topStart = 20.dp, topEnd = 20.dp,
            bottomStart = if (expanded && !single) 6.dp else 20.dp,
            bottomEnd = if (expanded && !single) 6.dp else 20.dp,
        ),
        color = if (expanded && !single) {
            colors.secondaryContainer
        } else {
            colors.surfaceContainerLow
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PremiumFlag(country = flagCountry ?: country)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    country,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NitrogenText(
                        when {
                            single -> "1 server"
                            cities > 1 ->
                                "$count servers · $cities cities"
                            else -> "$count servers"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    PingText(ping, protocol)
                }
            }
            Icon(
                NitrogenIcons.Power,
                contentDescription = "Connect best",
                tint = colors.primary,
            )
            if (!single) {
                IconButton(onClick = onToggle) {
                    Icon(
                        NitrogenIcons.ChevronRight,
                        contentDescription = if (expanded) {
                            "Hide servers"
                        } else {
                            "Show servers"
                        },
                        tint = colors.primary,
                        modifier = Modifier.size(24.dp)
                            .rotate(rotation),
                    )
                }
            }
        }
    }
}

/** Panel icon name -> in-app icon; unknown falls back to Shield. */
private fun dnsIcon(name: String) = when (name.trim().lowercase()) {
    "globe", "world", "earth" -> NitrogenIcons.Globe
    "bolt", "fast", "speed", "zap" -> NitrogenIcons.Bolt
    "lock", "secure", "privacy" -> NitrogenIcons.Lock
    "router", "wifi", "network" -> NitrogenIcons.Router
    "star", "premium" -> NitrogenIcons.Star
    "check", "verified" -> NitrogenIcons.CheckCircle
    else -> NitrogenIcons.Shield
}

/**
 * DNS server row (grouped M3 geometry like the OpenVPN rows):
 * tonal icon disc, name, description, lock + connect affordance.
 * Domain/key are never rendered.
 */
@Composable
private fun DnsRow(
    dns: DefaultDnsProfile,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(
            topStart = if (first) 20.dp else 6.dp,
            topEnd = if (first) 20.dp else 6.dp,
            bottomStart = if (last) 20.dp else 6.dp,
            bottomEnd = if (last) 20.dp else 6.dp,
        ),
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ServerFlagDisc(
                icon = dns.icon,
                flagCountryName = dns.flagCountryName,
                fallbackIcon = NitrogenIcons.Shield,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    dns.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (dns.description.isNotBlank()) {
                    NitrogenText(
                        dns.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                NitrogenIcons.Lock,
                contentDescription = "Locked",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                NitrogenIcons.Power,
                contentDescription = "Connect",
                tint = colors.primary,
            )
        }
    }
}

/**
 * SSH server row (grouped M3 geometry like the DNS rows):
 * tonal icon disc, name, description + mode label, lock +
 * connect affordance. Host/user/credential never rendered.
 */
@Composable
private fun SshRow(
    ssh: DefaultSshProfile,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val modeLabel = com.trigco.nitrogen.model.SshMode.entries
        .firstOrNull { it.name.equals(ssh.mode, ignoreCase = true) }
        ?.let { com.trigco.nitrogen.core.SshConfig.modeLabel(it) }
        ?: "SSH"
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(
            topStart = if (first) 20.dp else 6.dp,
            topEnd = if (first) 20.dp else 6.dp,
            bottomStart = if (last) 20.dp else 6.dp,
            bottomEnd = if (last) 20.dp else 6.dp,
        ),
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ServerFlagDisc(
                icon = ssh.icon,
                flagCountryName = ssh.flagCountryName,
                fallbackIcon = NitrogenIcons.Lock,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    ssh.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                NitrogenText(
                    listOf(ssh.description, "SSH · $modeLabel")
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                NitrogenIcons.Lock,
                contentDescription = "Locked",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                NitrogenIcons.Power,
                contentDescription = "Connect",
                tint = colors.primary,
            )
        }
    }
}

/** Empty search state for locked panel sections. */
@Composable
private fun LockedServersEmpty(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(top = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(36.dp),
        )
        NitrogenText(
            title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.ExtraBold,
        )
        NitrogenText(
            "Try a different search.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
    }
}

/**
 * Locked panel row (Xray / WireGuard): grouped M3 geometry
 * identical to the DNS/SSH rows — tonal icon disc, name,
 * description + type label, lock + connect affordance.
 * Secrets are never rendered.
 */
@Composable
private fun LockedProfileRow(
    icon: String,
    flagCountryName: String? = null,
    fallbackIcon: androidx.compose.ui.graphics.vector.ImageVector,
    name: String,
    subtitle: String,
    protocol: String? = null,
    ping: Int? = null,
    showPing: Boolean = false,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(
            topStart = if (first) 20.dp else 6.dp,
            topEnd = if (first) 20.dp else 6.dp,
            bottomStart = if (last) 20.dp else 6.dp,
            bottomEnd = if (last) 20.dp else 6.dp,
        ),
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ServerFlagDisc(
                icon = icon,
                flagCountryName = flagCountryName,
                fallbackIcon = fallbackIcon,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment =
                        Alignment.CenterVertically,
                    horizontalArrangement =
                        Arrangement.spacedBy(8.dp),
                ) {
                    if (showPing) {
                        PingText(ping, protocol)
                    } else {
                        if (subtitle.isNotBlank()) {
                            NitrogenText(
                                subtitle,
                                style = MaterialTheme
                                    .typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(
                                    1f, fill = false,
                                ),
                            )
                        }
                        if (!protocol.isNullOrBlank()) {
                            ProtoTag(protocol)
                        }
                    }
                }
            }
            Icon(
                NitrogenIcons.Lock,
                contentDescription = "Locked",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                NitrogenIcons.Power,
                contentDescription = "Connect",
                tint = colors.primary,
            )
        }
    }
}
