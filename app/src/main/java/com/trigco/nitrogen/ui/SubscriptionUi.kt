package com.trigco.nitrogen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.data.DeviceHwid
import com.trigco.nitrogen.data.PanelSubscription
import com.trigco.nitrogen.data.parseAnnouncementExpiry
import com.trigco.nitrogen.ui.theme.LocalPresetPersonality
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Binary byte total matching the panel limit (GB = GiB). */
internal fun formatSubBytes(bytes: Long): String = when {
    bytes < 1_024 -> "$bytes B"
    bytes < 1_024 * 1_024 -> "%.0f KB".format(bytes / 1024.0)
    bytes < 1_024L * 1_024 * 1_024 ->
        "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "%.2f GB".format(bytes / 1_073_741_824.0)
}

/**
 * Panel date for display: a bare `yyyy-MM-dd` shows as that
 * date (not the expiry-semantics next day); instants show in
 * local time. Blank/unparseable shows the raw value.
 */
internal fun formatSubDate(raw: String): String {
    val value = raw.trim()
    if (value.isEmpty()) return ""
    val dateOnly = Regex("""\d{4}-\d{2}-\d{2}""")
    return try {
        if (dateOnly.matches(value)) {
            val parsed = SimpleDateFormat(
                "yyyy-MM-dd", Locale.ENGLISH,
            ).parse(value) ?: return value
            SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH)
                .format(parsed)
        } else {
            val ms = parseAnnouncementExpiry(value)
            if (ms <= 0L) {
                value
            } else {
                SimpleDateFormat(
                    "dd MMM yyyy, hh:mm a", Locale.ENGLISH,
                ).format(Date(ms))
            }
        }
    } catch (_: Exception) {
        value
    }
}

/**
 * Home subscription card (v0.8.55): plan, expiry and
 * used-vs-limit for a panel-assigned device; expired /
 * limit-reached / banned read as their own tonal states.
 * Banned taps open the Access blocked sheet.
 */
@Composable
fun SubscriptionCard(
    subscription: PanelSubscription,
    onOpenBlocked: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val banned = subscription.accessBlocked
    val expired = !banned && subscription.isExpired()
    val limitReached = !banned && subscription.limitReached
    val container = when {
        banned || expired || limitReached -> colors.errorContainer
        else -> colors.secondaryContainer
    }
    val content = when {
        banned || expired || limitReached ->
            colors.onErrorContainer
        else -> colors.onSecondaryContainer
    }
    val title = when {
        banned -> "Access blocked"
        expired -> "${subscription.plan.ifBlank { "Plan" }} expired"
        limitReached -> "Data limit reached"
        else -> subscription.plan.ifBlank { "Subscription" }
    }
    val subtitle = when {
        banned -> subscription.reason.ifBlank {
            "This device is blocked by your provider."
        }
        expired -> "Expired ${formatSubDate(subscription.expiry)}" +
            " — contact your provider to renew."
        else -> buildString {
            if (subscription.expiry.isNotBlank()) {
                append("Until ${formatSubDate(subscription.expiry)}")
            }
            if (subscription.limitBytes > 0) {
                if (isNotEmpty()) append(" · ")
                append(
                    "${formatSubBytes(subscription.usedBytes)} of " +
                        formatSubBytes(subscription.limitBytes) +
                        " used",
                )
            } else if (subscription.usedBytes > 0) {
                if (isNotEmpty()) append(" · ")
                append(
                    "${formatSubBytes(subscription.usedBytes)} used",
                )
            }
        }.ifBlank { "Assigned to this device" }
    }
    Surface(
        shape = RoundedCornerShape(
            LocalPresetPersonality.current.cardRadius(24.dp),
        ),
        color = container,
        contentColor = content,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (banned) {
                    Modifier.clickable { onOpenBlocked() }
                } else {
                    Modifier
                },
            ),
    ) {
        Column(
            Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(content.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (banned) {
                            NitrogenIcons.Lock
                        } else {
                            NitrogenIcons.Shield
                        },
                        contentDescription = null,
                        tint = content,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    NitrogenText(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    NitrogenText(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = content.copy(alpha = 0.82f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (banned) {
                    Icon(
                        NitrogenIcons.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            subscription.usedFraction()?.let { fraction ->
                if (!banned) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(50)),
                        color = if (limitReached) {
                            colors.error
                        } else {
                            colors.secondary
                        },
                        trackColor = content.copy(alpha = 0.18f),
                    )
                }
            }
        }
    }
}

/**
 * Premium Access blocked sheet (v0.8.55) for a panel-banned
 * device: reason, ban expiry and the device code to quote to
 * the provider. Same sheet system as panel announcements.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessBlockedSheet(
    subscription: PanelSubscription,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val deviceCode = remember { DeviceHwid.deviceCode(context) }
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
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(colors.errorContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    NitrogenIcons.Lock,
                    contentDescription = null,
                    tint = colors.onErrorContainer,
                    modifier = Modifier.size(30.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NitrogenText(
                    "Access blocked",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                )
                NitrogenText(
                    subscription.reason.ifBlank {
                        "Your provider has blocked this device. " +
                            "Servers are unavailable until the " +
                            "block is lifted."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                )
                if (subscription.banExpiry.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = colors.errorContainer,
                        contentColor = colors.onErrorContainer,
                    ) {
                        NitrogenText(
                            "Blocked until " +
                                formatSubDate(subscription.banExpiry),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(
                                horizontal = 14.dp, vertical = 8.dp,
                            ),
                        )
                    }
                }
            }
            if (deviceCode.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.surfaceContainer,
                    contentColor = colors.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(
                            horizontal = 16.dp, vertical = 14.dp,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            NitrogenText(
                                "Device code",
                                style = MaterialTheme.typography
                                    .labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.onSurfaceVariant,
                            )
                            NitrogenText(
                                deviceCode.take(16) + "…",
                                style = MaterialTheme.typography
                                    .titleSmall,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Button(
                            onClick = {
                                clipboard.setText(
                                    AnnotatedString(deviceCode),
                                )
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.height(48.dp),
                        ) {
                            Icon(
                                NitrogenIcons.Copy,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            NitrogenText(
                                "Copy",
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                NitrogenText(
                    "Quote this device code when you contact " +
                        "your provider.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Button(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp),
            ) {
                NitrogenText("Got it", fontWeight = FontWeight.Bold)
            }
        }
    }
}
