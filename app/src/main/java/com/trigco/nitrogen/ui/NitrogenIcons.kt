package com.trigco.nitrogen.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Nitrogen custom icon set (v0.8.9) — replaces every stock Material
 * icon in the UI. One visual language, matched to the Shield N mark:
 * filled rounded forms, thick round-cap strokes (never thin outline),
 * duotone depth via a 35% alpha under-shape, and shield/tray/node
 * motifs for download, update, resolvers and power. All glyphs are
 * drawn on the 24dp grid with ~2dp optical padding so they sit
 * consistently in badges, chips, nav and buttons at 16–26dp.
 *
 * Tinting: paths are black with alpha; [androidx.compose.material3.Icon]
 * applies the tint as a SrcIn color filter, so duotone alpha survives
 * and every icon takes the current M3 content color.
 *
 * Visibility floor (v0.8.25, owner: bottom-nav icons looked low-res /
 * washed, esp. Resolvers + Settings): duotone under-shapes were drawn
 * at 0.3-0.45 alpha, which over an unselected onSurfaceVariant tint
 * nearly vanished. Helpers now remap alpha into a crisp range
 * (fill 0.55-1.0, stroke 0.6-1.0) so every glyph stays fresh and
 * readable at 16-26dp in light/dark/dynamic, duotone intact.
 */
object NitrogenIcons {

    // -----------------------------------------------------------------
    // Builder helpers
    // -----------------------------------------------------------------

    private fun icon(
        name: String,
        block: ImageVector.Builder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build()

    private fun ImageVector.Builder.fill(
        alpha: Float = 1f,
        block: PathBuilder.() -> Unit,
    ) {
        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 0.55f + 0.45f * alpha,
            pathBuilder = block,
        )
    }

    /** Filled shape with punched-out holes (even-odd subpaths). */
    private fun ImageVector.Builder.fillCutout(
        alpha: Float = 1f,
        block: PathBuilder.() -> Unit,
    ) {
        path(
            fill = SolidColor(Color.Black),
            fillAlpha = 0.55f + 0.45f * alpha,
            pathFillType = PathFillType.EvenOdd,
            pathBuilder = block,
        )
    }

    private fun ImageVector.Builder.stroke(
        width: Float = 2.6f,
        alpha: Float = 1f,
        block: PathBuilder.() -> Unit,
    ) {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeAlpha = 0.6f + 0.4f * alpha,
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }

    private fun PathBuilder.rrect(x: Float, y: Float, w: Float, h: Float, r: Float) {
        moveTo(x + r, y)
        horizontalLineTo(x + w - r)
        quadTo(x + w, y, x + w, y + r)
        verticalLineTo(y + h - r)
        quadTo(x + w, y + h, x + w - r, y + h)
        horizontalLineTo(x + r)
        quadTo(x, y + h, x, y + h - r)
        verticalLineTo(y + r)
        quadTo(x, y, x + r, y)
        close()
    }

