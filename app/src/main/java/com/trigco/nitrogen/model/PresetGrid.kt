package com.trigco.nitrogen.model

/**
 * Color-preset grid column math (v0.8.14 root-cause fix).
 *
 * The old layout computed `cardWidth = (maxWidth - spacing) / 2`
 * and fed exact-width cards to a FlowRow. Two cards + spacing then
 * equal maxWidth *exactly* in dp, but each card width rounds up to
 * whole pixels independently, so the row total exceeded the
 * available width by a pixel on the owner's device and FlowRow
 * wrapped every card onto its own line — single column with a big
 * empty gap on the right (owner screenshot 2026-12-16).
 *
 * Fix: chunk presets into explicit rows and give each card
 * `Modifier.weight(1f)`, so Compose divides the *pixel* width
 * itself and a row can never overflow. This helper only decides
 * the column count; it is pure so the 360dp layout is unit-tested.
 */
object PresetGrid {
    /** Columns for a content width in dp: 2 on phones, 3 when wide. */
    fun columnsForWidthDp(widthDp: Float): Int = when {
        widthDp >= 560f -> 3
        widthDp >= 240f -> 2
        else -> 1
    }

    /**
     * Card width in dp for [widthDp] content, [columns] and
     * [spacingDp] gaps. At 360dp screen - 40dp page padding - 40dp
     * card padding = 280dp content: (280 - 10) / 2 = 135dp cards,
     * full width, no right gap.
     */
    fun cardWidthDp(widthDp: Float, columns: Int, spacingDp: Float = 10f): Float {
        require(columns >= 1)
        return (widthDp - spacingDp * (columns - 1)) / columns
    }
}
