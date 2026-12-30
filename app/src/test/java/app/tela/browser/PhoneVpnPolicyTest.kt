package app.tela.browser

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** v0.2.0: form-factor defaults, history policy, WireGuard config. */
class PhoneVpnPolicyTest {

    @Test
    fun tvDetectionRequiresTvSignals() {
        assertTrue(FormFactor.isTv(Configuration.UI_MODE_TYPE_TELEVISION, false))
        assertTrue(FormFactor.isTv(Configuration.UI_MODE_TYPE_NORMAL, true))
        // Phone / Test Lab virtual phone: neither signal -> phone UI.
        assertFalse(FormFactor.isTv(Configuration.UI_MODE_TYPE_NORMAL, false))
        assertFalse(FormFactor.isTv(Configuration.UI_MODE_TYPE_DESK, false))
    }

    @Test
    fun tvDefaultsUnchangedFromV014() {
        val d = FormFactor.defaults(isTv = true)
        assertTrue(d.desktopUaByDefault)
        assertTrue(d.cursorByDefault)
        assertTrue(d.youtubeTvByDefault)
        assertTrue(d.landscapeLocked)
        assertTrue(d.fullscreen)
    }

    @Test
    fun phoneDefaultsAreTouchFirst() {
        val d = FormFactor.defaults(isTv = false)
        assertFalse(d.desktopUaByDefault) // mobile UA
        assertFalse(d.cursorByDefault) // touch, no cursor
        assertFalse(d.youtubeTvByDefault) // normal m.youtube, no /tv
        assertFalse(d.landscapeLocked)
        assertFalse(d.fullscreen)
    }

    @Test
    fun historyRecordsNewestFirstWithoutConsecutiveDupes() {
        var h = emptyList<HistoryEntry>()
        h = HistoryPolicy.record(h, "A", "https://a.example", 1)
        h = HistoryPolicy.record(h, "B", "https://b.example", 2)
        h = HistoryPolicy.record(h, "B again", "https://b.example", 3)
        assertEquals(2, h.size)
        assertEquals("https://b.example", h[0].url)
        assertEquals(3L, h[0].visitedAt)
        assertEquals("https://a.example", h[1].url)
    }

    @Test
    fun historySkipsBlankAndCaps() {
        var h = HistoryPolicy.record(emptyList(), "x", "about:blank", 1)
        assertTrue(h.isEmpty())
        for (i in 0 until HistoryPolicy.MAX_ENTRIES + 50) {
            h = HistoryPolicy.record(h, "t$i", "https://e.example/$i", i.toLong())
        }
        assertEquals(HistoryPolicy.MAX_ENTRIES, h.size)
    }

    private val sampleConfig = """
        [Interface]
        PrivateKey = AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=
        Address = 10.2.0.2/32
        DNS = 10.2.0.1

        [Peer]
        PublicKey = AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=
        Endpoint = nl-free.example.com:51820
        AllowedIPs = 0.0.0.0/0, ::/0
        PersistentKeepalive = 25
    """.trimIndent()

    @Test
    fun wireGuardConfigParsesAndSummarisesWithoutKeys() {
        val config = WgConfig.parse(sampleConfig)
        assertEquals(1, config.peers.size)
        val summary = WgConfig.summary(config)
        assertTrue(summary.contains("nl-free.example.com"))
        assertTrue(summary.contains("10.2.0.1"))
        assertFalse(summary.contains("AQEBAQ"))
        assertFalse(summary.contains("AgICAg"))
    }

    @Test
    fun wireGuardConfigRejectsGarbage() {
        for (bad in listOf("", "hello", "[Interface]\nPrivateKey = x")) {
            try {
                WgConfig.parse(bad)
                fail("should reject: $bad")
            } catch (expected: Exception) {
                // IllegalArgumentException or BadConfigException: both fine.
            }
        }
    }

    @Test
    fun tunnelNameSanitised() {
        assertEquals("nl-free", WgConfig.tunnelName("nl-free.conf"))
        assertEquals("my-vpn-1", WgConfig.tunnelName("my vpn 1.conf"))
        assertEquals("tela-vpn", WgConfig.tunnelName(null))
        assertTrue(WgConfig.tunnelName("a-very-long-config-name-here.conf").length <= 15)
    }

    @Test
    fun providerRankingIsWindscribeProtonRiseup() {
        val names = VpnProviders.RANKED.map { it.name }
        assertEquals(
            listOf("Windscribe Free", "Proton VPN Free", "RiseupVPN / Calyx VPN"),
            names
        )
        // Limits are stated, not hidden.
        assertTrue(VpnProviders.RANKED.all { it.limits.isNotBlank() })
        assertTrue(VpnProviders.RANKED[0].limits.contains("10 GB"))
        assertTrue(VpnProviders.RANKED[1].limits.contains("random"))
    }
}
