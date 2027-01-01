package com.trigco.nitrogen.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trigco.nitrogen.model.ProfileIconSpec
import com.trigco.nitrogen.model.ProfileIcons
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.ui.theme.NitrogenFontFamily
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * DNS profile icon (owner design): Shield N on a tonal charcoal
 * disc, flag badge bottom-right. One geometry for every selected
 * type, so library rows and the Home selected-profile card read
 * as one system:
 *  - default / flag:XX — Shield N disc, squircle flag badge.
 *  - operator:ID — operator brand-colour disc with its short
 *    wordmark, Bangladesh flag badge.
 *  - resolver:ID / record:TYPE / proto:ID — designed glyph on a
 *    tonal pastel container disc (brand-tinted for resolvers,
 *    scheme container family for records/protocols; deep muted
 *    in dark, never a saturated block), the identity label under
 *    the glyph, and a small Shield N badge bottom-right so the
 *    Nitrogen identity stays present without competing with the
 *    glyph. Glyphs are drawn geometry, not brand logo artwork.
 *  - custom URL — image fills the disc edge-to-edge (tile-logo
 *    rule: no ring, no inset); shield+flag underneath while it
 *    loads and if it fails, never a blank disc.
 *
 * Disc: circle, charcoal tinted toward the scheme primary (same
 * family as NitrogenLogoPremium's tile, never a pure black slab),
 * mark at ~64% (soft-logo rule), 1dp outline hairline, soft
 * shadow. Flag badge: 42% of disc; shield badge on glyph discs:
 * 32%, smaller so the glyph stays the identity. Both carry a
 * surface-coloured cutout ring so they separate from the disc in
 * both themes, sitting on the disc's bottom-right edge. Press
 * shape is the caller's row; this icon is not itself tappable
 * and never changes shape.
 */
@Composable
fun ProfileIcon(
    profile: TunnelProfile,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
) {
    ProfileIcon(icon = profile.icon, size = size, modifier = modifier)
}

@Composable
fun ProfileIcon(
    icon: String,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
    /** Panel flag country override for shield/operator badge
     *  (default badge is Bangladesh). */
    flagCountryName: String? = null,
) {
    val spec = remember(icon) { ProfileIcons.parse(icon) }
    val description = when (spec) {
        is ProfileIconSpec.ShieldFlag -> "DNS profile, ${spec.countryName}"
        is ProfileIconSpec.Operator -> "DNS profile, ${spec.operator.name}"
        is ProfileIconSpec.Resolver -> "DNS profile, ${spec.resolver.name}"
        is ProfileIconSpec.Record ->
            "DNS profile, ${spec.record.type} record"
        is ProfileIconSpec.Proto -> "DNS profile, ${spec.proto.name}"
        is ProfileIconSpec.Custom -> "DNS profile, custom icon"
    }
    Box(
        modifier
            .size(size)
            .semantics { contentDescription = description },
    ) {
        when (spec) {
            is ProfileIconSpec.ShieldFlag -> ShieldDisc(size)
            is ProfileIconSpec.Operator -> OperatorDisc(spec, size)
            is ProfileIconSpec.Resolver -> ResolverDisc(spec, size)
            is ProfileIconSpec.Record -> RecordDisc(spec, size)
            is ProfileIconSpec.Proto -> ProtoDisc(spec, size)
            is ProfileIconSpec.Custom -> CustomDisc(spec.url, size)
        }
        // Badge bottom-right: flag on shield/operator discs,
        // small Shield N on glyph discs, none on a custom image
        // (the image is the whole identity).
        when (spec) {
            is ProfileIconSpec.ShieldFlag ->
                FlagBadge(
                    flagCountryName ?: spec.countryName,
                    size, Modifier.align(Alignment.BottomEnd),
                )
            is ProfileIconSpec.Operator ->
                FlagBadge(
                    flagCountryName ?: "Bangladesh",
                    size, Modifier.align(Alignment.BottomEnd),
                )
            is ProfileIconSpec.Resolver,
            is ProfileIconSpec.Record,
            is ProfileIconSpec.Proto ->
                ShieldBadge(size, Modifier.align(Alignment.BottomEnd))
            is ProfileIconSpec.Custom -> Unit
        }
    }
}

@Composable
private fun FlagBadge(country: String, size: Dp, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val badgeSize = size * 0.42f
    Box(
        modifier
            .offset(x = size * 0.03f, y = size * 0.03f)
            .shadow(2.dp, RoundedCornerShape(badgeSize * 0.38f))
            .clip(RoundedCornerShape(badgeSize * 0.38f))
            .background(colors.surface)
            .padding(2.dp),
    ) {
        PremiumFlag(country = country, size = badgeSize - 4.dp)
    }
}

/** Small Shield N badge for glyph discs (32% of disc). */
@Composable
private fun ShieldBadge(size: Dp, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val badgeSize = size * 0.32f
    val discTop = lerp(Color(0xFF2B2B2E), colors.primary, 0.45f)
    val discBottom = lerp(Color(0xFF141415), colors.tertiary, 0.30f)
    Box(
        modifier
            .offset(x = size * 0.03f, y = size * 0.03f)
            .shadow(2.dp, RoundedCornerShape(badgeSize * 0.38f))
            .clip(RoundedCornerShape(badgeSize * 0.38f))
            .background(colors.surface)
            .padding(2.dp),
    ) {
        Box(
            Modifier
                .size(badgeSize - 4.dp)
                .clip(RoundedCornerShape((badgeSize - 4.dp) * 0.34f))
                .background(
                    Brush.linearGradient(listOf(discTop, discBottom)),
                ),
            contentAlignment = Alignment.Center,
        ) {
            NitrogenLogoMark(size = (badgeSize - 4.dp) * 0.72f)
        }
    }
}

@Composable
private fun ShieldDisc(size: Dp) {
    val colors = MaterialTheme.colorScheme
    // Same tonal charcoal family as the logo tile, circular.
    val discTop = lerp(Color(0xFF2B2B2E), colors.primary, 0.45f)
    val discBottom = lerp(Color(0xFF141415), colors.tertiary, 0.30f)
    Box(
        Modifier
            .size(size)
            .shadow(3.dp, CircleShape)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(listOf(discTop, discBottom)),
            )
            .border(
                1.dp,
                colors.outline.copy(alpha = 0.35f),
                CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Soft mark small inside its disc (~64%), never cropped.
        NitrogenLogoMark(size = size * 0.64f)
    }
}

@Composable
private fun OperatorDisc(spec: ProfileIconSpec.Operator, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val brand = Color(
        android.graphics.Color.parseColor(spec.operator.brandColorHex),
    )
    val onBrand = Color(
        android.graphics.Color.parseColor(spec.operator.onBrandColorHex),
    )
    Box(
        Modifier
            .size(size)
            .shadow(3.dp, CircleShape)
            .clip(CircleShape)
            // Brand field, toned a step toward the scheme so it
            // sits in the tonal system instead of shouting.
            .background(lerp(brand, colors.surface, 0.08f))
            .border(
                1.dp,
                colors.outline.copy(alpha = 0.35f),
                CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = spec.operator.mark,
            fontFamily = NitrogenFontFamily,
            fontWeight = FontWeight.ExtraBold,
            fontSize = (size.value * 0.26f).sp,
            color = onBrand,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * Tonal glyph disc shared by resolver/record/proto: pastel
 * container fill (deep muted in dark), designed glyph over the
 * identity label, content lifted a step so the shield badge
 * never covers the label's last character. Label size scales
 * with its length so DNSKEY/AAAA fit the same disc as A/MX.
 */
@Composable
private fun GlyphDisc(
    size: Dp,
    fill: Color,
    glyphColor: Color,
    accentColor: Color,
    glyph: String,
    label: String,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(size)
            .shadow(3.dp, CircleShape)
            .clip(CircleShape)
            .background(fill)
            .border(
                1.dp,
                colors.outline.copy(alpha = 0.35f),
                CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.offset(y = -size * 0.10f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Canvas(Modifier.size(size * 0.36f)) {
                drawProfileGlyph(glyph, glyphColor, accentColor)
            }
            Text(
                text = label,
                fontFamily = NitrogenFontFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = (
                    size.value *
                        minOf(0.26f, 0.90f / label.length)
                    ).sp,
                lineHeight = (
                    size.value *
                        minOf(0.28f, 0.97f / label.length)
                    ).sp,
                color = glyphColor,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun ResolverDisc(spec: ProfileIconSpec.Resolver, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val brand = Color(
        android.graphics.Color.parseColor(spec.resolver.brandColorHex),
    )
    // Brand colour only tints the tonal surface; the glyph is
    // pulled toward onSurface so it keeps contrast in both
    // themes (darkened on pastel, lightened on deep muted).
    GlyphDisc(
        size = size,
        fill = lerp(colors.surfaceContainerHigh, brand, 0.30f),
        glyphColor = lerp(brand, colors.onSurface, 0.42f),
        accentColor = lerp(brand, colors.surface, 0.25f),
        glyph = spec.resolver.id,
        label = spec.resolver.mark,
    )
}

@Composable
private fun RecordDisc(spec: ProfileIconSpec.Record, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val (container, onContainer) = when (spec.record.family) {
        "address", "security" ->
            colors.primaryContainer to colors.onPrimaryContainer
        "name", "mail", "raw" ->
            colors.secondaryContainer to colors.onSecondaryContainer
        else ->
            colors.tertiaryContainer to colors.onTertiaryContainer
    }
    GlyphDisc(
        size = size,
        fill = lerp(container, colors.surface, 0.52f),
        glyphColor = onContainer,
        accentColor = lerp(colors.primary, onContainer, 0.35f),
        glyph = spec.record.type,
        label = spec.record.type,
    )
}

@Composable
private fun ProtoDisc(spec: ProfileIconSpec.Proto, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val (container, onContainer) = when (spec.proto.id) {
        "doh", "dnscrypt" ->
            colors.primaryContainer to colors.onPrimaryContainer
        "dot" ->
            colors.tertiaryContainer to colors.onTertiaryContainer
        else ->
            colors.secondaryContainer to colors.onSecondaryContainer
    }
    GlyphDisc(
        size = size,
        fill = lerp(container, colors.surface, 0.52f),
        glyphColor = onContainer,
        accentColor = lerp(colors.tertiary, onContainer, 0.35f),
        glyph = spec.proto.id,
        label = spec.proto.label,
    )
}

/**
 * Designed glyphs, drawn in a unit box: one distinct silhouette
 * per resolver/record/proto, geometric only (no emoji, no icon
 * font, no brand artwork). [color] is the deep/light on-disc
 * tone, [accent] its softer partner for two-tone marks.
 */
private fun DrawScope.drawProfileGlyph(
    glyph: String,
    color: Color,
    accent: Color,
) {
    val w = size.width
    val h = size.height
    val stroke = w * 0.10f
    fun line(x1: Float, y1: Float, x2: Float, y2: Float, c: Color = color) =
        drawLine(
            c, Offset(w * x1, h * y1), Offset(w * x2, h * y2),
            strokeWidth = stroke, cap = StrokeCap.Round,
        )
    fun ring(cx: Float, cy: Float, r: Float, c: Color = color) =
        drawCircle(
            c, w * r, Offset(w * cx, h * cy),
            style = Stroke(width = stroke),
        )
    fun dot(cx: Float, cy: Float, r: Float, c: Color = color) =
        drawCircle(c, w * r, Offset(w * cx, h * cy))
    fun arc(
        start: Float, sweep: Float, c: Color = color,
        cx: Float = 0.5f, cy: Float = 0.5f, r: Float = 0.36f,
    ) = drawArc(
        c, start, sweep, false,
        Offset(w * (cx - r), h * (cy - r)),
        Size(w * r * 2, h * r * 2),
        style = Stroke(width = stroke, cap = StrokeCap.Round),
    )
    fun shieldPath(): Path = Path().apply {
        moveTo(w * 0.5f, h * 0.08f)
        lineTo(w * 0.84f, h * 0.22f)
        lineTo(w * 0.84f, h * 0.52f)
        cubicTo(
            w * 0.84f, h * 0.76f, w * 0.68f, h * 0.88f,
            w * 0.5f, h * 0.94f,
        )
        cubicTo(
            w * 0.32f, h * 0.88f, w * 0.16f, h * 0.76f,
            w * 0.16f, h * 0.52f,
        )
        lineTo(w * 0.16f, h * 0.22f)
        close()
    }
    fun check(c: Color = color) {
        line(0.34f, 0.52f, 0.46f, 0.64f, c)
        line(0.46f, 0.64f, 0.68f, 0.36f, c)
    }
    fun globe() {
        ring(0.5f, 0.5f, 0.38f)
        line(0.12f, 0.5f, 0.88f, 0.5f)
        arc(-90f, 180f, accent, r = 0.38f)
        drawArc(
            accent, -90f, 180f, false,
            Offset(w * 0.32f, h * 0.12f), Size(w * 0.36f, h * 0.76f),
            style = Stroke(width = stroke * 0.8f),
        )
    }
    fun lock(checkMark: Boolean) {
        arc(180f, 180f, color, cy = 0.42f, r = 0.20f)
        drawRoundRect(
            color, Offset(w * 0.24f, h * 0.42f),
            Size(w * 0.52f, h * 0.44f),
            androidx.compose.ui.geometry.CornerRadius(w * 0.10f),
        )
        if (checkMark) {
            line(0.40f, 0.64f, 0.48f, 0.72f, accent)
            line(0.48f, 0.72f, 0.62f, 0.56f, accent)
        } else {
            dot(0.5f, 0.62f, 0.07f, accent)
        }
    }
    fun key() {
        ring(0.36f, 0.36f, 0.20f)
        line(0.50f, 0.50f, 0.84f, 0.84f)
        line(0.68f, 0.68f, 0.84f, 0.60f, accent)
        line(0.78f, 0.78f, 0.90f, 0.68f, accent)
    }
    fun aliasArrow(double: Boolean) {
        arc(140f, 220f, color, r = 0.32f)
        line(0.78f, 0.30f, 0.86f, 0.14f)
        line(0.78f, 0.30f, 0.62f, 0.24f)
        dot(0.5f, 0.5f, 0.08f, accent)
        if (double) arc(-40f, 140f, accent, r = 0.20f)
    }

    when (glyph) {
        // ---- resolvers ----
        "cloudflare" -> {
            dot(0.38f, 0.56f, 0.27f, color)
            dot(0.64f, 0.48f, 0.21f, accent)
            drawRoundRect(
                color, Offset(w * 0.14f, h * 0.54f),
                Size(w * 0.70f, h * 0.28f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.14f),
            )
        }
        "google" -> {
            val parts = listOf(
                Color(0xFF4285F4), Color(0xFFEA4335),
                Color(0xFFFBBC05), Color(0xFF34A853),
            )
            parts.forEachIndexed { i, c ->
                arc(-40f + i * 90f, 80f, c, r = 0.34f)
            }
            drawRect(
                Color(0xFF4285F4), Offset(w * 0.5f, h * 0.44f),
                Size(w * 0.36f, h * 0.13f),
            )
        }
        "quad9" -> {
            ring(0.5f, 0.40f, 0.28f)
            line(0.72f, 0.58f, 0.72f, 0.90f)
        }
        "adguard", "SPF" -> {
            drawPath(shieldPath(), color, style = Stroke(width = stroke))
            check(accent)
        }
        "opendns" -> {
            arc(-60f, 300f, color, r = 0.36f)
            dot(0.5f, 0.5f, 0.13f, accent)
        }
        "nextdns" -> {
            line(0.28f, 0.86f, 0.28f, 0.16f)
            line(0.28f, 0.16f, 0.68f, 0.86f, accent)
            line(0.68f, 0.86f, 0.68f, 0.16f)
            dot(0.84f, 0.16f, 0.07f)
        }
        "controld" -> {
            line(0.34f, 0.14f, 0.34f, 0.86f)
            arc(-90f, 180f, color, cx = 0.34f, r = 0.36f)
            dot(0.34f, 0.5f, 0.07f, accent)
        }
        "cleanbrowsing" -> {
            line(0.16f, 0.20f, 0.84f, 0.20f)
            line(0.28f, 0.42f, 0.72f, 0.42f, accent)
            line(0.40f, 0.64f, 0.60f, 0.64f)
            dot(0.5f, 0.86f, 0.07f, accent)
        }
        "mullvad" -> {
            val peaks = Path().apply {
                moveTo(w * 0.10f, h * 0.82f)
                lineTo(w * 0.34f, h * 0.30f)
                lineTo(w * 0.50f, h * 0.58f)
                lineTo(w * 0.66f, h * 0.30f)
                lineTo(w * 0.90f, h * 0.82f)
            }
            drawPath(peaks, color, style = Stroke(width = stroke, cap = StrokeCap.Round))
            dot(0.82f, 0.18f, 0.08f, accent)
        }
        "dnssb", "NS", "dns" -> globe()
        // ---- records ----
        "TXT" -> {
            line(0.18f, 0.26f, 0.82f, 0.26f)
            line(0.18f, 0.50f, 0.64f, 0.50f, accent)
            line(0.18f, 0.74f, 0.74f, 0.74f)
        }
        "NULL" -> {
            ring(0.5f, 0.5f, 0.36f)
            line(0.26f, 0.74f, 0.74f, 0.26f, accent)
        }
        "A", "AAAA" -> {
            line(0.16f, 0.46f, 0.5f, 0.16f)
            line(0.5f, 0.16f, 0.84f, 0.46f)
            line(0.28f, 0.40f, 0.28f, 0.84f, accent)
            line(0.72f, 0.40f, 0.72f, 0.84f, accent)
            line(0.28f, 0.84f, 0.72f, 0.84f, accent)
            if (glyph == "AAAA") {
                dot(0.5f, 0.56f, 0.06f)
                dot(0.5f, 0.72f, 0.06f)
            } else {
                dot(0.5f, 0.64f, 0.07f)
            }
        }
        "CNAME" -> aliasArrow(double = false)
        "DNAME" -> aliasArrow(double = true)
        "MX" -> {
            drawRoundRect(
                color, Offset(w * 0.12f, h * 0.24f),
                Size(w * 0.76f, h * 0.52f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.08f),
                style = Stroke(width = stroke),
            )
            line(0.16f, 0.30f, 0.5f, 0.58f, accent)
            line(0.84f, 0.30f, 0.5f, 0.58f, accent)
        }
        "SVCB" -> {
            ring(0.36f, 0.5f, 0.24f)
            ring(0.64f, 0.5f, 0.24f, accent)
            dot(0.5f, 0.5f, 0.07f)
        }
        "SRV" -> {
            line(0.5f, 0.24f, 0.24f, 0.72f, accent)
            line(0.5f, 0.24f, 0.76f, 0.72f, accent)
            line(0.24f, 0.72f, 0.76f, 0.72f, accent)
            dot(0.5f, 0.22f, 0.11f)
            dot(0.22f, 0.74f, 0.11f)
            dot(0.78f, 0.74f, 0.11f)
        }
        "HTTPS", "doh" -> lock(checkMark = false)
        "TLSA", "dot" -> lock(checkMark = true)
        "SOA" -> {
            ring(0.5f, 0.42f, 0.28f)
            dot(0.5f, 0.42f, 0.10f, accent)
            line(0.36f, 0.66f, 0.28f, 0.90f)
            line(0.64f, 0.66f, 0.72f, 0.90f)
        }
        "PTR" -> {
            arc(-30f, 240f, color, r = 0.32f)
            line(0.20f, 0.34f, 0.14f, 0.16f)
            line(0.20f, 0.34f, 0.38f, 0.30f)
            dot(0.5f, 0.5f, 0.08f, accent)
        }
        "CAA" -> {
            ring(0.5f, 0.40f, 0.26f)
            check(accent)
            line(0.38f, 0.62f, 0.30f, 0.90f)
            line(0.62f, 0.62f, 0.70f, 0.90f)
        }
        "DNSKEY", "dnscrypt" -> key()
        "DS" -> {
            ring(0.38f, 0.38f, 0.22f)
            ring(0.62f, 0.62f, 0.22f, accent)
        }
        "SSHFP" -> {
            arc(-90f, 270f, color, r = 0.36f)
            arc(-90f, 270f, accent, r = 0.24f)
            arc(-90f, 270f, color, r = 0.12f)
        }
        "RRSIG" -> {
            val wave = Path().apply {
                moveTo(w * 0.12f, h * 0.62f)
                cubicTo(
                    w * 0.30f, h * 0.18f, w * 0.42f, h * 0.18f,
                    w * 0.50f, h * 0.52f,
                )
                cubicTo(
                    w * 0.58f, h * 0.84f, w * 0.72f, h * 0.84f,
                    w * 0.88f, h * 0.38f,
                )
            }
            drawPath(wave, color, style = Stroke(width = stroke, cap = StrokeCap.Round))
            line(0.16f, 0.86f, 0.84f, 0.86f, accent)
        }
        "NAPTR" -> {
            val diamond = Path().apply {
                moveTo(w * 0.5f, h * 0.10f)
                lineTo(w * 0.86f, h * 0.5f)
                lineTo(w * 0.5f, h * 0.90f)
                lineTo(w * 0.14f, h * 0.5f)
                close()
            }
            drawPath(diamond, color, style = Stroke(width = stroke))
            dot(0.5f, 0.5f, 0.09f, accent)
        }
        "CERT" -> {
            drawRoundRect(
                color, Offset(w * 0.20f, h * 0.12f),
                Size(w * 0.60f, h * 0.76f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.08f),
                style = Stroke(width = stroke),
            )
            line(0.34f, 0.34f, 0.66f, 0.34f, accent)
            line(0.34f, 0.50f, 0.58f, 0.50f, accent)
            dot(0.62f, 0.72f, 0.09f)
        }
        "HINFO" -> {
            ring(0.5f, 0.5f, 0.38f)
            dot(0.5f, 0.30f, 0.07f, accent)
            line(0.5f, 0.46f, 0.5f, 0.72f)
        }
        "LOC" -> {
            val pin = Path().apply {
                moveTo(w * 0.5f, h * 0.94f)
                cubicTo(
                    w * 0.20f, h * 0.62f, w * 0.16f, h * 0.46f,
                    w * 0.16f, h * 0.36f,
                )
                cubicTo(
                    w * 0.16f, h * 0.16f, w * 0.32f, h * 0.06f,
                    w * 0.5f, h * 0.06f,
                )
                cubicTo(
                    w * 0.68f, h * 0.06f, w * 0.84f, h * 0.16f,
                    w * 0.84f, h * 0.36f,
                )
                cubicTo(
                    w * 0.84f, h * 0.46f, w * 0.80f, h * 0.62f,
                    w * 0.5f, h * 0.94f,
                )
                close()
            }
            drawPath(pin, color, style = Stroke(width = stroke))
            dot(0.5f, 0.38f, 0.11f, accent)
        }
        // ---- protocols ----
        "doq" -> {
            arc(-50f, 300f, color, r = 0.38f)
            val bolt = Path().apply {
                moveTo(w * 0.56f, h * 0.16f)
                lineTo(w * 0.34f, h * 0.54f)
                lineTo(w * 0.50f, h * 0.54f)
                lineTo(w * 0.42f, h * 0.84f)
                lineTo(w * 0.68f, h * 0.44f)
                lineTo(w * 0.52f, h * 0.44f)
                close()
            }
            drawPath(bolt, accent)
        }
        else -> globe()
    }
}

@Composable
private fun CustomDisc(url: String, size: Dp) {
    var bitmap by remember(url) {
        mutableStateOf(CustomIconCache.get(url))
    }
    LaunchedEffect(url) {
        if (bitmap == null) {
            bitmap = CustomIconCache.load(url)
        }
    }
    Box(Modifier.size(size)) {
        // Underlay: shield disc until (and unless) the image
        // arrives — loading and failure both keep a real icon.
        ShieldDisc(size)
        bitmap?.let { image ->
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .shadow(3.dp, CircleShape)
                    .clip(CircleShape),
            )
        }
    }
}

/**
 * Custom icon fetch without a new dependency (APK stays small):
 * https only (enforced again here), 256 KB cap, bounds-checked
 * decode down to icon size, small in-memory cache. Failures are
 * silent and cached for the session so a dead URL is not
 * refetched on every recomposition/scroll.
 */
private object CustomIconCache {
    private const val MAX_BYTES = 256 * 1024
    private const val MAX_ENTRIES = 32
    private val cache = LinkedHashMap<String, ImageBitmap?>()

    fun get(url: String): ImageBitmap? = synchronized(cache) {
        cache[url]
    }

    suspend fun load(url: String): ImageBitmap? {
        if (!ProfileIcons.isValidCustomIconUrl(url)) return null
        synchronized(cache) {
            if (cache.containsKey(url)) return cache[url]
        }
        val bitmap = withContext(Dispatchers.IO) {
            runCatching { fetch(url) }.getOrNull()
        }
        synchronized(cache) {
            if (cache.size >= MAX_ENTRIES) {
                cache.remove(cache.keys.first())
            }
            cache[url] = bitmap
        }
        return bitmap
    }

    private fun fetch(url: String): ImageBitmap? {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 6_000
            conn.readTimeout = 6_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept", "image/*")
            if (conn.responseCode !in 200..299) return null
            // Redirects must stay https.
            if (!conn.url.protocol.equals("https", ignoreCase = true)) {
                return null
            }
            val bytes = conn.inputStream.use { input ->
                val buffer = ByteArray(MAX_BYTES + 1)
                var total = 0
                while (total <= MAX_BYTES) {
                    val read = input.read(
                        buffer, total, buffer.size - total,
                    )
                    if (read < 0) break
                    total += read
                }
                if (total > MAX_BYTES) return null
                buffer.copyOf(total)
            }
            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null
            }
            var sample = 1
            while (
                bounds.outWidth / (sample * 2) >= 192 &&
                bounds.outHeight / (sample * 2) >= 192
            ) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
            }
            return BitmapFactory
                .decodeByteArray(bytes, 0, bytes.size, options)
                ?.asImageBitmap()
        } finally {
            conn.disconnect()
        }
    }
}
