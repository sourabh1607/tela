package app.tela.browser

import java.net.URI
import java.net.URLEncoder

/** Search engines offered in settings. Google is the default, as requested. */
enum class SearchEngine(val label: String, val template: String) {
    GOOGLE("Google", "https://www.google.com/search?q=%s"),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    BING("Bing", "https://www.bing.com/search?q=%s");

    fun searchUrl(query: String): String =
        template.format(URLEncoder.encode(query, "UTF-8"))
}

object Urls {

    /**
     * Turns omnibox text into a URL: full URLs pass through, bare domains get
     * https://, everything else becomes a search.
     */
    fun normalize(input: String, engine: SearchEngine): String {
        val text = input.trim()
        if (text.isEmpty()) return "about:blank"
        if (text.startsWith("http://", true) || text.startsWith("https://", true) ||
            text.startsWith("about:", true)
        ) {
            return text
        }
        return if (looksLikeDomain(text)) "https://$text" else engine.searchUrl(text)
    }

    fun looksLikeDomain(text: String): Boolean {
        if (text.contains(' ') || text.contains('\n')) return false
        val host = text.substringBefore('/').substringBefore('?').substringBefore('#')
        if (host.equals("localhost", true)) return true
        // host.tld with an optional :port, TLD of at least two letters.
        return host.matches(Regex("""^[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+(:\d+)?$""")) &&
            host.substringAfterLast('.').substringBefore(':').length >= 2 &&
            host.substringAfterLast('.').substringBefore(':').all { it.isLetter() }
    }

    fun hostOf(url: String?): String {
        if (url.isNullOrBlank()) return ""
        return try {
            URI(url).host?.lowercase() ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    /** Registrable-ish domain for per-site settings: strips a leading www. */
    fun siteKey(url: String?): String = hostOf(url).removePrefix("www.")

    enum class StreamKind { HLS, DASH, FILE }

    /**
     * Classifies a request URL as a playable stream, or null. Manifest and
     * direct-file URLs only; segments (.ts/.m4s) are deliberately ignored so
     * the "Play in player" chip points at something ExoPlayer can open.
     */
    fun streamKind(url: String): StreamKind? {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".m3u8") -> StreamKind.HLS
            path.endsWith(".mpd") -> StreamKind.DASH
            path.endsWith(".mp4") || path.endsWith(".m4v") ||
                path.endsWith(".webm") || path.endsWith(".mkv") -> StreamKind.FILE
            else -> null
        }
    }

    private val YOUTUBE_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com")

    fun isYouTubeTvUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (hostOf(url) !in YOUTUBE_HOSTS) return false
        val path = try { URI(url).path ?: "" } catch (e: Exception) { "" }
        return path == "/tv" || path.startsWith("/tv/")
    }

    /**
     * Maps youtube.com home/watch to the leanback TV interface
     * (youtube.com/tv), which is built for a remote — the desktop site
     * is not. Returns the URL to load, or null to load [url] as-is.
     * Only home and watch/shorts/live/embed are redirected; account,
     * studio, feed, results and everything else pass through, and /tv
     * itself never redirects (no loops).
     */
    fun youTubeTvRedirect(url: String): String? {
        val uri = try { URI(url) } catch (e: Exception) { return null }
        val host = uri.host?.lowercase() ?: return null
        if (host !in YOUTUBE_HOSTS) return null
        val path = uri.path ?: "/"
        if (path == "/tv" || path.startsWith("/tv/")) return null
        return when {
            path == "/" || path.isEmpty() -> "https://www.youtube.com/tv"
            path == "/watch" -> {
                val id = queryParam(uri.rawQuery, "v")
                if (id.isNullOrBlank()) "https://www.youtube.com/tv"
                else "https://www.youtube.com/tv#/watch/video/$id"
            }
            path.startsWith("/shorts/") || path.startsWith("/live/") ||
                path.startsWith("/embed/") -> {
                val id = path.trimEnd('/').substringAfterLast('/').takeIf { it.isNotBlank() }
                if (id == null) null
                else "https://www.youtube.com/tv#/watch/video/$id"
            }
            else -> null
        }
    }

    private fun queryParam(rawQuery: String?, name: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        for (pair in rawQuery.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0 && pair.substring(0, eq) == name) {
                return pair.substring(eq + 1).takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    /**
     * Maps a WebView subresource to the request type filter lists
     * expect. Extension alone misclassifies a lot of real ad traffic
     * (iframe documents and extensionless scripts both became
     * "xmlhttprequest", so $subdocument/$script rules never matched);
     * the Accept header disambiguates.
     */
    fun requestType(url: String, isMainFrame: Boolean, accept: String? = null): String {
        if (isMainFrame) return "document"
        val a = accept?.lowercase() ?: ""
        when {
            a.contains("text/html") -> return "subdocument"
            a.startsWith("image/") -> return "image"
            a.contains("text/css") -> return "stylesheet"
            a.contains("javascript") -> return "script"
            a.contains("font/") || a.contains("application/font") -> return "font"
            a.startsWith("video/") || a.startsWith("audio/") -> return "media"
        }
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".js") || path.endsWith(".mjs") -> "script"
            path.endsWith(".css") -> "stylesheet"
            path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg") ||
                path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".svg") ||
                path.endsWith(".ico") || path.endsWith(".avif") -> "image"
            path.endsWith(".woff") || path.endsWith(".woff2") ||
                path.endsWith(".ttf") || path.endsWith(".otf") -> "font"
            path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".mp3") ||
                path.endsWith(".m3u8") || path.endsWith(".mpd") -> "media"
            else -> "xmlhttprequest"
        }
    }
}
