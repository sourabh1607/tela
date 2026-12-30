package app.tela.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.1.3: YouTube TV redirect mapping + auto-player decision. */
class NavigationPolicyTest {

    // ---- YouTube TV redirect -------------------------------------------

    @Test
    fun youtubeHomeGoesToTv() {
        assertEquals(
            "https://www.youtube.com/tv",
            Urls.youTubeTvRedirect("https://www.youtube.com")
        )
        assertEquals(
            "https://www.youtube.com/tv",
            Urls.youTubeTvRedirect("https://youtube.com/")
        )
        assertEquals(
            "https://www.youtube.com/tv",
            Urls.youTubeTvRedirect("https://m.youtube.com/")
        )
    }

    @Test
    fun youtubeWatchKeepsVideoId() {
        assertEquals(
            "https://www.youtube.com/tv#/watch/video/dQw4w9WgXcQ",
            Urls.youTubeTvRedirect("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s")
        )
        assertEquals(
            "https://www.youtube.com/tv#/watch/video/abc123",
            Urls.youTubeTvRedirect("https://m.youtube.com/watch?v=abc123")
        )
        assertEquals(
            "https://www.youtube.com/tv#/watch/video/xyz",
            Urls.youTubeTvRedirect("https://www.youtube.com/shorts/xyz")
        )
        assertEquals(
            "https://www.youtube.com/tv#/watch/video/xyz",
            Urls.youTubeTvRedirect("https://www.youtube.com/shorts/xyz/")
        )
        // Watch without an id falls back to the TV home, not a broken URL.
        assertEquals(
            "https://www.youtube.com/tv",
            Urls.youTubeTvRedirect("https://www.youtube.com/watch")
        )
    }

    @Test
    fun youtubeTvNeverLoopsAndOtherPathsPassThrough() {
        assertNull(Urls.youTubeTvRedirect("https://www.youtube.com/tv"))
        assertNull(Urls.youTubeTvRedirect("https://www.youtube.com/tv#/watch/video/abc"))
        assertNull(Urls.youTubeTvRedirect("https://www.youtube.com/account"))
        assertNull(Urls.youTubeTvRedirect("https://www.youtube.com/feed/subscriptions"))
        assertNull(Urls.youTubeTvRedirect("https://studio.youtube.com/channel/1"))
        assertNull(Urls.youTubeTvRedirect("https://www.google.com/"))
        assertNull(Urls.youTubeTvRedirect("not a url"))
        assertTrue(Urls.isYouTubeTvUrl("https://www.youtube.com/tv#/watch/video/abc"))
        assertFalse(Urls.isYouTubeTvUrl("https://www.youtube.com/watch?v=abc"))
    }

    // ---- Auto-player decision ------------------------------------------

    private fun inputs(
        enabled: Boolean = true,
        browsing: Boolean = true,
        panelOpen: Boolean = false,
        playerActive: Boolean = false,
        candidateKind: Urls.StreamKind? = Urls.StreamKind.HLS,
        dismissed: Boolean = false,
        alreadyAutoOpened: Boolean = false,
        clickAgeMs: Long? = null,
        videoPlayingAgeMs: Long? = null,
        fullscreenRequested: Boolean = false
    ) = AutoPlayerPolicy.Inputs(
        enabled, browsing, panelOpen, playerActive, candidateKind,
        dismissed, alreadyAutoOpened, clickAgeMs, videoPlayingAgeMs,
        fullscreenRequested
    )

    @Test
    fun sniffAloneNeverAutoOpens() {
        // Ad/preview/preload manifests appear without any user intent.
        assertFalse(AutoPlayerPolicy.shouldAutoOpen(inputs()))
    }

    @Test
    fun intentSignalsAutoOpen() {
        assertTrue(AutoPlayerPolicy.shouldAutoOpen(inputs(videoPlayingAgeMs = 500)))
        assertTrue(AutoPlayerPolicy.shouldAutoOpen(inputs(clickAgeMs = 2_000)))
        assertTrue(AutoPlayerPolicy.shouldAutoOpen(inputs(fullscreenRequested = true)))
        assertTrue(
            AutoPlayerPolicy.shouldAutoOpen(
                inputs(candidateKind = Urls.StreamKind.FILE, clickAgeMs = 100)
            )
        )
        assertTrue(
            AutoPlayerPolicy.shouldAutoOpen(
                inputs(candidateKind = Urls.StreamKind.DASH, videoPlayingAgeMs = 100)
            )
        )
    }

    @Test
    fun staleIntentDoesNotAutoOpen() {
        assertFalse(
            AutoPlayerPolicy.shouldAutoOpen(
                inputs(clickAgeMs = AutoPlayerPolicy.CLICK_INTENT_WINDOW_MS + 1)
            )
        )
        assertFalse(
            AutoPlayerPolicy.shouldAutoOpen(
                inputs(videoPlayingAgeMs = AutoPlayerPolicy.PLAYING_INTENT_WINDOW_MS + 1)
            )
        )
    }

    @Test
    fun guardsBlockAutoOpen() {
        assertFalse(AutoPlayerPolicy.shouldAutoOpen(inputs(enabled = false, clickAgeMs = 0)))
        assertFalse(AutoPlayerPolicy.shouldAutoOpen(inputs(browsing = false, clickAgeMs = 0)))
        assertFalse(AutoPlayerPolicy.shouldAutoOpen(inputs(panelOpen = true, clickAgeMs = 0)))
        assertFalse(AutoPlayerPolicy.shouldAutoOpen(inputs(playerActive = true, clickAgeMs = 0)))
        assertFalse(
            AutoPlayerPolicy.shouldAutoOpen(inputs(candidateKind = null, clickAgeMs = 0))
        )
        // Backed out of the player: never re-auto-open the same stream.
        assertFalse(AutoPlayerPolicy.shouldAutoOpen(inputs(dismissed = true, clickAgeMs = 0)))
        assertFalse(
            AutoPlayerPolicy.shouldAutoOpen(inputs(alreadyAutoOpened = true, clickAgeMs = 0))
        )
    }
}
