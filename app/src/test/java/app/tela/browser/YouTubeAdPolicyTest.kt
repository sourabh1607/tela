package app.tela.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.2.1: YouTube seek bug regression guards. */
class YouTubeAdPolicyTest {

    @Test
    fun pruneKeysCoverInstreamPlacements() {
        assertEquals(
            listOf("adPlacements", "adSlots", "playerAds", "adBreakHeartbeatParams"),
            YouTubeAdPolicy.PRUNE_KEYS,
        )
        val s = YouTubeAdPolicy.script()
        YouTubeAdPolicy.PRUNE_KEYS.forEach { assertTrue(s.contains("'$it'")) }
        assertTrue(s.contains("JSON.parse"))
        assertTrue(s.contains("ytInitialPlayerResponse"))
    }

    @Test
    fun detectionIsStrictPlayerClassOnly() {
        assertEquals(
            "#movie_player.ad-showing,.html5-video-player.ad-showing",
            YouTubeAdPolicy.AD_PLAYER_SELECTOR,
        )
        val s = YouTubeAdPolicy.script()
        // The v0.2.0 false-positive selectors must never come back.
        assertFalse(s.contains("ytp-ad-module"))
        assertFalse(s.contains("AdOverlay"))
        assertFalse(s.contains("[class*=\"skip-ad\"]"))
        assertFalse(s.contains("[id*=\"skip-button\"]"))
    }

    @Test
    fun scriptNeverSeeksOrFastForwardsMainVideo() {
        val s = YouTubeAdPolicy.script()
        assertFalse(s.contains("currentTime="))
        assertFalse(s.contains("currentTime ="))
        assertFalse(s.contains("playbackRate=16"))
        assertEquals(4.0, YouTubeAdPolicy.MAX_AD_RATE, 0.0)
        assertTrue(s.contains("playbackRate=4.0"))
    }

    @Test
    fun priorUserMuteAndRateAreRestored() {
        val s = YouTubeAdPolicy.script()
        assertTrue(s.contains("saved={muted:v.muted, rate:v.playbackRate"))
        assertTrue(s.contains("v.muted=saved.muted"))
        assertTrue(s.contains("v.playbackRate=saved.rate"))
        assertTrue(s.contains("visibilitychange"))
    }
}
