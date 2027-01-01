package com.trigco.nitrogen.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.core.ServerIdentityParser
import com.trigco.nitrogen.core.XraySubscription
import com.trigco.nitrogen.core.XraySubscription.RefreshInterval
import com.trigco.nitrogen.core.XraySubscription.Server
import com.trigco.nitrogen.core.XraySubscription.Subscription
import com.trigco.nitrogen.data.DefaultXraySubscription
import com.trigco.nitrogen.data.XraySubscriptionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Xray subscriptions section (Servers → Xray tab): paste a
 * subscription URL, fetch/refresh its servers, ping,
 * favourite, auto-fastest. Panel-pushed subscriptions appear
 * locked — name, traffic and server names only; URL, headers,
 * host and link never render. User subscriptions show only
 * the redacted origin; the token URL stays in the masked
 * field and the Keystore-encrypted store.
 *
 * Geometry: every interval chip, action button and server row
 * shares one height/width system (equal weight chips, 48dp
 * actions, 64dp rows, fixed ping column) so nothing jumps
 * when values land.
 */
@Composable
fun XraySubscriptionSection(
    panelSubscriptions: List<DefaultXraySubscription>,
    onConnect: (server: Server, locked: Boolean) -> Unit,
    // False while [panelSubscriptions] is the on-device cache
    // (may predate a publish): stored panel subs are kept and
    // a loading state shows instead of a 0 count.
    panelAuthoritative: Boolean = true,
    panelLoading: Boolean = false,
    onServerCount: (Int) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { XraySubscriptionStore(context) }
    var subscriptions by remember {
        mutableStateOf(
            store.syncPanel(
                panelSubscriptions,
                authoritative = panelAuthoritative,
            ),
        )
    }
    var showAdd by remember { mutableStateOf(false) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var busyIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    // Live holders: launchPing is captured by refresh/add
    // coroutines started earlier, so its double-run guard
    // must read current state, not a composition snapshot.
    val pingingState = remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    var pingingIds by pingingState
    val autoPingedState = remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    var autoPingedIds by autoPingedState
    var message by remember { mutableStateOf<String?>(null) }

    // Ping progress flushes arrive off the main thread;
    // serialise state+store writes against refresh/add.
    val persistLock = remember { Any() }
    fun persist(next: List<Subscription>) {
        synchronized(persistLock) {
            subscriptions = next
            store.save(next)
        }
    }

    /**
     * Persist one refreshed subscription against CURRENT
     * state. Parallel refreshes previously persisted a map
     * over the snapshot captured at launch, so the second
     * completion silently overwrote the first one's servers.
     */
    fun applyUpdated(updated: Subscription) {
        synchronized(persistLock) {
            val next = subscriptions.map {
                if (it.id == updated.id) updated else it
            }
            subscriptions = next
            store.save(next)
        }
    }

    /** Merge streamed ping results into current state. */
    fun applyPingResults(subId: String, results: Map<String, Int>) {
        synchronized(persistLock) {
            val next = subscriptions.map { entry ->
                if (entry.id != subId) {
                    entry
                } else {
                    entry.copy(
                        servers = entry.servers.map { server ->
                            results[server.id]?.let {
                                server.copy(pingMs = it)
                            } ?: server
                        },
                    )
                }
            }
            subscriptions = next
            store.save(next)
        }
    }

    /**
     * Ping with live progress: rows fill in as probes land
     * (last value kept until its replacement arrives), dead
     * servers settle on — ms, nothing stays on … ms.
     */
    fun launchPing(
        sub: Subscription,
        after: ((Map<String, Int>) -> Unit)? = null,
    ) {
        if (sub.id in pingingState.value ||
            sub.servers.isEmpty()
        ) {
            return
        }
        pingingIds = pingingState.value + sub.id
        scope.launch {
            try {
                val results = pingAll(sub) { partial ->
                    applyPingResults(sub.id, partial)
                }
                after?.invoke(results)
            } finally {
                pingingIds = pingingState.value - sub.id
            }
        }
    }

    fun refresh(sub: Subscription, thenFastest: Boolean = false) {
        if (sub.url.isBlank()) {
            // Inline panel subscription: panel refresh updates it.
            if (!thenFastest) {
                // Inline panel rows: Refresh re-pings in place.
                launchPing(sub)
            }
            if (thenFastest) {
                XraySubscription.autoFastest(sub.servers)
                    ?.let { onConnect(it, sub.locked) }
                    ?: run {
                        message = "Ping first — no measured " +
                            "server yet."
                    }
            }
            return
        }
        if (sub.id in busyIds) return
        busyIds = busyIds + sub.id
        message = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                XraySubscription.fetch(
                    url = sub.url,
                    userAgent = sub.userAgent,
                    customHeaders = sub.customHeaders,
                    etag = sub.etag,
                )
            }
            busyIds = busyIds - sub.id
            when (outcome) {
                is XraySubscription.FetchOutcome.Failed ->
                    message = outcome.message
                is XraySubscription.FetchOutcome.Ok -> {
                    val result = outcome.result
                    val base = subscriptions.firstOrNull {
                        it.id == sub.id
                    } ?: sub
                    val updated = if (result.notModified) {
                        base.copy(
                            lastRefreshMs =
                                System.currentTimeMillis(),
                        )
                    } else {
                        XraySubscription.merged(
                            base, result,
                            System.currentTimeMillis(),
                        ).copy(
                            expectedCount = result.servers.size,
                        )
                    }
                    applyUpdated(updated)
                    message = "${updated.servers.size} servers" +
                        if (updated.skippedCount > 0) {
                            " · ${updated.skippedCount} unsupported"
                        } else {
                            ""
                        }
                    if (!thenFastest) {
                        // Plain Refresh (incl. 304 not-modified):
                        // cached pingMs shows instantly, fresh
                        // probes stream in over it.
                        launchPing(updated)
                    }
                    if (thenFastest) {
                        launchPing(updated) { results ->
                            val fastest = XraySubscription
                                .autoFastest(
                                    updated.servers.map { server ->
                                        results[server.id]?.let {
                                            server.copy(pingMs = it)
                                        } ?: server
                                    },
                                )
                            if (fastest != null) {
                                onConnect(fastest, sub.locked)
                            } else {
                                message =
                                    "No server answered ping."
                            }
                        }
                    }
                }
            }
        }
    }

    // Panel list changed under us (fresh fetch): re-sync, then
    // auto-refresh everything due/new IN PARALLEL. A brand-new
    // panel subscription (never fetched, 0 servers) is always
    // due, whatever its interval.
    LaunchedEffect(panelSubscriptions, panelAuthoritative) {
        subscriptions = store.syncPanel(
            panelSubscriptions,
            authoritative = panelAuthoritative,
        )
        val now = System.currentTimeMillis()
        val dueIds = subscriptions.filter {
            it.url.isNotBlank() &&
                (it.isDue(now) ||
                    (it.servers.isEmpty() &&
                        it.lastRefreshMs == 0L))
        }.map { it.id }.toSet()
        if (dueIds.isNotEmpty()) {
            busyIds = busyIds + dueIds
            try {
                val after = withContext(Dispatchers.IO) {
                    store.refreshDue(
                        panelSubscriptions,
                        panelAuthoritative,
                    )
                }
                synchronized(persistLock) {
                    subscriptions = after
                }
            } finally {
                busyIds = busyIds - dueIds
            }
        }
    }
    LaunchedEffect(subscriptions) {
        onServerCount(subscriptions.sumOf { it.servers.size })
        // Section entry: ping every subscription that has
        // servers, once per visit. Subs whose servers land
        // later (panel fetch) ping when they appear; cached
        // pingMs renders instantly meanwhile, results stream
        // in, dead settles on — ms. launchPing's pingingIds
        // guard stops any double-run vs expand/refresh/add.
        val targets = XraySubscription.autoPingIds(
            subscriptions,
            pingingState.value,
            autoPingedState.value,
        )
        if (targets.isNotEmpty()) {
            autoPingedIds = autoPingedState.value + targets
            targets.forEach { id ->
                subscriptions.firstOrNull { it.id == id }
                    ?.let { launchPing(it) }
            }
        }
    }

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().height(48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                NitrogenText(
                    "Subscriptions",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                )
                NitrogenText(
                    "Server lists from a subscription URL",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme
                        .onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = { showAdd = !showAdd },
                modifier = Modifier.height(40.dp),
                shape = RoundedCornerShape(20.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Icon(
                    if (showAdd) NitrogenIcons.Close
                    else NitrogenIcons.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                NitrogenText(
                    if (showAdd) "Close" else "Add",
                    maxLines = 1, softWrap = false,
                )
            }
        }

        if (showAdd) {
            AddSubscriptionForm(
                busy = ADD_BUSY_ID in busyIds,
                onAdd = { name, url, userAgent, headers, interval ->
                    busyIds = busyIds + ADD_BUSY_ID
                    message = null
                    scope.launch {
                        val outcome = withContext(Dispatchers.IO) {
                            XraySubscription.fetch(
                                url, userAgent, headers,
                            )
                        }
                        busyIds = busyIds - ADD_BUSY_ID
                        when (outcome) {
                            is XraySubscription.FetchOutcome.Failed ->
                                message = outcome.message
                            is XraySubscription.FetchOutcome.Ok -> {
                                val draft = Subscription(
                                    id = XraySubscriptionStore
                                        .newUserId(),
                                    name = name,
                                    source = XraySubscription
                                        .Source.USER,
                                    locked = false,
                                    url = url.trim(),
                                    userAgent = userAgent.trim(),
                                    customHeaders = headers,
                                    interval = interval,
                                )
                                val saved = XraySubscription.merged(
                                    draft, outcome.result,
                                    System.currentTimeMillis(),
                                    keepInterval = false,
                                )
                                persist(subscriptions + saved)
                                autoPingedIds =
                                    autoPingedState.value + saved.id
                                launchPing(saved)
                                expandedId = saved.id
                                showAdd = false
                                message =
                                    "${saved.servers.size} servers added"
                            }
                        }
                    }
                },
            )
        }

        message?.let { text ->
            NitrogenText(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        if (panelLoading &&
            subscriptions.none {
                it.source == XraySubscription.Source.PANEL
            }
        ) {
            // Fresh payload still landing: skeleton, not "0".
            repeat(2) {
                Surface(
                    color = MaterialTheme.colorScheme
                        .surfaceContainerLow,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                        .height(72.dp),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp),
                        verticalAlignment =
                            Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        NitrogenText(
                            "Loading subscriptions…",
                            style = MaterialTheme.typography
                                .bodyMedium,
                            color = MaterialTheme.colorScheme
                                .onSurfaceVariant,
                        )
                    }
                }
            }
        }
        subscriptions.forEach { sub ->
            SubscriptionCard(
                sub = sub,
                expanded = expandedId == sub.id,
                busy = sub.id in busyIds,
                pinging = sub.id in pingingIds,
                onToggleExpand = {
                    val expanding = expandedId != sub.id
                    expandedId =
                        if (expandedId == sub.id) null else sub.id
                    if (expanding) launchPing(sub)
                },
                onRefresh = { refresh(sub) },
                onPingAll = { launchPing(sub) },
                onAutoFastest = {
                    val fastest =
                        XraySubscription.autoFastest(sub.servers)
                    if (fastest != null) {
                        onConnect(fastest, sub.locked)
                    } else {
                        // Nothing measured: ping, then connect
                        // the real fastest — never guess.
                        launchPing(sub) { results ->
                            val best = XraySubscription
                                .autoFastest(
                                    sub.servers.map { server ->
                                        results[server.id]?.let {
                                            server.copy(pingMs = it)
                                        } ?: server
                                    },
                                )
                            if (best != null) {
                                onConnect(best, sub.locked)
                            } else {
                                message =
                                    "No server answered ping."
                            }
                        }
                    }
                },
                onInterval = { interval ->
                    persist(
                        subscriptions.map {
                            if (it.id == sub.id) {
                                it.copy(interval = interval)
                            } else {
                                it
                            }
                        },
                    )
                },
                onDelete = {
                    persist(
                        subscriptions.filterNot { it.id == sub.id },
                    )
                },
                onFavourite = { server ->
                    persist(
                        subscriptions.map { entry ->
                            if (entry.id != sub.id) {
                                entry
                            } else {
                                entry.copy(
                                    servers = entry.servers.map {
                                        if (it.id == server.id) {
                                            it.copy(
                                                favourite =
                                                    !it.favourite,
                                            )
                                        } else {
                                            it
                                        }
                                    },
                                )
                            }
                        },
                    )
                },
                onConnect = { server ->
                    onConnect(server, sub.locked)
                },
            )
        }
    }
}

