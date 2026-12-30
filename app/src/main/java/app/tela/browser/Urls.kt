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

    /** Maps a WebView subresource to the request type filter lists expect. */
    fun requestType(url: String, isMainFrame: Boolean): String {
        if (isMainFrame) return "document"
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
