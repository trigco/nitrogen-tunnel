package com.trigco.nitrogen.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.core.OpenVpnErrorInfo
import com.trigco.nitrogen.ui.theme.BalooDa2FontFamily
import com.trigco.nitrogen.ui.theme.LocalPresetPersonality

/**
 * Named OpenVPN failure sheet (slice I): stage chip, plain Bangla
 * first (Baloo Da 2), English under it, one filled primary action.
 * Shows only the stage — never host, username or any secret, so it
 * is safe on locked/default profiles too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OpenVpnErrorSheet(
    error: OpenVpnErrorInfo,
    locked: Boolean,
    onRetry: () -> Unit,
    onEditProfile: () -> Unit,
    onOpenLogs: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val stage = error.stage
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(colors.errorContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        NitrogenIcons.Error,
                        contentDescription = null,
                        tint = colors.onErrorContainer,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                ) {
                    Text(
                        stage.stageEn +
                            (error.detail?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(
                            horizontal = 12.dp, vertical = 6.dp,
                        ),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stage.titleBn,
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = BalooDa2FontFamily,
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface,
                )
                Text(
                    stage.titleEn,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            Surface(
                shape = RoundedCornerShape(
                    LocalPresetPersonality.current.cardRadius(24.dp),
                ),
                color = colors.surfaceContainer,
                contentColor = colors.onSurface,
            ) {
                Column(
                    Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stage.bodyBn,
                        style = MaterialTheme.typography.bodyLarge,
                        fontFamily = BalooDa2FontFamily,
                    )
                    Text(
                        stage.bodyEn,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        stage.actionBn,
                        style = MaterialTheme.typography.bodyLarge,
                        fontFamily = BalooDa2FontFamily,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        stage.actionEn,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            // One filled primary: retry when it can help, else edit
            // (never on locked — secrets stay hidden, no edit path),
            // else close. Logs stay tonal.
            when {
                stage.retryable -> PillButton(
                    text = "আবার চেষ্টা · Try again",
                    icon = NitrogenIcons.Refresh,
                    height = 56.dp,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onRetry,
                )
                stage.editProfile && !locked -> PillButton(
                    text = "প্রোফাইল ঠিক করুন · Edit profile",
                    icon = NitrogenIcons.Tune,
                    height = 56.dp,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onEditProfile,
                )
                else -> PillButton(
                    text = "বন্ধ করুন · Close",
                    height = 56.dp,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDismiss,
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (stage.retryable && stage.editProfile && !locked) {
                    PillButton(
                        text = "Edit profile",
                        icon = NitrogenIcons.Tune,
                        kind = PillKind.Tonal,
                        modifier = Modifier.weight(1f),
                        onClick = onEditProfile,
                    )
                }
                PillButton(
                    text = "Logs",
                    icon = NitrogenIcons.Logs,
                    kind = PillKind.Tonal,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenLogs,
                )
                PillButton(
                    text = "Close",
                    kind = PillKind.Tonal,
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
            }
        }
    }
}
