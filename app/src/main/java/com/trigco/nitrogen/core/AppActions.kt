package com.trigco.nitrogen.core

import android.content.Context
import android.content.Intent
import com.trigco.nitrogen.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Entry-point actions shared by the Quick Settings tile, launcher
 * shortcuts (static + dynamic) and the VPN notification. Every route
 * lands on [MainActivity] with [EXTRA_ACTION] set; MainActivity parks
 * it in [PendingAppAction] and NitrogenApp consumes it once the saved
 * profile has loaded (a cold-start shortcut must not race the
 * DataStore load and wrongly report "no profile").
 */
object AppActions {
    const val EXTRA_ACTION = "app_action"
    const val ACTION_CONNECT = "action_connect"
    const val ACTION_DISCONNECT = "action_disconnect"
    const val ACTION_ADD_PROFILE = "action_add_profile"

    val all: Set<String> = setOf(
        ACTION_CONNECT, ACTION_DISCONNECT, ACTION_ADD_PROFILE,
    )

    /** Intent that opens the app and performs [action] there. */
    fun intent(context: Context, action: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            // VIEW so launcher shortcuts (which require a VIEW intent)
            // and tile/notification PendingIntents share one shape.
            this.action = Intent.ACTION_VIEW
            putExtra(EXTRA_ACTION, action)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }

    /** Plain "open the app" intent (notification tap / Open action). */
    fun openIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
}

/** One-shot pending [AppActions] action, consumed by NitrogenApp. */
object PendingAppAction {
    private val _action = MutableStateFlow<String?>(null)
    val action: StateFlow<String?> = _action.asStateFlow()

    fun post(action: String?) {
        if (action != null && action in AppActions.all) {
            _action.value = action
        }
    }

    fun consume(): String? {
        val current = _action.value
        _action.value = null
        return current
    }
}
