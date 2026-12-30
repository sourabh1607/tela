package app.tela.browser

/**
 * Pure decision for auto-opening the native player (v0.1.3).
 *
 * The website player lags on a weak TV SoC, so a sniffed HLS/DASH/file
 * stream should open in Tela's ExoPlayer by default — but only when the
 * user actually asked for video. A manifest sniffed on page load alone
 * is often an ad, a preview, or a background preload, so sniffing by
 * itself never opens anything: one intent signal is required (a <video>
 * started playing, a recent OK/cursor click, or a fullscreen request).
 *
 * Kept free of Android types so it is unit-testable on the JVM.
 */
object AutoPlayerPolicy {

    /** How long a click counts as "the user wants this video". */
    const val CLICK_INTENT_WINDOW_MS = 20_000L

    /** A playing <video> is stronger evidence; allow a wider window so a
     *  manifest sniffed a little after playback starts still counts. */
    const val PLAYING_INTENT_WINDOW_MS = 30_000L

    data class Inputs(
        /** Settings toggle "Auto-play in Tela player". */
        val enabled: Boolean,
        /** On a web page (not homepage). */
        val browsing: Boolean,
        /** Menu/settings panel is open — never yank the user out of it. */
        val panelOpen: Boolean,
        /** Native player already on screen. */
        val playerActive: Boolean,
        /** A stream candidate has been sniffed. */
        val candidateKind: Urls.StreamKind?,
        /** User backed out of the player for this candidate on this page. */
        val dismissed: Boolean,
        /** Already auto-opened this candidate on this page load. */
        val alreadyAutoOpened: Boolean,
        /** Age of the last OK/cursor click, or null if none. */
        val clickAgeMs: Long?,
        /** Age of the last <video> play event, or null if none. */
        val videoPlayingAgeMs: Long?,
        /** Page requested fullscreen video (strong intent). */
        val fullscreenRequested: Boolean
    )

    fun shouldAutoOpen(input: Inputs): Boolean {
        if (!input.enabled) return false
        if (!input.browsing) return false
        if (input.panelOpen) return false
        if (input.playerActive) return false
        if (input.candidateKind == null) return false
        if (input.dismissed) return false
        if (input.alreadyAutoOpened) return false
        return hasIntent(input)
    }

    fun hasIntent(input: Inputs): Boolean {
        if (input.fullscreenRequested) return true
        val click = input.clickAgeMs
        if (click != null && click in 0..CLICK_INTENT_WINDOW_MS) return true
        val playing = input.videoPlayingAgeMs
        if (playing != null && playing in 0..PLAYING_INTENT_WINDOW_MS) return true
        return false
    }
}
