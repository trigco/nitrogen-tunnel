package com.trigco.nitrogen.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { XraySubscriptionStore(context) }
    var subscriptions by remember {
        mutableStateOf(store.syncPanel(panelSubscriptions))
    }
    var showAdd by remember { mutableStateOf(false) }
    var expandedId by remember { mutableStateOf<String?>(null) }
    var busyId by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    fun persist(next: List<Subscription>) {
        subscriptions = next
        store.save(next)
    }

    fun refresh(sub: Subscription, thenFastest: Boolean = false) {
        if (sub.url.isBlank()) {
            // Inline panel subscription: panel refresh updates it.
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
        if (busyId != null) return
        busyId = sub.id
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
            busyId = null
            when (outcome) {
                is XraySubscription.FetchOutcome.Failed ->
                    message = outcome.message
                is XraySubscription.FetchOutcome.Ok -> {
                    val result = outcome.result
                    val updated = if (result.notModified) {
                        sub.copy(
                            lastRefreshMs =
                                System.currentTimeMillis(),
                        )
                    } else {
                        XraySubscription.merged(
                            sub, result,
                            System.currentTimeMillis(),
                        )
                    }
                    persist(
                        subscriptions.map {
                            if (it.id == sub.id) updated else it
                        },
                    )
                    message = "${updated.servers.size} servers" +
                        if (updated.skippedCount > 0) {
                            " · ${updated.skippedCount} unsupported"
                        } else {
                            ""
                        }
                    if (thenFastest) {
                        pingAll(updated, store, subscriptions) {
                            persist(it)
                        }
                        val fresh = store.load()
                            .firstOrNull { it.id == sub.id }
                        val fastest = fresh?.let {
                            XraySubscription.autoFastest(it.servers)
                        }
                        if (fastest != null) {
                            onConnect(fastest, sub.locked)
                        } else {
                            message = "No server answered ping."
                        }
                    }
                }
            }
        }
    }

    // Panel list changed under us (fresh fetch): re-sync, then
    // auto-refresh anything past its interval.
    LaunchedEffect(panelSubscriptions) {
        subscriptions = store.syncPanel(panelSubscriptions)
        subscriptions
            .filter { it.url.isNotBlank() && it.isDue(
                System.currentTimeMillis(),
            ) }
            .forEach { refresh(it) }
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
                Text(
                    "Subscriptions",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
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
            ) {
                Icon(
                    if (showAdd) NitrogenIcons.Close
                    else NitrogenIcons.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(if (showAdd) "Close" else "Add")
            }
        }

        if (showAdd) {
            AddSubscriptionForm(
                busy = busyId == ADD_BUSY_ID,
                onAdd = { name, url, userAgent, headers, interval ->
                    busyId = ADD_BUSY_ID
                    message = null
                    scope.launch {
                        val outcome = withContext(Dispatchers.IO) {
                            XraySubscription.fetch(
                                url, userAgent, headers,
                            )
                        }
                        busyId = null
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
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }

        subscriptions.forEach { sub ->
            SubscriptionCard(
                sub = sub,
                expanded = expandedId == sub.id,
                busy = busyId == sub.id,
                onToggleExpand = {
                    expandedId =
                        if (expandedId == sub.id) null else sub.id
                },
                onRefresh = { refresh(sub) },
                onPingAll = {
                    scope.launch {
                        pingAll(sub, store, subscriptions) {
                            persist(it)
                        }
                    }
                },
                onAutoFastest = {
                    val fastest =
                        XraySubscription.autoFastest(sub.servers)
                    if (fastest != null) {
                        onConnect(fastest, sub.locked)
                    } else {
                        // Nothing measured: ping, then connect
                        // the real fastest — never guess.
                        scope.launch {
                            pingAll(sub, store, subscriptions) {
                                persist(it)
                            }
                            val fresh = store.load()
                                .firstOrNull { it.id == sub.id }
                            val best = fresh?.let {
                                XraySubscription
                                    .autoFastest(it.servers)
                            }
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

/** Parallel real TCP pings (16 in flight), persisted at end. */
private suspend fun pingAll(
    sub: Subscription,
    store: XraySubscriptionStore,
    current: List<Subscription>,
    persist: (List<Subscription>) -> Unit,
) {
    if (sub.servers.isEmpty()) return
    val results = withContext(Dispatchers.IO) {
        sub.servers.chunked(16).flatMap { chunk ->
            chunk.map { server ->
                async {
                    server.id to XraySubscription.pingMs(server)
                }
            }.awaitAll()
        }.toMap()
    }
    val latest = store.load().ifEmpty { current }
    persist(
        latest.map { entry ->
            if (entry.id != sub.id) {
                entry
            } else {
                entry.copy(
                    servers = entry.servers.map { server ->
                        server.copy(
                            pingMs = results[server.id]
                                ?: server.pingMs,
                        )
                    },
                )
            }
        },
    )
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
                    { Text(it) }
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
                ) {
                    Icon(
                        NitrogenIcons.Copy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Paste")
                }
                OutlinedButton(
                    onClick = { showAdvanced = !showAdvanced },
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                ) {
                    Icon(
                        NitrogenIcons.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Options")
                }
            }
            if (showAdvanced) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name (optional)") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = userAgent,
                    onValueChange = { userAgent = it },
                    label = { Text("User-Agent (optional)") },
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
                        Text(
                            headerError
                                ?: "One \"Name: value\" per line",
                        )
                    },
                )
                Text(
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
                    Text("Fetching…")
                } else {
                    Text("Add subscription")
                }
            }
        }
    }
}

/** Equal-geometry interval selector: same height, equal weight. */
@Composable
private fun IntervalChips(
    selected: RefreshInterval,
    onSelect: (RefreshInterval) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        RefreshInterval.entries.forEach { entry ->
            FilterChip(
                selected = entry == selected,
                onClick = { onSelect(entry) },
                label = {
                    Text(
                        entry.label,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
                modifier = Modifier.weight(1f).height(40.dp),
                shape = RoundedCornerShape(20.dp),
            )
        }
    }
}

@Composable
private fun SubscriptionCard(
    sub: Subscription,
    expanded: Boolean,
    busy: Boolean,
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
                    Text(
                        sub.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        buildString {
                            append("${sub.servers.size} servers")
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
                Row(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onRefresh,
                        enabled = !busy,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(24.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                NitrogenIcons.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text("Refresh")
                    }
                    OutlinedButton(
                        onClick = onPingAll,
                        enabled = sub.servers.isNotEmpty(),
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(24.dp),
                    ) {
                        Icon(
                            NitrogenIcons.Speed,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Ping")
                    }
                    Button(
                        onClick = onAutoFastest,
                        enabled = sub.servers.isNotEmpty(),
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(24.dp),
                    ) {
                        Icon(
                            NitrogenIcons.Bolt,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Fastest")
                    }
                }
                if (!sub.locked) {
                    Column(
                        Modifier.padding(horizontal = 16.dp),
                        verticalArrangement =
                            Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Auto-refresh",
                            style = MaterialTheme.typography
                                .labelLarge,
                        )
                        IntervalChips(sub.interval, onInterval)
                    }
                }
                Spacer(Modifier.height(8.dp))
                XraySubscription.sorted(sub.servers)
                    .forEach { server ->
                        ServerRow(
                            server = server,
                            locked = sub.locked,
                            panelIcon = sub.icon,
                            onFavourite = { onFavourite(server) },
                            onClick = { onConnect(server) },
                        )
                    }
                if (sub.servers.isEmpty()) {
                    Text(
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
                        Text(
                            "Remove subscription",
                            color = colors.error,
                        )
                    }
                }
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
        Text(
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
    locked: Boolean,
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
            Text(
                identity.displayName,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                serverSubtitle(server, locked, identity.placeLabel),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Fixed ping column: values never shift the star.
        Text(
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