private const val ADD_BUSY_ID = "__add__"

/**
 * Parallel real TCP pings with streamed results.
 *
 * Md screenshot root cause: results were persisted only
 * after *every* server finished, in chunks of 16 gated by
 * the slowest member, and DNS resolution inside pingMs has
 * no timeout — a few unresolvable hosts left the whole list
 * on "… ms" indefinitely. Now: one probe per distinct
 * endpoint (duplicate listings share it), 24 in flight, a
 * hard 6s bound per probe (the blocking probe runs as a
 * child whose await times out; a stuck DNS thread is
 * abandoned, its permit released, the server settles on
 * -1 = "— ms"), and partial results flush to the UI as
 * they land (throttled), so fast servers show immediately.
 */
private suspend fun pingAll(
    sub: Subscription,
    onProgress: (Map<String, Int>) -> Unit,
): Map<String, Int> {
    if (sub.servers.isEmpty()) return emptyMap()
    val endpoints = sub.servers.groupBy {
        XraySubscription.pingEndpointKey(it)
    }.values.toList()
    val results = HashMap<String, Int>()
    var flushed = 0
    var lastFlushMs = 0L
    val lock = Any()
    coroutineScope {
        val semaphore = Semaphore(24)
        endpoints.map { group ->
            async {
                val ms = semaphore.withPermit {
                    val probe = async(Dispatchers.IO) {
                        XraySubscription.pingMs(group.first())
                    }
                    withTimeoutOrNull(6_000) { probe.await() } ?: -1
                }
                synchronized(lock) {
                    group.forEach { results[it.id] = ms }
                    val now = System.currentTimeMillis()
                    if (results.size - flushed >= 8 ||
                        now - lastFlushMs >= 300
                    ) {
                        flushed = results.size
                        lastFlushMs = now
                        onProgress(HashMap(results))
                    }
                }
            }
        }.awaitAll()
    }
    onProgress(HashMap(results))
    return results
}

