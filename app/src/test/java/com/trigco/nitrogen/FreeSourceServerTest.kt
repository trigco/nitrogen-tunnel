package com.trigco.nitrogen

import com.trigco.nitrogen.data.AutoPoolConfig
import com.trigco.nitrogen.data.DefaultServer
import com.trigco.nitrogen.data.DefaultServerList
import com.trigco.nitrogen.data.DefaultServers
import com.trigco.nitrogen.ui.ServerSourceFilter
import com.trigco.nitrogen.ui.matches
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Free-source slice (v0.8.83): worker merges free public
 * servers into servers[] with source "vpngate" / "vpnbook",
 * cred "none", autoPool false; panel rows carry source
 * "panel" (absent on
 * older payloads). Source must survive parse AND the encrypted
 * cache round-trip (the v0.8.72 flag/icon drop), drive the
 * All/Default/VPN Gate chips + search, and never enter Auto.
 * Fake payload shapes only.
 */
class FreeSourceServerTest {

    private fun serverJson(
        id: String,
        country: String,
        city: String,
        source: String?,
        autoPool: Boolean = false,
    ): JSONObject {
        val obj = JSONObject()
            .put("id", id)
            .put("country", country)
            .put("city", city)
            .put("proto", "udp")
            .put("host", "$id.example.test")
            .put("port", 1194)
            .put(
                "config",
                "client\nremote $id.example.test 1194 udp\n" +
                    "<ca>\nfake-ca\n</ca>\n",
            )
            .put("autoPool", autoPool)
        if (source != null) obj.put("source", source)
        return obj
    }

    private fun payload(withCounts: Boolean = true): JSONObject {
        val root = JSONObject()
            .put("version", 2)
            .put(
                "servers",
                JSONArray()
                    .put(
                        serverJson(
                            "panel-jp", "Japan", "Tokyo",
                            "panel", autoPool = true,
                        ).put("cred", "shared"),
                    )
                    .put(
                        // Older panel: no source field at all.
                        serverJson(
                            "panel-de", "Germany", "Berlin", null,
                        ).put("cred", "shared"),
                    )
                    .put(
                        serverJson(
                            "vg-jp-1", "Japan", "Free 1", "vpngate",
                        ).put("cred", "none")
                            .put(
                                "description",
                                "VPN Gate free public server · " +
                                    "operator logs kept 2 weeks",
                            ),
                    )
                    .put(
                        serverJson(
                            "vg-kr-1", "South Korea", "Free 1",
                            " VpnGate ",
                        ).put("cred", "none"),
                    )
                    .put(
                        serverJson(
                            "vb-ca-1", "Canada", "Free 1",
                            "vpnbook",
                        ).put("cred", "none")
                            .put(
                                "description",
                                "VPNBook free public server",
                            ),
                    ),
            )
        if (withCounts) {
            root.put(
                "counts",
                JSONObject().put("servers", 5)
                    .put("vpnGate", 2).put("vpnBook", 1),
            )
        }
        return root
    }

    @Test
    fun parseReadsSourceAndCounts() {
        val list = DefaultServers.parseRoot(payload())
        val byId = list.servers.associateBy { it.id }
        assertEquals(5, list.servers.size)
        assertEquals("panel", byId.getValue("panel-jp").source)
        assertFalse(byId.getValue("panel-jp").isVpnGate)
        // Absent source (older payload) reads as panel.
        assertEquals("panel", byId.getValue("panel-de").source)
        assertFalse(byId.getValue("panel-de").isVpnGate)
        assertEquals("vpngate", byId.getValue("vg-jp-1").source)
        assertTrue(byId.getValue("vg-jp-1").isVpnGate)
        // Case/whitespace from the worker is normalised.
        assertTrue(byId.getValue("vg-kr-1").isVpnGate)
        assertEquals("vpnbook", byId.getValue("vb-ca-1").source)
        assertTrue(byId.getValue("vb-ca-1").isVpnBook)
        assertTrue(byId.getValue("vb-ca-1").isFreeSource)
        assertFalse(byId.getValue("vb-ca-1").isVpnGate)
        assertEquals(
            "VPN Gate · Free",
            byId.getValue("vg-jp-1").freeSourceBadge,
        )
        assertEquals(
            "VPNBook · Free",
            byId.getValue("vb-ca-1").freeSourceBadge,
        )
        assertEquals(null, byId.getValue("panel-jp").freeSourceBadge)
        assertEquals(2, list.counts.vpnGate)
        assertEquals(1, list.counts.vpnBook)
        assertEquals(5, list.counts.servers)
    }

    @Test
    fun countsAbsentIsMinusOne() {
        val list = DefaultServers.parseRoot(
            payload(withCounts = false),
        )
        assertEquals(-1, list.counts.vpnGate)
        assertEquals(-1, list.counts.vpnBook)
    }

