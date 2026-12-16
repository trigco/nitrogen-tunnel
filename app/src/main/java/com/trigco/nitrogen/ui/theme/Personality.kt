package com.trigco.nitrogen.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Per-preset personality tokens (v0.8.15): a preset is no longer
 * just a palette. Each of the 13 presets carries its own hero
 * gradient direction/stops + corner shape, background tint/pattern,
 * card radius scale, chip shape, nav-indicator shape, connect-disc
 * corner, and type emphasis — provided through
 * [LocalPresetPersonality] so every screen visibly transforms.
 * Colors still come only from scheme roles, so the AA-verified
 * contrast of every preset is untouched; personality moves shape,
 * pattern and emphasis, never on-color pairings.
 */
enum class HeroGradient {
    PrimaryTertiary, TertiaryPrimary, PrimarySecondary,
    SecondaryTertiary, DeepPrimary, PrimaryGlow,
}

enum class HeroPattern {
    GlowCircles, DiagonalBands, Dots, Rings, Waves,
    Grid, Sunburst, Petals, Peaks, Crosshatch,
}

enum class ShapeKind { Pill, Leaf, Arch, Squircle, Cookie, Sharp }

data class PresetPersonality(
    val gradient: HeroGradient,
    val pattern: HeroPattern,
    /** Hero corner radii as fractions of a 32dp base (tl,tr,br,bl). */
    val heroCorners: List<Float>,
    /** Multiplier on the M3 shape scale (cards/tiles/sheets). */
    val cardRadiusScale: Float,
    val chipShape: ShapeKind,
    val navIndicator: ShapeKind,
    /** Connect-disc resting corner, percent of disc size. */
    val discCornerPercent: Float,
    /** Root background primary-container tint strength 0..1. */
    val backgroundTint: Float,
    val headlineWeight: FontWeight,
    val labelWeight: FontWeight,
    /** Extra letter-spacing (sp) on display/headline type. */
    val headlineTracking: Float,
    /** Spatial-spring damping for shape/radius morphs: lower =
     *  bouncier (expressive presets), ~0.95 = near-critically
     *  damped (Graphite/Amber). See NitrogenMotion. */
    val motionDamping: Float = 0.82f,
) {
    fun heroShape(): Shape = RoundedCornerShape(
        topStart = 32.dp * heroCorners[0],
        topEnd = 32.dp * heroCorners[1],
        bottomEnd = 32.dp * heroCorners[2],
        bottomStart = 32.dp * heroCorners[3],
    )

    /** Card radius for an explicit base radius, personality-scaled. */
    fun cardRadius(base: Dp): Dp = base * cardRadiusScale

    fun chip(): Shape = shapeKind(chipShape)
    fun nav(): Shape = shapeKind(navIndicator)
}

private fun shapeKind(kind: ShapeKind): Shape = when (kind) {
    ShapeKind.Pill -> RoundedCornerShape(percent = 50)
    ShapeKind.Leaf -> RoundedCornerShape(
        topStartPercent = 50, topEndPercent = 16,
        bottomEndPercent = 50, bottomStartPercent = 16,
    )
    ShapeKind.Arch -> RoundedCornerShape(
        topStartPercent = 50, topEndPercent = 50,
        bottomEndPercent = 22, bottomStartPercent = 22,
    )
    ShapeKind.Squircle -> RoundedCornerShape(percent = 34)
    ShapeKind.Cookie -> RoundedCornerShape(
        topStartPercent = 42, topEndPercent = 30,
        bottomEndPercent = 42, bottomStartPercent = 30,
    )
    ShapeKind.Sharp -> RoundedCornerShape(percent = 18)
}

val LocalPresetPersonality = compositionLocalOf {
    personalityFor(ColorPreset.Dynamic)
}

