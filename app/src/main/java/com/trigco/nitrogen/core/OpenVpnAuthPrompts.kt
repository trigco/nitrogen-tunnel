package com.trigco.nitrogen.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Bridge between the OpenVPN core thread (which blocks inside
 * connect) and the Compose prompt sheet. The client posts one
 * pending prompt and parks on a latch; the UI collects [pending],
 * shows the sheet, and submits or cancels. Same process as the
 * VpnService, so no IPC and secrets never touch an Intent.
 *
 * One prompt at a time: posting a new one cancels the old.
 * Disconnect/stop calls [cancelPending] so a parked core thread
 * wakes immediately instead of waiting out the timeout.
 */
object OpenVpnAuthPrompts {

    class Pending(
        val id: Long,
        val profileName: String,
        val plan: OpenVpnAuth.PromptPlan,
        private val latch: CountDownLatch,
    ) {
        @Volatile
        var result: OpenVpnAuth.PromptResult? = null
            private set

        fun submit(value: OpenVpnAuth.PromptResult) {
            result = value
            latch.countDown()
        }

        fun cancel() {
            result = null
            latch.countDown()
        }
    }

    private val nextId = AtomicLong(1)
    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending

    /**
     * Post [plan] and block the calling (core) thread until the
     * user submits, cancels, the prompt is replaced, or
     * [timeoutMs] passes. Returns null on cancel/timeout.
     */
    fun requestBlocking(
        profileName: String,
        plan: OpenVpnAuth.PromptPlan,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): OpenVpnAuth.PromptResult? {
        val latch = CountDownLatch(1)
        val prompt = Pending(
            nextId.getAndIncrement(), profileName, plan, latch,
        )
        _pending.value?.cancel()
        _pending.value = prompt
        try {
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            // Only clear our own prompt; a newer one stays.
            if (_pending.value?.id == prompt.id) {
                _pending.value = null
            }
        }
        return prompt.result
    }

    /** Wake any parked core thread with a cancellation. */
    fun cancelPending() {
        _pending.value?.cancel()
        _pending.value = null
    }

    const val DEFAULT_TIMEOUT_MS = 180_000L
}
