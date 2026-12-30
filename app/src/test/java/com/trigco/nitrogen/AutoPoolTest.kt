package com.trigco.nitrogen

import com.trigco.nitrogen.data.AutoPoolConfig
import com.trigco.nitrogen.data.AutoPoolSelector
import com.trigco.nitrogen.data.AutoPoolStrategy
import com.trigco.nitrogen.data.DefaultServer
import com.trigco.nitrogen.data.DefaultServerList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoPoolTest {
    private fun server(id: String, autoPool: Boolean = false) =
        DefaultServer(
            id = id, country = "Country $id", city = "",
            proto = "udp", host = "$id.example", port = 1194,
            config = "client", autoPool = autoPool,
        )

    private fun list(
        servers: List<DefaultServer>,
        enabled: Boolean = true,
    ) = DefaultServerList(
        version = 1, servers = servers,
        username = "", password = "",
        autoPool = AutoPoolConfig(enabled = enabled),
    )

    @Test
    fun strategyParse() {
        assertEquals(
            AutoPoolStrategy.LOWEST_PING,
            AutoPoolStrategy.parse("lowest-ping"),
        )
        assertEquals(
            AutoPoolStrategy.LOWEST_PING,
            AutoPoolStrategy.parse("LOWEST_PING"),
        )
        assertEquals(
            AutoPoolStrategy.LOWEST_PING,
            AutoPoolStrategy.parse("whatever"),
        )
        assertEquals(
            AutoPoolStrategy.LOWEST_PING,
            AutoPoolStrategy.parse(null),
        )
        assertEquals(
            AutoPoolStrategy.LOAD_BALANCE,
            AutoPoolStrategy.parse("load_balance"),
        )
        assertEquals(
            AutoPoolStrategy.LOAD_BALANCE,
            AutoPoolStrategy.parse("random"),
        )
        assertEquals(
            AutoPoolStrategy.LOAD_BALANCE,
            AutoPoolStrategy.parse("weighted"),
        )
        assertEquals(
            AutoPoolStrategy.FAILOVER,
            AutoPoolStrategy.parse("failover"),
        )
        assertEquals(
            AutoPoolStrategy.FAILOVER,
            AutoPoolStrategy.parse("sticky"),
        )
    }

    @Test
    fun configClamp() {
        val clamped = AutoPoolConfig(
            enabled = true, rotateMinutes = 99_999,
            healthCheckSeconds = 1,
        ).sanitized()
        assertEquals(1440, clamped.rotateMinutes)
        assertEquals(15, clamped.healthCheckSeconds)
        val clampedLow = AutoPoolConfig(
            rotateMinutes = -5, healthCheckSeconds = 99_999,
        ).sanitized()
        assertEquals(0, clampedLow.rotateMinutes)
        assertEquals(3600, clampedLow.healthCheckSeconds)
    }

    @Test
    fun poolMembers() {
        val a = server("a", autoPool = true)
        val b = server("b")
        val c = server("c", autoPool = true)
        assertEquals(
            listOf("a", "c"),
            list(listOf(a, b, c)).poolServers().map { it.id },
        )
        // Enabled but none flagged: all servers, never dead-end.
        assertEquals(
            listOf("a", "b"),
            list(listOf(server("a"), b)).poolServers().map { it.id },
        )
        assertEquals(
            emptyList<String>(),
            list(listOf(a, b), enabled = false)
                .poolServers().map { it.id },
        )
        assertEquals(
            emptyList<String>(),
            list(emptyList()).poolServers().map { it.id },
        )
    }

    @Test
    fun lowestPingAndExclusion() {
        val pool = listOf(server("a"), server("b"), server("c"))
        val pings = mapOf("a" to 300, "b" to 80, "c" to 150)
        assertEquals(
            "b",
            AutoPoolSelector.pick(
                AutoPoolStrategy.LOWEST_PING, pool, pings,
            )?.id,
        )
        assertEquals(
            "c",
            AutoPoolSelector.pick(
                AutoPoolStrategy.LOWEST_PING, pool, pings,
                excluded = setOf("b"),
            )?.id,
        )
        assertEquals(80, AutoPoolSelector.bestPing(pool, pings))
        assertNull(
            AutoPoolSelector.pick(
                AutoPoolStrategy.LOWEST_PING, emptyList(), pings,
            ),
        )
    }

    @Test
    fun deadAndUnmeasuredRanking() {
        val pool = listOf(
            server("dead"), server("slow"),
            server("unknown"), server("fast"),
        )
        val pings = mapOf("dead" to -1, "slow" to 400, "fast" to 90)
        assertEquals(
            listOf("fast", "slow", "unknown", "dead"),
            AutoPoolSelector.ranked(pool, pings).map { it.id },
        )
        // Excluded dropped unless that empties the list.
        assertEquals(
            listOf("fast", "slow", "unknown", "dead"),
            AutoPoolSelector.ranked(
                pool, pings,
                excluded = setOf("fast", "slow", "unknown", "dead"),
            ).map { it.id },
        )
        assertNull(
            AutoPoolSelector.bestPing(
                pool, mapOf("dead" to -1),
            ),
        )
    }

    @Test
    fun failoverStayDeadExcludedInitial() {
        val pool = listOf(server("a"), server("b"), server("c"))
        val pings = mapOf("a" to 300, "b" to 80, "c" to 150)
        // Stays on current while healthy, even if slower.
        assertEquals(
            "a",
            AutoPoolSelector.pick(
                AutoPoolStrategy.FAILOVER, pool, pings,
                currentId = "a",
            )?.id,
        )
        // Stays while unmeasured.
        assertEquals(
            "a",
            AutoPoolSelector.pick(
                AutoPoolStrategy.FAILOVER, pool,
                mapOf("b" to 80), currentId = "a",
            )?.id,
        )
        // Dead current -> ranked first.
        assertEquals(
            "b",
            AutoPoolSelector.pick(
                AutoPoolStrategy.FAILOVER, pool,
                mapOf("a" to -1, "b" to 80, "c" to 150),
                currentId = "a",
            )?.id,
        )
        // Excluded current -> ranked first of the rest.
        assertEquals(
            "c",
            AutoPoolSelector.pick(
                AutoPoolStrategy.FAILOVER, pool, pings,
                excluded = setOf("a", "b"), currentId = "a",
            )?.id,
        )
        // Initial pick (no current) -> ranked first.
        assertEquals(
            "b",
            AutoPoolSelector.pick(
                AutoPoolStrategy.FAILOVER, pool, pings,
            )?.id,
        )
    }

    @Test
    fun loadBalanceWeightedSlices() {
        val pool = listOf(server("a"), server("b"), server("c"))
        val pings = mapOf("a" to 300, "b" to 80, "c" to 150)
        fun roll(r: Double) = AutoPoolSelector.pick(
            AutoPoolStrategy.LOAD_BALANCE, pool, pings,
            random = r,
        )?.id
        assertEquals("a", roll(0.0))
        assertEquals("b", roll(0.4))
        assertEquals("c", roll(0.99))
        // Measured-dead never draws while healthy exist.
        val withDead = pool + server("dead")
        val deadPings = pings + ("dead" to -1)
        for (r in listOf(0.0, 0.25, 0.5, 0.75, 0.99)) {
            val picked = AutoPoolSelector.pick(
                AutoPoolStrategy.LOAD_BALANCE, withDead,
                deadPings, random = r,
            )?.id
            assertEquals(true, picked != "dead")
        }
    }
}
