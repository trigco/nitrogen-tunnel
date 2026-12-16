package com.trigco.nitrogen.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.trigco.nitrogen.core.GoTunnelEngine
import com.trigco.nitrogen.data.DeviceHwid
import com.trigco.nitrogen.data.Hwid
import com.trigco.nitrogen.data.ProfileStore
import com.trigco.nitrogen.core.TunnelEngine
import com.trigco.nitrogen.core.TunnelState
import com.trigco.nitrogen.model.RecordTypes
import com.trigco.nitrogen.model.ResolverEntry
import com.trigco.nitrogen.model.MTU_OPTIONS
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.TunnelProfile
import com.trigco.nitrogen.model.isValidPublicKey
import com.trigco.nitrogen.model.isValidTunnelDomain
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel(
    application: Application,
    private val engine: TunnelEngine,
) : AndroidViewModel(application) {

    // Secondary constructor so the default AndroidViewModel factory works.
    constructor(application: Application) : this(application, GoTunnelEngine())

    private val store = ProfileStore(application)

    private val _profile = MutableStateFlow(TunnelProfile())
    val profile: StateFlow<TunnelProfile> = _profile.asStateFlow()

    val status = engine.status

    /** True once the saved profile has been loaded (or found absent). */
    @Volatile
    private var loaded = false

    /** True if the user edited before loading finished; keep their edit. */
    @Volatile
    private var editedBeforeLoad = false

    init {
        viewModelScope.launch {
            val saved = try {
                store.load()
            } catch (_: Exception) {
                null
            }
            if (saved != null && !editedBeforeLoad) {
                _profile.value = saved
            }
            loaded = true
            // Persist whatever we ended up with so first-run defaults and
            // any pre-load edit are stored too.
            persist(_profile.value)
        }
    }

    private fun persist(profile: TunnelProfile) {
        viewModelScope.launch {
            try {
                store.save(profile)
            } catch (_: Exception) {
                // Persistence failure must never crash the UI.
            }
        }
    }

    private fun update(transform: (TunnelProfile) -> TunnelProfile) {
        // Locked (.nit) profiles are not editable at all: every
        // mutator funnels through here, so this one guard freezes
        // records, resolvers, domain, key, transport, mode and MTU.
        // Connecting (toggleConnection) does not go through update().
        if (_profile.value.locked) return
        val next = transform(_profile.value)
        if (next == _profile.value) return
        _profile.value = next
        if (loaded) {
            persist(next)
        } else {
            editedBeforeLoad = true
        }
    }

    // ---- Record types ---------------------------------------------------

    fun toggleRecordType(name: String) = update { profile ->
        val next =
            if (name in profile.recordTypes) profile.recordTypes - name
            else profile.recordTypes + name
        // Keep at least one type selected so Connect always has something
        // to try; use clearRecordTypes() for an explicit reset.
        if (next.isEmpty()) profile else profile.copy(recordTypes = next)
    }

    /** Stars/unstars a record type as a user favorite (persisted). */
    fun toggleFavoriteRecordType(name: String) = update { profile ->
        val next =
            if (name in profile.favoriteRecordTypes) {
                profile.favoriteRecordTypes - name
            } else {
                profile.favoriteRecordTypes + name
            }
        profile.copy(favoriteRecordTypes = next)
    }

    /**
     * "Recommended" chip: selects the user's favorites once they have
     * starred anything, otherwise the built-in recommended set.
     */
    fun selectRecommended() = update {
        it.copy(
            recordTypes = it.favoriteRecordTypes.ifEmpty {
                RecordTypes.recommended
            },
        )
    }

    fun selectAll() = update {
        it.copy(recordTypes = RecordTypes.all.map { type -> type.name }.toSet())
    }

    fun clearRecordTypes() = update {
        it.copy(recordTypes = emptySet())
    }

    // ---- Resolvers ------------------------------------------------------

    /**
     * Adds a custom resolver, selects it AND makes it primary, so the
     * very next connect actually uses it (previously it was only added
     * to the rotation and the old primary kept being tried first, so
     * custom resolvers appeared to never connect). Returns false when
     * the address is blank, contains spaces, or is already listed.
     */
    fun addResolver(name: String, address: String): Boolean {
        if (_profile.value.locked) return false
        val cleanAddress = address.trim()
        if (cleanAddress.isEmpty() || cleanAddress.any { it.isWhitespace() }) return false
        val profile = _profile.value
        val existing = profile.resolvers.firstOrNull {
            it.address.equals(cleanAddress, ignoreCase = true)
        }
        if (existing != null) {
            // Already listed: just make it primary + selected.
            setPrimaryResolver(existing.address)
            return true
        }
        val entry = ResolverEntry(
            name = name.trim().ifEmpty { cleanAddress },
            address = cleanAddress,
            custom = true,
        )
        val selected = profile.selectedResolvers + cleanAddress
        update {
            it.copy(
                resolvers = it.resolvers + entry,
                selectedResolvers = selected,
                // New custom resolver becomes primary immediately.
                resolver = cleanAddress,
            )
        }
        return true
    }

    /** Removes a custom resolver. Presets cannot be removed. */
    fun removeResolver(address: String) = update { profile ->
        val entry = profile.resolvers.firstOrNull { it.address == address }
        if (entry == null || !entry.custom) {
            profile
        } else {
            val selected = profile.selectedResolvers - address
            profile.copy(
                resolvers = profile.resolvers.filterNot { it.address == address },
                selectedResolvers = selected,
                resolver = when {
                    profile.resolver != address -> profile.resolver
                    selected.isNotEmpty() -> selected.first()
                    else -> profile.resolver
                },
            )
        }
    }

    /** Toggles a resolver in/out of the rotation set. */
    fun toggleResolver(address: String) = update { profile ->
        val selected =
            if (address in profile.selectedResolvers) profile.selectedResolvers - address
            else profile.selectedResolvers + address
        profile.copy(
            selectedResolvers = selected,
            resolver = when {
                selected.isEmpty() -> profile.resolver
                profile.resolver in selected -> profile.resolver
                else -> selected.first()
            },
        )
    }

    /** Makes [address] the primary resolver and ensures it is selected. */
    fun setPrimaryResolver(address: String) = update { profile ->
        profile.copy(
            resolver = address,
            selectedResolvers = profile.selectedResolvers + address,
        )
    }

    fun selectAllResolvers() = update { profile ->
        profile.copy(
            selectedResolvers = profile.resolvers.map { it.address }.toSet(),
        )
    }

    fun clearResolvers() = update { profile ->
        profile.copy(selectedResolvers = emptySet())
    }

    /**
     * Primary-resolver setter (Settings field). The typed address
     * becomes primary and selected; if it is not a known entry yet it
     * is added as a custom resolver so it shows in the Resolvers tab
     * and is genuinely used on the next connect. Blank input is
     * ignored so a half-typed field cannot wipe the primary.
     */
    fun setResolver(resolver: String) = update { profile ->
        val clean = resolver.trim()
        if (clean.isEmpty() || clean.any { it.isWhitespace() }) {
            profile
        } else {
            val known = profile.resolvers.any {
                it.address.equals(clean, ignoreCase = true)
            }
            profile.copy(
                resolver = clean,
                resolvers = if (known) {
                    profile.resolvers
                } else {
                    profile.resolvers + ResolverEntry(
                        name = clean,
                        address = clean,
                        custom = true,
                    )
                },
                selectedResolvers = profile.selectedResolvers + clean,
            )
        }
    }

    // ---- Profile fields ---------------------------------------------------

    fun setTransport(transport: Transport) = update { it.copy(transport = transport) }

    fun setMode(mode: TunnelMode) = update { it.copy(mode = mode) }

    /** MTU cap: 0 = Auto (engine adapts per resolver), else fixed. */
    fun setMtu(mtu: Int) = update {
        it.copy(mtu = if (mtu in MTU_OPTIONS) mtu else 0)
    }

    fun setDomain(domain: String) = update {
        val next = it.copy(
            domain = domain.trim(),
            profileCustomized = true,
        )
        next.copy(profileSet = next.hasUsableCredentials)
    }

    fun setPublicKey(key: String) = update {
        val next = it.copy(
            publicKey = key.trim(),
            profileCustomized = true,
        )
        next.copy(profileSet = next.hasUsableCredentials)
    }

    /**
     * Add-Profile wizard manual path: creates/replaces the profile
     * with the owner's own domain/key plus quick-picked resolver and
     * record types, keeping other settings. Only valid input lands
     * (wizard validates too); returns false on invalid input.
     */
    fun createManualProfile(
        domain: String,
        publicKey: String,
        resolver: String?,
        recordTypes: Set<String>?,
    ): Boolean {
        val cleanDomain = domain.trim().lowercase()
        val cleanKey = publicKey.trim().lowercase()
        if (!isValidTunnelDomain(cleanDomain) ||
            !isValidPublicKey(cleanKey)
        ) {
            return false
        }
        val base = _profile.value
        val withResolver = if (resolver.isNullOrBlank()) {
            base
        } else {
            base.copy(
                resolver = resolver,
                selectedResolvers = base.selectedResolvers + resolver,
                resolvers = if (base.resolvers.any {
                        it.address.equals(resolver, ignoreCase = true)
                    }
                ) {
                    base.resolvers
                } else {
                    base.resolvers + ResolverEntry(
                        name = resolver, address = resolver, custom = true,
                    )
                },
            )
        }
        val next = withResolver.copy(
            domain = cleanDomain,
            publicKey = cleanKey,
            profileSet = true,
            profileCustomized = true,
            locked = false,
            serverProfileId = "",
            note = "",
            expiresAtEpochMs = 0,
            boundHwid = "",
            recordTypes = recordTypes?.takeIf { it.isNotEmpty() }
                ?: base.recordTypes,
        )
        _profile.value = next
        if (loaded) persist(next) else editedBeforeLoad = true
        return true
    }

    /**
     * Replaces the current profile with an imported `.nit` profile.
     * Bypasses the locked guard on purpose: importing (plain or
     * locked) is the way out of / into a locked profile. Caller is
     * responsible for disconnecting first if connected.
     */
    fun importProfile(profile: TunnelProfile) {
        // Imported = a real profile with provenance, whatever the
        // file said (also protects the factory migration).
        val imported = profile.copy(
            profileSet = true,
            profileCustomized = true,
        )
        _profile.value = imported
        if (loaded) persist(imported) else editedBeforeLoad = true
    }

    /** Removes a locked profile back to the empty (no-profile) state. */
    fun resetToDefaultProfile() = importProfile(TunnelProfile())

    /** Drag reorder resolvers; order persists and drives rotation. */
    fun reorderResolvers(fromAddress: String, toAddress: String) = update { profile ->
        val list = profile.resolvers.toMutableList()
        val from = list.indexOfFirst { it.address == fromAddress }
        val to = list.indexOfFirst { it.address == toAddress }
        if (from < 0 || to < 0 || from == to) profile else {
            val item = list.removeAt(from); list.add(to, item)
            profile.copy(resolvers = list)
        }
    }

    fun toggleConnection() {
        if (!_profile.value.isConfigured &&
            status.value.state != TunnelState.CONNECTED &&
            status.value.state != TunnelState.CONNECTING
        ) {
            com.trigco.nitrogen.core.AppLog.add(
                "profile", "Connect refused: no profile set up",
            )
            return
        }
        if (!Hwid.matches(
                _profile.value.boundHwid,
                DeviceHwid.current(getApplication()),
            ) &&
            status.value.state != TunnelState.CONNECTED &&
            status.value.state != TunnelState.CONNECTING
        ) {
            com.trigco.nitrogen.core.AppLog.add(
                "profile", "Connect refused: HWID mismatch",
            )
            return
        }
        if (_profile.value.isExpired() &&
            status.value.state != TunnelState.CONNECTED &&
            status.value.state != TunnelState.CONNECTING
        ) {
            com.trigco.nitrogen.core.AppLog.add(
                "profile", "Connect refused: profile expired",
            )
            return
        }
        viewModelScope.launch {
            when (status.value.state) {
                TunnelState.CONNECTED, TunnelState.CONNECTING -> engine.stop()
                else -> engine.start(_profile.value)
            }
        }
    }
}
