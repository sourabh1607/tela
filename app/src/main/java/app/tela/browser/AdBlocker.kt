package app.tela.browser

import android.content.Context
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Owns the adblock-rust engine: loading the bundled seed lists, caching the
 * compiled engine, weekly list updates, and answering block/cosmetic queries
 * from the WebView.
 *
 * Shield policy lives in the caller (global switch + per-site exception);
 * this class only answers "does a filter rule match?".
 */
object AdBlocker {

    private const val TAG = "TelaAdblock"
    private const val UPDATE_INTERVAL_MS = 7L * 24 * 60 * 60 * 1000

    /** name -> download URL. The same file names are bundled as seed assets. */
    val LISTS: List<Pair<String, String>> = listOf(
        "easylist" to "https://easylist.to/easylist/easylist.txt",
        "easyprivacy" to "https://easylist.to/easylist/easyprivacy.txt",
        "cookie" to "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt",
        "ubo-filters" to
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt",
        "ubo-privacy" to
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/privacy.txt",
        "ubo-unbreak" to
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/unbreak.txt",
        "ubo-quickfixes" to
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/quick-fixes.txt",
        "ubo-badware" to
            "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/badware.txt",
        "peterlowe" to
            "https://pgl.yoyo.org/adservers/serverlist.php" +
            "?hostformat=adblockplus&showintro=1&mimetype=plaintext"
    )

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "tela-adblock").apply { isDaemon = true }
    }
    private val loading = AtomicBoolean(false)

    @Volatile
    private var handle: Long = 0L

    @Volatile
    var ready: Boolean = false
        private set

    @Volatile
    var engineVersion: String = "unavailable"
        private set

    /** Human-readable engine state for menu/settings/About. Never
     *  silent: if the engine is not blocking, the UI says why and the
     *  Kotlin fallback blocklist covers the gap. */
    enum class State { NOT_STARTED, WARMING, READY, FAILED }

    @Volatile
    var state: State = State.NOT_STARTED
        private set

    @Volatile
    var failureReason: String? = null
        private set

    @Volatile
    var ruleCount: Int = 0
        private set

    /** Result of the built-in self-test, run after every engine load:
     *  a known ad URL must block and a known good URL must pass. */
    @Volatile
    var selfTest: String = "not run yet"
        private set

    fun stateLabel(): String = when (state) {
        State.READY -> "engine ready · $ruleCount rules"
        State.WARMING -> "engine warming up · fallback blocking on"
        State.FAILED -> "engine FAILED (${failureReason ?: "unknown"}) · fallback blocking on"
        State.NOT_STARTED -> "engine not started · fallback blocking on"
    }

    /**
     * Starts engine warm-up on a background thread so the homepage renders
     * immediately. First launch parses the bundled seed lists and caches the
     * compiled engine; later launches deserialize the cache in milliseconds.
     */
    fun init(context: Context, store: Store) {
        if (ready) return
        if (!NativeAdblock.available) {
            state = State.FAILED
            failureReason = "native library: ${NativeAdblock.loadError}"
            selfTest = "FAIL — native library did not load"
            Log.w(TAG, "Native adblock library failed to load: ${NativeAdblock.loadError}")
            return
        }
        if (!loading.compareAndSet(false, true)) return
        state = State.WARMING
        val appContext = context.applicationContext
        executor.execute {
            try {
                engineVersion = NativeAdblock.nativeVersion() ?: "adblock-rust"
                loadEngine(appContext, store)
                if (ready) {
                    state = State.READY
                    failureReason = null
                    runSelfTest()
                } else {
                    state = State.FAILED
                    failureReason = failureReason ?: "engine compile returned no handle"
                    selfTest = "FAIL — engine did not start"
                }
                maybeUpdateLists(appContext, store)
            } catch (e: Throwable) {
                Log.e(TAG, "Adblock init failed", e)
                state = State.FAILED
                failureReason = "${e.javaClass.simpleName}: ${e.message}"
                selfTest = "FAIL — ${failureReason}"
            } finally {
                loading.set(false)
            }
        }
    }

    /** Retry after a failure (menu/settings open, next page load). */
    fun retryIfFailed(context: Context, store: Store) {
        if (state == State.FAILED || state == State.NOT_STARTED) init(context, store)
    }

    private fun runSelfTest() {
        val adBlocked = shouldBlock(
            "https://securepubads.g.doubleclick.net/tag/js/gpt.js",
            "https://example.com/", "script"
        )
        val goodAllowed = !shouldBlock(
            "https://example.com/movie.m3u8",
            "https://example.com/", "xmlhttprequest"
        )
        selfTest = if (adBlocked && goodAllowed) {
            "PASS — doubleclick blocked, normal request allowed"
        } else {
            "FAIL — adBlocked=$adBlocked goodAllowed=$goodAllowed"
        }
        Log.i(TAG, "Adblock self-test: $selfTest")
    }

    fun shouldBlock(url: String, sourceUrl: String, requestType: String): Boolean {
        val current = handle
        if (current == 0L) return false
        return try {
            NativeAdblock.nativeShouldBlock(current, url, sourceUrl, requestType)
        } catch (e: Throwable) {
            false
        }
    }

    data class Cosmetic(
        val hideSelectors: List<String>,
        val injectedScript: String,
        val genericHide: Boolean,
        val exceptions: String
    )

    fun cosmeticFor(url: String): Cosmetic? {
        val current = handle
        if (current == 0L) return null
        val packed = try {
            NativeAdblock.nativeCosmetic(current, url)
        } catch (e: Throwable) {
            null
        } ?: return null
        val parts = packed.split('\u0001')
        if (parts.size < 4) return null
        return Cosmetic(
            hideSelectors = parts[0].split('\n').filter { it.isNotBlank() },
            injectedScript = parts[1],
            genericHide = parts[2] == "1",
            exceptions = parts[3]
        )
    }

    /** Generic element-hiding CSS for the classes/ids a page actually uses. */
    fun hiddenCss(classes: String, ids: String, exceptions: String): String {
        val current = handle
        if (current == 0L) return ""
        val selectors = try {
            NativeAdblock.nativeHiddenSelectors(current, classes, ids, exceptions)
        } catch (e: Throwable) {
            null
        } ?: return ""
        val list = selectors.split('\n').filter { it.isNotBlank() }
        if (list.isEmpty()) return ""
        return list.joinToString(",") + "{display:none !important;}"
    }

    /** Manual "update now" from settings. Callback runs on the worker thread. */
    fun updateNow(context: Context, store: Store, onDone: (Boolean) -> Unit) {
        val appContext = context.applicationContext
        executor.execute {
            val ok = try {
                downloadLists(appContext) && rebuildEngine(appContext, store)
            } catch (e: Throwable) {
                Log.e(TAG, "Filter update failed", e)
                false
            }
            if (ok) {
                store.lastFilterUpdate = System.currentTimeMillis()
                state = State.READY
                failureReason = null
                runSelfTest()
            }
            onDone(ok)
        }
    }

    // ---- Engine loading ---------------------------------------------------

    private fun listsDir(context: Context): File =
        File(context.filesDir, "filters").apply { mkdirs() }

    private fun cacheFile(context: Context): File = File(listsDir(context), "engine.dat")
    private fun hashFile(context: Context): File = File(listsDir(context), "engine.hash")

    /** Copies bundled seed lists into filesDir on first launch. */
    private fun ensureSeedLists(context: Context) {
        val dir = listsDir(context)
        for ((name, _) in LISTS) {
            val target = File(dir, "$name.txt")
            if (target.exists() && target.length() > 0) continue
            try {
                context.assets.open("filters/$name.txt").use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Seed list $name missing", e)
            }
        }
    }

    private fun readAllLists(context: Context): String {
        val builder = StringBuilder(3_200_000)
        for ((name, _) in LISTS) {
            val file = File(listsDir(context), "$name.txt")
            if (file.exists()) {
                builder.append(file.readText(Charsets.UTF_8))
                builder.append('\n')
            }
        }
        return builder.toString()
    }

    private fun loadEngine(context: Context, store: Store) {
        ensureSeedLists(context)
        val rules = readAllLists(context)
        val hash = sha256(rules)
        store.filterRuleCount = rules.lineSequence().count { line ->
            val trimmed = line.trim()
            trimmed.isNotEmpty() && !trimmed.startsWith("!") && !trimmed.startsWith("[")
        }
        ruleCount = store.filterRuleCount
        // Baseline blocking must never be zero: feed the fallback
        // host blocklist from the same lists the engine uses.
        FallbackBlocklist.addDerived(FallbackBlocklist.extractHosts(rules))

        val cache = cacheFile(context)
        val cachedHash = try {
            hashFile(context).readText().trim()
        } catch (e: Throwable) {
            ""
        }
        if (cache.exists() && cachedHash == hash) {
            val restored = NativeAdblock.nativeCreateFromSerialized(cache.readBytes())
            if (restored != 0L) {
                swapEngine(restored)
                Log.i(TAG, "Adblock engine restored from cache (${store.filterRuleCount} rules)")
                return
            }
        }
        rebuildFromRules(context, rules, hash)
    }

    private fun rebuildEngine(context: Context, store: Store): Boolean {
        val rules = readAllLists(context)
        if (rules.isBlank()) return false
        store.filterRuleCount = rules.lineSequence().count { line ->
            val trimmed = line.trim()
            trimmed.isNotEmpty() && !trimmed.startsWith("!") && !trimmed.startsWith("[")
        }
        ruleCount = store.filterRuleCount
        FallbackBlocklist.addDerived(FallbackBlocklist.extractHosts(rules))
        return rebuildFromRules(context, rules, sha256(rules))
    }

    private fun rebuildFromRules(context: Context, rules: String, hash: String): Boolean {
        val started = System.currentTimeMillis()
        val created = NativeAdblock.nativeCreate(rules)
        if (created == 0L) return false
        swapEngine(created)
        Log.i(
            TAG,
            "Adblock engine compiled in ${System.currentTimeMillis() - started} ms"
        )
        // Cache the compiled engine so the next launch is instant.
        try {
            val serialized = NativeAdblock.nativeSerialize(created)
            if (serialized != null) {
                cacheFile(context).writeBytes(serialized)
                hashFile(context).writeText(hash)
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Could not cache compiled engine", e)
        }
        return true
    }

    private fun swapEngine(newHandle: Long) {
        val old = handle
        handle = newHandle
        ready = true
        if (old != 0L) {
            // Give in-flight intercept calls a moment before freeing.
            executor.execute {
                Thread.sleep(1000)
                try {
                    NativeAdblock.nativeDestroy(old)
                } catch (e: Throwable) {
                    Log.w(TAG, "Destroying old engine failed", e)
                }
            }
        }
    }

    // ---- List updates -------------------------------------------------------

    private fun maybeUpdateLists(context: Context, store: Store) {
        val last = store.lastFilterUpdate
        if (last != 0L && System.currentTimeMillis() - last < UPDATE_INTERVAL_MS) return
        if (downloadLists(context)) {
            if (rebuildEngine(context, store)) {
                store.lastFilterUpdate = System.currentTimeMillis()
            }
        }
    }

    /** Downloads every list; only replaces files when all succeed. */
    private fun downloadLists(context: Context): Boolean {
        val dir = listsDir(context)
        val downloaded = mutableListOf<Pair<File, File>>()
        for ((name, url) in LISTS) {
            val temp = File(dir, "$name.txt.tmp")
            if (!download(url, temp)) {
                downloaded.forEach { it.first.delete() }
                temp.delete()
                return false
            }
            downloaded.add(temp to File(dir, "$name.txt"))
        }
        downloaded.forEach { (temp, target) ->
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }
        return true
    }

    private fun download(url: String, target: File): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Tela/0.1 (Android TV)")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return false
            connection.inputStream.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target.length() > 1024
        } catch (e: Throwable) {
            Log.w(TAG, "Download failed: $url", e)
            false
        } finally {
            connection?.disconnect()
        }
    }

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
