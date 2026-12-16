package com.trigco.nitrogen.data

/**
 * Export validity duration (v0.8.14): presets plus a custom
 * days+hours+minutes picker. Expiry is an exact epoch-ms timestamp
 * (now + duration), never a rounded date.
 *
 * Pure JVM so it is host-unit-testable.
 */
object ExportDuration {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 60 * MINUTE_MS
    const val DAY_MS = 24 * HOUR_MS

    /** Upper bound for the custom picker: 3650 days (~10 years). */
    const val MAX_DAYS = 3650

    data class Preset(val label: String, val durationMs: Long)

    /** 0 = never expires. */
    val presets: List<Preset> = listOf(
        Preset("Never", 0L),
        Preset("1 hour", HOUR_MS),
        Preset("6 hours", 6 * HOUR_MS),
        Preset("1 day", DAY_MS),
        Preset("7 days", 7 * DAY_MS),
        Preset("30 days", 30 * DAY_MS),
    )

    /** Custom duration from picker fields; inputs are clamped. */
    fun customMs(days: Int, hours: Int, minutes: Int): Long {
        val d = days.coerceIn(0, MAX_DAYS)
        val h = hours.coerceIn(0, 23)
        val m = minutes.coerceIn(0, 59)
        return d * DAY_MS + h * HOUR_MS + m * MINUTE_MS
    }

    /** Exact expiry timestamp for [durationMs] from [nowMs]; 0 = never. */
    fun expiryMs(nowMs: Long, durationMs: Long): Long =
        if (durationMs <= 0L) 0L else nowMs + durationMs

    /** Plain label, e.g. "2 days 3 hours 15 min", "1 hour", "Never". */
    fun label(durationMs: Long): String {
        if (durationMs <= 0L) return "Never"
        var rest = durationMs
        val days = rest / DAY_MS; rest %= DAY_MS
        val hours = rest / HOUR_MS; rest %= HOUR_MS
        val minutes = rest / MINUTE_MS
        val parts = mutableListOf<String>()
        if (days > 0) parts += "$days ${if (days == 1L) "day" else "days"}"
        if (hours > 0) parts += "$hours ${if (hours == 1L) "hour" else "hours"}"
        if (minutes > 0) parts += "$minutes min"
        return parts.ifEmpty { listOf("under 1 min") }.joinToString(" ")
    }
}
