package app.tela.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlsTest {

    @Test
    fun fullUrlsPassThrough() {
        assertEquals(
            "https://www.youtube.com/watch?v=abc",
            Urls.normalize("https://www.youtube.com/watch?v=abc", SearchEngine.GOOGLE)
        )
        assertEquals(
            "http://example.com/page",
            Urls.normalize("  http://example.com/page  ", SearchEngine.GOOGLE)
        )
    }

    @Test
    fun bareDomainsGetHttps() {
        assertEquals(
            "https://youtube.com",
            Urls.normalize("youtube.com", SearchEngine.GOOGLE)
        )
        assertEquals(
            "https://en.wikipedia.org/wiki/TV",
            Urls.normalize("en.wikipedia.org/wiki/TV", SearchEngine.GOOGLE)
        )
        assertEquals(
            "https://example.com:8080/x",
            Urls.normalize("example.com:8080/x", SearchEngine.GOOGLE)
        )
    }

    @Test
    fun plainTextBecomesSearch() {
        val url = Urls.normalize("best android tv browser", SearchEngine.GOOGLE)
        assertTrue(url.startsWith("https://www.google.com/search?q="))
        assertTrue(url.contains("best+android+tv+browser"))
        val ddg = Urls.normalize("hello world", SearchEngine.DUCKDUCKGO)
        assertTrue(ddg.startsWith("https://duckduckgo.com/?q="))
    }

    @Test
    fun hostAndSiteKey() {
        assertEquals("www.youtube.com", Urls.hostOf("https://www.youtube.com/watch"))
        assertEquals("youtube.com", Urls.siteKey("https://www.youtube.com/watch"))
        assertEquals("news.bbc.co.uk", Urls.siteKey("https://news.bbc.co.uk/story"))
        assertEquals("", Urls.hostOf("not a url"))
        assertEquals("", Urls.hostOf(null))
    }

    @Test
    fun streamClassification() {
        assertEquals(
            Urls.StreamKind.HLS,
            Urls.streamKind("https://cdn.example.com/live/master.m3u8?token=abc")
        )
        assertEquals(
            Urls.StreamKind.DASH,
            Urls.streamKind("https://cdn.example.com/manifest.mpd")
        )
        assertEquals(
            Urls.StreamKind.FILE,
            Urls.streamKind("https://cdn.example.com/movie.mp4")
        )
        assertEquals(
            Urls.StreamKind.FILE,
            Urls.streamKind("https://cdn.example.com/movie.mkv?x=1")
        )
        // Segments and normal resources are not playable entry points.
        assertNull(Urls.streamKind("https://cdn.example.com/seg-001.ts"))
        assertNull(Urls.streamKind("https://cdn.example.com/chunk.m4s"))
        assertNull(Urls.streamKind("https://example.com/image.png"))
    }

    @Test
    fun requestTypes() {
        assertEquals("document", Urls.requestType("https://example.com/", true))
        assertEquals("script", Urls.requestType("https://example.com/app.js?v=2", false))
        assertEquals("image", Urls.requestType("https://example.com/banner.png", false))
        assertEquals("stylesheet", Urls.requestType("https://example.com/site.css", false))
        assertEquals("media", Urls.requestType("https://example.com/v.m3u8", false))
        assertEquals(
            "xmlhttprequest",
            Urls.requestType("https://example.com/api/data", false)
        )
    }
}