@Composable
private fun AddSubscriptionForm(
    busy: Boolean,
    onAdd: (
        name: String,
        url: String,
        userAgent: String,
        headers: String,
        interval: RefreshInterval,
    ) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var userAgent by remember { mutableStateOf("") }
    var headers by remember { mutableStateOf("") }
    var interval by remember {
        mutableStateOf(RefreshInterval.H24)
    }
    var showAdvanced by remember { mutableStateOf(false) }
    val urlError = if (url.isBlank()) {
        null
    } else {
        XraySubscription.validateUrl(url)
    }
    val headerError = XraySubscription
        .parseCustomHeaders(headers).second

    Surface(
        color = colors.surfaceContainerLow,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SecretTextField(
                value = url,
                onValueChange = { url = it },
                label = "Subscription URL",
                secretName = "subscription URL",
                identityKey = "xray-sub-add",
                isError = urlError != null,
                supportingText = urlError?.let {
                    { NitrogenText(it) }
                },
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        clipboard.getText()?.text?.trim()
                            ?.takeIf { it.isNotEmpty() }
                            ?.let { url = it }
                    },
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                    contentPadding =
                        PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(
                        NitrogenIcons.Copy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    NitrogenText("Paste", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = { showAdvanced = !showAdvanced },
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                    contentPadding =
                        PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(
                        NitrogenIcons.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    NitrogenText("Options", maxLines = 1, softWrap = false)
                }
            }
            if (showAdvanced) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { NitrogenText("Name (optional)") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = userAgent,
                    onValueChange = { userAgent = it },
                    label = { NitrogenText("User-Agent (optional)") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                SecretMultilineField(
                    value = headers,
                    onValueChange = { headers = it },
                    label = "Custom headers (optional)",
                    secretName = "custom headers",
                    summaryNoun = "Headers",
                    identityKey = "xray-sub-headers",
                    isError = headerError != null,
                    supportingText = {
                        NitrogenText(
                            headerError
                                ?: "One \"Name: value\" per line",
                        )
                    },
                )
                NitrogenText(
                    "Auto-refresh",
                    style = MaterialTheme.typography.labelLarge,
                )
                IntervalChips(interval) { interval = it }
            }
            Button(
                onClick = {
                    onAdd(name.trim(), url, userAgent, headers, interval)
                },
                enabled = !busy && url.isNotBlank() &&
                    urlError == null && headerError == null,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(26.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    NitrogenText("Fetching…")
                } else {
                    NitrogenText("Add subscription")
                }
            }
        }
    }
}

/**
 * Auto-refresh interval: equal pills, short whole labels
 * (Manual/1h/3h/6h/12h/1d/3d). Seven FilterChips in one row
 * left ~44dp each minus chip padding — labels collapsed to
 * single letters (Md screenshot). XwPillRows measures the
 * widest label and wraps to fewer equal columns instead.
 */
@Composable
private fun IntervalChips(
    selected: RefreshInterval,
    onSelect: (RefreshInterval) -> Unit,
) {
    XwPillRows(
        options = RefreshInterval.entries.map {
            it.hours.toString() to it.shortLabel
        },
        selected = selected.hours.toString(),
        perRow = 4,
        showCheck = false,
    ) { hours ->
        RefreshInterval.entries
            .firstOrNull { it.hours.toString() == hours }
            ?.let(onSelect)
    }
}

@Composable
private fun SubscriptionCard(
    sub: Subscription,
    expanded: Boolean,
    busy: Boolean,
    pinging: Boolean,
    onToggleExpand: () -> Unit,
    onRefresh: () -> Unit,
    onPingAll: () -> Unit,
    onAutoFastest: () -> Unit,
    onInterval: (RefreshInterval) -> Unit,
    onDelete: () -> Unit,
    onFavourite: (Server) -> Unit,
    onConnect: (Server) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surfaceContainerLow,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth()
                    .clickable { onToggleExpand() }
                    .padding(horizontal = 16.dp)
                    .heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (sub.icon.isNotBlank()) {
                    // Panel icon override: same 44dp disc
                    // geometry as the server rows below.
                    SubscriptionServerIcon(
                        serverName = sub.name,
                        protocol = sub.servers
                            .firstOrNull()?.protocol ?: "",
                        panelIcon = sub.icon,
                    )
                } else {
                    Surface(
                        color = colors.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            if (sub.locked) NitrogenIcons.Lock
                            else NitrogenIcons.Bolt,
                            contentDescription = null,
                            tint = colors.onPrimaryContainer,
                            modifier = Modifier.padding(11.dp),
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    NitrogenText(
                        sub.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (sub.description.isNotBlank()) {
                        NitrogenText(
                            sub.description,
                            style = MaterialTheme.typography
                                .bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    NitrogenText(
                        buildString {
                            // Never a fake 0: while the first
                            // fetch runs (or before it), say so;
                            // panel metadata count shows at once.
                            when {
                                sub.servers.isNotEmpty() ->
                                    append(
                                        "${sub.servers.size} " +
                                            "servers",
                                    )
                                busy || sub.lastRefreshMs == 0L ->
                                    append(
                                        if (sub.expectedCount > 0) {
                                            "${sub.expectedCount} " +
                                                "servers · loading…"
                                        } else {
                                            "Loading servers…"
                                        },
                                    )
                                sub.expectedCount > 0 -> append(
                                    "${sub.expectedCount} servers",
                                )
                                else -> append("0 servers")
                            }
                            if (!sub.locked &&
                                sub.url.isNotBlank()
                            ) {
                                append(" · ")
                                append(sub.redactedOrigin)
                            }
                            if (sub.lastRefreshMs > 0) {
                                append(" · updated ")
                                append(formatTime(sub.lastRefreshMs))
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    if (expanded) NitrogenIcons.ChevronDown
                    else NitrogenIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }

            TrafficLine(sub)

            if (expanded) {
                SubscriptionActions(
                    busy = busy,
                    pinging = pinging,
                    hasServers = sub.servers.isNotEmpty(),
                    onRefresh = onRefresh,
                    onPingAll = onPingAll,
                    onAutoFastest = onAutoFastest,
                )
                if (!sub.locked) {
                    Column(
                        Modifier.padding(horizontal = 16.dp),
                        verticalArrangement =
                            Arrangement.spacedBy(8.dp),
                    ) {
                        NitrogenText(
                            "Auto-refresh",
                            style = MaterialTheme.typography
                                .labelLarge,
                        )
                        IntervalChips(sub.interval, onInterval)
                    }
                }
                Spacer(Modifier.height(8.dp))
                val labels = remember(sub.servers) {
                    XraySubscription.displayLabels(sub.servers)
                }
                XraySubscription.sorted(sub.servers)
                    .forEach { server ->
                        ServerRow(
                            server = server,
                            displayLabel = labels[server.id],
                            locked = sub.locked,
                            pinging = pinging,
                            panelIcon = sub.icon,
                            onFavourite = { onFavourite(server) },
                            onClick = { onConnect(server) },
                        )
                    }
                if (sub.servers.isEmpty() && busy) {
                    repeat(3) {
                        Surface(
                            color = colors.surfaceContainer,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(56.dp),
                        ) {}
                        Spacer(Modifier.height(3.dp))
                    }
                }
                if (sub.servers.isEmpty() && !busy) {
                    NitrogenText(
                        "No servers yet — tap Refresh.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(
                            horizontal = 16.dp, vertical = 8.dp,
                        ),
                    )
                }
                if (!sub.locked) {
                    TextButton(
                        onClick = onDelete,
                        modifier = Modifier.padding(start = 8.dp),
                    ) {
                        Icon(
                            NitrogenIcons.Delete,
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        NitrogenText(
                            "Remove subscription",
                            color = colors.error,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Refresh / Ping / Fastest: three equal buttons when the
 * measured widest label + icon truly fits, otherwise
 * Refresh+Ping on one row and Fastest full-width below —
 * never wrapped fragments ("Ref res"/"Pin a", Md screenshot:
 * default 24dp button padding left ~32dp for the text).
 */
@Composable
private fun SubscriptionActions(
    busy: Boolean,
    pinging: Boolean,
    hasServers: Boolean,
    onRefresh: () -> Unit,
    onPingAll: () -> Unit,
    onAutoFastest: () -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelLarge
    val widest = remember(labelStyle) {
        listOf("Refresh", "Ping", "Fastest", "Pinging")
            .maxOf { measurer.measure(it, labelStyle).size.width }
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        val density =
            androidx.compose.ui.platform.LocalDensity.current
        val neededCell = with(density) { widest.toDp() } + 46.dp
        val threeFit = maxWidth >= neededCell * 3 + 16.dp

        @Composable
        fun action(
            label: String,
            icon: androidx.compose.ui.graphics.vector.ImageVector,
            filled: Boolean,
            enabled: Boolean,
            spinning: Boolean,
            modifier: Modifier,
            onClick: () -> Unit,
            spinIcon: Boolean = false,
        ) {
            val content: @Composable () -> Unit = {
                if (spinning && spinIcon) {
                    // Same Material refresh icon, rotating at
                    // constant speed — no spinner swap.
                    val transition =
                        rememberInfiniteTransition(
                            label = "refresh-spin",
                        )
                    val rotation by transition.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(
                                durationMillis = 900,
                                easing = LinearEasing,
                            ),
                            repeatMode = RepeatMode.Restart,
                        ),
                        label = "refresh-rotation",
                    )
                    Icon(
                        icon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                            .rotate(rotation),
                    )
                } else if (spinning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(
                        icon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
                NitrogenText(label, maxLines = 1, softWrap = false)
            }
            if (filled) {
                Button(
                    onClick = onClick,
                    enabled = enabled,
                    modifier = modifier.height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                    contentPadding =
                        PaddingValues(horizontal = 8.dp),
                ) { content() }
            } else {
                OutlinedButton(
                    onClick = onClick,
                    enabled = enabled,
                    modifier = modifier.height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                    contentPadding =
                        PaddingValues(horizontal = 8.dp),
                ) { content() }
            }
        }

        if (threeFit) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                action(
                    "Refresh", NitrogenIcons.Refresh, false,
                    !busy, busy, Modifier.weight(1f), onRefresh,
                    spinIcon = true,
                )
                action(
                    if (pinging) "Pinging" else "Ping",
                    NitrogenIcons.Speed, false,
                    hasServers && !pinging, pinging,
                    Modifier.weight(1f), onPingAll,
                )
                action(
                    "Fastest", NitrogenIcons.Bolt, true,
                    hasServers && !pinging, false,
                    Modifier.weight(1f), onAutoFastest,
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(8.dp),
                ) {
                    action(
                        "Refresh", NitrogenIcons.Refresh, false,
                        !busy, busy, Modifier.weight(1f), onRefresh,
                        spinIcon = true,
                    )
                    action(
                        if (pinging) "Pinging" else "Ping",
                        NitrogenIcons.Speed, false,
                        hasServers && !pinging, pinging,
                        Modifier.weight(1f), onPingAll,
                    )
                }
                action(
                    "Fastest", NitrogenIcons.Bolt, true,
                    hasServers && !pinging, false,
                    Modifier.fillMaxWidth(), onAutoFastest,
                )
            }
        }
    }
}

@Composable
private fun TrafficLine(sub: Subscription) {
    val info = sub.userInfo
    val colors = MaterialTheme.colorScheme
    val nowSec = System.currentTimeMillis() / 1000
    val parts = ArrayList<String>()
    if (info.totalBytes > 0) {
        parts += "${formatBytes(info.usedBytes)} of " +
            formatBytes(info.totalBytes)
    } else if (info.usedBytes > 0) {
        parts += "${formatBytes(info.usedBytes)} used"
    }
    if (info.expireEpochSec > 0) {
        parts += if (info.isExpired(nowSec)) {
            "Expired ${formatDate(info.expireEpochSec * 1000)}"
        } else {
            "Until ${formatDate(info.expireEpochSec * 1000)}"
        }
    }
    if (parts.isEmpty()) return
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        NitrogenText(
            parts.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = if (info.isExpired(nowSec)) {
                colors.error
            } else {
                colors.onSurfaceVariant
            },
        )
        info.usedFraction?.let { fraction ->
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                trackColor = colors.surfaceContainerHighest,
            )
        }
    }
}

@Composable
private fun ServerRow(
    server: Server,
    displayLabel: String? = null,
    locked: Boolean,
    pinging: Boolean = false,
    panelIcon: String = "",
    onFavourite: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    // Emoji-flag names decode to the vector flag disc and the
    // emoji never renders in the name (ServerIdentityParser).
    val identity = remember(server.name) {
        ServerIdentityParser.parse(server.name)
    }
    Row(
        Modifier.fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp)
            .height(64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SubscriptionServerIcon(
            identity = identity,
            protocol = server.protocol,
            panelIcon = panelIcon,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            NitrogenText(
                // Distinct same-name servers: "AE-01 ·2"
                // suffix only, never a host leak when locked.
                displayLabel ?: identity.displayName,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            NitrogenText(
                serverSubtitle(server, locked, identity.placeLabel),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Fixed ping column: values never shift the star.
        // While probing, an unmeasured row spins; a measured
        // row keeps its last value until the new one lands.
        if (pinging && server.pingMs == null) {
            Row(
                Modifier.width(72.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(6.dp))
                NitrogenText(
                    "… ms",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        } else NitrogenText(
            when {
                server.pingMs == null -> "… ms"
                server.pingMs <= 0 -> "— ms"
                else -> "${server.pingMs} ms"
            },
            style = TextStyle(
                fontFeatureSettings = "tnum",
                fontSize = MaterialTheme.typography
                    .bodyMedium.fontSize,
            ),
            color = when {
                server.pingMs == null -> colors.onSurfaceVariant
                server.pingMs <= 0 -> colors.error
                else -> colors.primary
            },
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(72.dp),
        )
        IconButton(
            onClick = onFavourite,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                if (server.favourite) NitrogenIcons.Star
                else NitrogenIcons.StarOutline,
                contentDescription = if (server.favourite) {
                    "Remove favourite"
                } else {
                    "Add favourite"
                },
                tint = if (server.favourite) {
                    colors.primary
                } else {
                    colors.onSurfaceVariant
                },
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * Row subtitle: protocol, parsed place, and (user rows only)
 * host:port. Locked panel rows never leak host — place comes
 * from the public server name, so it is safe to show.
 */
private fun serverSubtitle(
    server: Server,
    locked: Boolean,
    place: String?,
): String {
    val parts = ArrayList<String>()
    parts += protocolLabel(server.protocol)
    place?.let { parts += it }
    if (!locked) parts += "${server.host}:${server.port}"
    return parts.joinToString(" · ")
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 ->
        "%.1f GB".format(Locale.US, bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 ->
        "%.0f MB".format(Locale.US, bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 ->
        "%.0f KB".format(Locale.US, bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}

private fun formatDate(ms: Long): String =
    SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(ms))

private fun formatTime(ms: Long): String =
    SimpleDateFormat("d MMM, HH:mm", Locale.US).format(Date(ms))
