package app.tela.browser

/**
 * Baseline host blocklist that works even while the adblock-rust engine
 * is warming up — or if the native library ever fails to load.
 *
 * Two layers:
 *  - a curated set compiled into the app (popunder networks first: they
 *    are what streaming sites actually throw at a TV remote), active
 *    from the first millisecond;
 *  - hosts derived at init from the bundled lists' plain `||host^`
 *    rules (~21k hosts), added once the lists are read.
 *
 * Matching is host-suffix based and third-party only: a request is
 * blocked when its host is (a subdomain of) a listed host and the page
 * itself is not on that same registrable domain. First-party requests
 * are never fallback-blocked, so a site can always load its own assets.
 */
object FallbackBlocklist {

    private val CURATED: Set<String> = setOf(
        // Popunder / popup networks (the 7movies class of site)
        "popads.net", "popcash.net", "popunder.net", "popmyads.com",
        "exoclick.com", "exosrv.com", "realsrv.com", "juicyads.com",
        "juicyads.in", "trafficjunky.net", "trafficjunky.com",
        "adsterra.com", "adsterraserver.com", "hilltopads.com",
        "hilltopads.net", "clickadu.com", "clickadu.net", "clickadu.io",
        "propellerads.com", "propellerpops.com", "monetag.com",
        "adcash.com", "galaksion.com", "clickaine.com", "adnium.com",
        "pushground.com", "evadav.com", "richpush.com", "rollerads.com",
        "admaven.com", "ad-maven.com", "yllix.com", "bidvertiser.com",
        "clicksor.com", "adfly.com", "adf.ly", "shorte.st", "linkshrink.net",
        "ouo.io", "ouo.press", "bc.vc", "za.gl", "gsu.st",
        "trafficfactory.biz", "trafficforce.com", "plugrush.com",
        "ero-advertising.com", "adskeeper.co.uk", "mgid.com",
        "taboola.com", "outbrain.com", "revcontent.com", "content.ad",
        "zergnet.com", "nativo.com", "sharethrough.com",
        // Big ad networks / exchanges
        "doubleclick.net", "googlesyndication.com", "googleadservices.com",
        "googleadsserving.cn", "adservice.google.com", "2mdn.net",
        "adnxs.com", "adsrvr.org", "amazon-adsystem.com", "media.net",
        "criteo.com", "criteo.net", "pubmatic.com", "rubiconproject.com",
        "openx.net", "appnexus.com", "smartadserver.com", "adform.net",
        "casalemedia.com", "indexww.com", "districtm.io", "33across.com",
        "sovrn.com", "lijit.com", "sharethrough.com", "triplelift.com",
        "gumgum.com", "teads.tv", "spotxchange.com", "spotx.tv",
        "springserve.com", "connatix.com", "playwire.com", "freestar.com",
        "ezoic.net", "mediavine.com", "adthrive.com", "monumetric.com",
        "infolinks.com", "kontera.com", "vibrantmedia.com", "skimresources.com",
        "viglink.com", "sovrn.co", "zqtk.net", "rlcdn.com", "demdex.net",
        "bluekai.com", "krxd.net", "exelator.com", "mathtag.com",
        "turn.com", "everesttech.net", "agkn.com", "ml314.com",
        "adsafeprotected.com", "moatads.com", "doubleverify.com",
        "integralads.com", "iasds01.com", "adsymptotic.com",
        // Trackers / analytics beacons
        "google-analytics.com", "googletagmanager.com", "googletagservices.com",
        "analytics.google.com", "connect.facebook.net",
        "hotjar.com", "fullstory.com", "mixpanel.com", "segment.com",
        "segment.io", "amplitude.com", "clarity.ms", "mouseflow.com",
        "luckyorange.com", "crazyegg.com", "quantserve.com", "scorecardresearch.com",
        "chartbeat.com", "parsely.com", "newrelic.com", "nr-data.net",
        "bugsnag.com", "loggly.com", "papertrailapp.com",
        "yandex.ru", "mc.yandex.ru", "metrika.yandex.ru",
        "bat.bing.com", "clarity.microsoft.com", "ads.linkedin.com",
        "snap.licdn.com", "analytics.twitter.com", "ads-twitter.com",
        "analytics.tiktok.com", "business-api.tiktok.com",
        "tr.snapchat.com", "ct.pinterest.com", "s.pinimg.com",
        "ad.doubleclick.net", "stats.g.doubleclick.net",
        // Video ad serving
        "video-ad-stats.googlesyndication.com",
        "s0.2mdn.net", "spotxcdn.com", "telemetry.serving-sys.com", "serving-sys.com",
        "flashtalking.com", "sizmek.com", "adformdsp.net",
        // Adult / streaming-site ad infra
        "tsyndicate.com", "trafficstars.com", "trafficshop.com",
        "adspyglass.com", "adexchangerapid.com", "adblade.com",
        "adbrite.com", "clickbank.net", "clickbooth.com", "ad4game.com",
        "game-advertising-online.com", "ad2games.com", "a-ads.com",
        "coinzilla.com", "cointraffic.io", "bitmedia.io", "adbit.biz",
        "poponclick.com", "popunder.ru", "clickunder.net", "onclickads.net",
        "onclickmax.com", "onclicksuper.com", "onclickperformance.com",
        "adnow.com", "adreactor.com", "adroll.com",
        "retargeting.biz", "justpremium.com", "yieldmo.com", "yieldlab.net",
        "adsupply.com", "adtechus.com", "atwola.com",
        "advertising.com", "adlegend.com", "adition.com", "adk2.com",
        "admarketplace.net", "adnimation.com", "adperium.com",
        "adplxmd.com", "adpushup.com", "adready.com", "adriver.ru",
        "ads1.msn.com", "ads2.msn.com", "ads.msn.com", "ads.yahoo.com",
        "advertising.yahoo.com", "gemini.yahoo.com", "yahoo-advertising.com",
        "adtech.de", "adscale.de", "adspirit.de", "adworx.at",
        "smartclip.net", "smartclip.com", "stroeer.de", "xaxis.com",
        "groupm.com", "mindshare.com", "mediacom.com", "essence.com"
    ).map { it.lowercase() }.toSet()

