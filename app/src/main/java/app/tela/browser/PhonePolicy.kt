package app.tela.browser

import java.util.Base64

/**
 * Pure phone-browser policies (unit-tested, no Android types):
 * chrome auto-hide, fullscreen orientation, tab closing, tab-session
 * serialisation for theme recreate, and address suggestions.
 */
object ChromeHidePolicy {
    /** Accumulated scroll (px) needed before chrome flips state. */
    const val THRESHOLD_PX = 72

    /**
     * Given current visibility and accumulated scroll delta since the
     * last flip (positive = content scrolled down / finger moved up),
     * decide the new visibility. At the very top chrome always shows.
     * Guards (typing, homepage, find, panel, player, fullscreen) are
     * the caller's job: when guarded, never call this to hide.
     */
    fun nextVisible(currentlyVisible: Boolean, accumulatedDy: Int, scrollY: Int): Boolean {
        if (scrollY <= 0) return true
        if (currentlyVisible && accumulatedDy > THRESHOLD_PX) return false
        if (!currentlyVisible && accumulatedDy < -THRESHOLD_PX) return true
        return currentlyVisible
    }
}

object OrientationPolicy {
    enum class Choice { SENSOR_LANDSCAPE, SENSOR_PORTRAIT, KEEP }

    /**
     * Fullscreen video orientation from the video's own aspect.
     * Landscape video goes sensor-landscape; portrait video is never
     * forced sideways; square/unknown keeps whatever the user has.
     */
    fun forVideo(width: Int, height: Int): Choice = when {
        width <= 0 || height <= 0 -> Choice.KEEP
        width > height -> Choice.SENSOR_LANDSCAPE
        height > width -> Choice.SENSOR_PORTRAIT
        else -> Choice.KEEP
    }
}

object TabClosePolicy {
    /**
     * After removing tab [closing] from [size] tabs where [current] was
     * active, which index should be active? -1 means "no tabs left"
     * (caller resets to a single home tab). Closing a tab before the
     * current one shifts current left; closing the current one lands
     * on the previous neighbour (Chrome-like), or the new first tab.
     */
    fun nextCurrent(size: Int, closing: Int, current: Int): Int {
        if (size <= 1) return -1
        return when {
            closing < current -> current - 1
            closing > current -> current
            else -> maxOf(0, current - 1)
        }
    }
}

/** One tab, serialisable form (snapshot bitmaps are not persisted). */
data class SavedTab(val url: String, val title: String, val incognito: Boolean)

/**
 * Tab session encode/decode so a theme-switch activity recreate keeps
 * every tab, not just the current URL. Base64 fields, one tab per
 * line; first line is "currentIndex,browsing".
 */
object TabSession {
    fun encode(tabs: List<SavedTab>, current: Int, browsing: Boolean): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val lines = mutableListOf("$current,${if (browsing) 1 else 0}")
        for (tab in tabs) {
            lines.add(
                listOf(
                    enc.encodeToString(tab.url.toByteArray(Charsets.UTF_8)),
                    enc.encodeToString(tab.title.toByteArray(Charsets.UTF_8)),
                    if (tab.incognito) "1" else "0"
                ).joinToString(".")
            )
        }
        return lines.joinToString("\n")
    }

    fun decode(text: String): Triple<List<SavedTab>, Int, Boolean>? {
        if (text.isBlank()) return null
        return try {
            val dec = Base64.getUrlDecoder()
            val lines = text.lines().filter { it.isNotBlank() }
            if (lines.size < 2) return null
            val head = lines[0].split(",")
            val current = head[0].toInt()
            val browsing = head.getOrNull(1) == "1"
            val tabs = lines.drop(1).map { line ->
                val parts = line.split(".")
                SavedTab(
                    String(dec.decode(parts[0]), Charsets.UTF_8),
                    String(dec.decode(parts.getOrElse(1) { "" }), Charsets.UTF_8),
                    parts.getOrElse(2) { "0" } == "1"
                )
            }
            if (tabs.isEmpty()) null
            else Triple(tabs, current.coerceIn(0, tabs.lastIndex), browsing)
        } catch (e: Throwable) {
            null
        }
    }
}

object SuggestionPolicy {
    /**
     * Address-bar suggestions from local history + bookmarks only
     * (no network, no search-engine phone-home). Case-insensitive
     * substring on title/host, bookmarks first, deduped by URL.
     */
    fun suggest(
        query: String,
        bookmarks: List<Pair<String, String>>,
        history: List<Pair<String, String>>,
        limit: Int = 6
    ): List<Pair<String, String>> {
        val q = query.trim().lowercase()
        if (q.length < 2) return emptyList()
        val seen = mutableSetOf<String>()
        val out = mutableListOf<Pair<String, String>>()
        for ((title, url) in bookmarks + history) {
            if (url in seen) continue
            if (title.lowercase().contains(q) || url.lowercase().contains(q)) {
                seen.add(url)
                out.add(title to url)
                if (out.size >= limit) break
            }
        }
        return out
    }
}
