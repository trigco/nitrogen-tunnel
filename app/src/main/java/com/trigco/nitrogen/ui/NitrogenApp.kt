package com.trigco.nitrogen.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trigco.nitrogen.BuildConfig
import com.trigco.nitrogen.R
import com.trigco.nitrogen.core.AppLog
import com.trigco.nitrogen.core.EngineDiagnostics
import com.trigco.nitrogen.core.SessionDiag
import com.trigco.nitrogen.core.SessionInfo
import com.trigco.nitrogen.core.SessionStatus
import com.trigco.nitrogen.core.TunnelState
import com.trigco.nitrogen.core.UpdateInfo
import com.trigco.nitrogen.core.Updater
import com.trigco.nitrogen.model.Carrier
import com.trigco.nitrogen.model.MTU_AUTO
import com.trigco.nitrogen.model.MTU_OPTIONS
import com.trigco.nitrogen.model.DnsRecordType
import com.trigco.nitrogen.model.RecordTypes
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.data.ProfileNit
import com.trigco.nitrogen.service.NitrogenVpnService
import com.trigco.nitrogen.ui.theme.NitrogenBrand
import com.trigco.nitrogen.ui.theme.NitrogenPillShape
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val HeroGradient = Brush.linearGradient(
    colors = listOf(
        NitrogenBrand.DeepTeal,
        NitrogenBrand.Teal,
        NitrogenBrand.Emerald,
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NitrogenApp(viewModel: MainViewModel = viewModel()) {
    var tab by remember { mutableIntStateOf(0) }
    val profile by viewModel.profile.collectAsState()
    val socksStatus by viewModel.status.collectAsState()
    val vpnStatus by NitrogenVpnService.status.collectAsState()
    // Status shown is exactly what the Go core reported — the UI never
    // invents a "connected" state of its own.
    val status = if (profile.mode == TunnelMode.VPN) vpnStatus else socksStatus
    val context = LocalContext.current

    // Update pill: check once on launch (silently). Previously there
    // was no auto-check and no pill at all — the only entry point was
    // a Settings button, so owners never saw that an update existed.
    var availableUpdate by remember { mutableStateOf<UpdateInfo?>(null) }
    var showUpdateSheet by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            val info = Updater.checkLatest()
            if (info != null &&
                Updater.isNewer(info, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
            ) {
                availableUpdate = info
                AppLog.add("update", "Update available: v${info.version}")
            } else {
                AppLog.add(
                    "update",
                    "Up to date (installed ${BuildConfig.VERSION_NAME}" +
                        (info?.let { ", latest ${it.version}" } ?: ", none published") +
                        ")",
                )
            }
        } catch (e: Exception) {
            AppLog.add("update", "Auto update check failed: ${e.message}")
        }
    }

    // Feed engine status into the in-app log. Locked profiles log
    // state only — the raw engine message names resolver/record.
    var lastLoggedStatus by remember { mutableStateOf("") }
    LaunchedEffect(status.state, status.message, profile.locked) {
        val key = "${status.state}|${status.message}|${profile.locked}"
        if (key == lastLoggedStatus) return@LaunchedEffect
        lastLoggedStatus = key
        if (profile.locked) {
            AppLog.add("tunnel", "State: ${status.state} (locked profile)")
        } else if (status.message.isNotBlank()) {
            AppLog.add("tunnel", "${status.state}: ${status.message}")
        } else {
            AppLog.add("tunnel", "State: ${status.state}")
        }
    }

    fun startVpn() {
        val intent = Intent(context, NitrogenVpnService::class.java).apply {
            putExtra(NitrogenVpnService.EXTRA_DOMAIN, profile.domain)
            putExtra(NitrogenVpnService.EXTRA_PUBLIC_KEY, profile.publicKey)
            putExtra(NitrogenVpnService.EXTRA_RESOLVER, profile.resolver)
            // All selected resolvers, primary first, for failover.
            putExtra(
                NitrogenVpnService.EXTRA_RESOLVERS,
                profile.activeResolvers().joinToString(",") { it.address },
            )
            putExtra(NitrogenVpnService.EXTRA_TRANSPORT, profile.transport.name.lowercase())
            putExtra(NitrogenVpnService.EXTRA_MTU, profile.mtu)
            putExtra(NitrogenVpnService.EXTRA_LOCKED, profile.locked)
            putExtra(
                NitrogenVpnService.EXTRA_RECORD_TYPES,
                RecordTypes.orderedForConnect(
                    profile.recordTypes,
                    profile.favoriteRecordTypes,
                ).joinToString(",")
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

    // First VPN connect: if the app is not exempt from battery
    // optimization, ask once — aggressive OEM battery savers were
    // killing the VPN after ~1 minute.
    fun maybeRequestBatteryExemption() {
        try {
            val prefs = context.getSharedPreferences(
                "nitrogen_ui", android.content.Context.MODE_PRIVATE,
            )
            if (prefs.getBoolean("battery_prompt_shown", false)) return
            val power = context.getSystemService(
                android.content.Context.POWER_SERVICE,
            ) as android.os.PowerManager
            if (power.isIgnoringBatteryOptimizations(context.packageName)) {
                return
            }
            prefs.edit().putBoolean("battery_prompt_shown", true).apply()
            context.startActivity(
                Intent(
                    android.provider.Settings
                        .ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:${context.packageName}"),
                ),
            )
        } catch (_: Exception) {
        }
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
                maybeRequestBatteryExemption()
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

    fun disconnectIfConnected() {
        if (status.state == TunnelState.CONNECTED ||
            status.state == TunnelState.CONNECTING
        ) {
            toggleConnection()
        }
    }

    val colors = MaterialTheme.colorScheme
    // Premium in-app launch surface after the system splash; dismisses
    // itself via callback (~1.5s) and never blocks the tunnel state.
    var showLaunch by remember { mutableStateOf(true) }
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = colors.background,
        bottomBar = {
            SheetNavBar(
                tab = tab,
                onSelect = { tab = it },
                updateAvailable = availableUpdate != null,
            )
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            colors.primaryContainer.copy(alpha = 0.35f),
                            colors.background,
                        ),
                        endY = 900f,
                    ),
                )
                .padding(padding),
        ) {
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
                    availableUpdate = availableUpdate,
                    onOpenUpdate = { showUpdateSheet = true },
                )
                1 -> RecordsScreen(
                    locked = profile.locked,
                    selected = profile.recordTypes,
                    favorites = profile.favoriteRecordTypes,
                    onToggle = viewModel::toggleRecordType,
                    onToggleFavorite = viewModel::toggleFavoriteRecordType,
                    onRecommended = viewModel::selectRecommended,
                    onAll = viewModel::selectAll,
                    onClear = viewModel::clearRecordTypes,
                )
                2 -> ResolversScreen(profile = profile, viewModel = viewModel)
                3 -> SettingsScreen(
                    profile = profile,
                    viewModel = viewModel,
                    availableUpdate = availableUpdate,
                    onOpenUpdate = { showUpdateSheet = true },
                    onDisconnect = ::disconnectIfConnected,
                )
                else -> LogsScreen(locked = profile.locked)
            }
        }
    }

    if (showUpdateSheet) {
        UpdateSheet(
            initialInfo = availableUpdate,
            onDismiss = { showUpdateSheet = false },
        )
    }
    if (showLaunch) {
        NitrogenLaunchScreen(
            modifier = Modifier.fillMaxSize(),
            onAnimationFinished = { showLaunch = false },
        )
    }
    }
}