    private fun PathBuilder.circ(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, true, true, cx + r, cy)
        arcTo(r, r, 0f, true, true, cx - r, cy)
        close()
    }

    /** Shield silhouette centred on [cx], top edge at [top]. */
    private fun PathBuilder.shield(cx: Float, top: Float, w: Float, h: Float) {
        val l = cx - w / 2f
        val r = cx + w / 2f
        moveTo(cx, top)
        curveTo(cx + w * 0.22f, top + h * 0.08f, r - w * 0.06f, top + h * 0.10f, r, top + h * 0.12f)
        verticalLineTo(top + h * 0.48f)
        curveTo(r, top + h * 0.76f, cx + w * 0.28f, top + h * 0.92f, cx, top + h)
        curveTo(cx - w * 0.28f, top + h * 0.92f, l, top + h * 0.76f, l, top + h * 0.48f)
        verticalLineTo(top + h * 0.12f)
        curveTo(l + w * 0.06f, top + h * 0.10f, cx - w * 0.22f, top + h * 0.08f, cx, top)
        close()
    }

    private fun PathBuilder.star(cx: Float, cy: Float, outer: Float, inner: Float) {
        for (i in 0 until 10) {
            val radius = if (i % 2 == 0) outer else inner
            val angle = -PI / 2 + i * PI / 5
            val x = cx + (radius * cos(angle)).toFloat()
            val y = cy + (radius * sin(angle)).toFloat()
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }

    /** Four-point sparkle (cookie-star) centred on [cx], [cy]. */
    private fun PathBuilder.sparkle(cx: Float, cy: Float, r: Float) {
        val waist = r * 0.28f
        moveTo(cx, cy - r)
        quadTo(cx + waist, cy - waist, cx + r, cy)
        quadTo(cx + waist, cy + waist, cx, cy + r)
        quadTo(cx - waist, cy + waist, cx - r, cy)
        quadTo(cx - waist, cy - waist, cx, cy - r)
        close()
    }

    // -----------------------------------------------------------------
    // Navigation
    // -----------------------------------------------------------------

    /** House whose door is a shield arch. */
    val Home: ImageVector by lazy {
        icon("NitrogenHome") {
            fillCutout {
                moveTo(12f, 3.2f)
                lineTo(20.2f, 10.4f)
                quadTo(20.6f, 10.8f, 20.6f, 11.4f)
                verticalLineTo(19.2f)
                quadTo(20.6f, 20.4f, 19.4f, 20.4f)
                horizontalLineTo(4.6f)
                quadTo(3.4f, 20.4f, 3.4f, 19.2f)
                verticalLineTo(11.4f)
                quadTo(3.4f, 10.8f, 3.8f, 10.4f)
                close()
                // Shield-arch door hole.
                moveTo(9.6f, 20.4f)
                verticalLineTo(14.6f)
                quadTo(9.6f, 12.6f, 12f, 12.6f)
                quadTo(14.4f, 12.6f, 14.4f, 14.6f)
                verticalLineTo(20.4f)
                close()
            }
            fill(0.35f) { circ(17.6f, 5.4f, 1.7f) }
        }
    }

    /** Stacked record cards with payload dots. */
    val Records: ImageVector by lazy {
        icon("NitrogenRecords") {
            fill(0.35f) { rrect(6.5f, 3.4f, 14f, 13f, 3.4f) }
            fillCutout {
                rrect(3.4f, 7.6f, 14f, 13f, 3.4f)
                circ(7.6f, 12.4f, 1.5f)
                rrect(10.2f, 11.3f, 4.6f, 2.2f, 1.1f)
                rrect(6.1f, 15.8f, 8.6f, 2.2f, 1.1f)
            }
        }
    }

    /** Resolver nodes orbiting a core — DNS failover constellation. */
    val Resolvers: ImageVector by lazy {
        icon("NitrogenResolvers") {
            stroke(width = 2.7f, alpha = 0.55f) {
                moveTo(12f, 12f); lineTo(5.2f, 5.6f)
                moveTo(12f, 12f); lineTo(18.8f, 6.4f)
                moveTo(12f, 12f); lineTo(17.4f, 18.4f)
                moveTo(12f, 12f); lineTo(5.6f, 17.8f)
            }
            fill(0.4f) {
                circ(5.2f, 5.6f, 2.3f)
                circ(18.8f, 6.4f, 2.3f)
                circ(17.4f, 18.4f, 2.3f)
                circ(5.6f, 17.8f, 2.3f)
            }
            fillCutout {
                circ(12f, 12f, 4.4f)
                circ(12f, 12f, 1.7f)
            }
        }
    }

    /** Expressive sliders: thick tracks, chunky knobs. */
    val Settings: ImageVector by lazy {
        icon("NitrogenSettings") {
            fill(0.35f) {
                rrect(3.2f, 5.4f, 17.6f, 3f, 1.5f)
                rrect(3.2f, 10.5f, 17.6f, 3f, 1.5f)
                rrect(3.2f, 15.6f, 17.6f, 3f, 1.5f)
            }
            fillCutout {
                circ(16.4f, 6.9f, 3f); circ(16.4f, 6.9f, 1.2f)
                circ(7.6f, 12f, 3f); circ(7.6f, 12f, 1.2f)
                circ(13.8f, 17.1f, 3f); circ(13.8f, 17.1f, 1.2f)
            }
        }
    }

    /** Log scroll: rounded sheet, event lines, live dot. */
    val Logs: ImageVector by lazy {
        icon("NitrogenLogs") {
            fillCutout(alpha = 0.85f) {
                rrect(4.6f, 2.8f, 14.8f, 18.4f, 4f)
                rrect(7.4f, 6.6f, 9.2f, 2.3f, 1.15f)
                rrect(7.4f, 10.9f, 6.4f, 2.3f, 1.15f)
                rrect(7.4f, 15.2f, 7.8f, 2.3f, 1.15f)
            }
            fill { circ(17.9f, 17.9f, 2.6f) }
        }
    }

    // -----------------------------------------------------------------
    // Core actions
    // -----------------------------------------------------------------

    /** Power: thick broken ring + stem, shield-notch gap at top. */
    val Power: ImageVector by lazy {
        icon("NitrogenPower") {
            stroke(width = 3.1f) {
                moveTo(7.2f, 6.4f)
                arcTo(7.6f, 7.6f, 0f, true, false, 16.8f, 6.4f)
            }
            fill { rrect(10.5f, 2.6f, 3f, 8.6f, 1.5f) }
        }
    }

    /** Download arrow landing in a shield tray. */
    val Download: ImageVector by lazy {
        icon("NitrogenDownload") {
            fill {
                rrect(10.4f, 2.8f, 3.2f, 8.4f, 1.6f)
                moveTo(12f, 16.4f)
                lineTo(6.2f, 10.2f)
                quadTo(5.6f, 9.5f, 6.5f, 9.5f)
                horizontalLineTo(17.5f)
                quadTo(18.4f, 9.5f, 17.8f, 10.2f)
                close()
            }
            stroke(width = 2.9f, alpha = 0.45f) {
                moveTo(4.2f, 15.4f)
                verticalLineTo(18.2f)
                quadTo(4.2f, 21f, 12f, 21.6f)
                quadTo(19.8f, 21f, 19.8f, 18.2f)
                verticalLineTo(15.4f)
            }
        }
    }

    /** Upload arrow rising out of the shield tray. */
    val Upload: ImageVector by lazy {
        icon("NitrogenUpload") {
            fill {
                rrect(10.4f, 8.6f, 3.2f, 8.4f, 1.6f)
                moveTo(12f, 2.8f)
                lineTo(17.8f, 9f)
                quadTo(18.4f, 9.7f, 17.5f, 9.7f)
                horizontalLineTo(6.5f)
                quadTo(5.6f, 9.7f, 6.2f, 9f)
                close()
            }
            stroke(width = 2.9f, alpha = 0.45f) {
                moveTo(4.2f, 15.4f)
                verticalLineTo(18.2f)
                quadTo(4.2f, 21f, 12f, 21.6f)
                quadTo(19.8f, 21f, 19.8f, 18.2f)
                verticalLineTo(15.4f)
            }
        }
    }

    /** Export: arrow leaving a profile box, up-right. */
    val Export: ImageVector by lazy {
        icon("NitrogenExport") {
            stroke(width = 2.8f, alpha = 0.45f) {
                moveTo(13.6f, 5.2f)
                horizontalLineTo(6.4f)
                quadTo(3.6f, 5.2f, 3.6f, 8f)
                verticalLineTo(17.6f)
                quadTo(3.6f, 20.4f, 6.4f, 20.4f)
                horizontalLineTo(16f)
                quadTo(18.8f, 20.4f, 18.8f, 17.6f)
                verticalLineTo(11.6f)
            }
            fill {
                moveTo(20.6f, 3.4f)
                lineTo(13.4f, 10.6f)
                lineTo(15.6f, 12.8f)
                lineTo(20.6f, 7.8f)
                close()
                rrect(13.8f, 3.4f, 6.8f, 3f, 1.5f)
                rrect(17.6f, 3.4f, 3f, 6.8f, 1.5f)
            }
        }
    }

    /** Import: arrow dropping into the profile box. */
    val Import: ImageVector by lazy {
        icon("NitrogenImport") {
            stroke(width = 2.8f, alpha = 0.45f) {
                moveTo(4.2f, 13.8f)
                verticalLineTo(17.8f)
                quadTo(4.2f, 20.6f, 7f, 20.6f)
                horizontalLineTo(17f)
                quadTo(19.8f, 20.6f, 19.8f, 17.8f)
                verticalLineTo(13.8f)
            }
            fill {
                rrect(10.4f, 2.8f, 3.2f, 8f, 1.6f)
                moveTo(12f, 15.8f)
                lineTo(6.4f, 9.8f)
                quadTo(5.8f, 9.1f, 6.7f, 9.1f)
                horizontalLineTo(17.3f)
                quadTo(18.2f, 9.1f, 17.6f, 9.8f)
                close()
            }
        }
    }

    /**
     * Update (v0.8.15 redesign): a bold upward arrow rising out of
     * an arch tray with a sparkle — "new version landing" — instead
     * of the old generic chasing-arcs glyph that read as refresh.
     * Duotone: tray at 35% alpha, arrow + sparkle solid.
     */
    val Update: ImageVector by lazy {
        icon("NitrogenUpdate") {
            // Arch tray the update lands in.
            fill(0.35f) {
                moveTo(3.4f, 15.2f)
                quadTo(3.4f, 20.6f, 8.8f, 20.6f)
                horizontalLineTo(15.2f)
                quadTo(20.6f, 20.6f, 20.6f, 15.2f)
                verticalLineTo(13.4f)
                horizontalLineTo(17.4f)
                verticalLineTo(15.2f)
                quadTo(17.4f, 17.4f, 15.2f, 17.4f)
                horizontalLineTo(8.8f)
                quadTo(6.6f, 17.4f, 6.6f, 15.2f)
                verticalLineTo(13.4f)
                horizontalLineTo(3.4f)
                close()
            }
            // Rising arrow.
            fill {
                rrect(10.3f, 8.6f, 3.4f, 7.6f, 1.7f)
                moveTo(12f, 2.6f)
                lineTo(17.6f, 9.2f)
                quadTo(18.1f, 9.8f, 17.3f, 9.8f)
                horizontalLineTo(6.7f)
                quadTo(5.9f, 9.8f, 6.4f, 9.2f)
                close()
            }
            // Sparkle: the "new" beat.
            fill { sparkle(19.2f, 4.6f, 2.5f) }
        }
    }

    /**
     * Refresh: the proper Material refresh vector (filled
     * circular arrow), replacing the custom arc+triangle+dot
     * glyph that read as a generic spinner/blob at 18dp.
     * While refreshing the same icon rotates at constant
     * speed in place — never swapped for a spinner.
     * Material path (24dp grid):
     * M17.65 6.35A7.958 7.958 0 0 0 12 4a8 8 0 1 0 7.73
     * 10h-2.08A6 6 0 1 1 12 6c1.66 0 3.14.64 4.22 1.78L13
     * 11h7V4l-2.35 2.35z
     */
    val Refresh: ImageVector by lazy {
        icon("NitrogenRefresh") {
            fill {
                moveTo(17.65f, 6.35f)
                arcTo(7.958f, 7.958f, 0f, false, false, 12f, 4f)
                arcTo(8f, 8f, 0f, true, false, 19.73f, 14f)
                horizontalLineTo(17.65f)
                arcTo(6f, 6f, 0f, true, true, 12f, 6f)
                curveTo(
                    13.66f, 6f, 15.14f, 6.64f, 16.22f, 7.78f,
                )
                lineTo(13f, 11f)
                horizontalLineTo(20f)
                verticalLineTo(4f)
                lineTo(17.65f, 6.35f)
                close()
            }
        }
    }

    /** Copy: overlapping rounded sheets, front sheet with lines. */
    val Copy: ImageVector by lazy {
        icon("NitrogenCopy") {
            fill(0.35f) { rrect(8.6f, 3.2f, 12f, 14.4f, 3.6f) }
            fillCutout {
                rrect(3.4f, 6.4f, 12f, 14.4f, 3.6f)
                rrect(6.2f, 10.6f, 6.4f, 2.2f, 1.1f)
                rrect(6.2f, 14.6f, 4.6f, 2.2f, 1.1f)
            }
        }
    }

    /** Share: three linked nodes. */
    val Share: ImageVector by lazy {
        icon("NitrogenShare") {
            stroke(width = 2.7f, alpha = 0.45f) {
                moveTo(8.4f, 10.4f); lineTo(15.4f, 6.2f)
                moveTo(8.4f, 13.6f); lineTo(15.4f, 17.8f)
            }
            fill {
                circ(6.2f, 12f, 3.4f)
                circ(17.8f, 5.2f, 3.4f)
                circ(17.8f, 18.8f, 3.4f)
            }
        }
    }

    /** Delete: rounded bin, chunky lid, slot cutouts. */
    val Delete: ImageVector by lazy {
        icon("NitrogenDelete") {
            fill { rrect(8.8f, 2.8f, 6.4f, 2.8f, 1.4f) }
            fill { rrect(3.4f, 6.4f, 17.2f, 3f, 1.5f) }
            fillCutout {
                moveTo(5.4f, 11f)
                horizontalLineTo(18.6f)
                lineTo(17.7f, 19.2f)
                quadTo(17.5f, 21f, 15.7f, 21f)
                horizontalLineTo(8.3f)
                quadTo(6.5f, 21f, 6.3f, 19.2f)
                close()
                rrect(8.7f, 13.2f, 2.2f, 5.4f, 1.1f)
                rrect(13.1f, 13.2f, 2.2f, 5.4f, 1.1f)
            }
        }
    }

    /** Search: thick ring, chunky handle, core dot. */
    val Search: ImageVector by lazy {
        icon("NitrogenSearch") {
            stroke(width = 3f) { circ(10.6f, 10.6f, 6.4f) }
            stroke(width = 3.4f) {
                moveTo(15.4f, 15.4f); lineTo(20.4f, 20.4f)
            }
            fill(0.4f) { circ(10.6f, 10.6f, 2f) }
        }
    }

    val Check: ImageVector by lazy {
        icon("NitrogenCheck") {
            stroke(width = 3.4f) {
                moveTo(4.6f, 12.8f)
                lineTo(9.8f, 17.8f)
                lineTo(19.4f, 6.6f)
            }
        }
    }

    /** Premium chevron: thick rounded stroke + accent dot at the
     *  vertex. Real vector everywhere — never a ^/v/> text glyph,
     *  which renders in whatever font the device falls back to. */
    val ChevronDown: ImageVector by lazy {
        icon("NitrogenChevronDown") {
            stroke(width = 3.4f) {
                moveTo(5.2f, 8.6f)
                lineTo(12f, 15.4f)
                lineTo(18.8f, 8.6f)
            }
            fill(0.35f) { circ(12f, 18.6f, 1.5f) }
        }
    }

    val ChevronRight: ImageVector by lazy {
        icon("NitrogenChevronRight") {
            stroke(width = 3.4f) {
                moveTo(8.6f, 5.2f)
                lineTo(15.4f, 12f)
                lineTo(8.6f, 18.8f)
            }
            fill(0.35f) { circ(18.6f, 12f, 1.5f) }
        }
    }

    val Close: ImageVector by lazy {
        icon("NitrogenClose") {
            stroke(width = 3.2f) {
                moveTo(6f, 6f); lineTo(18f, 18f)
                moveTo(18f, 6f); lineTo(6f, 18f)
            }
        }
    }

    val Add: ImageVector by lazy {
        icon("NitrogenAdd") {
            fill(0.3f) { circ(12f, 12f, 9.2f) }
            stroke(width = 3.2f) {
                moveTo(12f, 7f); verticalLineTo(17f)
                moveTo(7f, 12f); horizontalLineTo(17f)
            }
        }
    }

    // -----------------------------------------------------------------
    // Status / identity
    // -----------------------------------------------------------------

    /** Shield with inner chevron (the N diagonal, abstracted). */
    val Shield: ImageVector by lazy {
        icon("NitrogenShield") {
            fillCutout {
                shield(12f, 2.6f, 16.4f, 18.8f)
                moveTo(8.2f, 8.2f)
                lineTo(11.4f, 8.2f)
                lineTo(15.8f, 15.8f)
                lineTo(12.6f, 15.8f)
                close()
            }
            fill(0.35f) { circ(17.8f, 5.6f, 1.6f) }
        }
    }

    /** Padlock: thick shackle, filled body, keyhole cutout. */
    val Lock: ImageVector by lazy {
        icon("NitrogenLock") {
            stroke(width = 3f, alpha = 0.5f) {
                moveTo(7.6f, 11f)
                verticalLineTo(8.6f)
                arcTo(4.4f, 4.4f, 0f, true, true, 16.4f, 8.6f)
                verticalLineTo(11f)
            }
            fillCutout {
                rrect(4.4f, 10.6f, 15.2f, 10.2f, 3.6f)
                circ(12f, 14.6f, 1.9f)
                rrect(10.9f, 15.4f, 2.2f, 3.2f, 1.1f)
            }
        }
    }

    /** Eye: thick almond outline, duotone iris, solid pupil.
     *  Password show toggle (visible state). */
    val Eye: ImageVector by lazy {
        icon("NitrogenEye") {
            stroke(width = 2.6f) {
                moveTo(2.8f, 12f)
                curveTo(5.4f, 6.9f, 8.5f, 4.9f, 12f, 4.9f)
                curveTo(15.5f, 4.9f, 18.6f, 6.9f, 21.2f, 12f)
                curveTo(18.6f, 17.1f, 15.5f, 19.1f, 12f, 19.1f)
                curveTo(8.5f, 19.1f, 5.4f, 17.1f, 2.8f, 12f)
                close()
            }
            fill(0.35f) { circ(12f, 12f, 3.4f) }
            fill { circ(12f, 12f, 1.7f) }
        }
    }

    /** Eye-off: same almond + iris, cut by a thick slash.
     *  Password show toggle (hidden state). */
    val EyeOff: ImageVector by lazy {
        icon("NitrogenEyeOff") {
            stroke(width = 2.6f, alpha = 0.75f) {
                moveTo(2.8f, 12f)
                curveTo(5.4f, 6.9f, 8.5f, 4.9f, 12f, 4.9f)
                curveTo(15.5f, 4.9f, 18.6f, 6.9f, 21.2f, 12f)
                curveTo(18.6f, 17.1f, 15.5f, 19.1f, 12f, 19.1f)
                curveTo(8.5f, 19.1f, 5.4f, 17.1f, 2.8f, 12f)
                close()
            }
            fill(0.35f) { circ(12f, 12f, 3.1f) }
            stroke(width = 3f) {
                moveTo(4.2f, 19.8f)
                lineTo(19.8f, 4.2f)
            }
        }
    }

    /** Globe: thick ring, meridian, equator. */
    val Globe: ImageVector by lazy {
        icon("NitrogenGlobe") {
            stroke(width = 2.7f) { circ(12f, 12f, 8.8f) }
            stroke(width = 2.2f, alpha = 0.45f) {
                moveTo(12f, 3.2f)
                curveTo(8.6f, 6.4f, 8.6f, 17.6f, 12f, 20.8f)
                curveTo(15.4f, 17.6f, 15.4f, 6.4f, 12f, 3.2f)
                moveTo(3.6f, 9.4f); horizontalLineTo(20.4f)
                moveTo(3.6f, 14.6f); horizontalLineTo(20.4f)
            }
        }
    }

    /** Router: body with signal arcs and status dots. */
    val Router: ImageVector by lazy {
        icon("NitrogenRouter") {
            stroke(width = 2.7f, alpha = 0.45f) {
                moveTo(7.4f, 8.6f)
                arcTo(6.4f, 6.4f, 0f, false, true, 16.6f, 8.6f)
                moveTo(9.6f, 11f)
                arcTo(3.4f, 3.4f, 0f, false, true, 14.4f, 11f)
            }
            fillCutout {
                rrect(3.2f, 14.4f, 17.6f, 6.2f, 3f)
                circ(7.4f, 17.5f, 1.4f)
                circ(11.6f, 17.5f, 1.4f)
                rrect(14.8f, 16.4f, 3.6f, 2.2f, 1.1f)
            }
        }
    }

    /** Swap: two chunky opposing arrows (transport switch). */
    val Swap: ImageVector by lazy {
        icon("NitrogenSwap") {
            fill {
                rrect(3.2f, 6.4f, 11.4f, 3.2f, 1.6f)
                moveTo(20.8f, 8f)
                lineTo(14.8f, 3.8f)
                quadTo(14f, 3.3f, 14f, 4.3f)
                verticalLineTo(11.7f)
                quadTo(14f, 12.7f, 14.8f, 12.2f)
                close()
            }
            fill(0.45f) {
                rrect(9.4f, 14.4f, 11.4f, 3.2f, 1.6f)
                moveTo(3.2f, 16f)
                lineTo(9.2f, 20.2f)
                quadTo(10f, 20.7f, 10f, 19.7f)
                verticalLineTo(12.3f)
                quadTo(10f, 11.3f, 9.2f, 11.8f)
                close()
            }
        }
    }

    val Star: ImageVector by lazy {
        icon("NitrogenStar") {
            fill { star(12f, 12.4f, 9f, 4.1f) }
        }
    }

    val StarOutline: ImageVector by lazy {
        icon("NitrogenStarOutline") {
            stroke(width = 2.4f, alpha = 0.75f) {
                star(12f, 12.4f, 8.4f, 3.9f)
            }
        }
    }

    /** Info blob with punched i. */
    val Info: ImageVector by lazy {
        icon("NitrogenInfo") {
            fillCutout {
                circ(12f, 12f, 9.2f)
                circ(12f, 7.6f, 1.7f)
                rrect(10.5f, 10.8f, 3f, 6.6f, 1.5f)
            }
        }
    }

    /** Error: rounded triangle with punched exclamation. */
    val Error: ImageVector by lazy {
        icon("NitrogenError") {
            fillCutout {
                moveTo(12f, 3.6f)
                quadTo(12.8f, 2.6f, 13.8f, 3.6f)
                lineTo(21f, 17.4f)
                quadTo(21.8f, 19.2f, 19.9f, 19.2f)
                horizontalLineTo(4.1f)
                quadTo(2.2f, 19.2f, 3f, 17.4f)
                lineTo(10.2f, 3.6f)
                quadTo(11.2f, 2.6f, 12f, 3.6f)
                close()
                rrect(10.6f, 9.2f, 2.8f, 5.6f, 1.4f)
                circ(12f, 17f, 1.5f)
            }
        }
    }

    /** Check in a duotone disc. */
    val CheckCircle: ImageVector by lazy {
        icon("NitrogenCheckCircle") {
            fill(0.35f) { circ(12f, 12f, 9.4f) }
            stroke(width = 3.1f) {
                moveTo(7.4f, 12.6f)
                lineTo(10.8f, 15.9f)
                lineTo(16.8f, 8.8f)
            }
        }
    }

    val Bolt: ImageVector by lazy {
        icon("NitrogenBolt") {
            fill {
                moveTo(13.4f, 2.6f)
                lineTo(5.4f, 13.2f)
                quadTo(4.9f, 13.9f, 5.8f, 13.9f)
                horizontalLineTo(10.4f)
                lineTo(9.2f, 20.6f)
                quadTo(9f, 21.6f, 9.9f, 21f)
                lineTo(18.4f, 10.6f)
                quadTo(18.9f, 9.9f, 18f, 9.9f)
                horizontalLineTo(13.2f)
                lineTo(14.6f, 3.4f)
                quadTo(14.8f, 2.5f, 13.4f, 2.6f)
                close()
            }
        }
    }

    /** Speed gauge with needle. */
    val Speed: ImageVector by lazy {
        icon("NitrogenSpeed") {
            stroke(width = 3f, alpha = 0.4f) {
                moveTo(4f, 17.4f)
                arcTo(8.6f, 8.6f, 0f, true, true, 20f, 17.4f)
            }
            stroke(width = 3f) {
                moveTo(12f, 16.8f); lineTo(16.6f, 9.8f)
            }
            fill { circ(12f, 17.2f, 2.7f) }
            fill(0.4f) { rrect(4.2f, 19.6f, 15.6f, 2.4f, 1.2f) }
        }
    }

    /** Palette: duotone disc with paint dots. */
    val Palette: ImageVector by lazy {
        icon("NitrogenPalette") {
            fill(0.35f) { circ(12f, 12f, 9.2f) }
            fill {
                circ(8.4f, 9.4f, 2f)
                circ(14.8f, 7.6f, 2f)
                circ(17.2f, 13.2f, 2f)
                circ(9.8f, 16.2f, 2.4f)
            }
        }
    }

    /** Bug: oval body, head, legs, stripe cutout. */
    val Bug: ImageVector by lazy {
        icon("NitrogenBug") {
            stroke(width = 2.5f, alpha = 0.5f) {
                moveTo(6.4f, 10f); lineTo(3.4f, 7.6f)
                moveTo(6f, 14.6f); lineTo(3.2f, 14.8f)
                moveTo(7f, 18.4f); lineTo(4.6f, 20.8f)
                moveTo(17.6f, 10f); lineTo(20.6f, 7.6f)
                moveTo(18f, 14.6f); lineTo(20.8f, 14.8f)
                moveTo(17f, 18.4f); lineTo(19.4f, 20.8f)
                moveTo(9.4f, 4.6f); lineTo(7.6f, 2.8f)
                moveTo(14.6f, 4.6f); lineTo(16.4f, 2.8f)
            }
            fillCutout {
                moveTo(12f, 5.4f)
                curveTo(16f, 5.4f, 18f, 9f, 18f, 13.4f)
                curveTo(18f, 18.2f, 15.4f, 21.2f, 12f, 21.2f)
                curveTo(8.6f, 21.2f, 6f, 18.2f, 6f, 13.4f)
                curveTo(6f, 9f, 8f, 5.4f, 12f, 5.4f)
                close()
                rrect(10.9f, 9.4f, 2.2f, 9.6f, 1.1f)
            }
        }
    }

    /** Sparkles: big cookie-star + small companion. */
    /** Envelope with a shield-seal dot: message for this device. */
    val Message: ImageVector by lazy {
        icon("NitrogenMessage") {
            fillCutout {
                rrect(2.6f, 5.2f, 18.8f, 13.6f, 3.2f)
                // Envelope flap V, punched out.
                moveTo(4.4f, 7.4f)
                lineTo(12f, 13.2f)
                lineTo(19.6f, 7.4f)
                lineTo(19.6f, 9.6f)
                lineTo(12f, 15.4f)
                lineTo(4.4f, 9.6f)
                close()
            }
            fill(0.35f) { circ(18.2f, 17.8f, 2.6f) }
        }
    }

    val Sparkles: ImageVector by lazy {
        icon("NitrogenSparkles") {
            fill { sparkle(10.6f, 11.4f, 7.6f) }
            fill(0.45f) { sparkle(18.2f, 5.8f, 3.4f) }
            fill(0.45f) { sparkle(18.6f, 17.6f, 2.6f) }
        }
    }

    /** Split: one source branching to two pipes. */
    val Split: ImageVector by lazy {
        icon("NitrogenSplit") {
            stroke(width = 2.8f, alpha = 0.5f) {
                moveTo(7.4f, 12f)
                horizontalLineTo(11f)
                curveTo(14f, 12f, 14f, 6.4f, 16.8f, 6.4f)
                moveTo(11f, 12f)
                curveTo(14f, 12f, 14f, 17.6f, 16.8f, 17.6f)
            }
            fill {
                circ(5.2f, 12f, 3.2f)
                circ(18.8f, 6.4f, 3f)
                circ(18.8f, 17.6f, 3f)
            }
        }
    }

    /** Tune: three dials with pointers. */
    val Tune: ImageVector by lazy {
        icon("NitrogenTune") {
            fill(0.35f) {
                circ(6.4f, 7f, 3.6f)
                circ(12f, 16.8f, 3.6f)
                circ(17.6f, 7f, 3.6f)
            }
            stroke(width = 2.6f) {
                moveTo(6.4f, 7f); lineTo(8.4f, 4.9f)
                moveTo(12f, 16.8f); lineTo(12f, 13.9f)
                moveTo(17.6f, 7f); lineTo(15.7f, 5.1f)
            }
            fill {
                circ(6.4f, 7f, 1.3f)
                circ(12f, 16.8f, 1.3f)
                circ(17.6f, 7f, 1.3f)
            }
        }
    }

    /** Battery saver: shell with leaf-charge bolt. */
    val Battery: ImageVector by lazy {
        icon("NitrogenBattery") {
            stroke(width = 2.7f, alpha = 0.5f) {
                rrect(2.8f, 8f, 16.4f, 8.4f, 3.4f)
            }
            fill { rrect(20.4f, 10.4f, 2.2f, 3.6f, 1.1f) }
            fill {
                moveTo(12.4f, 9.4f)
                lineTo(8.2f, 13f)
                horizontalLineTo(10.8f)
                lineTo(9.8f, 15.6f)
                lineTo(14.4f, 11.8f)
                horizontalLineTo(11.8f)
                close()
            }
        }
    }
}
