package com.trigco.nitrogen.data

import android.content.Context
import android.provider.Settings

/** This device's HWID (see [Hwid] for derivation and honest limits). */
object DeviceHwid {
    @Volatile
    private var cached: String? = null

    /** Compact HWID for this device; "" only if Android ID is absent. */
    fun current(context: Context): String {
        cached?.let { return it }
        val androidId = try {
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ANDROID_ID,
            )
        } catch (_: Exception) {
            null
        }
        val hwid = if (androidId.isNullOrBlank()) "" else Hwid.derive(androidId)
        if (hwid.isNotEmpty()) cached = hwid
        return hwid
    }

    /** Grouped display form, e.g. for Settings / copy button. */
    fun formatted(context: Context): String =
        current(context).takeIf { it.isNotEmpty() }?.let { Hwid.format(it) } ?: "Unavailable"
}
