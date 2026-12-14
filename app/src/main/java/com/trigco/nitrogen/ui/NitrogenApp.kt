package com.trigco.nitrogen.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trigco.nitrogen.BuildConfig
import com.trigco.nitrogen.core.TunnelState
import com.trigco.nitrogen.core.UpdateInfo
import com.trigco.nitrogen.core.Updater
import com.trigco.nitrogen.model.Carrier
import com.trigco.nitrogen.model.RecordTypes
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.service.NitrogenVpnService
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NitrogenApp(viewModel: MainViewModel = viewModel()) {
    var tab by remember { mutableIntStateOf(0) }
    val profile by viewModel.profile.collectAsState()
    val socksStatus by viewModel.status.collectAsState()
    val vpnStatus by NitrogenVpnService.status.collectAsState()
    val status = if (profile.mode == TunnelMode.VPN) vpnStatus else socksStatus
    val context = LocalContext.current

    fun startVpn() {
        val intent = Intent(context, NitrogenVpnService::class.java).apply {
            putExtra(NitrogenVpnService.EXTRA_DOMAIN, profile.domain)
            putExtra(NitrogenVpnService.EXTRA_PUBLIC_KEY, profile.publicKey)
            putExtra(NitrogenVpnService.EXTRA_RESOLVER, profile.resolver)
            putExtra(NitrogenVpnService.EXTRA_TRANSPORT, profile.transport.name.lowercase())
            putExtra(
                NitrogenVpnService.EXTRA_RECORD_TYPES,
                RecordTypes.orderedForConnect(profile.recordTypes).joinToString(",")
            )
        }
        ContextCompat.startForegroundService(context, intent)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) startVpn()
    }

    fun toggleConnection() {
        if (profile.mode == TunnelMode.VPN) {
            if (vpnStatus.state == TunnelState.CONNECTED ||
                vpnStatus.state == TunnelState.CONNECTING
            ) {
                context.startService(
                    Intent(context, NitrogenVpnService::class.java)
                        .setAction(NitrogenVpnService.ACTION_STOP)
                )
            } else {
                val prepareIntent = VpnService.prepare(context)
                if (prepareIntent != null) {
                    vpnPermissionLauncher.launch(prepareIntent)
                } else {
                    startVpn()
                }
            }
        } else {
            viewModel.toggleConnection()
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Nitrogen Tunnel") }) },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0, onClick = { tab = 0 },
                    icon = { Icon(Icons.Filled.Home, contentDescription = "Home") },
                    label = { Text("Home") },
                )
                NavigationBarItem(
                    selected = tab == 1, onClick = { tab = 1 },
                    icon = { Icon(Icons.Filled.List, contentDescription = "Records") },
                    label = { Text("Records") },
                )
                NavigationBarItem(
                    selected = tab == 2, onClick = { tab = 2 },
                    icon = { Icon(Icons.Filled.Dns, contentDescription = "Resolvers") },
                    label = { Text("Resolvers") },
                )
                NavigationBarItem(
                    selected = tab == 3, onClick = { tab = 3 },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") },
                )
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (tab) {
                0 -> HomeScreen(
                    profile = profile,
                    state = status.state,
                    activeType = status.activeRecordType,
                    message = status.message,
                    onToggle = ::toggleConnection,
                    onOpenRecords = { tab = 1 },
                    onOpenResolvers = { tab = 2 },
                    onToggleMode = {
                        viewModel.setMode(
                            if (profile.mode == TunnelMode.VPN) TunnelMode.SOCKS else TunnelMode.VPN
                        )
                    },
                )
                1 -> RecordsScreen(
                    selected = profile.recordTypes,
                    onToggle = viewModel::toggleRecordType,
                    onRecommended = viewModel::selectRecommended,
                    onAll = viewModel::selectAll,
                    onClear = viewModel::clearRecordTypes,
                )
                2 -> ResolversScreen(profile = profile, viewModel = viewModel)
                else -> SettingsScreen(profile = profile, viewModel = viewModel)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Home
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(
    profile: TunnelProfile,
    state: TunnelState,
    activeType: String?,
    message: String,
    onToggle: () -> Unit,
    onOpenRecords: () -> Unit,
    onOpenResolvers: () -> Unit,
    onToggleMode: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val (buttonColor, onButtonColor) = when (state) {
        TunnelState.CONNECTED -> colors.primary to colors.onPrimary
        TunnelState.CONNECTING -> colors.tertiaryContainer to colors.onTertiaryContainer
        TunnelState.ERROR -> colors.errorContainer to colors.onErrorContainer
        TunnelState.DISCONNECTED -> colors.surfaceVariant to colors.onSurfaceVariant
    }
    val headline = when (state) {
        TunnelState.CONNECTED -> "Connected"
        TunnelState.CONNECTING -> "Connecting…"
        TunnelState.ERROR -> "Connection error"
        TunnelState.DISCONNECTED -> "Disconnected"
    }
    val resolverSummary = remember(profile) {
        val active = profile.activeResolvers()
        if (active.size <= 1) {
            profile.resolver
        } else {
            "${profile.resolver} +${active.size - 1} more"
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(contentAlignment = Alignment.Center) {
                    if (state == TunnelState.CONNECTING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(184.dp),
                            strokeWidth = 6.dp,
                        )
                    }
                    Surface(
                        onClick = onToggle,
                        shape = CircleShape,
                        color = buttonColor,
                        contentColor = onButtonColor,
                        shadowElevation = 6.dp,
                        modifier = Modifier.size(164.dp),
                    ) {
                        Column(
                            Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                Icons.Filled.PowerSettingsNew,
                                contentDescription = headline,
                                modifier = Modifier.size(52.dp),
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                if (state == TunnelState.DISCONNECTED ||
                                    state == TunnelState.ERROR
                                ) {
                                    "Connect"
                                } else {
                                    "Disconnect"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    headline,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (activeType != null) {
                    Spacer(Modifier.height(4.dp))
                    AssistChip(
                        onClick = {},
                        label = { Text("Active record type: ${activeType.uppercase()}") },
                    )
                }
                if (message.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InfoCard(
                        icon = Icons.Filled.Language,
                        label = "Domain",
                        value = profile.domain,
                        modifier = Modifier.weight(1f),
                    )
                    InfoCard(
                        icon = Icons.Filled.Dns,
                        label = "Resolver(s)",
                        value = resolverSummary,
                        modifier = Modifier.weight(1f),
                        onClick = onOpenResolvers,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InfoCard(
                        icon = Icons.Filled.SwapHoriz,
                        label = "Transport",
                        value = profile.transport.name,
                        modifier = Modifier.weight(1f),
                    )
                    InfoCard(
                        icon = Icons.Filled.Shield,
                        label = "Mode (tap to switch)",
                        value = profile.mode.name,
                        modifier = Modifier.weight(1f),
                        onClick = onToggleMode,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InfoCard(
                        icon = Icons.Filled.Router,
                        label = "SOCKS endpoint",
                        value = "127.0.0.1:1080",
                        modifier = Modifier.weight(1f),
                    )
                    InfoCard(
                        icon = Icons.Filled.List,
                        label = "Record types",
                        value = "${profile.recordTypes.size} selected",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenRecords,
                    )
                }
            }
        }

        item {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Selected record types",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenRecords) { Text("Edit") }
                }
                if (profile.recordTypes.isEmpty()) {
                    Text(
                        "None selected — pick at least one in the Records tab.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error,
                    )
                } else {
                    val ordered = RecordTypes.all
                        .map { it.name }
                        .filter { it in profile.recordTypes }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(ordered) { name ->
                            SuggestionChip(onClick = onOpenRecords, label = { Text(name) })
                        }
                    }
                }
            }
        }

        item {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = colors.surfaceVariant,
                ),
            ) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Info,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                    )
                    Spacer(Modifier.size(12.dp))
                    Text(
                        "The engine tries the selected record types in order " +
                            "and fails over automatically when one is blocked. " +
                            "In SOCKS mode, point your apps at 127.0.0.1:1080.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InfoCard(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(14.dp)) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (onClick != null) {
        Card(onClick = onClick, modifier = modifier) { content() }
    } else {
        Card(modifier = modifier) { content() }
    }
}

// ---------------------------------------------------------------------------
// Records
// ---------------------------------------------------------------------------

private fun carrierShortLabel(carrier: Carrier): String = when (carrier) {
    Carrier.RAW -> "Raw"
    Carrier.NAME -> "Name"
    Carrier.TEXT -> "Text"
    Carrier.MULTI -> "Multi"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordsScreen(
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onRecommended: () -> Unit,
    onAll: () -> Unit,
    onClear: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        val q = query.trim()
        if (q.isEmpty()) {
            RecordTypes.all
        } else {
            RecordTypes.all.filter {
                it.name.contains(q, ignoreCase = true) ||
                    carrierShortLabel(it.carrier).contains(q, ignoreCase = true)
            }
        }
    }
    val colors = MaterialTheme.colorScheme

    Column(Modifier.fillMaxSize()) {
        // Fixed header: stays visible while the grid scrolls.
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                "Record types",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "36 types on one domain. Selected types are tried with " +
                    "automatic failover — recommended types go first, " +
                    "6 seconds each.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            // M3 pill search field.
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search record types") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear search")
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                shape = RoundedCornerShape(50),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainerHigh,
                    unfocusedContainerColor = colors.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AssistChip(
                    onClick = {},
                    label = {
                        Text("${selected.size} of ${RecordTypes.all.size} selected")
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = selected == RecordTypes.recommended,
                    onClick = onRecommended,
                    label = { Text("Recommended") },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Star,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                FilterChip(
                    selected = selected.size == RecordTypes.all.size,
                    onClick = onAll,
                    label = { Text("All 36") },
                )
                FilterChip(
                    selected = selected.isEmpty(),
                    onClick = onClear,
                    label = { Text("Clear") },
                )
            }
        }
        HorizontalDivider()

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (filtered.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "No record type matches “$query”.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            for (carrier in Carrier.entries) {
                val types = filtered.filter { it.carrier == carrier }
                if (types.isEmpty()) continue
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        carrier.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                    )
                }
                items(types, key = { it.name }) { type ->
                    val isSelected = type.name in selected
                    Surface(
                        onClick = { onToggle(type.name) },
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) {
                            colors.primaryContainer
                        } else {
                            colors.surfaceContainerHigh
                        },
                        contentColor = if (isSelected) {
                            colors.onPrimaryContainer
                        } else {
                            colors.onSurfaceVariant
                        },
                        border = if (isSelected) {
                            BorderStroke(1.5.dp, colors.primary)
                        } else {
                            BorderStroke(1.dp, colors.outlineVariant)
                        },
                        modifier = Modifier.height(80.dp),
                    ) {
                        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    type.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isSelected) {
                                    Surface(
                                        shape = CircleShape,
                                        color = colors.primary,
                                        contentColor = colors.onPrimary,
                                        modifier = Modifier.size(18.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = "Selected",
                                            modifier = Modifier
                                                .padding(2.dp)
                                                .size(14.dp),
                                        )
                                    }
                                } else if (type.recommended) {
                                    Icon(
                                        Icons.Filled.Star,
                                        contentDescription = "Recommended",
                                        tint = colors.tertiary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                carrierShortLabel(type.carrier) +
                                    if (type.recommended) " · recommended" else "",
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}


// ---------------------------------------------------------------------------
// Resolvers
// ---------------------------------------------------------------------------

@Composable
private fun ResolversScreen(profile: TunnelProfile, viewModel: MainViewModel) {
    var newName by remember { mutableStateOf("") }
    var newAddress by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(
                "Resolvers",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Select multiple resolvers for rotation and failover. " +
                    "The primary resolver is tried first.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${profile.selectedResolvers.size} of ${profile.resolvers.size} selected",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = viewModel::selectAllResolvers) { Text("Select all") }
                TextButton(onClick = viewModel::clearResolvers) { Text("Clear") }
            }
        }

        items(profile.resolvers, key = { it.address }) { entry ->
            val isSelected = entry.address in profile.selectedResolvers
            val isPrimary = entry.address == profile.resolver
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (isPrimary) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.toggleResolver(entry.address) }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { viewModel.toggleResolver(entry.address) },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(entry.name, fontWeight = FontWeight.SemiBold)
                        Text(
                            entry.address + if (entry.custom) " · custom" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (isPrimary) {
                        AssistChip(onClick = {}, label = { Text("Primary") })
                    } else {
                        TextButton(onClick = { viewModel.setPrimaryResolver(entry.address) }) {
                            Text("Set primary")
                        }
                    }
                    if (entry.custom) {
                        IconButton(onClick = { viewModel.removeResolver(entry.address) }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Delete ${entry.name}",
                            )
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "Add custom resolver",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it; addError = null },
                        label = { Text("Name (optional)") },
                        placeholder = { Text("e.g. My ISP DNS") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newAddress,
                        onValueChange = { newAddress = it; addError = null },
                        label = { Text("IP address or hostname") },
                        placeholder = { Text("e.g. 203.0.113.53 or dns.example.com") },
                        singleLine = true,
                        isError = addError != null,
                        supportingText = addError?.let { error -> { Text(error) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (viewModel.addResolver(newName, newAddress)) {
                                newName = ""
                                newAddress = ""
                                addError = null
                            } else {
                                addError =
                                    "Enter a valid IP/hostname that is not already listed."
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Add resolver")
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Settings
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(profile: TunnelProfile, viewModel: MainViewModel) {
    val context = LocalContext.current
    var showUpdateSheet by remember { mutableStateOf(false) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text(
                "Settings",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Changes save automatically and survive restarts.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item { SectionHeader(Icons.Filled.Language, "Profile") }
        item {
            SettingsCard {
                OutlinedTextField(
                    value = profile.domain,
                    onValueChange = viewModel::setDomain,
                    label = { Text("Tunnel domain") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = profile.publicKey,
                    onValueChange = viewModel::setPublicKey,
                    label = { Text("Server public key (hex)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Column {
                    OutlinedTextField(
                        value = profile.resolver,
                        onValueChange = viewModel::setResolver,
                        label = { Text("Primary resolver") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${profile.selectedResolvers.size} resolver(s) selected for " +
                            "rotation — manage them in the Resolvers tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item { SectionHeader(Icons.Filled.SwapHoriz, "Transport") }
        item {
            SettingsCard {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Transport.entries.forEachIndexed { index, transport ->
                        SegmentedButton(
                            selected = profile.transport == transport,
                            onClick = { viewModel.setTransport(transport) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index,
                                Transport.entries.size,
                            ),
                        ) { Text(transport.name) }
                    }
                }
                Text(
                    when (profile.transport) {
                        Transport.UDP -> "DNS over UDP — fastest, works on most networks."
                        Transport.TCP -> "DNS over TCP — use when UDP is blocked or " +
                            "answers are truncated."
                        Transport.DOH -> "DNS over HTTPS — encrypted, blends with web traffic."
                        Transport.DOT -> "DNS over TLS — encrypted on port 853."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item { SectionHeader(Icons.Filled.Shield, "Mode") }
        item {
            SettingsCard {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    TunnelMode.entries.forEachIndexed { index, mode ->
                        SegmentedButton(
                            selected = profile.mode == mode,
                            onClick = { viewModel.setMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index,
                                TunnelMode.entries.size,
                            ),
                        ) { Text(mode.name) }
                    }
                }
                Text(
                    if (profile.mode == TunnelMode.VPN) {
                        "VPN: all device traffic goes through the DNS tunnel."
                    } else {
                        "SOCKS: only apps pointed at 127.0.0.1:1080 use the tunnel."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(
                                android.content.Intent(
                                    android.provider.Settings
                                        .ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    android.net.Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        } catch (_: Exception) {
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.BatterySaver, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text("Allow background (stop auto-disconnect)")
                }
            }
        }

        item { SectionHeader(Icons.Filled.Tune, "App") }
        item {
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Nitrogen Tunnel",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Version ${BuildConfig.VERSION_NAME} " +
                                "(${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = { showUpdateSheet = true }) {
                        Icon(Icons.Filled.SystemUpdate, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Check for updates")
                    }
                }
                HorizontalDivider()
                Text(
                    "About: DNS tunnel client for the VayDNS fork " +
                        "(github.com/trigco/vaydns) with 36 record types on " +
                        "one domain. DNSSEC: nitrogen.bond is signed (DS at " +
                        "registrar, Cloudflare active); delegated tunnel " +
                        "subdomains stay unsigned by design, so all record " +
                        "types keep working through validating resolvers.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showUpdateSheet) {
        UpdateSheet(onDismiss = { showUpdateSheet = false })
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.size(8.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content()
        }
    }
}

// ---------------------------------------------------------------------------
// In-app updater sheet
// ---------------------------------------------------------------------------

private sealed interface UpdateUiState {
    data object Checking : UpdateUiState
    data class Available(val info: UpdateInfo) : UpdateUiState
    data class UpToDate(val info: UpdateInfo) : UpdateUiState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<UpdateUiState>(UpdateUiState.Checking) }
    var retryKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(retryKey) {
        state = UpdateUiState.Checking
        state = try {
            val info = Updater.checkLatest()
            if (Updater.isNewer(info.version, BuildConfig.VERSION_NAME)) {
                UpdateUiState.Available(info)
            } else {
                UpdateUiState.UpToDate(info)
            }
        } catch (e: Exception) {
            UpdateUiState.Error(e.message ?: "Could not check for updates")
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.size(12.dp))
                Text(
                    "App update",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(
                "Installed version ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            when (val current = state) {
                is UpdateUiState.Checking -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.size(12.dp))
                        Text("Checking GitHub releases…")
                    }
                }
                is UpdateUiState.UpToDate -> {
                    Text(
                        "You're up to date. Latest release is " +
                            "${current.info.tagName}.",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                        Text("Done")
                    }
                }
                is UpdateUiState.Error -> {
                    Text(
                        "Update check failed: ${current.message}",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f),
                        ) { Text("Close") }
                        Button(
                            onClick = { retryKey += 1 },
                            modifier = Modifier.weight(1f),
                        ) { Text("Retry") }
                    }
                }
                is UpdateUiState.Available -> {
                    UpdateDetails(current.info)
                    val asset = current.info.asset
                    if (asset == null) {
                        Text(
                            "This release has no APK asset to install.",
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else if (!Updater.canInstall(context)) {
                        Text(
                            "Allow Nitrogen Tunnel to install apps, then " +
                                "come back and tap Download & Install.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(
                            onClick = { Updater.openInstallPermissionSettings(context) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Allow installs") }
                    }
                    Button(
                        onClick = {
                            if (asset == null) return@Button
                            scope.launch {
                                state = UpdateUiState.Downloading(current.info, 0f)
                                try {
                                    val apk = Updater.download(context, asset) { progress ->
                                        state = UpdateUiState.Downloading(
                                            current.info,
                                            progress,
                                        )
                                    }
                                    Updater.install(context, apk)
                                    onDismiss()
                                } catch (e: Exception) {
                                    state = UpdateUiState.Error(
                                        e.message ?: "Download failed",
                                    )
                                }
                            }
                        },
                        enabled = asset != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Download & Install")
                    }
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                        Text("Later")
                    }
                }
                is UpdateUiState.Downloading -> {
                    UpdateDetails(current.info)
                    if (current.progress >= 0f) {
                        LinearProgressIndicator(
                            progress = { current.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "Downloading… ${(current.progress * 100).toInt()}%",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            "Downloading…",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateDetails(info: UpdateInfo) {
    Text(
        info.releaseName.ifBlank { info.tagName },
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
    )
    Text(
        buildString {
            append("New version ${info.version}")
            info.asset?.let { asset ->
                append(" · ")
                append(asset.name)
                if (asset.sizeBytes > 0) {
                    append(" · ")
                    append("%.1f MB".format(asset.sizeBytes / 1024.0 / 1024.0))
                }
            }
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (info.notes.isNotBlank()) {
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        ) {
            Text(
                info.notes.trim(),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}
