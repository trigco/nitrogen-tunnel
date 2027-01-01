package com.trigco.nitrogen.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.trigco.nitrogen.core.ServerIdentity
import com.trigco.nitrogen.core.ServerIdentityParser
import com.trigco.nitrogen.model.ProfileIconSpec
import com.trigco.nitrogen.model.ProfileIcons

/**
 * Subscription server row icon: one equal-geometry system for
 * every row (44dp disc, protocol badge bottom-right), so a
 * list never jumps between flag, fallback and override rows.
 *
 * Disc resolution, first match wins:
 *  1. Panel icon override ([panelIcon], the `icon` field of a
 *     panel `xraySubscriptions[]` entry) — same contract as
 *     profile icons: "flag:XX" draws that vector flag disc,
 *     "shield" / "default-shield-flag" the Shield N disc,
 *     "operator:ID" / "resolver:ID" / "record:TYPE" /
 *     "proto:ID" / "custom:https://…" render through
 *     [ProfileIcon]. An unrecognised override is ignored and
 *     auto-detection runs — a bad panel value never blanks or
 *     mislabels a row.
 *  2. Country parsed from the server name (emoji flag decoded
 *     to ISO, country/city text, ISO token — see
 *     [ServerIdentityParser]) drawn as the vector
 *     [PremiumFlag] squircle, same disc as default-server rows.
 *  3. Shield N on the tonal charcoal squircle (logo-tile
 *     geometry, mark at ~64%) when no country is known.
 *
 * Badge: designed protocol glyph (VLESS/VMess/Trojan/
 * Shadowsocks/Hysteria2/SOCKS) on a tonal container disc with
 * a surface cutout ring, 42% of the disc like ProfileIcon's
 * flag badge. Glyphs are drawn geometry — no emoji, no icon
 * font, no brand artwork. Dark and light both come from the
 * scheme container families, never a saturated block.
 */
@Composable
fun SubscriptionServerIcon(
    identity: ServerIdentity,
    protocol: String,
    panelIcon: String = "",
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val override = remember(panelIcon) { panelOverride(panelIcon) }
    val protoLabel = protocolLabel(protocol)
    val description = when {
        override != null -> "$protoLabel server, panel icon"
        identity.countryName != null ->
            "${identity.countryName}, $protoLabel"
        else -> "$protoLabel server"
    }
    Box(
        modifier
            .size(size)
            .semantics { contentDescription = description },
    ) {
        when {
            override is PanelOverride.Flag ->
                PremiumFlag(country = override.countryName, size = size)
            override is PanelOverride.Profile ->
                ProfileIcon(icon = override.spec, size = size)
            override is PanelOverride.Shield ->
                ShieldSquircle(size)
            identity.countryName != null ->
                PremiumFlag(country = identity.countryName, size = size)
            else -> ShieldSquircle(size)
        }
        ProtocolBadge(
            protocol = protocol,
            size = size,
            modifier = Modifier.align(Alignment.BottomEnd),
        )
    }
}

/** Convenience: parse [serverName] then draw. */
@Composable
fun SubscriptionServerIcon(
    serverName: String,
    protocol: String,
    panelIcon: String = "",
    size: Dp = 44.dp,
    modifier: Modifier = Modifier,
) {
    val identity = remember(serverName) {
        ServerIdentityParser.parse(serverName)
    }
    SubscriptionServerIcon(identity, protocol, panelIcon, size, modifier)
}

fun protocolLabel(protocol: String): String = when (protocol) {
    "shadowsocks" -> "Shadowsocks"
    "hysteria" -> "Hysteria2"
    "socks" -> "SOCKS"
    else -> protocol.uppercase()
}

private sealed interface PanelOverride {
    data class Flag(val countryName: String) : PanelOverride
    data object Shield : PanelOverride
    data class Profile(val spec: String) : PanelOverride
}

/**
 * Validate a panel override. Blank or unrecognised -> null
 * (auto-detect). ProfileIcons.parse collapses unknown values
 * to the Bangladesh shield-flag default, so an explicit
 * shield/flag:BD is distinguished from garbage by the raw text.
 */
private fun panelOverride(raw: String): PanelOverride? {
    val value = raw.trim()
    if (value.isEmpty()) return null
    val lower = value.lowercase()
    if (lower in setOf("shield", "shield-flag", "default-shield-flag")) {
        return PanelOverride.Shield
    }
    return when (val spec = ProfileIcons.parse(value)) {
        is ProfileIconSpec.ShieldFlag ->
            // parse() only reaches ShieldFlag for flag:XX here;
            // flag:BD is a real override, anything else that
            // collapsed to the default is garbage -> auto.
            if (lower.startsWith("flag:")) {
                PanelOverride.Flag(spec.countryName)
            } else {
                null
            }
        else -> PanelOverride.Profile(ProfileIcons.sanitize(value))
    }
}

/** Shield N fallback: tonal charcoal squircle, mark ~64%. */
@Composable
private fun ShieldSquircle(size: Dp) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(size * 0.32f)
    val discTop = lerp(Color(0xFF2B2B2E), colors.primary, 0.45f)
    val discBottom = lerp(Color(0xFF141415), colors.tertiary, 0.30f)
    Box(
        Modifier
            .size(size)
            .shadow(3.dp, shape)
            .clip(shape)
            .background(
                Brush.linearGradient(listOf(discTop, discBottom)),
            )
            .border(
                1.dp,
                colors.outline.copy(alpha = 0.35f),
                shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        NitrogenLogoMark(size = size * 0.64f)
    }
}

