package com.trigco.nitrogen.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.core.OpenVpnAuth
import com.trigco.nitrogen.core.OpenVpnAuthPrompts

/**
 * Interactive OpenVPN sign-in sheet (slice C): username/password
 * when the profile has none, static/dynamic OTP challenge, and
 * encrypted-key passphrase — one sheet, posted by the core thread
 * through [OpenVpnAuthPrompts] and mounted once at the app root.
 *
 * Geometry is deliberately equal: every field is full-width 64dp
 * with the same shape (SecretTextField eye included), Cancel and
 * the primary action share one row at equal weight and height,
 * and the save row is a full-width 56dp tap surface. Tonal M3
 * surfaces, one accent, no decorative colour.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpenVpnAuthSheet() {
    val pending by OpenVpnAuthPrompts.pending.collectAsState()
    val prompt = pending ?: return
    val plan = prompt.plan
    val colors = MaterialTheme.colorScheme

    var username by remember(prompt.id) {
        mutableStateOf(plan.usernamePrefill)
    }
    var password by remember(prompt.id) { mutableStateOf("") }
    var response by remember(prompt.id) { mutableStateOf("") }
    var passphrase by remember(prompt.id) { mutableStateOf("") }
    var saveEncrypted by remember(prompt.id) {
        mutableStateOf(plan.saveDefault)
    }

    val fields = plan.fields
    val valid =
        (OpenVpnAuth.Field.USERNAME !in fields ||
            username.isNotBlank()) &&
            (OpenVpnAuth.Field.PASSWORD !in fields ||
                password.isNotEmpty()) &&
            (OpenVpnAuth.Field.CHALLENGE_RESPONSE !in fields ||
                response.isNotBlank()) &&
            (OpenVpnAuth.Field.KEY_PASSPHRASE !in fields ||
                passphrase.isNotEmpty())

    fun submit() {
        if (!valid) return
        prompt.submit(
            OpenVpnAuth.PromptResult(
                username = username,
                password = password,
                response = response.trim(),
                keyPassphrase = passphrase,
                saveEncrypted = saveEncrypted,
            ),
        )
    }

    val title = when {
        OpenVpnAuth.Field.CHALLENGE_RESPONSE in fields &&
            fields.size == 1 -> "Verification code"
        fields == listOf(OpenVpnAuth.Field.KEY_PASSPHRASE) ->
            "Key passphrase"
        else -> "Sign in"
    }
    val primaryLabel = when {
        OpenVpnAuth.Field.CHALLENGE_RESPONSE in fields &&
            fields.size == 1 -> "Verify"
        else -> "Connect"
    }

    ModalBottomSheet(
        onDismissRequest = { prompt.cancel() },
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
        ),
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = colors.surfaceContainerLow,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Surface(
                    color = colors.primaryContainer,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(
                        NitrogenIcons.Lock,
                        contentDescription = null,
                        tint = colors.onPrimaryContainer,
                        modifier = Modifier
                            .padding(14.dp)
                            .size(26.dp),
                    )
                }
                Column(Modifier.weight(1f)) {
                    NitrogenText(
                        title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    NitrogenText(
                        prompt.profileName.ifBlank { "OpenVPN" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }

            if (plan.note.isNotBlank()) {
                NitrogenText(
                    plan.note,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.error,
                )
            }
            if (plan.challengeText.isNotBlank()) {
                Surface(
                    color = colors.surfaceContainerHigh,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    NitrogenText(
                        plan.challengeText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            val firstFocus = remember(prompt.id) { FocusRequester() }
            LaunchedEffect(prompt.id) {
                runCatching { firstFocus.requestFocus() }
            }
            var focusUsed = false
            fun focusModifier(): Modifier =
                if (!focusUsed) {
                    focusUsed = true
                    Modifier.focusRequester(firstFocus)
                } else {
                    Modifier
                }

            if (OpenVpnAuth.Field.USERNAME in fields) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { NitrogenText("Username") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .then(focusModifier()),
                )
            }
            if (OpenVpnAuth.Field.PASSWORD in fields) {
                SecretTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = "Password",
                    secretName = "password",
                    identityKey = prompt.id,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .then(focusModifier()),
                )
            }
            if (OpenVpnAuth.Field.CHALLENGE_RESPONSE in fields) {
                if (plan.challengeEcho) {
                    // Server said echo: OTP is shown while typing,
                    // tabular numerals, numeric keyboard.
                    OutlinedTextField(
                        value = response,
                        onValueChange = { response = it },
                        label = { NitrogenText("Verification code") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.medium,
                        textStyle = MaterialTheme.typography.bodyLarge
                            .copy(fontFeatureSettings = "tnum"),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            autoCorrectEnabled = false,
                            capitalization =
                                KeyboardCapitalization.None,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { submit() },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .then(focusModifier()),
                    )
                } else {
                    SecretTextField(
                        value = response,
                        onValueChange = { response = it },
                        label = "Verification code",
                        secretName = "verification code",
                        identityKey = prompt.id,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp)
                            .then(focusModifier()),
                    )
                }
            }
            if (OpenVpnAuth.Field.KEY_PASSPHRASE in fields) {
                SecretTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = "Key passphrase",
                    secretName = "key passphrase",
                    identityKey = prompt.id,
                    supportingText = {
                        NitrogenText("Unlocks this profile's client key")
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .then(focusModifier()),
                )
            }

            if (plan.allowSave) {
                Surface(
                    color = colors.surfaceContainerHigh,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 56.dp)
                            .clickable(role = Role.Checkbox) {
                                saveEncrypted = !saveEncrypted
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    ) {
                        Checkbox(
                            checked = saveEncrypted,
                            onCheckedChange = { saveEncrypted = it },
                        )
                        Column(Modifier.weight(1f)) {
                            NitrogenText(
                                "Save on this device (encrypted)",
                                style =
                                    MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            NitrogenText(
                                "Off = this session only. " +
                                    "One-time codes are never saved.",
                                style =
                                    MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(
                    text = "Cancel",
                    kind = PillKind.Outlined,
                    height = 54.dp,
                    modifier = Modifier.weight(1f),
                    onClick = { prompt.cancel() },
                )
                PillButton(
                    text = primaryLabel,
                    icon = NitrogenIcons.Lock,
                    height = 54.dp,
                    modifier = Modifier.weight(1f),
                    enabled = valid,
                    onClick = { submit() },
                )
            }
        }
    }
}
