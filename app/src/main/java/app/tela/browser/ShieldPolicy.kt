package app.tela.browser

/**
 * Shield decision from cached state only. The intercept and JS-bridge
 * threads call this with the UI-thread-maintained current-page cache;
 * nothing here touches the WebView (that was the v0.1.1 crash).
 */
object ShieldPolicy {
    fun isOn(globalEnabled: Boolean, siteOff: Boolean): Boolean =
        globalEnabled && !siteOff

    /** Site key for a cached page URL; empty for about:blank / junk. */
    fun siteOf(cachedPageUrl: String): String = Urls.siteKey(cachedPageUrl)
}