/**
 * Protocol badge: tonal container disc (pastel in light, deep
 * muted in dark via the scheme), surface cutout ring so it
 * separates from flag and shield discs in both themes.
 */
@Composable
private fun ProtocolBadge(
    protocol: String,
    size: Dp,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val (container, onContainer) = when (protocol) {
        "vless", "hysteria" ->
            colors.primaryContainer to colors.onPrimaryContainer
        "vmess", "socks" ->
            colors.secondaryContainer to colors.onSecondaryContainer
        else ->
            colors.tertiaryContainer to colors.onTertiaryContainer
    }
    val badgeSize = size * 0.42f
    Box(
        modifier
            .offset(x = size * 0.03f, y = size * 0.03f)
            .shadow(2.dp, CircleShape)
            .clip(CircleShape)
            // Cutout matches the subscription card tier the
            // rows sit on, so the ring reads as separation,
            // not a halo, in both themes.
            .background(colors.surfaceContainerLow)
            .padding(2.dp),
    ) {
        Box(
            Modifier
                .size(badgeSize - 4.dp)
                .clip(CircleShape)
                .background(lerp(container, colors.surfaceContainerLow, 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size((badgeSize - 4.dp) * 0.62f)) {
                drawProtocolGlyph(
                    protocol,
                    onContainer,
                    lerp(colors.primary, onContainer, 0.35f),
                )
            }
        }
    }
}

/**
 * One distinct silhouette per protocol, unit-box geometry in
 * the same stroke language as ProfileIcon's glyphs:
 *  - vless: single V chevron with a node dot.
 *  - vmess: double V (the extra layer VMess carries).
 *  - trojan: helmet dome with crest slit.
 *  - shadowsocks: paper plane.
 *  - hysteria: lightning bolt (its speed identity).
 *  - socks: socket — two prongs over an arc.
 */
private fun DrawScope.drawProtocolGlyph(
    protocol: String,
    color: Color,
    accent: Color,
) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.13f
    fun line(
        x1: Float, y1: Float, x2: Float, y2: Float,
        c: Color = color,
    ) = drawLine(
        c, Offset(w * x1, h * y1), Offset(w * x2, h * y2),
        strokeWidth = stroke, cap = StrokeCap.Round,
    )
    fun dot(cx: Float, cy: Float, r: Float, c: Color = color) =
        drawCircle(c, w * r, Offset(w * cx, h * cy))

    when (protocol) {
        "vless" -> {
            line(0.18f, 0.22f, 0.5f, 0.78f)
            line(0.5f, 0.78f, 0.82f, 0.22f)
            dot(0.5f, 0.30f, 0.09f, accent)
        }
        "vmess" -> {
            line(0.14f, 0.16f, 0.5f, 0.62f)
            line(0.5f, 0.62f, 0.86f, 0.16f)
            line(0.28f, 0.52f, 0.5f, 0.86f, accent)
            line(0.5f, 0.86f, 0.72f, 0.52f, accent)
        }
        "trojan" -> {
            val dome = Path().apply {
                moveTo(w * 0.16f, h * 0.86f)
                lineTo(w * 0.16f, h * 0.52f)
                cubicTo(
                    w * 0.16f, h * 0.24f, w * 0.32f, h * 0.12f,
                    w * 0.5f, h * 0.12f,
                )
                cubicTo(
                    w * 0.68f, h * 0.12f, w * 0.84f, h * 0.24f,
                    w * 0.84f, h * 0.52f,
                )
                lineTo(w * 0.84f, h * 0.86f)
            }
            drawPath(
                dome, color,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            line(0.5f, 0.34f, 0.5f, 0.86f, accent)
            line(0.16f, 0.86f, 0.84f, 0.86f)
        }
        "shadowsocks" -> {
            val plane = Path().apply {
                moveTo(w * 0.10f, h * 0.52f)
                lineTo(w * 0.90f, h * 0.14f)
                lineTo(w * 0.62f, h * 0.88f)
                lineTo(w * 0.44f, h * 0.62f)
                close()
            }
            drawPath(
                plane, color,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            line(0.44f, 0.62f, 0.90f, 0.14f, accent)
        }
        "hysteria" -> {
            val bolt = Path().apply {
                moveTo(w * 0.58f, h * 0.06f)
                lineTo(w * 0.30f, h * 0.56f)
                lineTo(w * 0.48f, h * 0.56f)
                lineTo(w * 0.40f, h * 0.94f)
                lineTo(w * 0.72f, h * 0.42f)
                lineTo(w * 0.54f, h * 0.42f)
                close()
            }
            drawPath(bolt, color)
            dot(0.82f, 0.82f, 0.07f, accent)
        }
        "socks" -> {
            line(0.36f, 0.12f, 0.36f, 0.40f)
            line(0.64f, 0.12f, 0.64f, 0.40f, accent)
            drawArc(
                color, 0f, 180f, false,
                Offset(w * 0.18f, h * 0.24f),
                Size(w * 0.64f, h * 0.64f),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            line(0.5f, 0.88f, 0.5f, 0.96f)
        }
        else -> {
            // Unknown protocol: globe ring, never blank.
            drawCircle(
                color, w * 0.38f, Offset(w * 0.5f, h * 0.5f),
                style = Stroke(width = stroke),
            )
            line(0.12f, 0.5f, 0.88f, 0.5f, accent)
        }
    }
}