    /** Common 2-label public suffixes so e.g. bbc.co.uk and adskeeper.co.uk
     *  are never treated as the same site. */
    private val TWO_LABEL_SUFFIXES: Set<String> = setOf(
        "co.uk", "org.uk", "gov.uk", "ac.uk", "me.uk",
        "com.au", "net.au", "org.au", "edu.au",
        "co.in", "net.in", "org.in", "gov.in", "ac.in",
        "co.jp", "ne.jp", "or.jp", "go.jp",
        "com.br", "com.mx", "co.nz", "co.za", "co.kr",
        "com.sg", "com.hk", "com.tw", "com.tr", "com.ar"
    )

    @Volatile
    private var derived: Set<String> = emptySet()

    /** Replaces hosts derived from the bundled/updated lists. */
    fun replaceDerived(hosts: Set<String>) {
        derived = hosts
    }

    /** Hosts added from the bundled lists at engine init. */
    fun addDerived(hosts: Collection<String>) {
        if (hosts.isEmpty()) return
        derived = derived + hosts.map { it.lowercase() }
    }

    val size: Int get() = CURATED.size + derived.size
    val derivedSize: Int get() = derived.size

    /** Registrable domain (handles common 2-label suffixes like .co.uk). */
    fun registrable(host: String): String {
        val clean = host.lowercase().trim('.')
        val parts = clean.split('.')
        if (parts.size <= 2) return clean
        val lastTwo = parts.takeLast(2).joinToString(".")
        return if (parts.size >= 3 && lastTwo in TWO_LABEL_SUFFIXES) {
            parts.takeLast(3).joinToString(".")
        } else {
            lastTwo
        }
    }

