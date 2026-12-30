package com.trigco.nitrogen.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.data.DefaultServer
import com.trigco.nitrogen.data.DefaultServerList
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.model.OvpnMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Default server browser (v0.8.50): 170 servers, 103 countries,
 * one tap to connect. Premium vector flags, search, ping,
 * favorites/recent, auto-fastest, mode selector with TCP gate.
 * Configs live in memory only; created profile is locked and
 * export-blocked. Manual .ovpn import remains beside it.
 */
@Composable
fun DefaultServersScreen(
    onBack: () -> Unit,
    onConnect: (DefaultServerList, DefaultServer, OvpnMode) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(DefaultServers.loadCache(context)) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(OvpnMode.DIRECT) }
    var notice by remember { mutableStateOf<String?>(null) }
    val pings = remember { mutableStateMapOf<String, Int>() }
    var pinging by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<String?>(null) }
    val prefs = remember {
        context.getSharedPreferences(
            "default-servers", Context.MODE_PRIVATE,
        )
    }
    var favorites by remember {
        mutableStateOf(
            prefs.getStringSet("favorites", emptySet())!!.toSet(),
        )
    }
    var recents by remember {
        mutableStateOf(
            prefs.getString("recents", "")!!
                .split(",").filter { it.isNotBlank() },
        )
    }

    fun load() {
        error = null
        scope.launch {
            try {
                list = withContext(Dispatchers.IO) {
                    DefaultServers.fetch(context)
                }
            } catch (e: Exception) {
                if (list == null) {
                    error = e.message ?: "Server list failed to load."
                }
            }
        }
    }
    LaunchedEffect(Unit) { load() }

    fun toggleFavorite(server: DefaultServer) {
        favorites = if (server.id in favorites) {
            favorites - server.id
        } else {
            favorites + server.id
        }
        prefs.edit().putStringSet("favorites", favorites).apply()
    }

    fun connect(server: DefaultServer) {
        val current = list ?: return
        if (mode != OvpnMode.DIRECT && !server.isTcp) {
            notice = "${ovpnModeLabel(mode)} needs a TCP server — " +
                "${server.displayName} is UDP. Pick a TCP server " +
                "or Direct mode."
            return
        }
        recents = (listOf(server.id) + recents).distinct().take(8)
        prefs.edit()
            .putString("recents", recents.joinToString(","))
            .apply()
        onConnect(current, server, mode)
    }

    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(NitrogenIcons.Close, contentDescription = "Back")
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "Servers",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        list?.let {
                            "${it.servers.size} servers · " +
                                "${it.servers.map { s -> s.country }.distinct().size} countries"
                        } ?: "Loading server list…",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = {
                        val servers = list?.servers
                            ?: return@IconButton
                        pinging = true
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                servers.chunked(24).forEach { chunk ->
                                    chunk.map { server ->
                                        async {
                                            server.id to
                                                DefaultServers
                                                    .pingMs(server)
                                        }
                                    }.awaitAll().forEach {
                                        pings[it.first] = it.second
                                    }
                                }
                            }
                            pinging = false
                        }
                    },
                ) {
                    if (pinging) {
                        CircularProgressIndicator(
                            Modifier.size(20.dp), strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(
                            NitrogenIcons.Speed,
                            contentDescription = "Ping all",
                        )
                    }
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search country or city") },
                leadingIcon = {
                    Icon(NitrogenIcons.Search, contentDescription = null)
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OvpnMode.entries.chunked(2).forEach { rowModes ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        rowModes.forEach { entry ->
                            FilterChip(
                                selected = mode == entry,
                                onClick = { mode = entry },
                                label = {
                                    Text(
                                        ovpnModeLabel(entry),
                                        maxLines = 1,
                                    )
                                },
                                modifier = Modifier.weight(1f).height(44.dp),
                            )
                        }
                    }
                }
            }
            if (notice != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        notice!!,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            val current = list
            when {
                error != null -> Column(
                    Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Spacer(Modifier.height(24.dp))
                    Text(error!!, color = colors.error)
                    FilterChip(
                        selected = false,
                        onClick = { load() },
                        label = { Text("Retry") },
                    )
                }
                current == null -> Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    repeat(7) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = colors.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth().height(68.dp),
                        ) {
                            Row(
                                Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = colors.surfaceContainerHighest,
                                    modifier = Modifier.size(44.dp),
                                ) {}
                                Spacer(Modifier.width(12.dp))
                                Column(
                                    verticalArrangement =
                                        Arrangement.spacedBy(8.dp),
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = colors.surfaceContainerHighest,
                                        modifier = Modifier.width(140.dp)
                                            .height(14.dp),
                                    ) {}
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = colors.surfaceContainerHighest,
                                        modifier = Modifier.width(80.dp)
                                            .height(11.dp),
                                    ) {}
                                }
                            }
                        }
                    }
                }
                else -> {
                    val filtered = current.servers.filter {
                        query.isBlank() ||
                            it.country.contains(query, true) ||
                            it.city.contains(query, true)
                    }
                    val byId = current.servers.associateBy { it.id }
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        val fastest = pings.entries
                            .filter { it.value > 0 }
                            .minByOrNull { it.value }
                            ?.let { byId[it.key] }
                        if (fastest != null && query.isBlank()) {
                            item {
                                ServerRow(
                                    fastest, pings[fastest.id],
                                    fastest.id in favorites, "Fastest",
                                    onFavorite = {
                                        toggleFavorite(fastest)
                                    },
                                ) { connect(fastest) }
                            }
                        }
                        val favs = filtered.filter {
                            it.id in favorites
                        }
                        if (favs.isNotEmpty()) {
                            item { SectionLabel("Favorites") }
                            items(favs, key = { "f" + it.id }) {
                                ServerRow(
                                    it, pings[it.id], true, null,
                                    onFavorite = { toggleFavorite(it) },
                                ) { connect(it) }
                            }
                        }
                        val recentServers = recents
                            .mapNotNull { byId[it] }
                            .filter { it in filtered }
                        if (recentServers.isNotEmpty() &&
                            query.isBlank()
                        ) {
                            item { SectionLabel("Recent") }
                            items(recentServers, key = { "r" + it.id }) {
                                ServerRow(
                                    it, pings[it.id],
                                    it.id in favorites, null,
                                    onFavorite = { toggleFavorite(it) },
                                ) { connect(it) }
                            }
                        }
                        filtered.groupBy { it.country }
                            .toSortedMap()
                            .forEach { (country, servers) ->
                                item(key = "c$country") {
                                    val isOpen = expanded == country ||
                                        query.isNotBlank()
                                    Column(
                                        verticalArrangement =
                                            Arrangement.spacedBy(3.dp),
                                    ) {
                                        CountryHeader(
                                            country = country,
                                            count = servers.size,
                                            expanded = isOpen,
                                            single = servers.size == 1,
                                            onClick = {
                                                if (servers.size == 1) {
                                                    connect(servers[0])
                                                } else {
                                                    expanded =
                                                        if (expanded == country) {
                                                            null
                                                        } else {
                                                            country
                                                        }
                                                }
                                            },
                                        )
                                        AnimatedVisibility(
                                            visible = isOpen &&
                                                servers.size > 1,
                                            enter = expandVertically(),
                                            exit = shrinkVertically(),
                                        ) {
                                            Column(
                                                verticalArrangement =
                                                    Arrangement.spacedBy(3.dp),
                                            ) {
                                                servers.forEachIndexed { idx, server ->
                                                    ServerRow(
                                                        server,
                                                        pings[server.id],
                                                        server.id in favorites,
                                                        null,
                                                        grouped = true,
                                                        last = idx == servers.lastIndex,
                                                        onFavorite = {
                                                            toggleFavorite(server)
                                                        },
                                                    ) { connect(server) }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.ExtraBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun ServerRow(
    server: DefaultServer,
    ping: Int?,
    favorite: Boolean,
    badge: String?,
    grouped: Boolean = false,
    last: Boolean = true,
    onFavorite: () -> Unit,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = if (grouped) {
            RoundedCornerShape(
                topStart = 6.dp, topEnd = 6.dp,
                bottomStart = if (last) 20.dp else 6.dp,
                bottomEnd = if (last) 20.dp else 6.dp,
            )
        } else {
            RoundedCornerShape(20.dp)
        },
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PremiumFlag(country = server.country)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (grouped && server.city.isNotBlank()) {
                        server.city
                    } else {
                        server.displayName
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                        badge,
                        server.proto.uppercase(),
                        ping?.let {
                            if (it > 0) "$it ms" else "no reply"
                        },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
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
    count: Int,
    expanded: Boolean,
    single: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(
            topStart = 20.dp, topEnd = 20.dp,
            bottomStart = if (expanded && !single) 6.dp else 20.dp,
            bottomEnd = if (expanded && !single) 6.dp else 20.dp,
        ),
        color = colors.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PremiumFlag(country = country)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    country,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (single) "1 server" else "$count cities",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Text(
                if (single) "" else if (expanded) "⌄" else "›",
                style = MaterialTheme.typography.titleLarge,
                color = colors.primary,
                fontWeight = FontWeight.Bold,
            )
            if (single) {
                Icon(
                    NitrogenIcons.Power,
                    contentDescription = "Connect",
                    tint = colors.primary,
                )
            }
        }
    }
}
