package com.trigco.nitrogen.model

import java.util.UUID

/**
 * Multiple-profile library (v0.8.24): pure list/active logic so it
 * is unit-testable without Android. The active profile is the one
 * Home/QS tile/shortcuts connect with; switching is explicit.
 */
data class ProfileLibrary(
    val profiles: List<TunnelProfile> = emptyList(),
    val activeId: String = "",
) {
    val active: TunnelProfile?
        get() = profiles.firstOrNull { it.id == activeId }
            ?: profiles.firstOrNull()

    fun withIds(): ProfileLibrary {
        val fixed = profiles.map {
            if (it.id.isBlank()) it.copy(id = newId()) else it
        }
        val active = fixed.firstOrNull { it.id == activeId }
            ?: fixed.firstOrNull()
        return ProfileLibrary(fixed, active?.id ?: "")
    }

    /** Add as new profile and make it active. */
    fun add(profile: TunnelProfile, suggestedName: String? = null): ProfileLibrary {
        val named = nameFor(profile, suggestedName)
        val entry = named.copy(id = newId(), profileSet = true, profileCustomized = true)
        return ProfileLibrary(profiles + entry, entry.id)
    }

    /** Replace the active profile in place (keeps its library slot). */
    fun replaceActive(profile: TunnelProfile, suggestedName: String? = null): ProfileLibrary {
        val current = active ?: return add(profile, suggestedName)
        val entry = nameFor(profile, suggestedName)
            .copy(id = current.id, profileSet = true, profileCustomized = true)
        return ProfileLibrary(
            profiles.map { if (it.id == current.id) entry else it },
            current.id,
        )
    }

    /** Default servers (OpenVPN + DNS) are ONE ephemeral slot,
     * never a profile per server. Replace existing slot in place. */
    fun replaceEphemeral(profile: TunnelProfile): ProfileLibrary {
        val slot = profiles.firstOrNull {
            it.isDefaultEphemeral
        }
        val cleaned = profiles.filterNot {
            it.isDefaultEphemeral && it.id != slot?.id
        }
        val entry = profile.copy(
            id = slot?.id ?: newId(),
            profileSet = true, profileCustomized = true,
        )
        val next = if (slot == null) cleaned + entry else
            cleaned.map { if (it.id == slot.id) entry else it }
        return ProfileLibrary(next, entry.id)
    }

    /** Upgrade cleanup: collapse default-ovpn duplicates to one. */
    fun cleanedDefaultServers(): ProfileLibrary {
        val slots = profiles.filter {
            it.isDefaultEphemeral
        }
        if (slots.size <= 1) return this
        val keep = slots.firstOrNull { it.id == activeId } ?: slots.first()
        val next = profiles.filterNot {
            it.isDefaultEphemeral && it.id != keep.id
        }
        return ProfileLibrary(
            next,
            if (next.any { it.id == activeId }) activeId else keep.id,
        )
    }

    fun switchTo(id: String): ProfileLibrary =
        if (profiles.any { it.id == id }) copy(activeId = id) else this

    fun rename(id: String, name: String): ProfileLibrary {
        val clean = name.trim().take(60)
        if (clean.isEmpty()) return this
        return copy(profiles = profiles.map {
            if (it.id == id) it.copy(name = clean) else it
        })
    }

    /** Delete; deleting active falls back to the first remaining. */
    fun delete(id: String): ProfileLibrary {
        val remaining = profiles.filterNot { it.id == id }
        val nextActive = if (activeId == id) {
            remaining.firstOrNull()?.id ?: ""
        } else {
            activeId
        }
        return ProfileLibrary(remaining, nextActive)
    }

    /** Duplicate a plain profile; locked profiles never duplicate. */
    fun duplicate(id: String): ProfileLibrary {
        val source = profiles.firstOrNull { it.id == id } ?: return this
        if (source.locked || source.serverProfileId.isNotEmpty()) return this
        val copyEntry = source.copy(
            id = newId(),
            name = uniqueName(source.name + " copy"),
        )
        val index = profiles.indexOfFirst { it.id == id }
        val next = profiles.toMutableList().apply { add(index + 1, copyEntry) }
        return ProfileLibrary(next, activeId)
    }

    /** Edit one entry in place, keeping id and active slot. */
    fun update(id: String, profile: TunnelProfile): ProfileLibrary =
        copy(profiles = profiles.map {
            if (it.id == id) profile.copy(id = id) else it
        })

    /** Update the active entry (settings edits). */
    fun updateActive(profile: TunnelProfile): ProfileLibrary {
        val current = active ?: return this
        return copy(profiles = profiles.map {
            if (it.id == current.id) profile.copy(id = current.id) else it
        })
    }

    private fun nameFor(profile: TunnelProfile, suggested: String?): TunnelProfile {
        // Any known profile extension, any case (.conf/.zip/.txt/
        // .json included — "home.conf" must not become the name).
        var raw = suggested?.trim()
            ?.substringAfterLast('/')?.substringAfterLast('\\')
        for (ext in listOf(".nit", ".ovpn", ".conf", ".zip", ".txt", ".json")) {
            if (raw?.endsWith(ext, ignoreCase = true) == true) {
                raw = raw.dropLast(ext.length)
                break
            }
        }
        val fromFile = raw
            ?.replace('_', ' ')?.trim()?.trim('.', ' ', '-')
            ?.takeIf { it.isNotBlank() && !it.all { c -> c.isDigit() || c == '-' || c == ' ' } }
        val generic = setOf(
            "My profile", "OpenVPN profile", "WireGuard profile",
            "Xray profile", "SSH profile",
        )
        val base = when {
            // A real/custom name always wins; a generic type label
            // yields to the file's own name.
            profile.name.isNotBlank() && profile.name !in generic -> profile.name
            fromFile != null -> fromFile
            profile.name.isNotBlank() -> profile.name
            profile.locked -> "Locked profile"
            else -> "My profile"
        }
        return profile.copy(name = uniqueName(base, excludingId = null))
    }

    private fun uniqueName(base: String, excludingId: String? = null): String {
        val taken = profiles.filter { it.id != excludingId }
            .map { it.name.lowercase() }.toSet()
        if (base.lowercase() !in taken) return base
        var n = 2
        while ("$base $n".lowercase() in taken) n++
        return "$base $n"
    }

    companion object {
        fun newId(): String = "p_" + UUID.randomUUID().toString().take(12)

        /** Migration: current single profile becomes first entry. */
        fun fromSingle(profile: TunnelProfile?): ProfileLibrary {
            if (profile == null || !profile.profileSet) return ProfileLibrary()
            val entry = profile.copy(
                id = profile.id.ifBlank { newId() },
            )
            return ProfileLibrary(listOf(entry), entry.id)
        }
    }
}
