package com.trigco.nitrogen

import com.trigco.nitrogen.data.DefaultServerList
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.data.PanelDeviceMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceMessageTest {
    private fun msg(
        id: String,
        expiry: String = "",
        createdAt: Long = 0L,
        showOnce: Boolean = true,
    ) = PanelDeviceMessage(
        id = id, title = "Title $id", body = "Body",
        createdAt = createdAt, expiry = expiry,
        showOnce = showOnce,
    )

    private fun queue(
        messages: List<PanelDeviceMessage>,
        revoked: List<String> = emptyList(),
        read: Set<String> = emptySet(),
        session: Set<String> = emptySet(),
        nowMs: Long = 1_800_000_000_000L,
    ) = DefaultServers.deviceMessageQueue(
        DefaultServerList(
            version = 1, servers = emptyList(),
            username = "", password = "",
            deviceMessages = messages,
            revokedDeviceMessageIds = revoked,
        ),
        read, session, nowMs,
    ).map { it.id }

    @Test
    fun unreadUnexpiredQueueInOrder() {
        assertEquals(
            listOf("a", "b"),
            queue(listOf(msg("a"), msg("b"))),
        )
    }

    @Test
    fun readRevokedExpiredAndSessionShownAreSuppressed() {
        assertEquals(
            listOf("keep"),
            queue(
                listOf(
                    msg("read"), msg("revoked"),
                    msg("expired", expiry = "2020-01-01"),
                    msg("shown"), msg("keep"),
                ),
                revoked = listOf("revoked"),
                read = setOf("read"),
                session = setOf("shown"),
            ),
        )
    }

    @Test
    fun everyLaunchMessageReshowsAfterRead() {
        assertEquals(
            listOf("again"),
            queue(
                listOf(msg("again", showOnce = false)),
                read = setOf("again"),
            ),
        )
    }

    @Test
    fun futureExpiryStillShows() {
        assertEquals(
            listOf("a"),
            queue(listOf(msg("a", expiry = "2999-01-01"))),
        )
    }
}
