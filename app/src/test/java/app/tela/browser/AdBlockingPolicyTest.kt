package app.tela.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.1.4: Sourabh reported ads everywhere on 7movies/YouTube. The
 * engine+lists were verified working in vitro; what failed was
 * everything around it — popunders opened as tabs, main-frame ad
 * redirects were allowed, and a dead engine would have been silent.
 * These tests pin the fallback matcher and the navigation/popup
 * decisions that now cover those paths.
 */
class AdBlockingPolicyTest {

    // ---- Fallback host matcher -------------------------------------------

    @Test
    fun curatedPopunderNetworksBlockedThirdParty() {
        for (host in listOf(
            "c.popads.net", "popcash.net", "syndication.exoclick.com",
            "a.realsrv.com", "adsterraserver.com", "hilltopads.com",
            "clickadu.net", "propellerads.com", "monetag.com",
            "securepubads.g.doubleclick.net", "pagead2.googlesyndication.com"
        )) {
            assertTrue(
                "$host blocked on 7movies",
                FallbackBlocklist.isBlockedHost(host, "7movies.mn")
            )
        }
    }

    @Test
    fun firstPartyNeverFallbackBlocked() {
        assertFalse(
            FallbackBlocklist.isBlockedHost(
                "cdn.7movies.mn", "7movies.mn"
            )
        )
        // Even a listed host serving its own page loads its own assets.
        assertFalse(
            FallbackBlocklist.isBlockedHost(
                "www.doubleclick.net", "doubleclick.net"
            )
        )
    }

    @Test
    fun normalHostsAllowed() {
        for (host in listOf(
            "cdn.example.com", "video.example-cdn.net",
            "fonts.gstatic.com", "i.ytimg.com", "en.wikipedia.org"
        )) {
            assertFalse(
                "$host allowed",
                FallbackBlocklist.isBlockedHost(host, "7movies.mn")
            )
        }
    }

    @Test
    fun suffixMatchDoesNotOverreach() {
        // notpopads.net is not popads.net; popads.net.evil.com neither.
        assertFalse(FallbackBlocklist.isBlockedHost("notpopads.net", "x.com"))
        assertFalse(
            FallbackBlocklist.isBlockedHost("popads.net.evil.com", "x.com")
        )
    }

    @Test
    fun multiPartTldTreatedAsSeparateSites() {
        // bbc.co.uk and adskeeper.co.uk share "co.uk" but are NOT same-site.
        assertEquals("bbc.co.uk", FallbackBlocklist.registrable("www.bbc.co.uk"))
        assertEquals("adskeeper.co.uk", FallbackBlocklist.registrable("cdn.adskeeper.co.uk"))
        assertTrue(FallbackBlocklist.isBlockedHost("adskeeper.co.uk", "www.bbc.co.uk"))
        assertFalse(
            NavigationAdPolicy.shouldAllowPopup(
                shieldOn = true,
                targetUrl = "https://adskeeper.co.uk/pop",
                currentPageUrl = "https://www.bbc.co.uk/news"
            )
        )
    }

    @Test
    fun extractHostsOnlyPlainWholeHostRules() {
        val rules = """
            ||popads.net^
            ||exoclick.com^${'$'}third-party
            ||tracker.example.com^${'$'}popup
            ||ads.example.com/banner.js
            ||restricted.example.com^${'$'}domain=news.example.com
            ||scriptonly.example.com^${'$'}script
            @@||allowed.example.com^
            ##.ad-banner
            ! comment
        """.trimIndent()
        val hosts = FallbackBlocklist.extractHosts(rules)
        assertEquals(
            setOf("popads.net", "exoclick.com", "tracker.example.com"),
            hosts
        )
    }

    // ---- Main-frame navigation --------------------------------------------

    @Test
    fun popunderRedirectToAdHostBlocked() {
        assertTrue(
            NavigationAdPolicy.shouldBlockNavigation(
                shieldOn = true,
                targetUrl = "https://c.popads.net/landing",
                currentPageUrl = "https://7movies.mn/watch/1",
                fallbackHit = true,
                engineHit = false
            )
        )
    }

    @Test
    fun sameSiteNavigationNeverBlocked() {
        assertFalse(
            NavigationAdPolicy.shouldBlockNavigation(
                shieldOn = true,
                targetUrl = "https://7movies.mn/watch/2",
                currentPageUrl = "https://7movies.mn/watch/1",
                fallbackHit = false,
                engineHit = true
            )
        )
    }

    @Test
    fun normalCrossSiteLinkAllowed() {
        assertFalse(
            NavigationAdPolicy.shouldBlockNavigation(
                shieldOn = true,
                targetUrl = "https://en.wikipedia.org/wiki/Film",
                currentPageUrl = "https://7movies.mn/",
                fallbackHit = false,
                engineHit = false
            )
        )
    }

    @Test
    fun shieldOffAllowsEverything() {
        assertFalse(
            NavigationAdPolicy.shouldBlockNavigation(
                shieldOn = false,
                targetUrl = "https://c.popads.net/",
                currentPageUrl = "https://7movies.mn/",
                fallbackHit = true,
                engineHit = true
            )
        )
    }

    // ---- Popups -------------------------------------------------------------

    @Test
    fun crossSitePopupDeniedSameSiteAllowed() {
        assertFalse(
            NavigationAdPolicy.shouldAllowPopup(
                shieldOn = true,
                targetUrl = "https://ads.example.net/pop",
                currentPageUrl = "https://7movies.mn/watch/1"
            )
        )
        assertTrue(
            NavigationAdPolicy.shouldAllowPopup(
                shieldOn = true,
                targetUrl = "https://7movies.mn/help",
                currentPageUrl = "https://7movies.mn/watch/1"
            )
        )
        // Shield off: old behaviour, user asked for it.
        assertTrue(
            NavigationAdPolicy.shouldAllowPopup(
                shieldOn = false,
                targetUrl = "https://ads.example.net/pop",
                currentPageUrl = "https://7movies.mn/"
            )
        )
    }

    // ---- Request type classification ---------------------------------------

    @Test
    fun acceptHeaderClassifiesSubdocumentAndScript() {
        assertEquals(
            "subdocument",
            Urls.requestType(
                "https://ads.example.net/frame", false,
                "text/html,application/xhtml+xml"
            )
        )
        assertEquals(
            "image",
            Urls.requestType("https://ads.example.net/pixel", false, "image/webp,*/*")
        )
        assertEquals(
            "script",
            Urls.requestType("https://cdn.example.com/app.js", false, "*/*")
        )
        assertEquals(
            "document",
            Urls.requestType("https://example.com/", true, "text/html")
        )
    }
}
