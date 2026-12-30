package com.trigco.nitrogen.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Built-in OpenVPN engine (v0.8.50): libovpn3.so ships inside the
 * APK (Md decision — reliability over APK size, no download
 * sheet, works offline). OpenVPN3 core from tim06 1.1.3.
 */
object OpenVpnEngineManager {
    const val ENGINE_VERSION = "1.1.3"

    sealed interface State {
        data object NotInstalled : State
        data class Downloading(val fraction: Float) : State
        data class Installed(
            val version: String,
            val sizeBytes: Long,
        ) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(
        State.Installed(ENGINE_VERSION, 0L),
    )
    val state: StateFlow<State> = _state

    @Volatile
    private var loaded = false

    fun refresh(context: Context) {
        _state.value = State.Installed(ENGINE_VERSION, 0L)
    }

    fun isInstalled(context: Context): Boolean = true

    fun downloadSizeMb(): String = "0"

    suspend fun ensureLoaded(
        context: Context,
        onProgress: (Float) -> Unit = {},
    ) {
        if (!loaded) {
            System.loadLibrary("ovpn3")
            loaded = true
        }
        onProgress(1f)
    }

    fun delete(context: Context): Boolean = false
}