/** 13 distinct personalities — no two presets share a full token set. */
fun personalityFor(preset: ColorPreset): PresetPersonality = when (preset) {
    ColorPreset.Dynamic -> PresetPersonality(
        gradient = HeroGradient.PrimaryTertiary,
        pattern = HeroPattern.GlowCircles,
        heroCorners = listOf(1f, 1f, 1f, 1f),
        cardRadiusScale = 1f,
        chipShape = ShapeKind.Pill,
        navIndicator = ShapeKind.Pill,
        discCornerPercent = 50f,
        backgroundTint = 0.35f,
        headlineWeight = FontWeight.ExtraBold,
        labelWeight = FontWeight.Bold,
        headlineTracking = 0f,
        motionDamping = 0.82f,
    )
    ColorPreset.NitrogenEmerald -> PresetPersonality(
        gradient = HeroGradient.DeepPrimary,
        pattern = HeroPattern.Rings,
        heroCorners = listOf(1.25f, 1.25f, 0.7f, 0.7f),
        cardRadiusScale = 1.08f,
        chipShape = ShapeKind.Leaf,
        navIndicator = ShapeKind.Arch,
        discCornerPercent = 38f,
        backgroundTint = 0.42f,
        headlineWeight = FontWeight.ExtraBold,
        labelWeight = FontWeight.ExtraBold,
        headlineTracking = -0.2f,
        motionDamping = 0.78f,
    )
    ColorPreset.Ocean -> PresetPersonality(
        gradient = HeroGradient.TertiaryPrimary,
        pattern = HeroPattern.Waves,
        heroCorners = listOf(0.7f, 1.3f, 0.7f, 1.3f),
        cardRadiusScale = 0.92f,
        chipShape = ShapeKind.Pill,
        navIndicator = ShapeKind.Leaf,
        discCornerPercent = 46f,
        backgroundTint = 0.38f,
        headlineWeight = FontWeight.Bold,
        labelWeight = FontWeight.Bold,
        headlineTracking = 0.1f,
        motionDamping = 0.85f,
    )
    ColorPreset.VioletNebula -> PresetPersonality(
        gradient = HeroGradient.PrimaryGlow,
        pattern = HeroPattern.Dots,
        heroCorners = listOf(1.4f, 0.6f, 1.4f, 0.6f),
        cardRadiusScale = 1.18f,
        chipShape = ShapeKind.Cookie,
        navIndicator = ShapeKind.Cookie,
        discCornerPercent = 34f,
        backgroundTint = 0.5f,
        headlineWeight = FontWeight.ExtraBold,
        labelWeight = FontWeight.Bold,
        headlineTracking = 0.3f,
        motionDamping = 0.72f,
    )
    ColorPreset.SunsetCoral -> PresetPersonality(
        gradient = HeroGradient.SecondaryTertiary,
        pattern = HeroPattern.Sunburst,
        heroCorners = listOf(1.1f, 1.1f, 1.35f, 1.35f),
        cardRadiusScale = 1.12f,
        chipShape = ShapeKind.Arch,
        navIndicator = ShapeKind.Pill,
        discCornerPercent = 42f,
        backgroundTint = 0.46f,
        headlineWeight = FontWeight.ExtraBold,
        labelWeight = FontWeight.ExtraBold,
        headlineTracking = 0f,
        motionDamping = 0.76f,
    )
    ColorPreset.Rose -> PresetPersonality(
        gradient = HeroGradient.PrimarySecondary,
        pattern = HeroPattern.Petals,
        heroCorners = listOf(1.35f, 1.35f, 0.85f, 0.85f),
        cardRadiusScale = 1.22f,
        chipShape = ShapeKind.Leaf,
        navIndicator = ShapeKind.Leaf,
        discCornerPercent = 48f,
        backgroundTint = 0.4f,
        headlineWeight = FontWeight.Bold,
        labelWeight = FontWeight.Bold,
        headlineTracking = 0.2f,
        motionDamping = 0.80f,
    )
    ColorPreset.AmberGold -> PresetPersonality(
        gradient = HeroGradient.DeepPrimary,
        pattern = HeroPattern.DiagonalBands,
        heroCorners = listOf(0.55f, 0.55f, 0.55f, 0.55f),
        cardRadiusScale = 0.72f,
        chipShape = ShapeKind.Sharp,
        navIndicator = ShapeKind.Squircle,
        discCornerPercent = 26f,
        backgroundTint = 0.3f,
        headlineWeight = FontWeight.ExtraBold,
        labelWeight = FontWeight.ExtraBold,
        headlineTracking = -0.3f,
        motionDamping = 0.92f,
    )
    ColorPreset.TealLagoon -> PresetPersonality(
        gradient = HeroGradient.TertiaryPrimary,
        pattern = HeroPattern.Waves,
        heroCorners = listOf(1f, 0.65f, 1f, 0.65f),
        cardRadiusScale = 0.98f,
        chipShape = ShapeKind.Squircle,
        navIndicator = ShapeKind.Pill,
        discCornerPercent = 44f,
        backgroundTint = 0.36f,
        headlineWeight = FontWeight.Bold,
        labelWeight = FontWeight.Bold,
        headlineTracking = 0f,
        motionDamping = 0.84f,
    )
    ColorPreset.IndigoNight -> PresetPersonality(
        gradient = HeroGradient.PrimaryGlow,
        pattern = HeroPattern.Grid,
        heroCorners = listOf(0.65f, 0.65f, 1.15f, 1.15f),
        cardRadiusScale = 0.8f,
        chipShape = ShapeKind.Sharp,
        navIndicator = ShapeKind.Sharp,
        discCornerPercent = 30f,
        backgroundTint = 0.45f,
        headlineWeight = FontWeight.Bold,
        labelWeight = FontWeight.Bold,
        headlineTracking = 0.4f,
        motionDamping = 0.88f,
    )
    ColorPreset.Sakura -> PresetPersonality(
        gradient = HeroGradient.PrimarySecondary,
        pattern = HeroPattern.Petals,
        heroCorners = listOf(1.5f, 1.5f, 1f, 1f),
        cardRadiusScale = 1.3f,
        chipShape = ShapeKind.Cookie,
        navIndicator = ShapeKind.Arch,
        discCornerPercent = 50f,
        backgroundTint = 0.34f,
        headlineWeight = FontWeight.Bold,
        labelWeight = FontWeight.Bold,
        headlineTracking = 0.3f,
        motionDamping = 0.70f,
    )
    ColorPreset.Forest -> PresetPersonality(
        gradient = HeroGradient.DeepPrimary,
        pattern = HeroPattern.Peaks,
        heroCorners = listOf(0.8f, 1.2f, 0.8f, 0.8f),
        cardRadiusScale = 0.88f,
        chipShape = ShapeKind.Leaf,
        navIndicator = ShapeKind.Squircle,
        discCornerPercent = 36f,
        backgroundTint = 0.44f,
        headlineWeight = FontWeight.ExtraBold,
        labelWeight = FontWeight.Bold,
        headlineTracking = -0.1f,
        motionDamping = 0.86f,
    )
    ColorPreset.Graphite -> PresetPersonality(
        gradient = HeroGradient.SecondaryTertiary,
        pattern = HeroPattern.Crosshatch,
        heroCorners = listOf(0.45f, 0.45f, 0.45f, 0.45f),
        cardRadiusScale = 0.62f,
        chipShape = ShapeKind.Sharp,
        navIndicator = ShapeKind.Sharp,
        discCornerPercent = 22f,
        backgroundTint = 0.18f,
        headlineWeight = FontWeight.Bold,
        labelWeight = FontWeight.Bold,
        headlineTracking = 0.5f,
        motionDamping = 0.95f,
    )
    ColorPreset.Berry -> PresetPersonality(
        gradient = HeroGradient.PrimaryTertiary,
        pattern = HeroPattern.Dots,
        heroCorners = listOf(1.2f, 0.8f, 1.2f, 0.8f),
        cardRadiusScale = 1.15f,
        chipShape = ShapeKind.Arch,
        navIndicator = ShapeKind.Cookie,
        discCornerPercent = 40f,
        backgroundTint = 0.48f,
        headlineWeight = FontWeight.ExtraBold,
        labelWeight = FontWeight.Bold,
        headlineTracking = 0.1f,
        motionDamping = 0.74f,
    )
}
