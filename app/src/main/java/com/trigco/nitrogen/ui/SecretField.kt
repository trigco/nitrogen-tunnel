package com.trigco.nitrogen.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Shared secret fields (password / passphrase / token / private
 * key): every secret input in the app goes through here so the
 * show/hide behaviour cannot drift between Add, Settings, import
 * and export sheets.
 *
 * Rules, all surfaces:
 * - Default hidden. Visibility is plain [remember] state, never
 *   saveable, so closing a sheet/screen (or rotating) resets to
 *   hidden; clearing the value re-hides too. It is keyed by
 *   [identityKey] + secret name, so revealing one profile's or
 *   sheet instance's secret can never leak into another field
 *   that reuses the same composition slot.
 * - The eye lives in an always-present 48dp trailing slot, so
 *   toggling never shifts layout or changes field geometry.
 *   Tonal disc: surfaceContainerHigh when hidden,
 *   primaryContainer when visible — one accent, no hard colour.
 * - KeyboardType.Password with autocorrect and capitalisation
 *   off in both states, so the keyboard never flickers on toggle
 *   and secrets never enter the suggestion dictionary.
 */

@Composable
private fun SecretVisibilityToggle(
    visible: Boolean,
    secretName: String,
    enabled: Boolean = true,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surfaceContainerLow
            visible -> colors.primaryContainer
            else -> colors.surfaceContainerHigh
        },
        animationSpec = tween(180),
        label = "secretToggleContainer",
    )
    val content by animateColorAsState(
        targetValue = when {
            !enabled -> colors.onSurfaceVariant.copy(alpha = 0.38f)
            visible -> colors.onPrimaryContainer
            else -> colors.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "secretToggleContent",
    )
    IconButton(
        onClick = onToggle,
        enabled = enabled,
        modifier = Modifier
            .size(48.dp)
            .semantics {
                stateDescription = if (visible) "Visible" else "Hidden"
            },
    ) {
        Surface(
            color = container,
            contentColor = content,
            shape = CircleShape,
            modifier = Modifier.size(40.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Crossfade(
                    targetState = visible,
                    animationSpec = tween(150),
                    label = "secretToggleIcon",
                ) { shown ->
                    Icon(
                        imageVector = if (shown) {
                            NitrogenIcons.Eye
                        } else {
                            NitrogenIcons.EyeOff
                        },
                        contentDescription = if (shown) {
                            "Hide $secretName"
                        } else {
                            "Show $secretName"
                        },
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

/** Single-line secret: password, passphrase, proxy/SOCKS auth,
 *  .nit import/export password, owner admin token, ssh:// link. */
@Composable
fun SecretTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    secretName: String = "password",
    identityKey: Any? = null,
    enabled: Boolean = true,
    isError: Boolean = false,
    placeholder: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    colors: TextFieldColors? = null,
    shape: Shape? = null,
) {
    var visible by remember(identityKey, secretName) {
        mutableStateOf(false)
    }
    LaunchedEffect(value.isEmpty()) {
        if (value.isEmpty()) visible = false
    }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { NitrogenText(label, maxLines = 1, softWrap = false) },
        placeholder = placeholder,
        supportingText = supportingText,
        trailingIcon = {
            SecretVisibilityToggle(
                visible = visible,
                secretName = secretName,
                enabled = enabled,
                onToggle = { visible = !visible },
            )
        },
        enabled = enabled,
        isError = isError,
        singleLine = true,
        // Visible state still auto-fonts Bangla runs (Baloo Da 2);
        // hidden state stays masked dots.
        visualTransformation = if (visible) {
            BanglaVisualTransformation
        } else {
            PasswordVisualTransformation()
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false,
            capitalization = KeyboardCapitalization.None,
        ),
        shape = shape ?: MaterialTheme.shapes.medium,
        colors = colors ?: OutlinedTextFieldDefaults.colors(),
        modifier = modifier,
    )
}

/**
 * Multiline secret document (SSH private key, .ovpn config):
 * a prefilled value starts as a masked summary — dots, line
 * count, no content — and the eye reveals it for editing.
 * A blank field starts editable so paste/type works directly;
 * once the sheet closes and reopens the saved value is masked
 * again. Hidden state is read-only, so the summary can never
 * be edited into the real value by accident.
 */
@Composable
fun SecretMultilineField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    secretName: String = "secret",
    summaryNoun: String = "Saved",
    identityKey: Any? = null,
    enabled: Boolean = true,
    isError: Boolean = false,
    placeholder: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    colors: TextFieldColors? = null,
    shape: Shape? = null,
) {
    var visible by remember(identityKey, secretName) {
        mutableStateOf(value.isBlank())
    }
    val shown = visible || value.isBlank()
    val summary = remember(value, summaryNoun) {
        val lines = value.count { it == '\n' } + 1
        "••••••••••  $summaryNoun · $lines " +
            (if (lines == 1) "line" else "lines") +
            " — tap the eye to reveal"
    }
    OutlinedTextField(
        value = if (shown) value else summary,
        onValueChange = { if (shown) onValueChange(it) },
        label = { NitrogenText(label, maxLines = 1, softWrap = false) },
        placeholder = placeholder,
        supportingText = supportingText,
        trailingIcon = {
            SecretVisibilityToggle(
                visible = shown,
                secretName = secretName,
                enabled = enabled && value.isNotBlank(),
                onToggle = { visible = !shown },
            )
        },
        enabled = enabled,
        readOnly = !shown,
        isError = isError,
        // Typed/pasted Bangla auto-fonts Baloo Da 2 (identity
        // offset mapping; value itself never altered).
        visualTransformation = BanglaVisualTransformation,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            capitalization = KeyboardCapitalization.None,
        ),
        shape = shape ?: MaterialTheme.shapes.medium,
        colors = colors ?: OutlinedTextFieldDefaults.colors(),
        modifier = modifier,
    )
}
