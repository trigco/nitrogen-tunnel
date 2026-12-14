package com.trigco.nitrogen.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.trigco.nitrogen.core.GoTunnelEngine
import com.trigco.nitrogen.data.ProfileStore
import com.trigco.nitrogen.core.TunnelEngine
import com.trigco.nitrogen.core.TunnelState
import com.trigco.nitrogen.model.RecordTypes
import com.trigco.nitrogen.model.ResolverEntry
import com.trigco.nitrogen.model.Transport
import com.trigco.nitrogen.model.TunnelMode
import com.trigco.nitrogen.model.TunnelProfile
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

    fun selectRecommended() = update {
        it.copy(recordTypes = RecordTypes.recommended)
    }

    fun selectAll() = update {
        it.copy(recordTypes = RecordTypes.all.map { type -> type.name }.toSet())
    }

    fun clearRecordTypes() = update {
        it.copy(recordTypes = emptySet())
    }

    // ---- Resolvers ------------------------------------------------------

    /**
     * Adds a custom resolver and selects it. Returns false when the
     * address is blank, contains spaces, or is already in the list.
     */
    fun addResolver(name: String, address: String): Boolean {
        val cleanAddress = address.trim()
        if (cleanAddress.isEmpty() || cleanAddress.any { it.isWhitespace() }) return false
        val profile = _profile.value
        if (profile.resolvers.any { it.address.equals(cleanAddress, ignoreCase = true) }) {
            return false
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
                resolver = if (it.selectedResolvers.isEmpty()) cleanAddress else it.resolver,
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

    /** Legacy single-resolver setter (Settings field); keeps selection in sync. */
    fun setResolver(resolver: String) = update { profile ->
        val known = profile.resolvers.any { it.address == resolver }
        profile.copy(
            resolver = resolver,
            selectedResolvers =
                if (known) profile.selectedResolvers + resolver
                else profile.selectedResolvers,
        )
    }

    // ---- Profile fields ---------------------------------------------------

    fun setTransport(transport: Transport) = update { it.copy(transport = transport) }

    fun setMode(mode: TunnelMode) = update { it.copy(mode = mode) }

    fun setDomain(domain: String) = update { it.copy(domain = domain.trim()) }

    fun setPublicKey(key: String) = update { it.copy(publicKey = key.trim()) }

    fun toggleConnection() {
        viewModelScope.launch {
            when (status.value.state) {
                TunnelState.CONNECTED, TunnelState.CONNECTING -> engine.stop()
                else -> engine.start(_profile.value)
            }
        }
    }
}
