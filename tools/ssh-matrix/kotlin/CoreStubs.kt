package com.trigco.nitrogen.core

/** Test stub: prints instead of the in-app ring buffer. */
object AppLog {
    @Synchronized
    fun add(tag: String, message: String) {
        println("    [log:$tag] $message")
    }
}

/** Test stub: no file persistence off-device. */
object CrashLog {
    fun record(line: String) {
        println("    [crashlog] $line")
    }

    fun stage(line: String) {
        println("    [stage] $line")
    }
}

enum class TunnelState { DISCONNECTED, CONNECTING, CONNECTED, ERROR }

data class TunnelStatus(
    val state: TunnelState = TunnelState.DISCONNECTED,
    val activeRecordType: String? = null,
    val message: String = "",
)
