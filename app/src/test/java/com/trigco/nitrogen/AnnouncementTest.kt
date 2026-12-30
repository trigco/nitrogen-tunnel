package com.trigco.nitrogen

import com.trigco.nitrogen.data.DefaultServerList
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.data.PanelAnnouncement
import com.trigco.nitrogen.data.parseAnnouncementExpiry
import org.junit.Assert.assertEquals
import org.junit.Test

class AnnouncementTest {
    private fun ann(
        id: String,
        configVersion: Int = 0,
        showOnce: Boolean = true,
        expiry: String = "",
        enabled: Boolean = true,
        type: String = "feature",
    ) = PanelAnnouncement(
        id = id, title = "Title $id", body = "Body",
        type = type, configVersion = configVersion,
        showOnce = showOnce, expiry = expiry, enabled = enabled,
    )

    private fun queue(
        announcements: List<PanelAnnouncement>,
        payloadVersion: Int = 5,
        stored: Int = 3,
        dismissed: Set<String> = emptySet(),
        session: Set<String> = emptySet(),
        nowMs: Long = 1_800_000_000_000L,
    ) = DefaultServers.announcementQueue(
        DefaultServerList(
            version = 1, servers = emptyList(),
            configVersion = payloadVersion,
            announcements = announcements,
        ),
        stored, dismissed, session, nowMs,
    ).map { it.id }

    @Test
    fun newerConfigQueuesInPayloadOrder() {
        assertEquals(
            listOf("a", "b", "c"),
            queue(listOf(ann("a"), ann("b"), ann("c"))),
        )
    }

    @Test
    fun showOnceNeedsNewerVersionAndUndismissed() {
        assertEquals(
            emptyList<String>(),
            queue(listOf(ann("a")), payloadVersion = 3, stored = 3),
        )
        assertEquals(
            listOf("b"),
            queue(
                listOf(ann("a"), ann("b")),
                dismissed = setOf("a"),
            ),
        )
        assertEquals(
            listOf("new"),
            queue(
                listOf(
                    ann("old", configVersion = 2),
                    ann("new", configVersion = 9),
                ),
                payloadVersion = 3, stored = 3,
            ),
        )
    }

    @Test
    fun alwaysShowsRegardlessButOncePerSession() {
        val always = ann("always", showOnce = false)
        assertEquals(
            listOf("always"),
            queue(
                listOf(always), payloadVersion = 3, stored = 3,
                dismissed = setOf("always"),
            ),
        )
        assertEquals(
            emptyList<String>(),
            queue(listOf(always), session = setOf("always")),
        )
    }

    @Test
    fun disabledExpiredBlankAndDuplicatesNeverQueue() {
        assertEquals(
            listOf("ok"),
            queue(
                listOf(
                    ann("off", enabled = false),
                    ann("gone", expiry = "2020-01-01"),
                    ann("ok"),
                    ann("ok"),
                    PanelAnnouncement(id = "blank", title = " "),
                ),
            ),
        )
    }

    @Test
    fun expiryFormats() {
        val jan15_2027 = 1_799_971_200_000L // 2027-01-15T00:00Z
        assertEquals(0L, parseAnnouncementExpiry(""))
        assertEquals(0L, parseAnnouncementExpiry("not-a-date"))
        assertEquals(
            jan15_2027, parseAnnouncementExpiry("1799971200"),
        )
        assertEquals(
            jan15_2027, parseAnnouncementExpiry("1799971200000"),
        )
        assertEquals(
            jan15_2027,
            parseAnnouncementExpiry("2027-01-15T00:00:00Z"),
        )
        assertEquals(
            jan15_2027 + 86_400_000L,
            parseAnnouncementExpiry("2027-01-15"),
        )
    }

    @Test
    fun typeNormalisation() {
        assertEquals("server", ann("a", type = "Server").normalizedType)
        assertEquals(
            "maintenance",
            ann("a", type = "maintenance").normalizedType,
        )
        assertEquals(
            "feature", ann("a", type = "promo").normalizedType,
        )
    }
}