    private fun listed(host: String): Boolean {
        var candidate = host.lowercase()
        while (candidate.contains('.')) {
            if (candidate in CURATED || candidate in derived) return true
            candidate = candidate.substringAfter('.')
        }
        return false
    }

    /**
     * True when [urlHost] is a listed ad/tracker host and the request is
     * third-party relative to [pageHost] (empty page host counts as
     * third-party, e.g. a popup with no opener page).
     */
    fun isBlockedHost(urlHost: String, pageHost: String): Boolean {
        if (urlHost.isBlank()) return false
        if (pageHost.isNotBlank() &&
            registrable(urlHost) == registrable(pageHost)
        ) {
            return false
        }
        return listed(urlHost)
    }

    fun isBlockedUrl(url: String, pageUrl: String): Boolean =
        isBlockedHost(Urls.hostOf(url), Urls.hostOf(pageUrl))

    /**
     * Extracts hosts from plain `||host^` rules (optionally `$third-party`
     * / `$popup` / `$popunder` / `$document`). Rules with domain
     * restrictions, negations, exceptions or type limits are skipped —
     * the engine still applies those precisely; the fallback only needs
     * unambiguous whole-host blocks.
     */
    fun extractHosts(rules: String): Set<String> {
        val hosts = HashSet<String>()
        val plain = Regex(
            """^\|\|([a-z0-9][a-z0-9.-]*\.[a-z]{2,})\^(?:\$(?:third-party|popup|popunder|document|all)(?:,(?:third-party|popup|popunder|document|all))*)?$"""
        )
        for (line in rules.lineSequence()) {
            val trimmed = line.trim().lowercase()
            val match = plain.matchEntire(trimmed) ?: continue
            hosts.add(match.groupValues[1])
        }
        return hosts
    }
}

/**
 * Main-frame navigation decision, kept pure for unit tests.
 *
 * The user's own typed/bookmark/deep-link navigation never reaches
 * shouldOverrideUrlLoading (loadUrl bypasses it), so anything arriving
 * here is page-initiated: a clicked link, a script redirect, or a
 * click-catcher overlay. Page-initiated navigation to a known ad host
 * is blocked whether or not a remote press caused it — that press was
 * aimed at the play button, not at the popunder.
 */
object NavigationAdPolicy {

    fun shouldBlockNavigation(
        shieldOn: Boolean,
        targetUrl: String,
        currentPageUrl: String,
        fallbackHit: Boolean,
        engineHit: Boolean
    ): Boolean {
        if (!shieldOn) return false
        val targetHost = Urls.hostOf(targetUrl)
        if (targetHost.isBlank()) return false
        val currentHost = Urls.hostOf(currentPageUrl)
        // Same-site navigation is the site working as intended.
        if (currentHost.isNotBlank() &&
            FallbackBlocklist.registrable(targetHost) ==
            FallbackBlocklist.registrable(currentHost)
        ) {
            return false
        }
        return fallbackHit || engineHit
    }

    /**
     * Popup/new-window decision: a new window may only open for the
     * same site as the current page (legit same-site target=_blank).
     * Cross-site popups are the popunder business model; a real user
     * click on a cross-site link is handled in-page by converting it
     * to same-tab navigation, so nothing the user actually tapped is
     * lost.
     */
    fun shouldAllowPopup(
        shieldOn: Boolean,
        targetUrl: String,
        currentPageUrl: String
    ): Boolean {
        if (!shieldOn) return true
        val targetHost = Urls.hostOf(targetUrl)
        val currentHost = Urls.hostOf(currentPageUrl)
        if (targetHost.isBlank() || currentHost.isBlank()) return false
        return FallbackBlocklist.registrable(targetHost) ==
            FallbackBlocklist.registrable(currentHost)
    }
}