    @Test
    fun cacheRoundTripKeepsSource() {
        val list = DefaultServers.parseRoot(payload())
        val restored = DefaultServers.parseRoot(
            DefaultServers.cacheJson(list),
        )
        val byId = restored.servers.associateBy { it.id }
        assertTrue(byId.getValue("vg-jp-1").isVpnGate)
        assertTrue(byId.getValue("vg-kr-1").isVpnGate)
        assertTrue(byId.getValue("vb-ca-1").isVpnBook)
        assertFalse(byId.getValue("panel-jp").isVpnGate)
        assertFalse(byId.getValue("panel-de").isVpnGate)
        assertEquals(
            "VPN Gate free public server · " +
                "operator logs kept 2 weeks",
            byId.getValue("vg-jp-1").description,
        )
        assertEquals(2, restored.counts.vpnGate)
        assertEquals(1, restored.counts.vpnBook)
    }

    @Test
    fun searchMatchesSourceTermsOnlyForVpnGate() {
        val list = DefaultServers.parseRoot(payload())
        val byId = list.servers.associateBy { it.id }
        val vg = byId.getValue("vg-jp-1")
        val panel = byId.getValue("panel-jp")
        for (q in listOf(
            "vpn gate", "vpngate", "free", "japan free",
            "vpn gate japan", "Japan",
        )) {
            assertTrue("vg should match '$q'", matches(vg, q))
        }
        for (q in listOf("vpn gate", "vpngate", "free")) {
            assertFalse(
                "panel must not match '$q'",
                matches(panel, q),
            )
        }
        assertTrue(matches(panel, "japan"))
        assertTrue(matches(panel, "tokyo"))
        val vb = byId.getValue("vb-ca-1")
        for (q in listOf(
            "vpnbook", "vpn book", "free", "canada free",
        )) {
            assertTrue("vb should match '$q'", matches(vb, q))
        }
        assertFalse(matches(vb, "vpngate"))
        assertFalse(matches(vg, "vpnbook"))
        assertFalse(matches(panel, "vpnbook"))
    }

    @Test
    fun sourceFilterAccepts() {
        val list = DefaultServers.parseRoot(payload())
        val byId = list.servers.associateBy { it.id }
        val vg = byId.getValue("vg-jp-1")
        val panel = byId.getValue("panel-jp")
        assertTrue(ServerSourceFilter.ALL.accepts(vg))
        assertTrue(ServerSourceFilter.ALL.accepts(panel))
        assertTrue(ServerSourceFilter.DEFAULT.accepts(panel))
        assertFalse(ServerSourceFilter.DEFAULT.accepts(vg))
        assertTrue(ServerSourceFilter.VPN_GATE.accepts(vg))
        assertFalse(ServerSourceFilter.VPN_GATE.accepts(panel))
        val vb = byId.getValue("vb-ca-1")
        assertTrue(ServerSourceFilter.ALL.accepts(vb))
        assertFalse(ServerSourceFilter.DEFAULT.accepts(vb))
        assertTrue(ServerSourceFilter.VPN_BOOK.accepts(vb))
        assertFalse(ServerSourceFilter.VPN_BOOK.accepts(vg))
        assertFalse(ServerSourceFilter.VPN_GATE.accepts(vb))
        assertTrue(ServerSourceFilter.VPN_BOOK.isFreeSourceView)
        assertTrue(ServerSourceFilter.VPN_GATE.isFreeSourceView)
        assertFalse(ServerSourceFilter.ALL.isFreeSourceView)
        assertFalse(ServerSourceFilter.DEFAULT.isFreeSourceView)
    }

    private fun server(
        id: String,
        source: String,
        autoPool: Boolean = false,
    ) = DefaultServer(
        id = id,
        country = "Japan",
        city = "Free 1",
        proto = "udp",
        host = "$id.example.test",
        port = 1194,
        config = "client\n",
        autoPool = autoPool,
        source = source,
    )

    private fun serverList(servers: List<DefaultServer>) =
        DefaultServerList(
            version = 2,
            servers = servers,
            username = "",
            password = "",
            autoPool = AutoPoolConfig(enabled = true),
        )

    @Test
    fun autoPoolNeverPicksFreeSources() {
        // Flagged panel only, as published.
        assertEquals(
            listOf("panel-jp"),
            serverList(
                listOf(
                    server("panel-jp", "panel", autoPool = true),
                    server("vg-1", "vpngate"),
                ),
            ).poolServers().map { it.id },
        )
        // Even a mistakenly flagged vpngate stays out.
        assertEquals(
            listOf("panel-jp"),
            serverList(
                listOf(
                    server("panel-jp", "panel", autoPool = true),
                    server("vg-1", "vpngate", autoPool = true),
                ),
            ).poolServers().map { it.id },
        )
        // Forgotten-flag fallback: panel servers, not all.
        assertEquals(
            listOf("panel-jp", "panel-de"),
            serverList(
                listOf(
                    server("panel-jp", "panel"),
                    server("vg-1", "vpngate"),
                    server("panel-de", "panel"),
                ),
            ).poolServers().map { it.id },
        )
        // Only free sources published: Auto has no pool.
        assertTrue(
            serverList(
                listOf(
                    server("vg-1", "vpngate"),
                    server("vb-1", "vpnbook", autoPool = true),
                ),
            ).poolServers().isEmpty(),
        )
        // Flagged panel + flagged VPNBook: panel only.
        assertEquals(
            listOf("panel-jp"),
            serverList(
                listOf(
                    server("panel-jp", "panel", autoPool = true),
                    server("vb-1", "vpnbook", autoPool = true),
                ),
            ).poolServers().map { it.id },
        )
    }
}
