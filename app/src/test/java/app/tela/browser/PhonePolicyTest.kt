package app.tela.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhonePolicyTest {

    @Test
    fun chromeHidesOnScrollDownShowsOnScrollUpAndAtTop() {
        assertFalse(ChromeHidePolicy.nextVisible(true, 200, 500))
        assertTrue(ChromeHidePolicy.nextVisible(false, -200, 500))
        // Small movements don't flip (no jitter).
        assertTrue(ChromeHidePolicy.nextVisible(true, 30, 500))
        assertFalse(ChromeHidePolicy.nextVisible(false, -30, 500))
        // At the top chrome always returns, whatever the delta.
        assertTrue(ChromeHidePolicy.nextVisible(false, 500, 0))
    }

    @Test
    fun orientationFollowsVideoAspect() {
        assertEquals(
            OrientationPolicy.Choice.SENSOR_LANDSCAPE,
            OrientationPolicy.forVideo(1920, 1080)
        )
        assertEquals(
            OrientationPolicy.Choice.SENSOR_PORTRAIT,
            OrientationPolicy.forVideo(1080, 1920)
        )
        assertEquals(OrientationPolicy.Choice.KEEP, OrientationPolicy.forVideo(0, 0))
        assertEquals(OrientationPolicy.Choice.KEEP, OrientationPolicy.forVideo(720, 720))
    }

    @Test
    fun tabCloseLandsOnSensibleNeighbour() {
        assertEquals(-1, TabClosePolicy.nextCurrent(1, 0, 0))
        // Close current middle tab -> previous neighbour.
        assertEquals(0, TabClosePolicy.nextCurrent(3, 1, 1))
        // Close current first tab -> new first.
        assertEquals(0, TabClosePolicy.nextCurrent(3, 0, 0))
        // Close current last tab -> previous.
        assertEquals(1, TabClosePolicy.nextCurrent(3, 2, 2))
        // Close a tab before current -> current shifts left, same page.
        assertEquals(1, TabClosePolicy.nextCurrent(3, 0, 2))
        // Close a tab after current -> unchanged.
        assertEquals(0, TabClosePolicy.nextCurrent(3, 2, 0))
    }

    @Test
    fun tabSessionRoundTrips() {
        val tabs = listOf(
            SavedTab("https://example.com/a?b=c.d", "Example · title", false),
            SavedTab("about:blank", "Private", true),
            SavedTab("https://7movies.mn/watch", "", false)
        )
        val decoded = TabSession.decode(TabSession.encode(tabs, 2, true))!!
        assertEquals(tabs, decoded.first)
        assertEquals(2, decoded.second)
        assertTrue(decoded.third)
        assertNull(TabSession.decode(""))
        assertNull(TabSession.decode("garbage"))
    }

    @Test
    fun suggestionsAreLocalBookmarksFirstDeduped() {
        val bookmarks = listOf("YouTube" to "https://youtube.com")
        val history = listOf(
            "YouTube" to "https://youtube.com",
            "Your bank" to "https://bank.example"
        )
        val out = SuggestionPolicy.suggest("you", bookmarks, history)
        assertEquals(2, out.size)
        assertEquals("https://youtube.com", out[0].second)
        assertTrue(SuggestionPolicy.suggest("y", bookmarks, history).isEmpty())
        assertTrue(SuggestionPolicy.suggest("zzz", bookmarks, history).isEmpty())
    }
}