/**
 * Bottom navigation as a sheet attached to the screen bottom edge:
 * full width, no margins, top corners rounded (24dp, M3 large),
 * surfaceContainer color with the M3 pill indicator.
 */
@Composable
private fun SheetNavBar(
    tab: Int,
    onSelect: (Int) -> Unit,
    updateAvailable: Boolean = false,
) {
    val items = listOf(
        Icons.Filled.Home to "Home",
        Icons.Filled.List to "Records",
        Icons.Filled.Dns to "Resolvers",
        Icons.Filled.Settings to "Settings",
        Icons.Filled.Article to "Logs",
    )
    Surface(
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        NavigationBar(
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
        ) {
            items.forEachIndexed { index, (icon, label) ->
                NavigationBarItem(
                    selected = tab == index,
                    onClick = { onSelect(index) },
                    icon = {
                        Box {
                            Icon(icon, contentDescription = label)
                            if (label == "Settings" && updateAvailable) {
                                Box(
                                    Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 4.dp, y = (-2).dp)
                                        .size(9.dp)
                                        .background(
                                            MaterialTheme.colorScheme.error,
                                            CircleShape,
                                        ),
                                )
                            }
                        }
                    },
                    label = { Text(label, maxLines = 1) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor =
                            MaterialTheme.colorScheme.onSecondaryContainer,
                        selectedTextColor = MaterialTheme.colorScheme.onSurface,
                        indicatorColor =
                            MaterialTheme.colorScheme.secondaryContainer,
                        unselectedIconColor =
                            MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor =
                            MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Shared pieces
// ---------------------------------------------------------------------------

/** Placeholder shown wherever a locked profile's details would be. */
@Composable
private fun LockedNotice(text: String) {
    val colors = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = colors.surfaceContainerLow,
        ),
    ) {
        Row(
            Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(colors.primaryContainer, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ScreenHeader(title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        NitrogenLogoPremium(46.dp)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        action?.invoke()
    }
}

@Composable
private fun StatusPill(state: TunnelState) {
    val (dotColor, label) = when (state) {
        TunnelState.CONNECTED -> NitrogenBrand.Mint to "Connected"
        TunnelState.CONNECTING -> Color(0xFFFFC24B) to "Connecting"
        TunnelState.ERROR -> Color(0xFFFF8A80) to "Error"
        TunnelState.DISCONNECTED -> Color.White.copy(alpha = 0.6f) to "Disconnected"
    }
    Surface(
        shape = NitrogenPillShape,
        color = Color.White.copy(alpha = 0.16f),
        contentColor = Color.White,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(dotColor, CircleShape),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Home
// ---------------------------------------------------------------------------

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
    availableUpdate: UpdateInfo? = null,
    onOpenUpdate: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val locked = profile.locked
    // Tidy per-session rows parsed from the engine status string;
    // the raw string itself now lives only in Logs.
    val sessions = remember(message, locked) {
        if (locked) emptyList() else SessionStatus.parse(message)
    }
    // Structured per-pipe diagnostics from the engine (preferred
    // over parsing the status string). Polled while active; never
    // fetched for a locked profile — it names resolvers/records.
    var diagSessions by remember { mutableStateOf<List<SessionDiag>>(emptyList()) }
    LaunchedEffect(state, locked) {
        if (locked ||
            (state != TunnelState.CONNECTED && state != TunnelState.CONNECTING)
        ) {
            diagSessions = emptyList()
            return@LaunchedEffect
        }
        while (true) {
            diagSessions = withContext(Dispatchers.IO) {
                EngineDiagnostics.sessions()
            }
            delay(2_000)
        }
    }
    var connectedSinceMs by remember { mutableStateOf<Long?>(null) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state) {
        if (state == TunnelState.CONNECTED ||
            state == TunnelState.CONNECTING
        ) {
            if (connectedSinceMs == null) {
                connectedSinceMs = System.currentTimeMillis()
            }
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1_000)
            }
        } else {
            connectedSinceMs = null
        }
    }
    val elapsedSeconds = connectedSinceMs?.let {
        ((nowMs - it) / 1_000).coerceAtLeast(0)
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
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            // ---- Gradient hero -------------------------------------
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(32.dp))
                    .background(HeroGradient)
                    .border(
                        1.dp,
                        Color.White.copy(alpha = 0.14f),
                        RoundedCornerShape(32.dp),
                    ),
            ) {
                // Decorative glow circles.
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 60.dp, y = (-70).dp)
                        .size(210.dp)
                        .background(Color.White.copy(alpha = 0.09f), CircleShape),
                )
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .offset(x = (-70).dp, y = 80.dp)
                        .size(190.dp)
                        .background(NitrogenBrand.Glow.copy(alpha = 0.14f), CircleShape),
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .background(
                                    Color.White.copy(alpha = 0.14f),
                                    RoundedCornerShape(16.dp),
                                )
                                .border(
                                    1.dp,
                                    Color.White.copy(alpha = 0.18f),
                                    RoundedCornerShape(16.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            NitrogenLogoMark(34.dp)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Nitrogen Tunnel",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                            )
                            Text(
                                if (locked) {
                                    "Locked profile · details hidden"
                                } else {
                                    "DNS tunnel · 36 record types"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.75f),
                            )
                        }
                        StatusPill(state)
                    }

                    if (availableUpdate != null) {
                        Spacer(Modifier.height(16.dp))
                        Surface(
                            onClick = onOpenUpdate,
                            shape = NitrogenPillShape,
                            color = NitrogenBrand.Mint,
                            contentColor = Color(0xFF00382E),
                        ) {
                            Row(
                                Modifier.padding(
                                    horizontal = 16.dp,
                                    vertical = 9.dp,
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Filled.SystemUpdate,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Update v${availableUpdate.version} available · tap to install",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(30.dp))
                    ConnectButton(state = state, onToggle = onToggle)
                    Spacer(Modifier.height(22.dp))
                    Text(
                        headline,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when {
                            locked && state == TunnelState.CONNECTED ->
                                "Connected with locked profile"
                            locked && state == TunnelState.CONNECTING ->
                                "Connecting locked profile…"
                            locked && state == TunnelState.ERROR ->
                                "Connection failed. See Logs."
                            diagSessions.isNotEmpty() ->
                                "${diagSessions.size} session(s) · " +
                                    "↓ ${EngineDiagnostics.formatRate(diagSessions.sumOf { it.throughputBps })}"
                            sessions.isNotEmpty() ->
                                "${sessions.size} session(s) active"
                            state == TunnelState.ERROR && message.isNotEmpty() ->
                                message
                            state == TunnelState.CONNECTING &&
                                message.isNotEmpty() -> message
                            state == TunnelState.DISCONNECTED ->
                                "Tap connect to start the DNS tunnel"
                            else -> ""
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state == TunnelState.ERROR) {
                            Color(0xFFFFC9C2)
                        } else {
                            Color.White.copy(alpha = 0.85f)
                        },
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                    )
                    if (diagSessions.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            diagSessions.forEach { session ->
                                if (session.pipes.isEmpty()) {
                                    DiagSessionRow(session, null)
                                } else {
                                    session.pipes.forEach { pipe ->
                                        DiagSessionRow(session, pipe)
                                    }
                                }
                            }
                        }
                    } else if (sessions.isNotEmpty()) {
                        Spacer(Modifier.height(16.dp))
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            sessions.forEach { session ->
                                SessionRow(session)
                            }
                        }
                    }
                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (elapsedSeconds != null) {
                            HeroStat(
                                "Time",
                                formatElapsed(elapsedSeconds),
                                Modifier.weight(1f),
                            )
                            HeroStat(
                                "Download",
                                if (diagSessions.isEmpty()) {
                                    "—"
                                } else {
                                    "↓ " + EngineDiagnostics.formatRate(
                                        diagSessions.sumOf { it.throughputBps },
                                    )
                                },
                                Modifier.weight(1f),
                            )
                            HeroStat(
                                "Uploaded",
                                if (diagSessions.isEmpty()) {
                                    "—"
                                } else {
                                    "↑ " + formatBytes(
                                        diagSessions.sumOf { it.bytesUp },
                                    )
                                },
                                Modifier.weight(1f),
                            )
                        } else {
                            HeroStat(
                                "Mode",
                                if (locked) "Hidden" else profile.mode.name,
                                Modifier.weight(1f),
                            )
                            HeroStat(
                                "Transport",
                                if (locked) {
                                    "Hidden"
                                } else {
                                    profile.transport.name
                                },
                                Modifier.weight(1f),
                            )
                            HeroStat(
                                "Record",
                                when {
                                    locked -> "Hidden"
                                    activeType != null ->
                                        activeType.uppercase()
                                    else ->
                                        "${profile.recordTypes.size} selected"
                                },
                                Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        item { SectionTitle("Connection") }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InfoCard(
                        icon = if (locked) Icons.Filled.Lock else Icons.Filled.Language,
                        label = "Domain",
                        value = if (locked) "Hidden" else profile.domain,
                        modifier = Modifier.weight(1f),
                    )
                    InfoCard(
                        icon = if (locked) Icons.Filled.Lock else Icons.Filled.Dns,
                        label = "Resolver(s)",
                        value = if (locked) "Hidden" else resolverSummary,
                        modifier = Modifier.weight(1f),
                        onClick = if (locked) null else onOpenResolvers,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    InfoCard(
                        icon = if (locked) Icons.Filled.Lock else Icons.Filled.SwapHoriz,
                        label = "Transport",
                        value = if (locked) "Hidden" else profile.transport.name,
                        modifier = Modifier.weight(1f),
                    )
                    InfoCard(
                        icon = if (locked) Icons.Filled.Lock else Icons.Filled.Shield,
                        label = "Mode" + if (locked) "" else " · tap to switch",
                        value = if (locked) "Hidden" else profile.mode.name,
                        modifier = Modifier.weight(1f),
                        onClick = if (locked) null else onToggleMode,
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
                        icon = if (locked) Icons.Filled.Lock else Icons.Filled.List,
                        label = "Record types",
                        value = if (locked) {
                            "Hidden"
                        } else {
                            "${profile.recordTypes.size} selected"
                        },
                        modifier = Modifier.weight(1f),
                        onClick = if (locked) null else onOpenRecords,
                    )
                }
            }
        }

        item {
            if (locked) {
                LockedNotice(
                    "This is a locked profile. Domain, resolvers, record " +
                        "types and every other setting are hidden and " +
                        "cannot be changed. You can still connect. " +
                        "Manage it in Settings.",
                )
            }
        }

        if (!locked) item {
            Column(Modifier.fillMaxWidth()) {
                SectionTitle("Selected record types") {
                    TextButton(onClick = onOpenRecords) { Text("Edit") }
                }
                Spacer(Modifier.height(8.dp))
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
                            val isActive = name.equals(activeType, ignoreCase = true)
                            FilterChip(
                                selected = true,
                                onClick = onOpenRecords,
                                label = { Text(name) },
                                leadingIcon = if (isActive) {
                                    {
                                        Icon(
                                            Icons.Filled.Check,
                                            contentDescription = "Active",
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = colors.surfaceContainerLow,
                ),
            ) {
                Row(
                    Modifier.padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .background(colors.primaryContainer, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Info,
                            contentDescription = null,
                            tint = colors.onPrimaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(
                        "The engine tries the selected record types and " +
                            "resolvers in order and fails over automatically " +
                            "when one is blocked. In SOCKS mode, point your " +
                            "apps at 127.0.0.1:1080.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * One engine pipe as a tidy row from diagnostics JSON: health dot,
 * record, resolver pipe, MTU, latency, download rate, and the
 * unhealthy reason when the pipe is struggling.
 */
@Composable
private fun DiagSessionRow(
    session: SessionDiag,
    pipe: com.trigco.nitrogen.core.PipeDiag?,
) {
    val healthy = pipe?.healthy ?: true
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(
                    if (healthy) NitrogenBrand.Mint else Color(0xFFFFC24B),
                    CircleShape,
                ),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            session.record.ifEmpty { "DNS" },
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                pipe?.name ?: session.resolvers.joinToString(", "),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.9f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = buildString {
                if (session.mtu > 0) append("MTU ${session.mtu}")
                if (session.latencyMs > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("${session.latencyMs} ms")
                }
                if (!healthy && pipe != null && pipe.reason.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(pipe.reason)
                }
            }
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            "↓ " + EngineDiagnostics.formatRate(
                pipe?.downBps ?: session.throughputBps,
            ),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White.copy(alpha = 0.85f),
        )
    }
}

/**
 * One live session as a tidy row (record · resolver · MTU) instead
 * of the raw engine status string, which now lives only in Logs.
 * Speed/latency are not shown: the engine exposes no such data yet.
 */
@Composable
private fun SessionRow(session: SessionInfo) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.12f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .background(NitrogenBrand.Mint, CircleShape),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            session.recordType,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.ExtraBold,
            color = Color.White,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            session.resolver,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (session.mtu != null) {
            Text(
                "MTU ${session.mtu}",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = Color.White.copy(alpha = 0.75f),
            )
        }
    }
}

/**
 * Connect hero button: the flow-N mark on a deep-teal disc inside a
 * state ring — muted outline when disconnected, pulsing arc + halo
 * while connecting, steady mint glow ring when connected (no infinite
 * animation once connected: battery). Tap toggles the tunnel.
 */
@Composable
private fun ConnectButton(state: TunnelState, onToggle: () -> Unit) {
    val discColor by animateColorAsState(
        targetValue = when (state) {
            TunnelState.CONNECTED -> NitrogenBrand.DeepTeal
            TunnelState.CONNECTING -> NitrogenBrand.Teal.copy(alpha = 0.55f)
            TunnelState.ERROR -> Color(0xFF5C1A12)
            TunnelState.DISCONNECTED -> Color.White.copy(alpha = 0.12f)
        },
        animationSpec = tween(450),
        label = "connectDiscColor",
    )
    val markAlpha by animateFloatAsState(
        targetValue = when (state) {
            TunnelState.CONNECTED -> 1f
            TunnelState.CONNECTING -> 0.85f
            else -> 0.5f
        },
        animationSpec = tween(450),
        label = "connectMarkAlpha",
    )
    // Pulsing halo only while connecting.
    val transition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseScale",
    )
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.5f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseAlpha",
    )

    Box(
        Modifier.size(212.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Outer glow ring when connected.
        if (state == TunnelState.CONNECTED) {
            Box(
                Modifier
                    .size(204.dp)
                    .border(
                        1.5.dp,
                        NitrogenBrand.Mint.copy(alpha = 0.35f),
                        CircleShape,
                    ),
            )
        }
        if (state == TunnelState.CONNECTING) {
            Box(
                Modifier
                    .size(188.dp)
                    .scale(pulseScale)
                    .border(
                        2.dp,
                        NitrogenBrand.Mint.copy(alpha = pulseAlpha),
                        CircleShape,
                    ),
            )
        }
        // State ring track.
        Box(
            Modifier
                .size(188.dp)
                .border(
                    width = if (state == TunnelState.CONNECTED) 3.dp else 2.dp,
                    color = when (state) {
                        TunnelState.CONNECTED -> NitrogenBrand.Mint
                        TunnelState.ERROR -> Color(0xFFFF8A80)
                        else -> Color.White.copy(alpha = 0.28f)
                    },
                    shape = CircleShape,
                ),
        )
        if (state == TunnelState.CONNECTING) {
            CircularProgressIndicator(
                modifier = Modifier.size(188.dp),
                strokeWidth = 4.dp,
                color = NitrogenBrand.Mint,
                trackColor = Color.Transparent,
            )
        }
        Surface(
            onClick = onToggle,
            shape = CircleShape,
            color = discColor,
            contentColor = Color.White,
            shadowElevation = if (state == TunnelState.CONNECTED) 14.dp else 6.dp,
            border = BorderStroke(
                1.dp,
                Color.White.copy(alpha = 0.22f),
            ),
            modifier = Modifier.size(164.dp),
        ) {
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                NitrogenLogoMark(
                    size = 62.dp,
                    modifier = Modifier.graphicsLayer { alpha = markAlpha },
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.PowerSettingsNew,
                        contentDescription = null,
                        tint = if (state == TunnelState.CONNECTED) {
                            NitrogenBrand.Mint
                        } else {
                            Color.White.copy(alpha = 0.85f)
                        },
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (state == TunnelState.DISCONNECTED ||
                            state == TunnelState.ERROR
                        ) {
                            "Connect"
                        } else {
                            "Disconnect"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
        }
    }
}

/** "00:12:34" (or "12:34" under an hour). */
private fun formatElapsed(totalSeconds: Long): String {
    val h = totalSeconds / 3600
    val m = (totalSeconds % 3600) / 60
    val sec = totalSeconds % 60
    return if (h > 0) {
        "%d:%02d:%02d".format(h, m, sec)
    } else {
        "%02d:%02d".format(m, sec)
    }
}

/** Cumulative byte total, e.g. "3.2 MB". */
private fun formatBytes(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes B"
    bytes < 1_000_000 -> "${bytes / 1_000} KB"
    bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    else -> "%.2f GB".format(bytes / 1_000_000_000.0)
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.14f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Column {
            Text(
                label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.7f),
            )
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
    val colors = MaterialTheme.colorScheme
    val content: @Composable () -> Unit = {
        Column(Modifier.padding(16.dp)) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(colors.primaryContainer, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = colors.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
            )
            Text(
                value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    val cardColors = CardDefaults.cardColors(
        containerColor = colors.surfaceContainerLow,
    )
    val cardBorder = BorderStroke(
        1.dp,
        colors.outlineVariant.copy(alpha = 0.7f),
    )
    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = modifier,
            shape = RoundedCornerShape(24.dp),
            colors = cardColors,
            border = cardBorder,
        ) { content() }
    } else {
        Card(
            modifier = modifier,
            shape = RoundedCornerShape(24.dp),
            colors = cardColors,
            border = cardBorder,
        ) { content() }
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

/** Group order for the selector: capacity first, stealth last. */
private val carrierGroupOrder = listOf(
    Carrier.TEXT, Carrier.RAW, Carrier.NAME, Carrier.MULTI,
)

private fun carrierGroupTitle(carrier: Carrier): String = when (carrier) {
    Carrier.TEXT -> "Text carriers"
    Carrier.RAW -> "Raw binary carriers"
    Carrier.NAME -> "Name-based carriers"
    Carrier.MULTI -> "Address carriers"
}

private fun carrierGroupSubtitle(carrier: Carrier): String = when (carrier) {
    Carrier.TEXT -> "Largest payloads per query — fastest when allowed"
    Carrier.RAW -> "Large payloads carried in binary RDATA"
    Carrier.NAME -> "Payload hidden in hostnames — stealthier, slower"
    Carrier.MULTI -> "A / AAAA answers — smallest payload, hardest to block"
}

/** One-line, plain-language description per record type. */
private fun recordDescription(type: DnsRecordType): String =
    when (type.name) {
        "TXT" -> "Text answers · biggest payloads"
        "NULL" -> "Raw binary · biggest payloads, often filtered"
        "CNAME" -> "Alias names · blends with normal DNS"
        "A" -> "IPv4 answers · tiny payload, very stealthy"
        "AAAA" -> "IPv6 answers · small payload, stealthy"
        "MX" -> "Mail-server names · looks ordinary"
        "NS" -> "Nameserver names · looks ordinary"
        "SRV" -> "Service target names"
        "CAA" -> "Cert-authority data · raw, roomy"
        "PTR" -> "Reverse-lookup names"
        "DNAME" -> "Domain-alias names"
        "KX" -> "Key-exchanger names"
        "AFSDB" -> "AFS database server names"
        "RT" -> "Route-through names"
        "NAPTR" -> "Naming-authority pointer names"
        "RP" -> "Responsible-person names"
        "MINFO" -> "Mailbox-info names"
        "SOA" -> "Zone-authority names"
        "NSEC" -> "DNSSEC next-record names"
        "RRSIG" -> "DNSSEC signatures in names"
        "TLSA" -> "TLS certificate data · raw, roomy"
        "SMIMEA" -> "S/MIME certificate data · raw"
        "SSHFP" -> "SSH fingerprint data · raw"
        "CERT" -> "Certificate data · raw"
        "DS" -> "Delegation-signer hashes · raw"
        "DNSKEY" -> "DNSSEC public keys · raw, roomy"
        "OPENPGPKEY" -> "PGP key data · raw, roomy"
        "DHCID" -> "DHCP identity data · raw"
        "IPSECKEY" -> "IPsec key data · raw"
        "CSYNC" -> "Child-sync data · raw"
        "ZONEMD" -> "Zone-digest data · raw"
        "SVCB" -> "Service-binding data · raw, modern"
        "HTTPS" -> "HTTPS service data · raw, blends in"
        "URI" -> "URI text answers"
        "HINFO" -> "Host-info text answers"
        "SPF" -> "Legacy SPF text answers"
        else -> type.carrier.label
    }

/** Non-clickable summary pill (AssistChip implies an action). */
@Composable
private fun SummaryPill(icon: ImageVector, text: String, highlighted: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = NitrogenPillShape,
        color = if (highlighted) {
            colors.primaryContainer
        } else {
            colors.surfaceContainerHigh
        },
        contentColor = if (highlighted) {
            colors.onPrimaryContainer
        } else {
            colors.onSurfaceVariant
        },
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text(
                text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Selector group header: title, plain-language subtitle, count pill. */
@Composable
private fun SelectorGroupHeader(title: String, subtitle: String, count: Int) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.ExtraBold,
                color = colors.onSurface,
            )
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
        Surface(
            shape = NitrogenPillShape,
            color = colors.secondaryContainer,
            contentColor = colors.onSecondaryContainer,
        ) {
            Text(
                "$count",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordsScreen(
    locked: Boolean = false,
    selected: Set<String>,
    favorites: Set<String>,
    onToggle: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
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
                    carrierShortLabel(it.carrier).contains(q, ignoreCase = true) ||
                    recordDescription(it).contains(q, ignoreCase = true) ||
                    (it.recommended && "recommended best".contains(q, ignoreCase = true))
            }
        }
    }
    val favoriteTypes = filtered.filter { it.name in favorites }
    val colors = MaterialTheme.colorScheme
    // The chip selects favorites once the user has starred anything.
    val recommendedSet = favorites.ifEmpty { RecordTypes.recommended }

    if (locked) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ScreenHeader(
                title = "Record types",
                subtitle = "Locked profile",
            )
            LockedNotice(
                "Record types are hidden for this locked profile and " +
                    "cannot be changed. Connecting still works with " +
                    "the profile's own settings.",
            )
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ScreenHeader(
                title = "Record types",
                subtitle = "36 types, one domain, parallel probing",
            )
            Text(
                "Tap a tile to select it, tap its star to make it a " +
                    "favorite. Selected types are probed in parallel " +
                    "across your resolvers — favorites first — and " +
                    "the first working combination wins.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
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
                shape = NitrogenPillShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainerHigh,
                    unfocusedContainerColor = colors.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SummaryPill(
                    icon = Icons.Filled.Check,
                    text = "${selected.size} of ${RecordTypes.all.size} selected",
                    highlighted = selected.isNotEmpty(),
                )
                if (favorites.isNotEmpty()) {
                    SummaryPill(
                        icon = Icons.Filled.Star,
                        text = "${favorites.size} favorite",
                        highlighted = false,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = selected == recommendedSet,
                    onClick = onRecommended,
                    label = {
                        Text(
                            if (favorites.isEmpty()) {
                                "Recommended"
                            } else {
                                "My favorites"
                            },
                        )
                    },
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

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(
                start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (filtered.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        "No record type matches \u201C$query\u201D.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            // User favorites first, in their own section; they are
            // excluded from the carrier sections below (no duplicates).
            if (favoriteTypes.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SelectorGroupHeader(
                        title = "My favorites",
                        subtitle = "Starred by you · tried first when connecting",
                        count = favoriteTypes.size,
                    )
                }
                items(favoriteTypes, key = { "fav-" + it.name }) { type ->
                    RecordTile(
                        type = type,
                        isSelected = type.name in selected,
                        isFavorite = true,
                        onToggle = { onToggle(type.name) },
                        onToggleFavorite = { onToggleFavorite(type.name) },
                    )
                }
            }
            for (carrier in carrierGroupOrder) {
                val types = filtered.filter {
                    it.carrier == carrier && it.name !in favorites
                }
                if (types.isEmpty()) continue
                item(span = { GridItemSpan(maxLineSpan) }) {
                    SelectorGroupHeader(
                        title = carrierGroupTitle(carrier),
                        subtitle = carrierGroupSubtitle(carrier),
                        count = types.size,
                    )
                }
                items(types, key = { it.name }) { type ->
                    RecordTile(
                        type = type,
                        isSelected = type.name in selected,
                        isFavorite = false,
                        onToggle = { onToggle(type.name) },
                        onToggleFavorite = { onToggleFavorite(type.name) },
                    )
                }
            }
        }
    }
}

/**
 * One record-type tile. Tap = select/deselect for connecting;
 * star button = favorite/unfavorite (independent of selection).
 */
@Composable
private fun RecordTile(
    type: DnsRecordType,
    isSelected: Boolean,
    isFavorite: Boolean,
    onToggle: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(24.dp),
        color = if (isSelected) {
            colors.primaryContainer
        } else {
            colors.surfaceContainerLow
        },
        contentColor = if (isSelected) {
            colors.onPrimaryContainer
        } else {
            colors.onSurface
        },
        border = if (isSelected) {
            BorderStroke(2.dp, colors.primary)
        } else {
            BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.7f))
        },
        modifier = Modifier.height(112.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    type.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        if (isFavorite) {
                            Icons.Filled.Star
                        } else {
                            Icons.Filled.StarBorder
                        },
                        contentDescription = if (isFavorite) {
                            "Remove ${type.name} from favorites"
                        } else {
                            "Add ${type.name} to favorites"
                        },
                        tint = if (isFavorite) {
                            colors.primary
                        } else {
                            colors.outline
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Text(
                recordDescription(type),
                style = MaterialTheme.typography.bodySmall,
                color = if (isSelected) {
                    colors.onPrimaryContainer.copy(alpha = 0.8f)
                } else {
                    colors.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(end = 8.dp),
            ) {
                Surface(
                    shape = NitrogenPillShape,
                    color = if (isSelected) {
                        colors.primary.copy(alpha = 0.16f)
                    } else {
                        colors.surfaceContainerHigh
                    },
                    contentColor = if (isSelected) {
                        colors.onPrimaryContainer
                    } else {
                        colors.onSurfaceVariant
                    },
                ) {
                    Text(
                        carrierShortLabel(type.carrier),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(
                            horizontal = 9.dp,
                            vertical = 3.dp,
                        ),
                    )
                }
                if (type.recommended) {
                    Surface(
                        shape = NitrogenPillShape,
                        color = colors.tertiaryContainer,
                        contentColor = colors.onTertiaryContainer,
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.Star,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                "Best",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (isSelected) {
                    Surface(
                        shape = CircleShape,
                        color = colors.primary,
                        contentColor = colors.onPrimary,
                        modifier = Modifier.size(22.dp),
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = "Selected",
                            modifier = Modifier
                                .padding(3.dp)
                                .size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Resolvers
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ResolversScreen(profile: TunnelProfile, viewModel: MainViewModel) {
    var query by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var newAddress by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<String?>(null) }
    if (profile.locked) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ScreenHeader(
                title = "Resolvers",
                subtitle = "Locked profile",
            )
            LockedNotice(
                "Resolvers are hidden for this locked profile and " +
                    "cannot be changed. Connecting still works with " +
                    "the profile's own settings.",
            )
        }
        return
    }
    val colors = MaterialTheme.colorScheme
    val primaryEntry = profile.resolvers.firstOrNull { it.address == profile.resolver }
    val filteredResolvers = remember(query, profile.resolvers) {
        val q = query.trim()
        if (q.isEmpty()) {
            profile.resolvers
        } else {
            profile.resolvers.filter {
                it.name.contains(q, ignoreCase = true) ||
                    it.address.contains(q, ignoreCase = true)
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ScreenHeader(
                    title = "Resolvers",
                    subtitle = "Primary first, then automatic failover",
                )
                // Primary banner: exactly which resolver the next
                // connect will use first.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(HeroGradient),
                ) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 40.dp, y = (-50).dp)
                            .size(150.dp)
                            .background(Color.White.copy(alpha = 0.09f), CircleShape),
                    )
                    Row(
                        Modifier.padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .background(
                                    Color.White.copy(alpha = 0.16f),
                                    RoundedCornerShape(16.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.Dns,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "PRIMARY RESOLVER · USED FIRST",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.75f),
                            )
                            Text(
                                profile.resolver,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                primaryEntry?.name ?: "Custom",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.8f),
                            )
                        }
                    }
                }
                Text(
                    "Tap a resolver to make it primary. The checkbox keeps " +
                        "it in the failover rotation if the primary fails.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search resolvers") },
                    leadingIcon = {
                        Icon(Icons.Filled.Search, contentDescription = null)
                    },
                    trailingIcon = if (query.isNotEmpty()) {
                        {
                            IconButton(onClick = { query = "" }) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "Clear search",
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    shape = NitrogenPillShape,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = colors.surfaceContainerHigh,
                        unfocusedContainerColor = colors.surfaceContainerHigh,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SummaryPill(
                            icon = Icons.Filled.Dns,
                            text = "${profile.selectedResolvers.size} of " +
                                "${profile.resolvers.size} in rotation",
                            highlighted = profile.selectedResolvers.isNotEmpty(),
                        )
                    }
                    TextButton(onClick = viewModel::selectAllResolvers) {
                        Text("Select all")
                    }
                    TextButton(onClick = viewModel::clearResolvers) { Text("Clear") }
                }
            }
        }

        if (filteredResolvers.isEmpty()) {
            item {
                Text(
                    "No resolver matches \u201C$query\u201D.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        items(filteredResolvers, key = { it.address }) { entry ->
            val isSelected = entry.address in profile.selectedResolvers
            val isPrimary = entry.address == profile.resolver
            Card(
                onClick = { viewModel.setPrimaryResolver(entry.address) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = when {
                        isPrimary -> colors.primaryContainer
                        isSelected -> colors.surfaceContainer
                        else -> colors.surfaceContainerLow
                    },
                ),
                border = when {
                    isPrimary -> BorderStroke(2.dp, colors.primary)
                    isSelected -> BorderStroke(
                        1.dp,
                        colors.primary.copy(alpha = 0.55f),
                    )
                    else -> BorderStroke(
                        1.dp,
                        colors.outlineVariant.copy(alpha = 0.7f),
                    )
                },
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { viewModel.toggleResolver(entry.address) },
                    )
                    Box(
                        Modifier
                            .size(44.dp)
                            .background(
                                when {
                                    isPrimary -> colors.primary
                                    isSelected -> colors.tertiaryContainer
                                    else -> colors.secondaryContainer
                                },
                                RoundedCornerShape(14.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            entry.name.firstOrNull()?.uppercase() ?: "?",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = when {
                                isPrimary -> colors.onPrimary
                                isSelected -> colors.onTertiaryContainer
                                else -> colors.onSecondaryContainer
                            },
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            entry.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            entry.address + if (entry.custom) {
                                " · custom resolver"
                            } else {
                                " · built-in preset"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isPrimary) {
                        Surface(
                            shape = NitrogenPillShape,
                            color = colors.primary,
                            contentColor = colors.onPrimary,
                        ) {
                            Text(
                                "Primary",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(
                                    horizontal = 12.dp,
                                    vertical = 6.dp,
                                ),
                            )
                        }
                    } else {
                        TextButton(
                            onClick = { viewModel.setPrimaryResolver(entry.address) },
                        ) { Text("Make primary") }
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
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(
                    containerColor = colors.surfaceContainerLow,
                ),
            ) {
                Column(
                    Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        "Add custom resolver",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        "It becomes the primary resolver immediately, so " +
                            "the next connect uses it first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it; addError = null },
                        label = { Text("Name (optional)") },
                        placeholder = { Text("e.g. My ISP DNS") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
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
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (viewModel.addResolver(newName, newAddress)) {
                                newName = ""
                                newAddress = ""
                                addError = null
                            } else {
                                addError = "Enter a valid IP or hostname."
                            }
                        },
                        shape = NitrogenPillShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Add & make primary",
                            fontWeight = FontWeight.Bold,
                        )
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
private fun SettingsScreen(
    profile: TunnelProfile,
    viewModel: MainViewModel,
    availableUpdate: UpdateInfo? = null,
    onOpenUpdate: () -> Unit = {},
    onDisconnect: () -> Unit = {},
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    // Local text for the primary-resolver field: committed on blur /
    // Done so half-typed addresses never become the primary.
    var resolverText by remember(profile.resolver) { mutableStateOf(profile.resolver) }
    val colors = MaterialTheme.colorScheme

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            ScreenHeader(
                title = "Settings",
                subtitle = "Saved automatically, survives restarts",
            )
        }

        if (profile.locked) {
            item {
                LockedNotice(
                    "Locked profile: domain, key, resolvers, record " +
                        "types, transport, mode and MTU are hidden and " +
                        "cannot be edited. You can connect, export it " +
                        "locked again, import another profile, or remove " +
                        "it below.",
                )
            }
            item {
                ProfileFileCard(
                    profile = profile,
                    viewModel = viewModel,
                    onDisconnect = onDisconnect,
                )
            }
        } else {
        item { SectionHeader(Icons.Filled.Language, "Profile") }
        item {
            SettingsCard {
                OutlinedTextField(
                    value = profile.domain,
                    onValueChange = viewModel::setDomain,
                    label = { Text("Tunnel domain") },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = profile.publicKey,
                    onValueChange = viewModel::setPublicKey,
                    label = { Text("Server public key (hex)") },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Column {
                    OutlinedTextField(
                        value = resolverText,
                        onValueChange = { resolverText = it },
                        label = { Text("Primary resolver") },
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                viewModel.setResolver(resolverText)
                                focusManager.clearFocus()
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { focusState ->
                                if (!focusState.isFocused &&
                                    resolverText != profile.resolver
                                ) {
                                    viewModel.setResolver(resolverText)
                                }
                            },
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${profile.selectedResolvers.size} resolver(s) in the " +
                            "failover rotation — manage them in the " +
                            "Resolvers tab. A new address typed here is " +
                            "added as a custom resolver and used first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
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
                        Transport.UDP ->
                            "DNS over UDP — fastest, works on most networks."
                        Transport.TCP ->
                            "DNS over TCP — use when UDP is blocked or " +
                                "answers are truncated."
                        Transport.DOH ->
                            "DNS over HTTPS — encrypted, blends with web traffic."
                        Transport.DOT ->
                            "DNS over TLS — encrypted on port 853."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }

        item { SectionHeader(Icons.Filled.Router, "MTU") }
        item {
            SettingsCard {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    MTU_OPTIONS.forEachIndexed { index, mtu ->
                        SegmentedButton(
                            selected = profile.mtu == mtu,
                            onClick = { viewModel.setMtu(mtu) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index,
                                MTU_OPTIONS.size,
                            ),
                        ) {
                            Text(
                                if (mtu == MTU_AUTO) "Auto" else mtu.toString(),
                                maxLines = 1,
                            )
                        }
                    }
                }
                Text(
                    if (profile.mtu == MTU_AUTO) {
                        "Auto: the engine adapts the MTU per session and " +
                            "resolver, trying 1400, 1232, 1000, then 512 " +
                            "until one works. Recommended — some resolvers " +
                            "only pass small (512) answers, others handle " +
                            "1000 or 1400."
                    } else {
                        "Fixed cap ${profile.mtu} for every session. " +
                            "Lower values (512/1000) help on restrictive " +
                            "resolvers; higher values are faster when the " +
                            "resolver allows them. Applies on next connect."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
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
                    color = colors.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(
                                    android.provider.Settings
                                        .ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    android.net.Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        } catch (_: Exception) {
                        }
                    },
                    shape = NitrogenPillShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Icon(Icons.Filled.BatterySaver, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Allow background (stop auto-disconnect)")
                }
            }
        }

        item {
            ProfileFileCard(
                profile = profile,
                viewModel = viewModel,
                onDisconnect = onDisconnect,
            )
        }
        }

        item { SectionHeader(Icons.Filled.Tune, "App") }
        item {
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    NitrogenLogoPremium(52.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Nitrogen Tunnel",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            "Version ${BuildConfig.VERSION_NAME} " +
                                "(${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                Button(
                    onClick = onOpenUpdate,
                    shape = NitrogenPillShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                ) {
                    Icon(Icons.Filled.SystemUpdate, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (availableUpdate != null) {
                            "Update v${availableUpdate.version} available"
                        } else {
                            "Check for updates"
                        },
                        fontWeight = FontWeight.Bold,
                    )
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
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }

}

// ---------------------------------------------------------------------------
// Profile file (.nit) export / import
// ---------------------------------------------------------------------------

/**
 * Export / import the current profile as a `.nit` file.
 * Plain = readable JSON. Locked = AES-GCM encrypted, all info
 * hidden after import, not editable, never re-exportable unlocked
 * (locked re-export is allowed, with or without a new password).
 * Optional password (advanced) derives the key via PBKDF2; import
 * then prompts for it and a wrong password is rejected.
 */
@Composable
private fun ProfileFileCard(
    profile: TunnelProfile,
    viewModel: MainViewModel,
    onDisconnect: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    var statusMessage by remember { mutableStateOf<String?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportLocked by remember(profile.locked) { mutableStateOf(profile.locked) }
    var exportPassword by remember { mutableStateOf("") }
    var pendingSave by remember { mutableStateOf<Pair<ByteArray, String>?>(null) }

    var pendingPasswordBytes by remember { mutableStateOf<ByteArray?>(null) }
    var importPassword by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<TunnelProfile?>(null) }
    var showRemoveConfirm by remember { mutableStateOf(false) }

    fun exportFileName(locked: Boolean): String = if (locked) {
        "nitrogen-locked-profile.nit"
    } else {
        val base = profile.name.lowercase()
            .replace(Regex("[^a-z0-9]+"), "-").trim('-')
            .ifEmpty { "nitrogen-profile" }
        "$base.nit"
    }

    fun buildExport(): Pair<ByteArray, String>? = try {
        val bytes = ProfileNit.encode(
            profile = profile,
            locked = exportLocked,
            password = exportPassword.ifEmpty { null },
        )
        bytes to exportFileName(exportLocked)
    } catch (e: Exception) {
        statusMessage = e.message ?: "Export failed."
        null
    }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val pending = pendingSave
        pendingSave = null
        if (uri != null && pending != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)
                            ?.use { it.write(pending.first) }
                            ?: throw IllegalStateException("Could not open file")
                    }
                    statusMessage = "Saved ${pending.second}"
                    AppLog.add("profile", "Exported profile file (saved)")
                } catch (e: Exception) {
                    statusMessage = "Save failed: ${e.message}"
                }
            }
        }
    }

    fun shareExport(bytes: ByteArray, fileName: String) {
        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                    File(dir, fileName).apply { writeBytes(bytes) }
                }
                val uri = FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file,
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, fileName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, "Share profile"))
                AppLog.add("profile", "Exported profile file (share sheet)")
            } catch (e: Exception) {
                statusMessage = "Share failed: ${e.message}"
            }
        }
    }

    fun applyImport(imported: TunnelProfile) {
        onDisconnect()
        viewModel.importProfile(imported)
        statusMessage = if (imported.locked) {
            "Locked profile imported. Details are hidden; tap Connect on Home."
        } else {
            "Profile imported: ${imported.name}"
        }
        AppLog.add(
            "profile",
            if (imported.locked) {
                "Imported locked profile (details hidden)"
            } else {
                "Imported plain profile"
            },
        )
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val data = input.readBytes()
                        if (data.size > ProfileNit.MAX_FILE_BYTES) {
                            throw ProfileNit.NitException(
                                "File is too large to be a .nit profile.",
                            )
                        }
                        data
                    } ?: throw IllegalStateException("Could not open file")
                }
                try {
                    pendingImport = ProfileNit.decode(bytes)
                } catch (_: ProfileNit.PasswordRequiredException) {
                    pendingPasswordBytes = bytes
                    importPassword = ""
                    passwordError = null
                }
            } catch (e: Exception) {
                statusMessage = e.message ?: "Import failed."
                AppLog.add("profile", "Import failed: ${e.message}")
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(Icons.Filled.Share, "Profile file (.nit)")
        SettingsCard {
            Text(
                if (profile.locked) {
                    "This locked profile can be exported locked again " +
                        "(never unlocked), or replaced by importing " +
                        "another .nit file."
                } else {
                    "Export this profile to a .nit file, or import one. " +
                        "Locked export hides every setting after import: " +
                        "the receiver can connect but cannot see or edit " +
                        "the domain, resolvers or record types."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        exportLocked = profile.locked
                        exportPassword = ""
                        showExportDialog = true
                    },
                    shape = NitrogenPillShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Export", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { importLauncher.launch(arrayOf("*/*")) },
                    shape = NitrogenPillShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Import .nit", fontWeight = FontWeight.Bold)
                }
            }
            if (profile.locked) {
                OutlinedButton(
                    onClick = { showRemoveConfirm = true },
                    shape = NitrogenPillShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Remove locked profile")
                }
            }
            if (statusMessage != null) {
                Text(
                    statusMessage!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.primary,
                )
            }
        }
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("Export profile (.nit)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!profile.locked) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = !exportLocked,
                                onClick = { exportLocked = false },
                            )
                            Column {
                                Text(
                                    "Plain",
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "Readable file. Anyone can see the " +
                                        "domain, resolvers and settings.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = exportLocked,
                            onClick = { exportLocked = true },
                        )
                        Column {
                            Text(
                                "Locked",
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "Encrypted. After import all info is " +
                                    "hidden, nothing is editable, and it " +
                                    "cannot be re-exported unlocked.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    if (exportLocked) {
                        OutlinedTextField(
                            value = exportPassword,
                            onValueChange = { exportPassword = it },
                            label = { Text("Password (optional, advanced)") },
                            supportingText = {
                                Text(
                                    "Leave empty to import without a " +
                                        "password. With a password, import " +
                                        "asks for it and a wrong password " +
                                        "is rejected.",
                                )
                            },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        val built = buildExport() ?: return@TextButton
                        showExportDialog = false
                        pendingSave = built
                        saveLauncher.launch(built.second)
                    }) { Text("Save file") }
                    Button(onClick = {
                        val built = buildExport() ?: return@Button
                        showExportDialog = false
                        shareExport(built.first, built.second)
                    }) { Text("Share") }
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (pendingPasswordBytes != null) {
        AlertDialog(
            onDismissRequest = { pendingPasswordBytes = null },
            title = { Text("Locked profile password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "This locked profile was exported with a password. " +
                            "Enter it to import. The profile stays locked " +
                            "and hidden after import.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedTextField(
                        value = importPassword,
                        onValueChange = {
                            importPassword = it
                            passwordError = null
                        },
                        label = { Text("Password") },
                        singleLine = true,
                        isError = passwordError != null,
                        supportingText = passwordError?.let { { Text(it) } },
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val bytes = pendingPasswordBytes ?: return@Button
                    try {
                        val imported = ProfileNit.decode(bytes, importPassword)
                        pendingPasswordBytes = null
                        importPassword = ""
                        pendingImport = imported
                    } catch (_: ProfileNit.WrongPasswordException) {
                        passwordError = "Wrong password. Try again."
                        AppLog.add("profile", "Locked import: wrong password")
                    } catch (e: Exception) {
                        pendingPasswordBytes = null
                        statusMessage = e.message ?: "Import failed."
                    }
                }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { pendingPasswordBytes = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (pendingImport != null) {
        val imported = pendingImport!!
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Replace current profile?") },
            text = {
                Text(
                    if (imported.locked) {
                        "Import this locked profile? It replaces your " +
                            "current profile, disconnects if connected, " +
                            "and its settings stay hidden."
                    } else {
                        "Import \"${imported.name}\" (${imported.domain})? " +
                            "It replaces your current profile and " +
                            "disconnects if connected."
                    },
                )
            },
            confirmButton = {
                Button(onClick = {
                    pendingImport = null
                    applyImport(imported)
                }) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (showRemoveConfirm) {
        AlertDialog(
            onDismissRequest = { showRemoveConfirm = false },
            title = { Text("Remove locked profile?") },
            text = {
                Text(
                    "The locked profile is deleted and the default " +
                        "unlocked profile is restored. This cannot be undone.",
                )
            },
            confirmButton = {
                Button(onClick = {
                    showRemoveConfirm = false
                    onDisconnect()
                    viewModel.resetToDefaultProfile()
                    statusMessage = "Locked profile removed."
                    AppLog.add("profile", "Locked profile removed")
                }) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

// ---------------------------------------------------------------------------
// Logs
// ---------------------------------------------------------------------------

@Composable
private fun LogsScreen(locked: Boolean = false) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val appLines by AppLog.lines.collectAsState()
    // Engine log ring (Mobile.logs). Hidden for locked profiles:
    // engine lines can name resolvers/records.
    var engineLines by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(locked) {
        if (locked) {
            engineLines = emptyList()
            return@LaunchedEffect
        }
        while (true) {
            engineLines = withContext(Dispatchers.IO) {
                EngineDiagnostics.engineLogs()
            }
            delay(3_000)
        }
    }
    val lines = appLines + engineLines.map { "[engine] $it" }
    fun dumpAll(): String = lines.joinToString("\n")
    val colors = MaterialTheme.colorScheme
    var copied by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ScreenHeader(
                title = "Logs",
                subtitle = "Last ${AppLog.MAX_LINES} events · no secrets logged",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        clipboard.setText(AnnotatedString(dumpAll()))
                        copied = true
                    },
                    shape = NitrogenPillShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (copied) "Copied" else "Copy logs", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_SUBJECT, "Nitrogen Tunnel logs")
                            putExtra(Intent.EXTRA_TEXT, dumpAll())
                        }
                        context.startActivity(
                            Intent.createChooser(intent, "Share logs"),
                        )
                    },
                    shape = NitrogenPillShape,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp),
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Share", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = {
                        AppLog.clear()
                        copied = false
                    },
                    shape = NitrogenPillShape,
                    modifier = Modifier.height(52.dp),
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                }
            }
        }
        if (lines.isEmpty()) {
            Text(
                "No log events yet. Connect, or check for updates, " +
                    "and events will appear here.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        } else {
            val listState = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(lines.size) {
                if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 20.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.surfaceContainerLow),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(lines) { line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(36.dp)
                .background(colors.primaryContainer, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = colors.onPrimaryContainer,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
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
    /** [info] null = nothing published yet (both channels 404). */
    data class UpToDate(val info: UpdateInfo?) : UpdateUiState
    data class Downloading(val info: UpdateInfo, val progress: Float) : UpdateUiState
    /**
     * Downloaded, but signed with a different key than the installed
     * app (production vs CI channel) — Android cannot install it over
     * the current build, so the installer is never launched.
     */
    data class CertMismatch(val info: UpdateInfo) : UpdateUiState
    data class Error(val message: String) : UpdateUiState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateSheet(
    initialInfo: UpdateInfo? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Opened from the update pill: show the already-fetched update
    // immediately instead of fetching again.
    var state by remember {
        mutableStateOf<UpdateUiState>(
            if (initialInfo != null) {
                UpdateUiState.Available(initialInfo)
            } else {
                UpdateUiState.Checking
            },
        )
    }
    var retryKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(retryKey) {
        if (retryKey == 0 && initialInfo != null) return@LaunchedEffect
        state = UpdateUiState.Checking
        state = try {
            val info = Updater.checkLatest()
            when {
                // Nothing published yet: not an error.
                info == null -> UpdateUiState.UpToDate(null)
                Updater.isNewer(
                    info, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE,
                ) ->
                    UpdateUiState.Available(info)
                else -> UpdateUiState.UpToDate(info)
            }
        } catch (e: Exception) {
            UpdateUiState.Error(e.message ?: "Could not check for updates")
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NitrogenLogoPremium(46.dp)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(
                        "App update",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        "Installed version ${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            when (val current = state) {
                is UpdateUiState.Checking -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Checking for updates…")
                    }
                }
                is UpdateUiState.UpToDate -> {
                    Text(
                        if (current.info == null) {
                            "No updates published yet — you're on the " +
                                "latest build (${BuildConfig.VERSION_NAME})."
                        } else {
                            "You're up to date. Latest release is " +
                                "${current.info.tagName}."
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(
                        onClick = onDismiss,
                        shape = NitrogenPillShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                    ) { Text("Done", fontWeight = FontWeight.Bold) }
                }
                is UpdateUiState.Error -> {
                    Text(
                        "Update check failed: ${current.message}",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = onDismiss,
                            shape = NitrogenPillShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                        ) { Text("Close") }
                        Button(
                            onClick = { retryKey += 1 },
                            shape = NitrogenPillShape,
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                        ) { Text("Retry", fontWeight = FontWeight.Bold) }
                    }
                }
                is UpdateUiState.Available -> {
                    UpdateDetails(current.info)
                    val asset = current.info.asset
                    if (asset == null) {
                        Text(
                            "No installable APK for this device in this release.",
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
                            shape = NitrogenPillShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp),
                        ) { Text("Allow installs", fontWeight = FontWeight.Bold) }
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
                                    if (Updater.signingCertMatches(context, apk) == false) {
                                        AppLog.add(
                                            "update",
                                            "Downloaded v${current.info.version} " +
                                                "(${current.info.channel} channel) but its " +
                                                "signing key differs from the installed " +
                                                "app; not launching installer",
                                        )
                                        state = UpdateUiState.CertMismatch(current.info)
                                    } else {
                                        AppLog.add(
                                            "update",
                                            "Downloaded v${current.info.version}, " +
                                                "opening installer",
                                        )
                                        Updater.install(context, apk)
                                        onDismiss()
                                    }
                                } catch (e: Exception) {
                                    state = UpdateUiState.Error(
                                        e.message ?: "Download failed",
                                    )
                                }
                            }
                        },
                        enabled = asset != null,
                        shape = NitrogenPillShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Download & Install", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = NitrogenPillShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                    ) { Text("Later") }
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
                is UpdateUiState.CertMismatch -> {
                    UpdateDetails(current.info)
                    Text(
                        "This build is signed with a different key than the " +
                            "app installed on your phone (for example, a " +
                            "production-signed install vs a CI debug build), " +
                            "so Android cannot install it as an update. " +
                            "Uninstall the current app first, then install " +
                            "this build — or wait for an update on the same " +
                            "channel as your installed app.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Button(
                        onClick = onDismiss,
                        shape = NitrogenPillShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                    ) { Text("Close", fontWeight = FontWeight.Bold) }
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
        fontWeight = FontWeight.ExtraBold,
    )
    Text(
        buildString {
            append("New version ${info.version}")
            append(" · ")
            append(
                if (info.channel == Updater.CHANNEL_CI) {
                    "CI channel"
                } else {
                    "Production channel"
                },
            )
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
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
        ) {
            Text(
                info.notes.trim(),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
