package com.trigco.nitrogen.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.data.DefaultServerList
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.data.PanelAnnouncement
import com.trigco.nitrogen.data.PanelDeviceMessage
import com.trigco.nitrogen.model.ProfileIcons
import com.trigco.nitrogen.ui.theme.LocalPresetPersonality
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Panel announcements host: on launch it evaluates the cached
 * server list instantly, then a silent background fetch, and
 * every later server refresh fed in via [feed] (servers screen,
 * auth-fail rescue). Eligible announcements queue and show one
 * premium sheet at a time; eligibility, expiry and seen-state
 * live in [DefaultServers.announcementQueue] + prefs. The sheet
 * waits for [enabled] (launch splash done) so it never fights
 * the splash or an import sheet for the screen.
 */
@Composable
fun AnnouncementHost(
    feed: DefaultServerList?,
    enabled: Boolean,
    onViewServers: () -> Unit,
    onList: (DefaultServerList) -> Unit = {},
) {
    val context = LocalContext.current
    val queue = remember { mutableStateListOf<PanelAnnouncement>() }
    // Custom messages for this device show before announcements,
    // one sheet at a time across both queues.
    val msgQueue = remember {
        mutableStateListOf<PanelDeviceMessage>()
    }
    val sessionShown = remember { mutableSetOf<String>() }
    val msgSessionShown = remember { mutableSetOf<String>() }
    val scope = rememberCoroutineScope()
    var cycleTotal by remember { mutableIntStateOf(0) }
    var latestConfigVersion by remember { mutableIntStateOf(0) }

    fun enqueue(list: DefaultServerList?) {
        list ?: return
        // Panel-deleted messages vanish even from the queue.
        if (list.revokedDeviceMessageIds.isNotEmpty()) {
            msgQueue.removeAll {
                it.id in list.revokedDeviceMessageIds
            }
        }
        val eligibleMsgs = DefaultServers.deviceMessageQueue(
            list,
            DefaultServers.deviceMessageReadIds(context),
            msgSessionShown,
        )
        eligibleMsgs.forEach { msgSessionShown += it.id }
        msgQueue.addAll(eligibleMsgs)
        latestConfigVersion =
            maxOf(latestConfigVersion, list.configVersion)
        val (stored, dismissed) =
            DefaultServers.announcementSeenState(context)
        val eligible = DefaultServers.announcementQueue(
            list, stored, dismissed, sessionShown,
        )
        if (eligible.isEmpty()) {
            if (queue.isEmpty()) {
                DefaultServers.advanceAnnouncementConfigVersion(
                    context, latestConfigVersion,
                )
            }
            return
        }
        if (queue.isEmpty()) cycleTotal = eligible.size
        else cycleTotal += eligible.size
        eligible.forEach { sessionShown += it.id }
        queue.addAll(eligible)
    }

    LaunchedEffect(Unit) {
        // Delivered/read acks queued offline reach the panel now.
        withContext(Dispatchers.IO) {
            DefaultServers.flushDeviceMessageAcks(context)
        }
        val cached = withContext(Dispatchers.IO) {
            DefaultServers.loadCache(context)
        }
        enqueue(cached)
        cached?.let(onList)
        val fresh = withContext(Dispatchers.IO) {
            runCatching { DefaultServers.fetch(context) }
                .getOrNull()
        }
        enqueue(fresh)
        fresh?.let(onList)
    }
    LaunchedEffect(feed) { enqueue(feed) }

    val currentMsg = msgQueue.firstOrNull()
    // Delivered is marked panel-side on the fetch that carried
    // the message; read is acked on dismiss (below).
    if (currentMsg != null) {
        if (!enabled) return
        fun dismissMsg() {
            // Swipe/Got it/action all count as read: the user
            // saw the sheet. Local read-set suppresses re-show
            // while the ack is in flight.
            DefaultServers.rememberDeviceMessageRead(
                context, currentMsg.id, currentMsg.showOnce,
            )
            msgQueue.removeAt(0)
            scope.launch(Dispatchers.IO) {
                    DefaultServers.flushDeviceMessageAcks(context)
                }
        }
        key(currentMsg.id) {
            DeviceMessageSheet(
                msg = currentMsg,
                onDismiss = ::dismissMsg,
                onAction = {
                    runCatching {
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse(currentMsg.actionUrl),
                            ),
                        )
                    }
                    dismissMsg()
                },
            )
        }
        return
    }

    val current = queue.firstOrNull() ?: return
    if (!enabled) return

    fun dismissCurrent() {
        if (current.showOnce) {
            DefaultServers.rememberAnnouncementDismissed(
                context, current.id,
            )
        }
        queue.removeAt(0)
        if (queue.isEmpty()) {
            cycleTotal = 0
            DefaultServers.advanceAnnouncementConfigVersion(
                context, latestConfigVersion,
            )
        }
    }

    key(current.id) {
        AnnouncementSheet(
            ann = current,
            position = cycleTotal - queue.size + 1,
            total = cycleTotal,
            onDismiss = ::dismissCurrent,
            onViewServers = {
                dismissCurrent()
                onViewServers()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceMessageSheet(
    msg: PanelDeviceMessage,
    onDismiss: () -> Unit,
    onAction: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val sheetMaxHeight =
        (LocalConfiguration.current.screenHeightDp * 0.92f).dp
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
        ),
        shape = RoundedCornerShape(
            topStart = LocalPresetPersonality.current.cardRadius(32.dp),
            topEnd = LocalPresetPersonality.current.cardRadius(32.dp),
        ),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = sheetMaxHeight)
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(colors.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NitrogenIcons.Message,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer,
                ) {
                    Row(
                        Modifier.padding(
                            horizontal = 10.dp, vertical = 5.dp,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            NitrogenIcons.Message,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            "Message for you",
                            style = MaterialTheme.typography
                                .labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    banglaAnnotated(msg.title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                )
                if (msg.body.isNotBlank()) {
                    Text(
                        banglaAnnotated(msg.body),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (msg.actionUrl.isNotBlank()) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(
                            "Got it",
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Button(
                        onClick = onAction,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(
                            banglaAnnotated(
                                msg.actionLabel.ifBlank { "Open" },
                            ),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            } else {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(
                        NitrogenIcons.Check,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Got it", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnnouncementSheet(
    ann: PanelAnnouncement,
    position: Int,
    total: Int,
    onDismiss: () -> Unit,
    onViewServers: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = ann.normalizedType
    val chipContainer = when (type) {
        "server" -> colors.primaryContainer
        "maintenance" -> colors.errorContainer
        else -> colors.tertiaryContainer
    }
    val chipContent = when (type) {
        "server" -> colors.onPrimaryContainer
        "maintenance" -> colors.onErrorContainer
        else -> colors.onTertiaryContainer
    }
    val typeIcon = when (type) {
        "server" -> NitrogenIcons.Globe
        "maintenance" -> NitrogenIcons.Tune
        else -> NitrogenIcons.Sparkles
    }
    val typeLabel = when (type) {
        "server" -> "New server"
        "maintenance" -> "Maintenance"
        else -> "What's new"
    }
    val sheetMaxHeight =
        (LocalConfiguration.current.screenHeightDp * 0.92f).dp

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
        ),
        shape = RoundedCornerShape(
            topStart = LocalPresetPersonality.current.cardRadius(32.dp),
            topEnd = LocalPresetPersonality.current.cardRadius(32.dp),
        ),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = sheetMaxHeight)
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val iconSpec = ann.icon.trim()
                if (iconSpec.isNotEmpty() &&
                    !iconSpec.equals("shield-flag", true) &&
                    !iconSpec.equals("shield", true) &&
                    !iconSpec.equals(
                        "default-shield-flag", true,
                    )
                ) {
                    ProfileIcon(icon = iconSpec, size = 56.dp)
                } else {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(chipContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            typeIcon,
                            contentDescription = null,
                            tint = chipContent,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                Column(
                    Modifier.weight(1f),
                    verticalArrangement =
                        Arrangement.spacedBy(6.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = chipContainer,
                        contentColor = chipContent,
                    ) {
                        Row(
                            Modifier.padding(
                                horizontal = 10.dp, vertical = 5.dp,
                            ),
                            verticalAlignment =
                                Alignment.CenterVertically,
                            horizontalArrangement =
                                Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                typeIcon,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                typeLabel,
                                style = MaterialTheme.typography
                                    .labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (total > 1) {
                        Text(
                            "$position of $total",
                            style = MaterialTheme.typography
                                .labelMedium,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }

            AnnouncementBanner(ann.image)

            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    banglaAnnotated(ann.title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                )
                if (ann.body.isNotBlank()) {
                    Text(
                        banglaAnnotated(ann.body),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            if (type == "server") {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(
                            "Got it",
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Button(
                        onClick = onViewServers,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Icon(
                            NitrogenIcons.Globe,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "View servers",
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            } else {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(
                        NitrogenIcons.Check,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Got it", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun AnnouncementBanner(image: String) {
    val url = image.trim()
    if (!ProfileIcons.isValidCustomIconUrl(url)) return
    var bitmap by remember(url) {
        mutableStateOf<ImageBitmap?>(null)
    }
    LaunchedEffect(url) {
        bitmap = withContext(Dispatchers.IO) {
            loadAnnouncementImage(url)
        }
    }
    AnimatedContent(
        targetState = bitmap,
        transitionSpec = {
            (fadeIn() + slideInVertically { it / 12 })
                .togetherWith(fadeOut())
        },
        label = "announcementBanner",
    ) { loaded ->
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(20.dp))
                    .semantics {
                        contentDescription = "Announcement image"
                    },
            )
        }
    }
}

private fun loadAnnouncementImage(url: String): ImageBitmap? {
    var current = url
    repeat(4) {
        if (!ProfileIcons.isValidCustomIconUrl(current)) {
            return null
        }
        val conn = try {
            URL(current).openConnection() as HttpURLConnection
        } catch (_: Exception) {
            return null
        }
        try {
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 8_000
            conn.readTimeout = 12_000
            conn.setRequestProperty("User-Agent", "NitrogenTunnel")
            when (conn.responseCode) {
                in 300..399 -> {
                    current = conn.getHeaderField("Location")
                        ?: return null
                }
                200 -> {
                    val bytes = conn.inputStream.use { input ->
                        val buffer = ByteArray(1024 * 1024 + 1)
                        var total = 0
                        while (total < buffer.size) {
                            val read = input.read(
                                buffer, total, buffer.size - total,
                            )
                            if (read < 0) break
                            total += read
                        }
                        if (total > 1024 * 1024) return null
                        buffer.copyOf(total)
                    }
                    val bounds = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.size, bounds,
                    )
                    if (bounds.outWidth <= 0 ||
                        bounds.outHeight <= 0
                    ) {
                        return null
                    }
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= 1024) {
                        sample *= 2
                    }
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = sample
                    }
                    return BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.size, opts,
                    )?.asImageBitmap()
                }
                else -> return null
            }
        } catch (_: Exception) {
            return null
        } finally {
            conn.disconnect()
        }
    }
    return null
}
