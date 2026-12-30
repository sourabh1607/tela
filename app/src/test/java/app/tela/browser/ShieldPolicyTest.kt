package app.tela.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The v0.1.1 crash: shield checks on the intercept/bridge threads read
 * webView.url off the UI thread. These tests pin the replacement contract —
 * the decision comes from the cached page URL and plain booleans only.
 */
class ShieldPolicyTest {

    @Test
    fun shieldOnByDefault() {
        assertTrue(ShieldPolicy.isOn(globalEnabled = true, siteOff = false))
    }

    @Test
    fun globalOffWins() {
        assertFalse(ShieldPolicy.isOn(globalEnabled = false, siteOff = false))
        assertFalse(ShieldPolicy.isOn(globalEnabled = false, siteOff = true))
    }

    @Test
    fun perSiteOffWins() {
        assertFalse(ShieldPolicy.isOn(globalEnabled = true, siteOff = true))
    }

    @Test
    fun siteKeyFromCachedUrl() {
        assertEquals("youtube.com", ShieldPolicy.siteOf("https://www.youtube.com/watch?v=x"))
        assertEquals("example.com", ShieldPolicy.siteOf("https://example.com/"))
        assertEquals("", ShieldPolicy.siteOf("about:blank"))
        assertEquals("", ShieldPolicy.siteOf(""))
    }
}
