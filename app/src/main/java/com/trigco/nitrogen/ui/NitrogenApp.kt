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
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.material3.AssistChip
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
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trigco.nitrogen.BuildConfig
import com.trigco.nitrogen.R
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
import com.trigco.nitrogen.service.NitrogenVpnService
import com.trigco.nitrogen.ui.theme.NitrogenBrand
import kotlinx.coroutines.launch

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

    val colors = MaterialTheme.colorScheme
    Scaffold(
        containerColor = colors.background,
        bottomBar = {
            SheetNavBar(
                tab = tab,
                onSelect = { tab = it },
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
                )
                1 -> RecordsScreen(
                    selected = profile.recordTypes,
                    favorites = profile.favoriteRecordTypes,
                    onToggle = viewModel::toggleRecordType,
                    onToggleFavorite = viewModel::toggleFavoriteRecordType,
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

/**
 * Bottom navigation as a sheet attached to the screen bottom edge:
 * full width, no margins, top corners lightly rounded (20dp),
 * surfaceContainer color with the M3 pill indicator.
 */
@Composable
private fun SheetNavBar(tab: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        Icons.Filled.Home to "Home",
        Icons.Filled.List to "Records",
        Icons.Filled.Dns to "Resolvers",
        Icons.Filled.Settings to "Settings",
    )
    Surface(
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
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
                    icon = { Icon(icon, contentDescription = label) },
                    label = { Text(label, maxLines = 1) },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Shared pieces
// ---------------------------------------------------------------------------

@Composable
private fun ScreenHeader(title: String, subtitle: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.logo_mark),
            contentDescription = null,
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(14.dp)),
        )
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
        shape = RoundedCornerShape(50),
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
) {
    val colors = MaterialTheme.colorScheme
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
                    .background(HeroGradient),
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
                        Image(
                            painter = painterResource(R.drawable.logo_mark),
                            contentDescription = null,
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(
                                    1.dp,
                                    Color.White.copy(alpha = 0.35f),
                                    RoundedCornerShape(14.dp),
                                ),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Nitrogen Tunnel",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                            )
                            Text(
                                "DNS tunnel · 36 record types",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.75f),
                            )
                        }
                        StatusPill(state)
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
                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HeroStat("Mode", profile.mode.name, Modifier.weight(1f))
                        HeroStat(
                            "Transport",
                            profile.transport.name,
                            Modifier.weight(1f),
                        )
                        HeroStat(
                            "Record",
                            activeType?.uppercase()
                                ?: "${profile.recordTypes.size} selected",
                            Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        item { SectionTitle("Connection") }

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
                        label = "Mode · tap to switch",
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
                            SuggestionChip(
                                onClick = onOpenRecords,
                                label = { Text(name) },
                                icon = if (isActive) {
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
                            .background(colors.primaryContainer, CircleShape),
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

@Composable
private fun ConnectButton(state: TunnelState, onToggle: () -> Unit) {
    val buttonColor by animateColorAsState(
        targetValue = when (state) {
            TunnelState.CONNECTED -> Color.White
            TunnelState.CONNECTING -> Color.White.copy(alpha = 0.92f)
            TunnelState.ERROR -> Color(0xFFFFDAD6)
            TunnelState.DISCONNECTED -> Color.White.copy(alpha = 0.16f)
        },
        animationSpec = tween(450),
        label = "connectButtonColor",
    )
    val contentColor by animateColorAsState(
        targetValue = when (state) {
            TunnelState.DISCONNECTED -> Color.White
            TunnelState.ERROR -> Color(0xFF7A1F16)
            else -> NitrogenBrand.Teal
        },
        animationSpec = tween(450),
        label = "connectButtonContent",
    )

    // Pulsing halo while connecting / connected.
    val transition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by transition.animateFloat(
        initialValue = 1f,
        targetValue = 1.22f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseScale",
    )
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseAlpha",
    )

    Box(contentAlignment = Alignment.Center) {
        if (state == TunnelState.CONNECTED || state == TunnelState.CONNECTING) {
            Box(
                Modifier
                    .size(164.dp)
                    .scale(pulseScale)
                    .border(
                        2.dp,
                        NitrogenBrand.Mint.copy(alpha = pulseAlpha),
                        CircleShape,
                    ),
            )
            Box(
                Modifier
                    .size(182.dp)
                    .border(
                        1.dp,
                        Color.White.copy(alpha = 0.28f),
                        CircleShape,
                    ),
            )
        }
        if (state == TunnelState.CONNECTING) {
            CircularProgressIndicator(
                modifier = Modifier.size(190.dp),
                strokeWidth = 5.dp,
                color = NitrogenBrand.Mint,
                trackColor = Color.White.copy(alpha = 0.18f),
            )
        }
        Surface(
            onClick = onToggle,
            shape = CircleShape,
            color = buttonColor,
            contentColor = contentColor,
            shadowElevation = 10.dp,
            border = if (state == TunnelState.DISCONNECTED) {
                BorderStroke(1.5.dp, Color.White.copy(alpha = 0.4f))
            } else {
                null
            },
            modifier = Modifier.size(164.dp),
        ) {
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    Icons.Filled.PowerSettingsNew,
                    contentDescription = if (state == TunnelState.CONNECTED) {
                        "Disconnect"
                    } else {
                        "Connect"
                    },
                    modifier = Modifier.size(54.dp),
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
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.14f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(18.dp))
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
                    .background(colors.primaryContainer, CircleShape),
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
    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = modifier,
            shape = RoundedCornerShape(24.dp),
            colors = cardColors,
        ) { content() }
    } else {
        Card(
            modifier = modifier,
            shape = RoundedCornerShape(24.dp),
            colors = cardColors,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordsScreen(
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
                    carrierShortLabel(it.carrier).contains(q, ignoreCase = true)
            }
        }
    }
    val favoriteTypes = filtered.filter { it.name in favorites }
    val colors = MaterialTheme.colorScheme
    // The chip selects favorites once the user has starred anything.
    val recommendedSet = favorites.ifEmpty { RecordTypes.recommended }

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
                shape = RoundedCornerShape(50),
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
                if (favorites.isNotEmpty()) {
                    AssistChip(
                        onClick = {},
                        label = { Text("${favorites.size} favorite") },
                        leadingIcon = {
                            Icon(
                                Icons.Filled.Star,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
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
            columns = GridCells.Fixed(3),
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(
                start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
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
                    Text(
                        "★ My favorites",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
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
            for (carrier in Carrier.entries) {
                val types = filtered.filter {
                    it.carrier == carrier && it.name !in favorites
                }
                if (types.isEmpty()) continue
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        carrier.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.primary,
                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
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
        shape = RoundedCornerShape(20.dp),
        color = if (isSelected) {
            colors.primaryContainer
        } else {
            colors.surfaceContainerLow
        },
        contentColor = if (isSelected) {
            colors.onPrimaryContainer
        } else {
            colors.onSurfaceVariant
        },
        border = when {
            isSelected -> BorderStroke(1.5.dp, colors.primary)
            isFavorite -> BorderStroke(1.5.dp, Color(0xFFF5A623))
            else -> BorderStroke(
                1.dp,
                colors.outlineVariant.copy(alpha = 0.6f),
            )
        },
        modifier = Modifier.height(88.dp),
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    type.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.size(32.dp),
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
                            Color(0xFFF5A623)
                        } else {
                            colors.onSurfaceVariant.copy(alpha = 0.55f)
                        },
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    carrierShortLabel(type.carrier) +
                        if (type.recommended) " · recommended" else "",
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isSelected) {
                    Surface(
                        shape = CircleShape,
                        color = colors.primary,
                        contentColor = colors.onPrimary,
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(19.dp),
                    ) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = "Selected",
                            modifier = Modifier
                                .padding(2.dp)
                                .size(15.dp),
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
    var newName by remember { mutableStateOf("") }
    var newAddress by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<String?>(null) }
    val colors = MaterialTheme.colorScheme
    val primaryEntry = profile.resolvers.firstOrNull { it.address == profile.resolver }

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
                        .clip(RoundedCornerShape(26.dp))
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
                                    CircleShape,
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${profile.selectedResolvers.size} of " +
                            "${profile.resolvers.size} in rotation",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = viewModel::selectAllResolvers) {
                        Text("Select all")
                    }
                    TextButton(onClick = viewModel::clearResolvers) { Text("Clear") }
                }
            }
        }

        items(profile.resolvers, key = { it.address }) { entry ->
            val isSelected = entry.address in profile.selectedResolvers
            val isPrimary = entry.address == profile.resolver
            Card(
                onClick = { viewModel.setPrimaryResolver(entry.address) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (isPrimary) {
                        colors.primaryContainer
                    } else {
                        colors.surfaceContainerLow
                    },
                ),
                border = if (isPrimary) {
                    BorderStroke(1.5.dp, colors.primary)
                } else {
                    null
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
                                if (isPrimary) {
                                    colors.primary
                                } else {
                                    colors.secondaryContainer
                                },
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            entry.name.firstOrNull()?.uppercase() ?: "?",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isPrimary) {
                                colors.onPrimary
                            } else {
                                colors.onSecondaryContainer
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
                            entry.address + if (entry.custom) " · custom" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (isPrimary) {
                        Surface(
                            shape = RoundedCornerShape(50),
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
                shape = RoundedCornerShape(26.dp),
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
                        shape = RoundedCornerShape(16.dp),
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
private fun SettingsScreen(profile: TunnelProfile, viewModel: MainViewModel) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var showUpdateSheet by remember { mutableStateOf(false) }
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
                    shape = RoundedCornerShape(16.dp),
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

        item { SectionHeader(Icons.Filled.Tune, "App") }
        item {
            SettingsCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.logo_mark),
                        contentDescription = null,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(16.dp)),
                    )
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
                    onClick = { showUpdateSheet = true },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                ) {
                    Icon(Icons.Filled.SystemUpdate, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Check for updates", fontWeight = FontWeight.Bold)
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

    if (showUpdateSheet) {
        UpdateSheet(onDismiss = { showUpdateSheet = false })
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(36.dp)
                .background(colors.primaryContainer, CircleShape),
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
        shape = RoundedCornerShape(26.dp),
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
    /** [info] null = nothing published yet (CDN + GitHub both 404). */
    data class UpToDate(val info: UpdateInfo?) : UpdateUiState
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
            when {
                // Nothing published yet: not an error.
                info == null -> UpdateUiState.UpToDate(null)
                Updater.isNewer(info.version, BuildConfig.VERSION_NAME) ->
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
                Image(
                    painter = painterResource(R.drawable.logo_mark),
                    contentDescription = null,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp)),
                )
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
                        shape = RoundedCornerShape(16.dp),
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
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp),
                        ) { Text("Close") }
                        Button(
                            onClick = { retryKey += 1 },
                            shape = RoundedCornerShape(16.dp),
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
                            shape = RoundedCornerShape(16.dp),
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
                        shape = RoundedCornerShape(16.dp),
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
                        shape = RoundedCornerShape(16.dp),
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
