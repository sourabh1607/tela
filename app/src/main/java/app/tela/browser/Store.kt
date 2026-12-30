package app.tela.browser

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class Bookmark(val title: String, val url: String)

data class HistoryEntry(val title: String, val url: String, val visitedAt: Long)

/** Pure history list logic (unit-tested): newest first, no consecutive
 *  duplicates, capped, about:/blank never recorded. */
object HistoryPolicy {
    const val MAX_ENTRIES = 300

    fun record(
        current: List<HistoryEntry>,
        title: String,
        url: String,
        visitedAt: Long
    ): List<HistoryEntry> {
        if (url.isBlank() || url == "about:blank" || url.startsWith("about:")) {
            return current
        }
        val entry = HistoryEntry(title.ifBlank { Urls.hostOf(url) }, url, visitedAt)
        val rest = if (current.firstOrNull()?.url == url) current.drop(1) else current
        return (listOf(entry) + rest).take(MAX_ENTRIES)
    }
}

/**
 * All persistent state lives in one SharedPreferences file. No database, no
 * account, no sync — bookmarks, settings, per-site choices and resume
 * positions are small enough for this to stay simple and fast.
 */
class Store(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("tela", Context.MODE_PRIVATE)

    // ---- Settings -------------------------------------------------------

    var shieldEnabled: Boolean
        get() = prefs.getBoolean(KEY_SHIELD, true)
        set(value) = prefs.edit().putBoolean(KEY_SHIELD, value).apply()

    var themeName: String
        get() = prefs.getString(KEY_THEME, "Ribbon") ?: "Ribbon"
        set(value) = prefs.edit().putString(KEY_THEME, value).apply()

    var restoreUrl: String
        get() = prefs.getString(KEY_RESTORE_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_RESTORE_URL, value).apply()

    /** Serialised tab session, set only across a theme-switch recreate. */
    var restoreTabs: String
        get() = prefs.getString(KEY_RESTORE_TABS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_RESTORE_TABS, value).apply()

    var searchEngine: SearchEngine
        get() = try {
            SearchEngine.valueOf(prefs.getString(KEY_SEARCH, SearchEngine.GOOGLE.name)!!)
        } catch (e: Exception) {
            SearchEngine.GOOGLE
        }
        set(value) = prefs.edit().putString(KEY_SEARCH, value.name).apply()

    var desktopUaDefault: Boolean
        get() = prefs.getBoolean(KEY_DESKTOP_UA, true)
        set(value) = prefs.edit().putBoolean(KEY_DESKTOP_UA, value).apply()

    /** Null until the user explicitly toggles it: the effective default
     *  depends on form factor (desktop on TV, mobile on phone). */
    val desktopUaDefaultOrNull: Boolean?
        get() = if (prefs.contains(KEY_DESKTOP_UA)) desktopUaDefault else null

    val cursorByDefaultOrNull: Boolean?
        get() = if (prefs.contains(KEY_CURSOR_DEFAULT)) cursorByDefault else null

    val youtubeTvOrNull: Boolean?
        get() = if (prefs.contains(KEY_YOUTUBE_TV)) youtubeTv else null

    /** Page text scaling, percent (WebView textZoom). */
    var textZoom: Int
        get() = prefs.getInt(KEY_TEXT_ZOOM, 100)
        set(value) = prefs.edit().putInt(KEY_TEXT_ZOOM, value).apply()

    /** Display name of the imported WireGuard config, if any. The config
     *  itself (private key) lives in an app-private file, never in prefs
     *  backups/logs. */
    var vpnConfigName: String?
        get() = prefs.getString(KEY_VPN_NAME, null)
        set(value) = prefs.edit().putString(KEY_VPN_NAME, value).apply()

    /** Video quality cap in pixels of height; 0 means no cap. */
    var qualityCap: Int
        get() = prefs.getInt(KEY_QUALITY_CAP, 1080)
        set(value) = prefs.edit().putInt(KEY_QUALITY_CAP, value).apply()

    /** Cursor (pointer) navigation is the browsing default (v0.1.3):
     *  D-pad focus traversal on desktop streaming sites was erratic and
     *  often could not scroll at all. Homepage stays D-pad focus. */
    var cursorByDefault: Boolean
        get() = prefs.getBoolean(KEY_CURSOR_DEFAULT, true)
        set(value) = prefs.edit().putBoolean(KEY_CURSOR_DEFAULT, value).apply()

    /** Open sniffed streams in the native player automatically when the
     *  user shows intent (video playing / click / fullscreen). */
    var autoPlayer: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PLAYER, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_PLAYER, value).apply()

    /** Send youtube.com home/watch to the leanback youtube.com/tv UI. */
    var youtubeTv: Boolean
        get() = prefs.getBoolean(KEY_YOUTUBE_TV, true)
        set(value) = prefs.edit().putBoolean(KEY_YOUTUBE_TV, value).apply()

    var diagnostics: Boolean
        get() = prefs.getBoolean(KEY_DIAGNOSTICS, false)
        set(value) = prefs.edit().putBoolean(KEY_DIAGNOSTICS, value).apply()

    var lastFilterUpdate: Long
        get() = prefs.getLong(KEY_FILTER_UPDATED, 0L)
        set(value) = prefs.edit().putLong(KEY_FILTER_UPDATED, value).apply()

    var filterRuleCount: Int
        get() = prefs.getInt(KEY_FILTER_RULES, 0)
        set(value) = prefs.edit().putInt(KEY_FILTER_RULES, value).apply()

    // ---- Per-site choices -------------------------------------------------

    /** Sites where the user turned the shield off. Shield is on everywhere else. */
    fun shieldOffFor(site: String): Boolean =
        site.isNotEmpty() && stringSet(KEY_SHIELD_OFF).contains(site)

    fun setShieldOffFor(site: String, off: Boolean) {
        if (site.isEmpty()) return
        val set = stringSet(KEY_SHIELD_OFF).toMutableSet()
        if (off) set.add(site) else set.remove(site)
        prefs.edit().putStringSet(KEY_SHIELD_OFF, set).apply()
    }

    /** Sites where the user asked for the mobile user-agent. */
    fun mobileUaFor(site: String): Boolean =
        site.isNotEmpty() && stringSet(KEY_MOBILE_UA).contains(site)

    fun setMobileUaFor(site: String, mobile: Boolean) {
        if (site.isEmpty()) return
        val set = stringSet(KEY_MOBILE_UA).toMutableSet()
        if (mobile) set.add(site) else set.remove(site)
        prefs.edit().putStringSet(KEY_MOBILE_UA, set).apply()
    }

    private fun stringSet(key: String): Set<String> =
        prefs.getStringSet(key, emptySet()) ?: emptySet()

    // ---- Bookmarks --------------------------------------------------------

    fun bookmarks(): List<Bookmark> {
        val raw = prefs.getString(KEY_BOOKMARKS, null)
        if (raw == null) {
            val defaults = DEFAULT_BOOKMARKS
            saveBookmarks(defaults)
            return defaults
        }
        return try {
            val array = JSONArray(raw)
            List(array.length()) { i ->
                val item = array.getJSONObject(i)
                Bookmark(item.getString("title"), item.getString("url"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addBookmark(title: String, url: String) {
        val list = bookmarks().toMutableList()
        if (list.none { it.url == url }) {
            list.add(Bookmark(title.ifBlank { Urls.hostOf(url) }, url))
            saveBookmarks(list)
        }
    }

    fun removeBookmark(url: String) {
        saveBookmarks(bookmarks().filter { it.url != url })
    }

    private fun saveBookmarks(list: List<Bookmark>) {
        val array = JSONArray()
        for (bookmark in list) {
            array.put(JSONObject().put("title", bookmark.title).put("url", bookmark.url))
        }
        prefs.edit().putString(KEY_BOOKMARKS, array.toString()).apply()
    }

    // ---- Video resume positions --------------------------------------------

    fun resumePosition(streamUrl: String): Long {
        val raw = prefs.getString(KEY_RESUME, null) ?: return 0L
        return try {
            JSONObject(raw).optLong(streamUrl.hashCode().toString(), 0L)
        } catch (e: Exception) {
            0L
        }
    }

    fun saveResumePosition(streamUrl: String, positionMs: Long) {
        val raw = prefs.getString(KEY_RESUME, null)
        val json = try {
            if (raw == null) JSONObject() else JSONObject(raw)
        } catch (e: Exception) {
            JSONObject()
        }
        // Keep the map small: drop everything once it grows past 50 entries.
        if (json.length() > 50) {
            val keys = json.keys().asSequence().toList()
            keys.take(25).forEach { json.remove(it) }
        }
        if (positionMs > 10_000) {
            json.put(streamUrl.hashCode().toString(), positionMs)
        } else {
            json.remove(streamUrl.hashCode().toString())
        }
        prefs.edit().putString(KEY_RESUME, json.toString()).apply()
    }

    // ---- History (local only, clearable; private tabs never record) ------

    fun history(): List<HistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            List(array.length()) { i ->
                val item = array.getJSONObject(i)
                HistoryEntry(
                    item.optString("title"),
                    item.getString("url"),
                    item.optLong("at")
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun recordHistory(title: String, url: String) {
        val updated = HistoryPolicy.record(
            history(), title, url, System.currentTimeMillis()
        )
        val array = JSONArray()
        for (entry in updated) {
            array.put(
                JSONObject()
                    .put("title", entry.title)
                    .put("url", entry.url)
                    .put("at", entry.visitedAt)
            )
        }
        prefs.edit().putString(KEY_HISTORY, array.toString()).apply()
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    // ---- Downloads (ids of DownloadManager jobs Tela started) -------------

    fun downloadIds(): List<Long> =
        (prefs.getString(KEY_DOWNLOADS, "") ?: "")
            .split(',').mapNotNull { it.toLongOrNull() }

    fun addDownloadId(id: Long) {
        val ids = (listOf(id) + downloadIds()).distinct().take(50)
        prefs.edit().putString(KEY_DOWNLOADS, ids.joinToString(",")).apply()
    }

    fun clearBrowsingChoices() {
        prefs.edit()
            .remove(KEY_SHIELD_OFF)
            .remove(KEY_MOBILE_UA)
            .remove(KEY_RESUME)
            .remove(KEY_HISTORY)
            .apply()
    }

    companion object {
        private const val KEY_SHIELD = "shield"
        private const val KEY_THEME = "theme"
        private const val KEY_RESTORE_URL = "restore_url"
        private const val KEY_RESTORE_TABS = "restore_tabs"
        private const val KEY_SEARCH = "search_engine"
        private const val KEY_DESKTOP_UA = "desktop_ua"
        private const val KEY_QUALITY_CAP = "quality_cap"
        private const val KEY_DIAGNOSTICS = "diagnostics"
        private const val KEY_CURSOR_DEFAULT = "cursor_by_default"
        private const val KEY_AUTO_PLAYER = "auto_player"
        private const val KEY_YOUTUBE_TV = "youtube_tv"
        private const val KEY_FILTER_UPDATED = "filter_updated"
        private const val KEY_FILTER_RULES = "filter_rules"
        private const val KEY_SHIELD_OFF = "shield_off_sites"
        private const val KEY_MOBILE_UA = "mobile_ua_sites"
        private const val KEY_BOOKMARKS = "bookmarks"
        private const val KEY_RESUME = "resume_positions"
        private const val KEY_HISTORY = "history"
        private const val KEY_DOWNLOADS = "download_ids"
        private const val KEY_TEXT_ZOOM = "text_zoom"
        private const val KEY_VPN_NAME = "vpn_config_name"

        val DEFAULT_BOOKMARKS = listOf(
            Bookmark("YouTube", "https://www.youtube.com"),
            Bookmark("Google", "https://www.google.com"),
            Bookmark("Twitch", "https://www.twitch.tv"),
            Bookmark("Wikipedia", "https://en.wikipedia.org"),
            Bookmark("BBC", "https://www.bbc.com"),
            Bookmark("GitHub", "https://github.com")
        )
    }
}
