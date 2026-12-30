package app.tela.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.util.UnstableApi
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tela — a minimal browser for Android TV and phone, one codebase.
 *
 * One Activity, plain Views, form-factor adaptive (FormFactor): TV gets
 * the remote-first UI (cursor navigation, hold-OK menu, leanback
 * YouTube), phone gets touch chrome (address bar + bottom toolbar,
 * mobile UA, normal YouTube). Homepage (search + bookmarks), WebView
 * browsing with Brave's adblock engine on by default, native ExoPlayer
 * handoff for sniffed streams, WireGuard VPN client (imported .conf).
 */
@OptIn(UnstableApi::class)
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var root: FrameLayout
    private lateinit var homeContainer: LinearLayout
    private lateinit var browserContainer: FrameLayout
    private lateinit var playerContainer: FrameLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var webView: WebView
    private lateinit var topBar: LinearLayout
    private lateinit var addressView: TextView
    private lateinit var shieldButton: Button
    private lateinit var tabsButton: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var streamChip: Button
    private lateinit var hintChip: TextView
    private lateinit var cursorView: CursorView
    private lateinit var bookmarksGrid: GridLayout
    private lateinit var searchBox: EditText
    private lateinit var player: PlayerController
    private lateinit var homeShieldPill: TextView
    private lateinit var clockView: TextView
    private lateinit var panelContainer: FrameLayout
    private lateinit var panelCard: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var forwardButton: Button
    private lateinit var reloadButton: Button
    private lateinit var lockView: TextView
    private lateinit var vpn: TelaVpn
    private var isTv = true
    private lateinit var panelTitle: TextView
    private lateinit var panelSubtitle: TextView
    private lateinit var panelRows: LinearLayout

    private val handler = Handler(Looper.getMainLooper())
    private var browsing = false

    // Written on the UI thread only; read from the WebView intercept thread
    // and the JS-bridge thread. Those threads must never touch the WebView
    // itself (v0.1.1 crash: shieldOnForCurrentSite() read webView.url off
    // the UI thread on the first subresource request of every page).
    @Volatile
    private var currentPageUrl: String = ""

    @Volatile
    private var currentPageTitle: String = ""

    private val blockedOnPage = AtomicInteger(0)
    private val popupsBlockedOnPage = AtomicInteger(0)
    @Volatile
    private var lastPopupToastAt = 0L

    @Volatile
    private var streamCandidate: StreamCandidate? = null
    private var cursorMode = false

    // Auto native player (v0.1.3): intent timestamps + per-page guards.
    // Written on the UI thread (bridge posts to it); read on the UI thread.
    private var lastClickIntentAt = 0L
    private var lastVideoPlayingAt = 0L
    private var fullscreenIntentAt = 0L
    private val dismissedCandidates = mutableSetOf<String>()
    private val autoOpenedCandidates = mutableSetOf<String>()
    private var lastPlayedCandidateUrl: String? = null
    private val autoPlayerCheck = Runnable { maybeAutoOpenPlayer() }

    // Continuous cursor movement: directions currently held + when the
    // current hold started (for acceleration). Handler-driven so motion
    // is smooth between key-repeat events, not steppy.
    private val cursorHeldDirs = mutableSetOf<Int>()
    private var cursorHoldStartedAt = 0L
    private var cursorLoopRunning = false
    private val cursorLoop = object : Runnable {
        override fun run() {
            if (!cursorMode || cursorHeldDirs.isEmpty()) {
                cursorLoopRunning = false
                return
            }
            stepCursor()
            handler.postDelayed(this, CURSOR_FRAME_MS)
        }
    }
    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var lastBackAtHome = 0L

    // Which route delivered the last Back press, and when. Used only to
    // drop a duplicate delivery of the SAME press via the other route
    // (see handleBackPress); same-route repeats (long-press) pass through.
    private var lastBackSource: String? = null
    private var lastBackHandledAt = 0L
    private var backInvokedCallback: OnBackInvokedCallback? = null
    private var suppressCenterUp = false
    private var pendingOkDownAt = 0L
    private var errorDialogShownFor: String? = null

    private data class Tab(
        var url: String,
        var title: String,
        var incognito: Boolean = false
    )

    private val tabs = mutableListOf(Tab("about:blank", "Home"))
    private var currentTab = 0

    private val hideTopBar = Runnable {
        if (browsing && fullscreenView == null) {
            topBar.visibility = View.GONE
            if (!webView.hasFocus()) webView.requestFocus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashBreadcrumb()
        UiFonts.init(this)
        store = Store(this)
        isTv = FormFactor.detect(this)
        vpn = TelaVpn(this)
        if (isTv) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        } else {
            // Phone: free rotation, status/navigation bars visible.
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            window.statusBarColor = BG
            window.navigationBarColor = BG
        }
        buildUi()
        UiFonts.apply(root)
        setupWebView(webView)
        player = PlayerController(this, playerContainer, store, isTv) {
            // Back from the native player: never auto-reopen this stream
            // on this page (the chip/menu manual path still works).
            lastPlayedCandidateUrl?.let { dismissedCandidates.add(it) }
            // Unfreeze the page.
            webView.resumeTimers()
            webView.onResume()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            webView.requestFocus()
        }
        AdBlocker.init(this, store)
        rebuildBookmarks()
        showHome()
        handler.post(clockTick)
        if (isTv) searchBox.requestFocus()

        registerBackCallback()

        val intentUrl = intent?.dataString
        if (!intentUrl.isNullOrBlank()) openUrl(intentUrl)
        lastCrashSummary()?.let {
            Toast.makeText(this, "Tela crashed last time: $it", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Tiny crash breadcrumb: remember the last uncaught exception (thread +
     * top frames) so a crash on the TV leaves evidence we can read in
     * Settings → About instead of guessing. No dependencies, no telemetry —
     * the file never leaves the TV.
     */
    private fun installCrashBreadcrumb() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val frames = error.stackTrace.take(6)
                    .joinToString("\n") { "  at $it" }
                File(filesDir, CRASH_FILE).writeText(
                    "${Date()} thread=${thread.name}\n" +
                        "${error.javaClass.name}: ${error.message}\n$frames"
                )
            } catch (ignored: Throwable) {
                // Never let the breadcrumb handler mask the real crash.
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun lastCrashSummary(): String? = try {
        val file = File(filesDir, CRASH_FILE)
        if (!file.exists()) null
        else file.readLines().getOrNull(1)?.take(120)
    } catch (e: Throwable) {
        null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let { openUrl(it) }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        if (!player.isActive) webView.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!player.isActive) webView.onResume()
    }

    override fun onDestroy() {
        unregisterBackCallback()
        if (::player.isInitialized) player.release()
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    // ---- UI construction -----------------------------------------------------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // Effective defaults: explicit user choice wins; otherwise the
    // form-factor default (TV: desktop UA/cursor/YouTube-TV; phone:
    // mobile UA/touch/normal YouTube).
    private fun desktopUaDefault(): Boolean =
        store.desktopUaDefaultOrNull ?: FormFactor.defaults(isTv).desktopUaByDefault

    private fun cursorDefault(): Boolean =
        store.cursorByDefaultOrNull ?: FormFactor.defaults(isTv).cursorByDefault

    private fun youtubeTvEnabled(): Boolean =
        store.youtubeTvOrNull ?: FormFactor.defaults(isTv).youtubeTvByDefault

    private val currentTabIncognito: Boolean
        get() = tabs.getOrNull(currentTab)?.incognito == true

    // Design system: near-black blue, one warm accent, cards 16-18dp,
    // pills full-round, focus always = accent ring + slight scale.
    private fun rounded(
        fill: Int,
        stroke: Int = 0,
        radius: Int = 16,
        strokeWidth: Int = 2
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radius).toFloat()
            setColor(fill)
            if (stroke != 0) setStroke(dp(strokeWidth), stroke)
        }

    private fun focusableBackground(radius: Int = 16): StateListDrawable =
        StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                rounded(CARD_FOCUS, ACCENT, radius)
            )
            addState(
                intArrayOf(),
                rounded(CARD, 0xFF232C47.toInt(), radius, strokeWidth = 1)
            )
        }

    /** Short, cheap focus animation: scale up a touch, lift with shadow. */
    private fun focusScale(view: View, scale: Float = 1.05f) {
        view.setOnFocusChangeListener { v, hasFocus ->
            v.animate()
                .scaleX(if (hasFocus) scale else 1f)
                .scaleY(if (hasFocus) scale else 1f)
                .setDuration(150)
                .start()
            v.elevation = if (hasFocus) dp(12).toFloat() else dp(2).toFloat()
        }
    }

    private fun pill(text: String, fill: Int, color: Int): TextView =
        TextView(this).apply {
            this.text = text
            setTextColor(color)
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = rounded(fill, radius = 999)
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }

    private fun keyChip(key: String, action: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val keyView = TextView(this@MainActivity).apply {
                text = key
                setTextColor(0xFFF2F4F8.toInt())
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = rounded(
                    0xFF1B2340.toInt(), 0xFF2E3A5F.toInt(), radius = 8, strokeWidth = 1
                )
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
            val actionView = TextView(this@MainActivity).apply {
                text = action
                setTextColor(MUTED)
                textSize = 13f
                setPadding(dp(8), 0, dp(20), 0)
            }
            addView(keyView)
            addView(actionView)
        }

    private fun barButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setTextColor(0xFFF2F4F8.toInt())
            textSize = 15f
            isAllCaps = false
            stateListAnimator = null
            background = focusableBackground(radius = 999)
            setPadding(dp(20), dp(9), dp(20), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
            focusScale(this, 1.04f)
            setOnClickListener { onClick() }
        }

    private fun buildUi() {
        root = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF0E1430.toInt(), BG, 0xFF05070D.toInt())
            )
        }
        root.addView(
            GlowView(this),
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // Homepage: top row, hero search, bookmarks, key hints. Nothing else.
        homeContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (isTv) setPadding(dp(64), dp(36), dp(64), dp(28))
            else setPadding(dp(20), dp(18), dp(20), dp(16))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val wordmark = TextView(this).apply {
            text = "Tela"
            setTextColor(0xFFF2F4F8.toInt())
            textSize = if (isTv) 32f else 26f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        val wordmarkDot = TextView(this).apply {
            text = "."
            setTextColor(ACCENT2)
            textSize = 30f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        homeShieldPill = pill("Shield on", 0xFF14301F.toInt(), GREEN)
        clockView = TextView(this).apply {
            setTextColor(MUTED)
            textSize = 16f
            setPadding(dp(20), 0, 0, 0)
        }
        topRow.addView(wordmark)
        topRow.addView(wordmarkDot)
        topRow.addView(
            View(this),
            LinearLayout.LayoutParams(0, 1, 1f)
        )
        topRow.addView(homeShieldPill)
        topRow.addView(clockView)
        if (!isTv) {
            clockView.visibility = View.GONE
            val homeMenu = barButton("☰") { showHomeMenu() }
            homeMenu.contentDescription = "Menu"
            topRow.addView(homeMenu)
        }

        val heading = TextView(this).apply {
            text = if (isTv) "What do you want to watch?"
                else "What do you want to browse?"
            setTextColor(Color.WHITE)
            textSize = if (isTv) 36f else 26f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, dp(if (isTv) 28 else 20), 0, dp(18))
        }
        searchBox = EditText(this).apply {
            contentDescription = "Search or address"
            hint = "Search Google or type an address"
            setHintTextColor(MUTED)
            setTextColor(Color.WHITE)
            textSize = if (isTv) 20f else 17f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            background = focusableBackground(radius = 999)
            val icon = getDrawable(R.drawable.ic_search)
            icon?.setTint(MUTED)
            setCompoundDrawablesWithIntrinsicBounds(icon, null, null, null)
            compoundDrawablePadding = dp(14)
            setPadding(dp(28), dp(17), dp(28), dp(17))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (isTv) setMargins(dp(110), 0, dp(110), 0)
            }
            elevation = dp(4).toFloat()
            focusScale(this, 1.02f)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    openUrl(Urls.normalize(text.toString(), store.searchEngine))
                    true
                } else false
            }
        }
        val bookmarksHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(30), 0, dp(12))
        }
        val bookmarksLabel = TextView(this).apply {
            text = "BOOKMARKS"
            setTextColor(MUTED)
            textSize = 13f
            letterSpacing = 0.18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val bookmarksHint = TextView(this).apply {
            text = if (isTv) "Long-press a card to remove"
                else "Long-press to remove"
            setTextColor(0xFF64748B.toInt())
            textSize = 13f
        }
        bookmarksHeader.addView(bookmarksLabel)
        bookmarksHeader.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bookmarksHeader.addView(bookmarksHint)
        bookmarksGrid = GridLayout(this).apply {
            columnCount = 4
            alignmentMode = GridLayout.ALIGN_BOUNDS
        }
        val bookmarksScroll = ScrollView(this).apply {
            addView(bookmarksGrid)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, dp(8), 0, dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val hints = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
            if (isTv) {
                addView(keyChip("Menu", "browser menu"))
                addView(keyChip("OK hold", "menu"))
                addView(keyChip("Back", "go back"))
            } else {
                visibility = View.GONE
            }
        }
        homeContainer.addView(topRow)
        homeContainer.addView(heading)
        homeContainer.addView(searchBox)
        homeContainer.addView(bookmarksHeader)
        homeContainer.addView(bookmarksScroll)
        homeContainer.addView(hints)

        // Browser: WebView with a floating pill top bar and a stream chip.
        browserContainer = FrameLayout(this)
        webView = createWebView()
        browserContainer.addView(webView)

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(0xE6121826.toInt(), 0xFF26314F.toInt(), radius = 22, strokeWidth = 1)
            elevation = dp(16).toFloat()
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            ).apply { setMargins(dp(28), dp(20), dp(28), 0) }
        }
        val backButton = barButton(if (isTv) "‹ Back" else "‹") {
            if (webView.canGoBack()) webView.goBack() else showHome()
        }
        backButton.contentDescription = "Back"
        forwardButton = barButton("›") {
            if (webView.canGoForward()) webView.goForward()
        }
        forwardButton.contentDescription = "Forward"
        reloadButton = barButton("⟳") { webView.reload() }
        reloadButton.contentDescription = "Reload"
        lockView = TextView(this).apply {
            text = "🔒"
            textSize = 14f
            setPadding(dp(10), 0, dp(2), 0)
            contentDescription = "Secure connection"
        }
        addressView = TextView(this).apply {
            setTextColor(0xFFCBD5E1.toInt())
            textSize = 15f
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            isFocusable = true
            background = focusableBackground(radius = 999)
            setPadding(dp(20), dp(11), dp(20), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
            focusScale(this, 1.01f)
            setOnClickListener { showAddressDialog() }
        }
        shieldButton = barButton("Shield: On") { toggleShieldForCurrentSite() }
        shieldButton.contentDescription = "Shield"
        tabsButton = barButton("Tabs") { showTabsDialog() }
        tabsButton.contentDescription = "Tabs"
        val menuButton = barButton(if (isTv) "☰ Menu" else "☰") {
            showBrowserMenu()
        }
        menuButton.contentDescription = "Menu"
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(0xF2121826.toInt(), 0xFF26314F.toInt(),
                radius = 0, strokeWidth = 1)
            setPadding(dp(6), dp(4), dp(6), dp(4))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
            visibility = View.GONE
        }
        if (isTv) {
            topBar.addView(backButton)
            topBar.addView(addressView)
            topBar.addView(shieldButton)
            topBar.addView(tabsButton)
            topBar.addView(menuButton)
        } else {
            // Phone chrome: address bar on top (lock + address +
            // reload), thumb toolbar at the bottom (back, forward,
            // tabs, shield, menu). Always visible — no auto-hide,
            // no cursor, no hold-OK tricks needed.
            topBar.background = rounded(0xF2121826.toInt(), 0xFF26314F.toInt(),
                radius = 0, strokeWidth = 1)
            topBar.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
            topBar.setPadding(dp(8), dp(6), dp(8), dp(6))
            addressView.textSize = 15f
            topBar.addView(lockView)
            topBar.addView(addressView)
            topBar.addView(reloadButton)
            for (button in listOf(backButton, forwardButton, tabsButton,
                shieldButton, menuButton)) {
                button.layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
                button.textSize = 16f
                button.setPadding(dp(6), dp(10), dp(6), dp(10))
                bottomBar.addView(button)
            }
            bottomBar.visibility = View.VISIBLE
            installTabSwipe(bottomBar)
        }
        browserContainer.addView(topBar)
        browserContainer.addView(bottomBar)

        progressBar = ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP
            )
            visibility = View.GONE
        }
        browserContainer.addView(progressBar)

        streamChip = Button(this).apply {
            text = "▶  Play in player"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            isAllCaps = false
            stateListAnimator = null
            background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_focused),
                    rounded(0xFFA78BFA.toInt(), Color.WHITE, radius = 999)
                )
                addState(intArrayOf(), rounded(ACCENT, radius = 999))
            }
            elevation = dp(14).toFloat()
            setPadding(dp(28), dp(13), dp(28), dp(13))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(if (isTv) 40 else 84) }
            visibility = View.GONE
            focusScale(this, 1.06f)
            setOnClickListener { playStreamInPlayer() }
        }
        browserContainer.addView(streamChip)

        // Discoverability for remotes with no Menu key (Sourabh's
        // Motorola remote: D-pad+OK, Back, Home, volume, hotkeys only):
        // briefly on each page load, say how to reach the menu.
        hintChip = TextView(this).apply {
            text = "Hold OK for menu  ·  Back to go back"
            setTextColor(0xFFCBD5E1.toInt())
            textSize = 14f
            background = rounded(0xCC121826.toInt(), 0xFF26314F.toInt(),
                radius = 999, strokeWidth = 1)
            setPadding(dp(22), dp(10), dp(22), dp(10))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(18) }
            visibility = View.GONE
        }
        browserContainer.addView(hintChip)

        cursorView = CursorView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
            isFocusable = false
            contentDescription = "Tela cursor"
        }
        browserContainer.addView(cursorView)

        // Right-side panel for menu / settings / tabs (replaces list dialogs).
        panelContainer = FrameLayout(this).apply { visibility = View.GONE }
        val scrim = View(this).apply {
            setBackgroundColor(0x99000000.toInt())
            setOnClickListener { hidePanel() }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        panelCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(
                    dp(24).toFloat(), dp(24).toFloat(), 0f, 0f,
                    0f, 0f, dp(24).toFloat(), dp(24).toFloat()
                )
                setColor(0xFF0D1220.toInt())
                setStroke(dp(1), 0xFF263157.toInt())
            }
            elevation = dp(24).toFloat()
            setPadding(dp(30), dp(32), dp(30), dp(24))
            layoutParams = if (isTv) {
                FrameLayout.LayoutParams(
                    dp(440),
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.END
                )
            } else {
                // Phone: bottom sheet, thumb-reachable.
                setPadding(dp(20), dp(20), dp(20), dp(14))
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (resources.displayMetrics.heightPixels * 0.78f).toInt(),
                    Gravity.BOTTOM
                )
            }
        }
        panelTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        panelSubtitle = TextView(this).apply {
            setTextColor(MUTED)
            textSize = 14f
            setPadding(0, dp(4), 0, dp(20))
        }
        panelRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val panelScroll = ScrollView(this).apply {
            addView(panelRows)
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val panelHint = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(16), 0, 0)
            if (isTv) {
                addView(keyChip("Back", "close"))
                addView(keyChip("D-pad + OK", "choose"))
            } else {
                visibility = View.GONE
            }
        }
        panelCard.addView(panelTitle)
        panelCard.addView(panelSubtitle)
        panelCard.addView(panelScroll)
        panelCard.addView(panelHint)
        panelContainer.addView(scrim)
        panelContainer.addView(panelCard)

        playerContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        root.addView(
            homeContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            browserContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            panelContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(playerContainer)
        root.addView(fullscreenContainer)
        setContentView(root)
    }

    /** Soft radial glow behind the homepage. One draw, no bitmap, no blur. */
    inner class GlowView(context: android.content.Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w == 0f) return
            paint.shader = RadialGradient(
                w * 0.82f, -h * 0.25f, w * 0.75f,
                0x268B7CFF, 0x008B7CFF, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = RadialGradient(
                w * 0.08f, h * 1.15f, w * 0.7f,
                0x2238BDF8, 0x0038BDF8, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
        }
    }

    // ---- Homepage --------------------------------------------------------------

    private fun showHome() {
        browsing = false
        stopCursorLoop()
        cursorMode = false
        if (::cursorView.isInitialized) cursorView.visibility = View.GONE
        handler.removeCallbacks(autoPlayerCheck)
        browserContainer.visibility = View.GONE
        homeContainer.visibility = View.VISIBLE
        rebuildBookmarks()
        updateHomeStatus()
        if (isTv) searchBox.requestFocus()
    }

    private val clockTick = object : Runnable {
        override fun run() {
            if (homeContainer.visibility == View.VISIBLE) updateHomeStatus()
            handler.postDelayed(this, 20_000)
        }
    }

    private fun updateHomeStatus() {
        clockView.text = SimpleDateFormat("EEE d MMM  ·  h:mm a", Locale.getDefault()).format(Date())
        if (store.shieldEnabled) {
            homeShieldPill.text = when (AdBlocker.state) {
                AdBlocker.State.READY -> "Shield on · ${AdBlocker.ruleCount} rules"
                AdBlocker.State.WARMING -> "Shield on · warming up"
                AdBlocker.State.FAILED -> "Shield on · fallback only"
                AdBlocker.State.NOT_STARTED -> "Shield on"
            }
            homeShieldPill.setTextColor(GREEN)
            homeShieldPill.background = rounded(0xFF14301F.toInt(), radius = 999)
        } else {
            homeShieldPill.text = "Shield off"
            homeShieldPill.setTextColor(0xFFF28B82.toInt())
            homeShieldPill.background = rounded(0xFF331A1A.toInt(), radius = 999)
        }
    }

    private fun rebuildBookmarks() {
        bookmarksGrid.removeAllViews()
        for (bookmark in store.bookmarks()) {
            bookmarksGrid.addView(bookmarkTile(bookmark))
        }
        bookmarksGrid.addView(addBookmarkTile())
        UiFonts.apply(bookmarksGrid)
    }

    private fun tileLayout(): LinearLayout = LinearLayout(this).apply {
        isFocusable = true
        background = focusableBackground(radius = 20)
        elevation = dp(2).toFloat()
        val widthDp = resources.displayMetrics.widthPixels /
            resources.displayMetrics.density
        if (isTv) {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
            layoutParams = GridLayout.LayoutParams().apply {
                // 4 wide cinematic cards, fitted inside the homepage
                // padding at any TV density (1080p TV is ~960dp wide).
                val tileDp = ((widthDp - 128 - 64) / 4).toInt().coerceIn(150, 280)
                width = dp(tileDp)
                height = dp(104)
                setMargins(dp(8), dp(8), dp(8), dp(8))
            }
        } else {
            // Phone: compact vertical tiles, 4 across, thumb-sized.
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(14), dp(6), dp(12))
            layoutParams = GridLayout.LayoutParams().apply {
                val tileDp = ((widthDp - 40 - 32) / 4).toInt().coerceIn(64, 110)
                width = dp(tileDp)
                height = dp(104)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
        }
        focusScale(this, 1.04f)
    }

    /** Rounded-square well that holds a favicon, letter behind as fallback. */
    private fun iconWell(letter: String, colors: IntArray): FrameLayout {
        val well = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, colors
            ).apply { cornerRadius = dp(16).toFloat() }
            layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
        }
        val letterView = TextView(this).apply {
            text = letter
            setTextColor(Color.WHITE)
            textSize = 26f
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val favicon = ImageView(this).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER)
        }
        well.addView(letterView)
        well.addView(favicon)
        well.tag = favicon
        return well
    }

    private fun cardTexts(title: String, domain: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
            addView(TextView(this@MainActivity).apply {
                text = title
                setTextColor(0xFFF2F4F8.toInt())
                textSize = 18f
                setSingleLine(true)
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addView(TextView(this@MainActivity).apply {
                text = domain
                setTextColor(MUTED)
                textSize = 13f
                setSingleLine(true)
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, 0)
            })
        }

    private fun bookmarkTile(bookmark: Bookmark): View {
        val tile = tileLayout()
        val colors = TILE_GRADIENTS[
            Math.abs(bookmark.url.hashCode()) % TILE_GRADIENTS.size
        ]
        val well = iconWell(bookmark.title.take(1).uppercase(), colors)
        tile.addView(well)
        if (isTv) {
            tile.addView(
                cardTexts(
                    bookmark.title,
                    Urls.hostOf(bookmark.url).removePrefix("www.")
                )
            )
        } else {
            tile.addView(TextView(this).apply {
                text = bookmark.title
                setTextColor(0xFFF2F4F8.toInt())
                textSize = 13f
                gravity = Gravity.CENTER
                setSingleLine(true)
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(2), dp(8), dp(2), 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            })
        }
        tile.contentDescription = "Bookmark ${bookmark.title}"
        Favicons.load(this, Urls.hostOf(bookmark.url), well.tag as ImageView)
        tile.setOnClickListener { openUrl(bookmark.url) }
        tile.setOnLongClickListener {
            AlertDialog.Builder(this)
                .setTitle("Remove bookmark?")
                .setMessage(bookmark.title)
                .setPositiveButton("Remove") { _, _ ->
                    store.removeBookmark(bookmark.url)
                    rebuildBookmarks()
                }
                .setNegativeButton("Cancel", null)
                .show()
            true
        }
        return tile
    }

    private fun addBookmarkTile(): View {
        val tile = tileLayout()
        tile.background = StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(20).toFloat()
                    setColor(CARD_FOCUS)
                    setStroke(dp(2), ACCENT)
                }
            )
            addState(
                intArrayOf(),
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(20).toFloat()
                    setColor(0x80121826.toInt())
                    setStroke(dp(1), 0xFF2E3A5F.toInt(), dp(6).toFloat(), dp(5).toFloat())
                }
            )
        }
        val well = iconWell("+", intArrayOf(0xFF232C47.toInt(), 0xFF1B2340.toInt()))
        tile.addView(well)
        if (isTv) {
            tile.addView(cardTexts("Add", "new bookmark"))
        } else {
            tile.addView(TextView(this).apply {
                text = "Add"
                setTextColor(MUTED)
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(8), dp(2), 0)
            })
        }
        tile.contentDescription = "Add bookmark"
        tile.setOnClickListener { showAddBookmarkDialog() }
        return tile
    }

    private fun showAddBookmarkDialog() {
        val input = EditText(this).apply {
            hint = "example.com"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Add bookmark")
            .setView(input)
            .setPositiveButton("Add") { _, _ ->
                val url = Urls.normalize(input.text.toString(), store.searchEngine)
                store.addBookmark(Urls.hostOf(url), url)
                rebuildBookmarks()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- Browsing ----------------------------------------------------------------

    private fun openUrl(rawUrl: String) {
        // YouTube home/watch -> leanback TV interface on TV only
        // (remote-built; on phone the normal mobile site is right).
        val url = if (youtubeTvEnabled()) {
            Urls.youTubeTvRedirect(rawUrl) ?: rawUrl
        } else rawUrl
        browsing = true
        homeContainer.visibility = View.GONE
        browserContainer.visibility = View.VISIBLE
        currentPageUrl = url
        currentPageTitle = ""
        tabs[currentTab].url = url
        applyUserAgentFor(url)
        // Private tab: no disk cache. (Cookies are still shared —
        // WebView has no per-tab cookie jar; stated in the UI.)
        webView.settings.cacheMode = if (currentTabIncognito) {
            WebSettings.LOAD_NO_CACHE
        } else {
            WebSettings.LOAD_DEFAULT
        }
        webView.loadUrl(url)
        showTopBar()
        showHintChip()
        if (isTv) webView.requestFocus()
        applyNavigationModeForPage(url)
    }

    private fun applyUserAgentFor(url: String) {
        // youtube.com/tv only serves the leanback UI to a TV user-agent;
        // the desktop UA gets bounced back to the desktop site.
        if (Urls.isYouTubeTvUrl(url)) {
            webView.settings.userAgentString = TV_UA
            return
        }
        val site = Urls.siteKey(url)
        val desktop = desktopUaDefault() != store.mobileUaFor(site)
        webView.settings.userAgentString = if (desktop) DESKTOP_UA else MOBILE_UA
    }

    /**
     * Cursor is the browsing default (desktop streaming sites are built
     * for a pointer; D-pad focus traversal there is erratic and often
     * cannot scroll). Exceptions: the homepage (focus) and
     * youtube.com/tv, whose leanback UI is built for D-pad focus.
     * A manual toggle persists globally via Store.cursorByDefault.
     */
    private fun applyNavigationModeForPage(url: String) {
        if (!browsing) return
        // Phone is touch-first: cursor never applies there.
        val wantCursor = isTv && cursorDefault() && !Urls.isYouTubeTvUrl(url)
        setCursorMode(wantCursor, persist = false, toast = false)
    }

    /** Site of the current page, from the UI-thread-maintained cache. Safe
     *  to call from the intercept / JS-bridge threads. */
    private fun currentSite(): String = Urls.siteKey(currentPageUrl)

    private fun shieldOnForCurrentSite(): Boolean =
        ShieldPolicy.isOn(
            globalEnabled = store.shieldEnabled,
            siteOff = store.shieldOffFor(currentSite())
        )

    private fun updateShieldButton() {
        val on = shieldOnForCurrentSite()
        shieldButton.text = if (!isTv) {
            if (on) "🛡" else "🛡̸"
        } else when {
            !store.shieldEnabled -> "Shield off"
            store.shieldOffFor(currentSite()) -> "Shield off · site"
            else -> "Shield on"
        }
        if (!isTv) {
            forwardButton.isEnabled = webView.canGoForward()
            forwardButton.alpha = if (webView.canGoForward()) 1f else 0.35f
            lockView.text = when {
                currentTabIncognito -> "🕶"
                currentPageUrl.startsWith("https://") -> "🔒"
                else -> "⚠"
            }
            lockView.contentDescription = when {
                currentTabIncognito -> "Private tab"
                currentPageUrl.startsWith("https://") -> "Secure connection"
                else -> "Not secure"
            }
        }
        // State is coloured, not just worded: green pill on, red-muted off.
        // Focus still wins with the accent ring.
        shieldButton.setTextColor(if (on) GREEN else 0xFFF28B82.toInt())
        shieldButton.background = StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_focused),
                rounded(CARD_FOCUS, ACCENT, radius = 999)
            )
            addState(
                intArrayOf(),
                rounded(
                    if (on) 0xFF14301F.toInt() else 0xFF331A1A.toInt(),
                    radius = 999
                )
            )
        }
        tabsButton.text = if (isTv) "Tabs (${tabs.size})" else "▦ ${tabs.size}"
        if (homeContainer.visibility == View.VISIBLE) updateHomeStatus()
    }

    private val hideHintChip = Runnable { hintChip.visibility = View.GONE }

    private fun showHintChip() {
        if (!browsing || !isTv) return
        hintChip.visibility = View.VISIBLE
        handler.removeCallbacks(hideHintChip)
        handler.postDelayed(hideHintChip, 3_500)
    }

    private fun showTopBar() {
        topBar.visibility = View.VISIBLE
        updateShieldButton()
        handler.removeCallbacks(hideTopBar)
        // TV top bar auto-hides (page gets the screen); phone chrome
        // is always visible, like every phone browser.
        if (isTv) handler.postDelayed(hideTopBar, 4_000)
    }

    private fun toggleShieldForCurrentSite() {
        val site = currentSite()
        if (site.isEmpty()) return
        val nowOff = !store.shieldOffFor(site)
        store.setShieldOffFor(site, nowOff)
        Toast.makeText(
            this,
            if (nowOff) "Shield off for $site" else "Shield on for $site",
            Toast.LENGTH_SHORT
        ).show()
        updateShieldButton()
        webView.reload()
    }

    private fun showAddressDialog() {
        val input = EditText(this).apply {
            setText(webView.url ?: "")
            selectAll()
            setSingleLine(true)
            hint = "Search or type an address"
            imeOptions = EditorInfo.IME_ACTION_GO
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Address")
            .setView(input)
            .setPositiveButton("Go") { _, _ ->
                openUrl(Urls.normalize(input.text.toString(), store.searchEngine))
            }
            .setNegativeButton("Cancel", null)
            .create()
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO) {
                openUrl(Urls.normalize(input.text.toString(), store.searchEngine))
                dialog.dismiss()
                true
            } else false
        }
        dialog.show()
    }

    private fun createWebView(): WebView = WebView(this).apply {
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ).apply {
            if (!isTv) {
                // Leave room for the always-visible phone chrome.
                topMargin = dp(58)
                bottomMargin = dp(62)
            }
        }
        isFocusable = true
        isFocusableInTouchMode = true
    }

    private fun setupWebView(webView: WebView) {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.loadsImagesAutomatically = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.setSupportZoom(true)
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.textZoom = store.textZoom
        settings.userAgentString = if (desktopUaDefault()) DESKTOP_UA else MOBILE_UA
        // Intercept popups so we can deny the ones the user didn't ask for.
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = false
        try {
            settings.safeBrowsingEnabled = true
        } catch (e: Exception) {
            // Older WebViews may not support it; browsing still works.
        }
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        try {
            cookies.setAcceptThirdPartyCookies(webView, true)
        } catch (e: Throwable) {
            // Some TV WebViews throw here; first-party cookies still work.
        }

        webView.addJavascriptInterface(CosmeticBridge(), "__tela")
        webView.webViewClient = TelaWebViewClient()
        webView.webChromeClient = TelaChromeClient()
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        }
    }

    /** Destroy the dead WebView and swap in a fresh one, same place/settings. */
    private fun recreateWebView() {
        val old = webView
        val index = browserContainer.indexOfChild(old)
        browserContainer.removeView(old)
        try {
            old.stopLoading()
            old.destroy()
        } catch (e: Throwable) {
            // Already dead; nothing to clean up politely.
        }
        webView = createWebView()
        setupWebView(webView)
        browserContainer.addView(webView, if (index >= 0) index else 0)
        streamCandidate = null
        streamChip.visibility = View.GONE
        progressBar.visibility = View.GONE
        val url = currentPageUrl
        if (browsing && url.isNotBlank() && url != "about:blank") {
            applyUserAgentFor(url)
            webView.loadUrl(url)
        }
        if (browsing) webView.requestFocus()
    }

    private inner class CosmeticBridge {
        /** A <video> on the page started playing (JS-bridge thread). */
        @JavascriptInterface
        fun onVideoPlaying() {
            runOnUiThread {
                lastVideoPlayingAt = SystemClock.uptimeMillis()
                scheduleAutoPlayerCheck()
            }
        }

        /** Injected JS denied a window.open / popunder (JS-bridge thread). */
        @JavascriptInterface
        fun onPopupBlocked(url: String) {
            popupsBlockedOnPage.incrementAndGet()
            blockedOnPage.incrementAndGet()
            runOnUiThread { toastPopupBlocked(url) }
        }

        /** Page entered fullscreen video (JS-bridge thread). */
        @JavascriptInterface
        fun onVideoFullscreen() {
            runOnUiThread {
                fullscreenIntentAt = SystemClock.uptimeMillis()
                scheduleAutoPlayerCheck()
            }
        }

        /** Called from injected JS with the classes/ids present on the page. */
        @JavascriptInterface
        fun hiddenCss(classes: String, ids: String, exceptions: String): String =
            try {
                if (!shieldOnForCurrentSite()) ""
                else AdBlocker.hiddenCss(classes, ids, exceptions)
            } catch (e: Throwable) {
                "" // fail open: a cosmetic-filter bug must not kill browsing
            }
    }

    private inner class TelaWebViewClient : WebViewClient() {

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? {
            // Runs on a WebView background thread: use only the volatile
            // page cache, never view/webView, and fail open on any error —
            // an adblock bug must allow the request, not crash the app.
            return try {
                val url = request.url.toString()
                val source = currentPageUrl
                sniffStream(url, source)
                if (!shieldOnForCurrentSite()) return null
                val type = Urls.requestType(
                    url, request.isForMainFrame,
                    request.requestHeaders?.get("Accept")
                )
                // Never block the main document itself here; a site the
                // user opened should load even if a list dislikes its
                // domain. Page-initiated main-frame ad redirects are
                // stopped in shouldOverrideUrlLoading instead.
                if (type == "document") return null
                // Fallback host blocklist first: it is active from the
                // first millisecond and if the native engine ever
                // fails, so baseline blocking is never zero.
                if (FallbackBlocklist.isBlockedUrl(url, source) ||
                    AdBlocker.shouldBlock(url, source, type)
                ) {
                    blockedOnPage.incrementAndGet()
                    WebResourceResponse(
                        "text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))
                    )
                } else {
                    null
                }
            } catch (e: Throwable) {
                null
            }
        }

        /**
         * The WebView renderer died (common on low-RAM TVs under memory
         * pressure). Without this the whole app dies to the homescreen;
         * instead recreate the WebView and reload the current page.
         */
        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail
        ): Boolean {
            if (view !== webView) return true
            recreateWebView()
            Toast.makeText(
                this@MainActivity,
                "Page renderer restarted — reloading",
                Toast.LENGTH_SHORT
            ).show()
            return true
        }

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest
        ): Boolean {
            val url = request.url.toString()
            if (url.startsWith("http://") || url.startsWith("https://") ||
                url.startsWith("about:")
            ) {
                // Popunder main-frame redirect: page-initiated navigation
                // (typed/bookmark loads bypass this callback) to a known
                // ad host. The remote press that triggered it was aimed
                // at the play button, not at this.
                if (request.isForMainFrame && shieldOnForCurrentSite() &&
                    NavigationAdPolicy.shouldBlockNavigation(
                        shieldOn = true,
                        targetUrl = url,
                        currentPageUrl = currentPageUrl,
                        fallbackHit = FallbackBlocklist.isBlockedUrl(
                            url, currentPageUrl
                        ),
                        engineHit = AdBlocker.shouldBlock(
                            url, currentPageUrl, "document"
                        ) || AdBlocker.shouldBlock(url, currentPageUrl, "popup")
                    )
                ) {
                    popupsBlockedOnPage.incrementAndGet()
                    blockedOnPage.incrementAndGet()
                    toastPopupBlocked(url)
                    return true
                }
                if (request.isForMainFrame && youtubeTvEnabled()) {
                    Urls.youTubeTvRedirect(url)?.let { target ->
                        applyUserAgentFor(target)
                        view.loadUrl(target)
                        return true
                    }
                }
                applyUserAgentFor(url)
                return false
            }
            // tel:, intent:, market: etc. go to the system if anything handles them.
            return try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                true
            } catch (e: Exception) {
                true
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            currentPageUrl = url
            blockedOnPage.set(0)
            popupsBlockedOnPage.set(0)
            AdBlocker.retryIfFailed(this@MainActivity, store)
            streamCandidate = null
            dismissedCandidates.clear()
            autoOpenedCandidates.clear()
            fullscreenIntentAt = 0L
            handler.removeCallbacks(autoPlayerCheck)
            streamChip.visibility = View.GONE
            applyNavigationModeForPage(url)
            errorDialogShownFor = null
            // Popup/overlay guard as early as WebView lets us inject,
            // before most page scripts run; re-injected on finish.
            injectAdGuard(url)
            addressView.text = url
            tabs[currentTab].url = url
            progressBar.visibility = View.VISIBLE
            showTopBar()
        }

        override fun onPageFinished(view: WebView, url: String) {
            currentPageUrl = url
            progressBar.visibility = View.GONE
            addressView.text = url
            tabs[currentTab].url = url
            view.title?.let { if (it.isNotBlank()) tabs[currentTab].title = it }
            if (!currentTabIncognito) {
                store.recordHistory(tabs[currentTab].title, url)
            }
            updateShieldButton()
            injectPageHelpers()
            injectAdGuard(url)
            injectCosmeticFilters(url)
            // Late-injected ads (SPA players, delayed banners): one
            // delayed cosmetic + guard pass, still on this page only.
            handler.postDelayed({
                if (browsing && currentPageUrl == url) {
                    injectAdGuard(url)
                    injectCosmeticFilters(url)
                }
            }, 3_000)
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError
        ) {
            if (!request.isForMainFrame) return
            val failing = request.url.toString()
            if (errorDialogShownFor == failing) return
            errorDialogShownFor = failing
            progressBar.visibility = View.GONE
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Page didn't load")
                .setMessage(
                    "${Urls.hostOf(failing)}\n${error.description}\n\n" +
                        "Check the TV's connection, or try again."
                )
                .setPositiveButton("Retry") { _, _ -> view.reload() }
                .setNegativeButton("Home") { _, _ -> showHome() }
                .show()
        }

        override fun onReceivedSslError(
            view: WebView,
            handler: SslErrorHandler,
            error: SslError
        ) {
            handler.cancel()
            Toast.makeText(
                this@MainActivity,
                "Blocked: this site's security certificate isn't valid.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private inner class TelaChromeClient : WebChromeClient() {

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            progressBar.progress = newProgress
            progressBar.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (!title.isNullOrBlank()) {
                currentPageTitle = title
                tabs[currentTab].title = title
            }
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            fullscreenIntentAt = SystemClock.uptimeMillis()
            // Fullscreen request + sniffed stream + auto on: native
            // player instead of the laggy web fullscreen player.
            val candidate = streamCandidate
            if (store.autoPlayer && candidate != null && !player.isActive &&
                candidate.url !in dismissedCandidates
            ) {
                callback.onCustomViewHidden()
                scheduleAutoPlayerCheck(immediate = true)
                return
            }
            if (fullscreenView != null) {
                callback.onCustomViewHidden()
                return
            }
            fullscreenView = view
            fullscreenCallback = callback
            fullscreenContainer.addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            fullscreenContainer.visibility = View.VISIBLE
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        override fun onHideCustomView() {
            exitFullscreenVideo()
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            // Widevine protected media is what lets DRM web players work;
            // camera/microphone are never granted from a TV browser.
            val protectedMedia = request.resources.filter {
                it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
            }.toTypedArray()
            if (protectedMedia.isNotEmpty()) {
                request.grant(protectedMedia)
            } else {
                request.deny()
            }
        }

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: android.os.Message
        ): Boolean {
            if (!isUserGesture) {
                // No-gesture window: popunder, denied outright.
                popupsBlockedOnPage.incrementAndGet()
                blockedOnPage.incrementAndGet()
                return false
            }
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val temp = WebView(this@MainActivity)
            temp.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    tempView: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    val target = request.url.toString()
                    // A user-gesture popup is still usually a popunder
                    // on streaming sites: the click was aimed at the
                    // play button. Only same-site windows may open;
                    // cross-site link clicks are converted to same-tab
                    // navigation by the injected guard, so a link the
                    // user actually tapped is never lost.
                    if (NavigationAdPolicy.shouldAllowPopup(
                            shieldOnForCurrentSite(), target, currentPageUrl
                        )
                    ) {
                        openInNewTab(target)
                    } else {
                        popupsBlockedOnPage.incrementAndGet()
                        blockedOnPage.incrementAndGet()
                        toastPopupBlocked(target)
                    }
                    temp.destroy()
                    return true
                }
            }
            transport.webView = temp
            resultMsg.sendToTarget()
            return true
        }
    }

    private fun exitFullscreenVideo() {
        val view = fullscreenView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        fullscreenView = null
        fullscreenCallback?.onCustomViewHidden()
        fullscreenCallback = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        webView.requestFocus()
    }

    private fun startDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        try {
            val request = DownloadManager.Request(Uri.parse(url))
            val cookie = CookieManager.getInstance().getCookie(url)
            if (!cookie.isNullOrBlank()) request.addRequestHeader("Cookie", cookie)
            if (!userAgent.isNullOrBlank()) request.addRequestHeader("User-Agent", userAgent)
            request.setMimeType(mimeType)
            request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
            )
            request.setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
            )
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            store.addDownloadId(manager.enqueue(request))
            Toast.makeText(this, "Downloading…", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Download failed", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Light page helpers, injected on every page finish (shield or not):
     * visible focus outline + no tap flash for remote navigation, sane
     * overscroll, and a <video> play/fullscreen observer that feeds the
     * auto native player its intent signal. Same-origin iframes are
     * hooked best-effort; cross-origin players cannot be observed this
     * way (their manifest sniff + a recent click still counts).
     */
    private fun injectPageHelpers() {
        val script = """
            (function(){
              try{
                if(window.__telaHelpers) return; window.__telaHelpers=1;
                var st=document.createElement('style');
                st.textContent='*{-webkit-tap-highlight-color:transparent !important;}'+
                  ':focus{outline:3px solid #8B7CFF !important;outline-offset:2px !important;}'+
                  'html,body{overscroll-behavior:auto;}';
                (document.head||document.documentElement).appendChild(st);
                function hookVideo(v){
                  try{
                    if(!v || v.__telaHooked) return; v.__telaHooked=1;
                    v.addEventListener('play',function(){
                      try{ window.__tela.onVideoPlaying(); }catch(e){}
                    });
                  }catch(e){}
                }
                function hookDoc(doc){
                  try{
                    var vs=doc.querySelectorAll('video');
                    for(var i=0;i<vs.length;i++) hookVideo(vs[i]);
                    var fs=doc.querySelectorAll('iframe');
                    for(var j=0;j<fs.length;j++){
                      try{ if(fs[j].contentDocument) hookDoc(fs[j].contentDocument); }catch(e){}
                    }
                  }catch(e){}
                }
                hookDoc(document);
                try{
                  new MutationObserver(function(){ hookDoc(document); })
                    .observe(document.documentElement,{childList:true,subtree:true});
                }catch(e){}
                document.addEventListener('fullscreenchange',function(){
                  try{
                    if(document.fullscreenElement) window.__tela.onVideoFullscreen();
                  }catch(e){}
                });
              }catch(e){}
            })();
        """.trimIndent()
        try {
            webView.evaluateJavascript(script, null)
        } catch (e: Throwable) {
            // Helpers are best-effort; never break page load for them.
        }
    }

    /** Throttled "popup blocked" feedback; silent blocking looks broken. */
    private fun toastPopupBlocked(url: String) {
        val now = SystemClock.uptimeMillis()
        if (now - lastPopupToastAt < 4_000) return
        lastPopupToastAt = now
        val host = Urls.hostOf(url)
        Toast.makeText(
            this,
            if (host.isBlank()) "Popup blocked by shield"
            else "Popup blocked: $host",
            Toast.LENGTH_SHORT
        ).show()
    }

    /**
     * Injected ad guard, run at page start and finish:
     *  - window.open denied (dummy window returned so scripts don't
     *    crash); same-site opens navigate the current tab instead.
     *  - target=_blank link clicks the user actually made become
     *    same-tab navigation (unless the target is an ad host).
     *  - transparent full-viewport click-catcher overlays and ad
     *    iframes are neutralised on a short interval, so the cursor
     *    click reaches the real play button.
     *  - YouTube: skip-button auto-click, mute + fast-forward
     *    unskippable instream ads, hide ad overlays. Best-effort
     *    mitigation — instream ads are first-party and no list can
     *    block them at the network layer.
     * Everything is guarded; a guard bug must never break the page.
     */
    private fun injectAdGuard(url: String) {
        if (!shieldOnForCurrentSite()) return
        val host = Urls.hostOf(url)
        val isYouTube = host.endsWith("youtube.com") ||
            host.endsWith("youtube-nocookie.com")
        val script = """
            (function(){
              try{
                if(window.__telaGuard) return; window.__telaGuard=1;
                var dummy={closed:false,focus:function(){},close:function(){},
                  blur:function(){},postMessage:function(){},
                  location:{href:'',replace:function(){},assign:function(){}},
                  document:{write:function(){},close:function(){}}};
                var realOpen=window.open;
                window.open=function(u){
                  try{
                    var target=u?new URL(u,location.href):null;
                    if(target && target.hostname===location.hostname){
                      location.href=target.href; return dummy;
                    }
                    try{ window.__tela.onPopupBlocked(target?target.href:''); }catch(e){}
                  }catch(e){}
                  return dummy;
                };
                document.addEventListener('click',function(ev){
                  try{
                    if(!ev.isTrusted) return;
                    var a=ev.target && ev.target.closest ?
                      ev.target.closest('a[target="_blank"],a[target="_new"]') : null;
                    if(!a || !a.href) return;
                    ev.preventDefault(); ev.stopPropagation();
                    var target=new URL(a.href,location.href);
                    var r=a.getBoundingClientRect();
                    if(r.width>window.innerWidth*0.85 &&
                       r.height>window.innerHeight*0.85){
                      // Full-viewport anchor = click-catcher, not a link
                      // the user meant to tap. Kill it, stay on page.
                      a.style.pointerEvents='none';
                      try{ window.__tela.onPopupBlocked(target.href); }catch(e){}
                      return;
                    }
                    // A link the user actually tapped: same-tab. If the
                    // target is an ad host, native navigation policy
                    // blocks it there.
                    location.href=target.href;
                  }catch(e){}
                },true);
                function neutraliseOverlays(){
                  try{
                    var vw=window.innerWidth, vh=window.innerHeight;
                    if(!vw||!vh) return;
                    var els=document.querySelectorAll('div,iframe,ins,a,section');
                    for(var i=0;i<els.length && i<3000;i++){
                      var el=els[i];
                      try{
                        var r=el.getBoundingClientRect();
                        if(r.width<vw*0.85 || r.height<vh*0.85) continue;
                        var cs=getComputedStyle(el);
                        if(cs.position!=='fixed' && cs.position!=='absolute') continue;
                        var z=parseInt(cs.zIndex,10);
                        if(isNaN(z) || z<100) continue;
                        var bg=cs.backgroundColor||'';
                        var transparent=bg==='transparent' ||
                          bg==='rgba(0, 0, 0, 0)' || parseFloat(cs.opacity)<0.05;
                        var text=(el.innerText||'').trim();
                        var hasVideo=el.querySelector && el.querySelector('video');
                        if(hasVideo) continue;
                        if(el.tagName==='IFRAME'){
                          var src=el.src||'';
                          if(transparent || text.length===0){
                            el.style.pointerEvents='none';
                            el.style.display='none';
                          }
                          continue;
                        }
                        if(transparent && text.length<40){
                          el.style.pointerEvents='none';
                        }
                      }catch(e){}
                    }
                  }catch(e){}
                }
                neutraliseOverlays();
                setInterval(neutraliseOverlays,700);
                try{
                  new MutationObserver(function(){ neutraliseOverlays(); })
                    .observe(document.documentElement,{childList:true,subtree:true});
                }catch(e){}
              }catch(e){}
            })();
        """.trimIndent()
        val youTubeScript = if (!isYouTube) "" else """
            (function(){
              try{
                if(window.__telaYt) return; window.__telaYt=1;
                var mutedByUs=false, rateByUs=false;
                var css='.ytp-ad-overlay-container,.ytp-ad-text-overlay,'+
                  '#masthead-ad,ytd-ad-slot-renderer,ytd-promoted-sparkles-web-renderer,'+
                  'ytd-display-ad-renderer,#player-ads,.ytp-ad-image-overlay,'+
                  'tp-yt-paper-dialog.ytd-popup-container{display:none !important;}';
                var st=document.createElement('style'); st.textContent=css;
                (document.head||document.documentElement).appendChild(st);
                function tick(){
                  try{
                    var skip=document.querySelector(
                      '.ytp-skip-ad-button,.ytp-ad-skip-button,'+
                      '.ytp-ad-skip-button-modern,button.ytp-ad-skip-button-slot,'+
                      '[class*="skip-ad"],[id*="skip-button"]');
                    if(skip){ skip.click(); return; }
                    var player=document.querySelector(
                      '#movie_player,.html5-video-player,ytlr-player,div[class*="player"]');
                    var adShowing=!!document.querySelector(
                      '.ad-showing,.ytp-ad-player-overlay,.ytp-ad-module,'+
                      '[class*="ad-showing"],[class*="AdOverlay"]');
                    var v=document.querySelector('video');
                    if(adShowing && v){
                      if(!v.muted){ v.muted=true; mutedByUs=true; }
                      if(v.playbackRate<8){ v.playbackRate=16; rateByUs=true; }
                      if(isFinite(v.duration) && v.duration>0 &&
                         v.currentTime<v.duration-0.5){
                        try{ v.currentTime=v.duration-0.1; }catch(e){}
                      }
                    }else if(v){
                      if(mutedByUs){ v.muted=false; mutedByUs=false; }
                      if(rateByUs){ v.playbackRate=1; rateByUs=false; }
                    }
                  }catch(e){}
                }
                tick(); setInterval(tick,500);
              }catch(e){}
            })();
        """.trimIndent()
        try {
            webView.evaluateJavascript(script + youTubeScript, null)
        } catch (e: Throwable) {
            // Best-effort; never break page load for the guard.
        }
    }

    // ---- Cosmetic filtering ------------------------------------------------------

    private fun injectCosmeticFilters(url: String) {
        if (!shieldOnForCurrentSite()) return
        val cosmetic = AdBlocker.cosmeticFor(url) ?: return
        val css = if (cosmetic.hideSelectors.isEmpty()) {
            ""
        } else {
            cosmetic.hideSelectors.joinToString(",") + "{display:none !important;}"
        }
        val exceptions = cosmetic.exceptions
            .replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n")
        val genericScan = if (cosmetic.genericHide) "" else """
            (function(){
              function scan(){
                try{
                  var classes={}, ids={}, els=document.querySelectorAll('*');
                  for(var i=0;i<els.length && i<4000;i++){
                    var el=els[i];
                    if(el.id) ids[el.id]=1;
                    if(el.classList) for(var j=0;j<el.classList.length;j++) classes[el.classList[j]]=1;
                  }
                  var css=window.__tela.hiddenCss(
                    Object.keys(classes).join('\n'),
                    Object.keys(ids).join('\n'),
                    '$exceptions');
                  if(css){
                    var s=document.createElement('style');
                    s.textContent=css;
                    (document.head||document.documentElement).appendChild(s);
                  }
                }catch(e){}
              }
              scan(); setTimeout(scan,1500); setTimeout(scan,4000);
            })();
        """.trimIndent()
        val script = """
            (function(){
              try{
                var css=${jsString(css)};
                if(css){
                  var s=document.createElement('style');
                  s.textContent=css;
                  (document.head||document.documentElement).appendChild(s);
                }
              }catch(e){}
            })();
            ${cosmetic.injectedScript}
            $genericScan
        """.trimIndent()
        webView.evaluateJavascript(script, null)
    }

    private fun jsString(value: String): String =
        "'" + value.replace("\\", "\\\\").replace("'", "\\'")
            .replace("\n", "\\n").replace("\r", "") + "'"

    // ---- Stream sniffing + native player ------------------------------------------

    private fun sniffStream(url: String, pageUrl: String) {
        val kind = Urls.streamKind(url) ?: return
        val existing = streamCandidate
        // Prefer manifests over direct files; keep the first manifest seen.
        if (existing != null) {
            val existingIsManifest = existing.kind != Urls.StreamKind.FILE
            val newIsManifest = kind != Urls.StreamKind.FILE
            if (existingIsManifest || !newIsManifest) return
            if (existing.url == url) return
        }
        streamCandidate = StreamCandidate(
            url = url,
            kind = kind,
            pageUrl = pageUrl,
            title = currentPageTitle
        )
        runOnUiThread {
            if (browsing && !player.isActive) {
                streamChip.text = "▶  Play in player · ${kind.name}"
                streamChip.visibility = View.VISIBLE
                if (!store.autoPlayer) {
                    Toast.makeText(
                        this,
                        "Stream found — Menu → Play in player",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                scheduleAutoPlayerCheck()
            }
        }
    }

    /**
     * Debounced auto-open check: ~1.2 s lets a better manifest candidate
     * (master playlist over a variant, manifest over a direct file) win
     * before we commit to the native player.
     */
    private fun scheduleAutoPlayerCheck(immediate: Boolean = false) {
        if (!store.autoPlayer) return
        handler.removeCallbacks(autoPlayerCheck)
        handler.postDelayed(autoPlayerCheck, if (immediate) 150L else 1_200L)
    }

    private fun maybeAutoOpenPlayer() {
        val candidate = streamCandidate ?: return
        val now = SystemClock.uptimeMillis()
        fun age(at: Long): Long? = if (at == 0L) null else now - at
        val open = AutoPlayerPolicy.shouldAutoOpen(
            AutoPlayerPolicy.Inputs(
                enabled = store.autoPlayer,
                browsing = browsing,
                panelOpen = panelVisible,
                playerActive = player.isActive,
                candidateKind = candidate.kind,
                dismissed = candidate.url in dismissedCandidates,
                alreadyAutoOpened = candidate.url in autoOpenedCandidates,
                clickAgeMs = age(lastClickIntentAt),
                videoPlayingAgeMs = age(lastVideoPlayingAt),
                fullscreenRequested = fullscreenView != null ||
                    (fullscreenIntentAt != 0L && now - fullscreenIntentAt < 20_000L)
            )
        )
        if (!open) return
        autoOpenedCandidates.add(candidate.url)
        playStreamInPlayer()
    }

    private fun playStreamInPlayer() {
        val candidate = streamCandidate ?: run {
            Toast.makeText(this, "No stream detected on this page yet", Toast.LENGTH_SHORT).show()
            return
        }
        streamChip.visibility = View.GONE
        lastPlayedCandidateUrl = candidate.url
        if (fullscreenView != null) exitFullscreenVideo()
        // Pause the web player first so two players never fight, then
        // freeze the page so nothing competes for CPU/network.
        try {
            webView.evaluateJavascript(
                "(function(){var vs=document.querySelectorAll('video');" +
                    "for(var i=0;i<vs.length;i++){try{vs[i].pause();}catch(e){}}})()",
                null
            )
        } catch (e: Throwable) {
            // Pausing is best-effort; freezing below still applies.
        }
        webView.onPause()
        webView.pauseTimers()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val cookie = CookieManager.getInstance().getCookie(candidate.url)
            ?: CookieManager.getInstance().getCookie(candidate.pageUrl)
        player.play(candidate, webView.settings.userAgentString ?: DESKTOP_UA, cookie)
    }

    // ---- Side panel (menu / settings / tabs) -----------------------------------

    private data class PanelItem(
        val label: String,
        val value: String? = null,
        val longAction: (() -> Unit)? = null,
        val action: () -> Unit
    )

    private fun showPanel(title: String, subtitle: String, items: List<PanelItem>) {
        stopCursorLoop()
        panelTitle.text = title
        panelSubtitle.text = subtitle
        panelRows.removeAllViews()
        var firstRow: View? = null
        for (item in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                background = StateListDrawable().apply {
                    addState(
                        intArrayOf(android.R.attr.state_focused),
                        rounded(0xFF232E52.toInt(), ACCENT, radius = 14)
                    )
                    addState(
                        intArrayOf(),
                        rounded(0xFF141B2E.toInt(), radius = 14)
                    )
                }
                if (isTv) setPadding(dp(18), dp(12), dp(14), dp(12))
                else {
                    setPadding(dp(16), dp(14), dp(12), dp(14))
                    minimumHeight = dp(52)
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(4), 0, dp(4)) }
                focusScale(this, 1.02f)
                setOnClickListener {
                    hidePanel(restoreFocus = false)
                    item.action()
                }
                item.longAction?.let { long ->
                    setOnLongClickListener {
                        hidePanel(restoreFocus = false)
                        long()
                        true
                    }
                }
            }
            val label = TextView(this).apply {
                text = item.label
                setTextColor(0xFFF2F4F8.toInt())
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(label)
            if (item.value != null) {
                val (fill, color) = when (item.value) {
                    "On" -> 0xFF14301F.toInt() to GREEN
                    "Off" -> 0xFF331A1A.toInt() to 0xFFF28B82.toInt()
                    else -> 0xFF1B2340.toInt() to 0xFFCBD5E1.toInt()
                }
                row.addView(pill(item.value, fill, color))
            }
            panelRows.addView(row)
            if (firstRow == null) firstRow = row
        }
        panelContainer.visibility = View.VISIBLE
        if (isTv) {
            panelCard.translationX = dp(70).toFloat()
        } else {
            panelCard.translationY = dp(90).toFloat()
        }
        panelCard.alpha = 0f
        UiFonts.apply(panelRows)
        panelCard.animate().translationX(0f).translationY(0f).alpha(1f)
            .setDuration(200).start()
        if (isTv) firstRow?.requestFocus()
    }

    private fun hidePanel(restoreFocus: Boolean = true) {
        if (panelContainer.visibility != View.VISIBLE) return
        panelContainer.visibility = View.GONE
        if (restoreFocus && isTv) {
            if (browsing) webView.requestFocus() else searchBox.requestFocus()
        }
    }

    private val panelVisible: Boolean
        get() = panelContainer.visibility == View.VISIBLE

    // ---- Tabs (one live WebView; the rest hibernate as URL + title) ----------------

    private fun openInNewTab(url: String) {
        tabs[currentTab].url = webView.url ?: tabs[currentTab].url
        tabs.add(Tab(url, Urls.hostOf(url)))
        currentTab = tabs.lastIndex
        openUrl(url)
    }

    private fun switchToTab(index: Int) {
        if (index == currentTab) {
            if (!browsing) openUrl(tabs[index].url)
            return
        }
        tabs[currentTab].url = webView.url ?: tabs[currentTab].url
        currentTab = index
        val target = tabs[index].url
        if (target == "about:blank") showHome() else openUrl(target)
    }

    private fun showTabsDialog() {
        val items = mutableListOf<PanelItem>()
        tabs.forEachIndexed { index, tab ->
            val label = (if (tab.incognito) "🕶 " else "") +
                tab.title.ifBlank { Urls.hostOf(tab.url) }
            items.add(
                PanelItem(
                    label = label,
                    value = if (index == currentTab) "Current"
                        else Urls.hostOf(tab.url),
                    longAction = { closeTabAt(index) }
                ) { switchToTab(index) }
            )
        }
        items.add(PanelItem("+ New tab") {
            tabs.add(Tab("about:blank", "Home"))
            currentTab = tabs.lastIndex
            showHome()
        })
        items.add(PanelItem("+ New private tab") {
            tabs.add(Tab("about:blank", "Private", incognito = true))
            currentTab = tabs.lastIndex
            showHome()
            Toast.makeText(
                this,
                "Private tab: no history, no cache. Cookies are still " +
                    "shared (WebView limit).",
                Toast.LENGTH_LONG
            ).show()
        })
        items.add(PanelItem("Close current tab") { closeCurrentTab() })
        showPanel(
            "Tabs",
            "${tabs.size} open · only the current one uses memory" +
                if (isTv) "" else " · long-press a tab to close it",
            items
        )
    }

    private fun closeTabAt(index: Int) {
        if (index !in tabs.indices) return
        if (tabs.size == 1) {
            tabs[0] = Tab("about:blank", "Home")
            currentTab = 0
            showHome()
            return
        }
        val wasCurrent = index == currentTab
        tabs.removeAt(index)
        if (currentTab > index) currentTab--
        currentTab = currentTab.coerceAtMost(tabs.lastIndex)
        if (wasCurrent) {
            val target = tabs[currentTab].url
            if (target == "about:blank") showHome() else openUrl(target)
        } else {
            showTabsDialog()
        }
    }

    private fun closeCurrentTab() {
        if (tabs.size == 1) {
            showHome()
            return
        }
        tabs.removeAt(currentTab)
        currentTab = currentTab.coerceAtMost(tabs.lastIndex)
        val target = tabs[currentTab].url
        if (target == "about:blank") showHome() else openUrl(target)
    }

    // ---- Menu + settings -------------------------------------------------------------

    private fun showBrowserMenu() {
        AdBlocker.retryIfFailed(this, store)
        if (!browsing) {
            showSettings()
            return
        }
        val site = currentSite()
        val items = mutableListOf<PanelItem>()
        streamCandidate?.let {
            items.add(PanelItem("▶ Play in player", it.kind.name) { playStreamInPlayer() })
        }
        items.add(
            PanelItem(
                "Shield for $site",
                if (shieldOnForCurrentSite()) "On" else "Off"
            ) { toggleShieldForCurrentSite() }
        )
        val desktop = desktopUaDefault() != store.mobileUaFor(site)
        items.add(PanelItem("Desktop site", if (desktop) "On" else "Off") {
            store.setMobileUaFor(site, desktop)
            applyUserAgentFor(webView.url ?: "")
            webView.reload()
        })
        items.add(PanelItem("Bookmark this page") {
            val url = webView.url ?: ""
            if (url.isNotBlank()) {
                store.addBookmark(webView.title ?: Urls.hostOf(url), url)
                Toast.makeText(this, "Bookmarked", Toast.LENGTH_SHORT).show()
            }
        })
        if (!isTv) {
            items.add(PanelItem("+ New tab") {
                tabs.add(Tab("about:blank", "Home"))
                currentTab = tabs.lastIndex
                showHome()
            })
            items.add(PanelItem("+ New private tab") {
                tabs.add(Tab("about:blank", "Private", incognito = true))
                currentTab = tabs.lastIndex
                showHome()
            })
            items.add(PanelItem("Bookmarks") { showBookmarksPanel() })
            items.add(PanelItem("History") { showHistoryPanel() })
            items.add(PanelItem("Downloads") { showDownloadsPanel() })
            items.add(PanelItem("Find in page") { showFindInPage() })
            items.add(PanelItem("Share…") { shareCurrentPage() })
        }
        items.add(PanelItem("Tabs", "${tabs.size}") { showTabsDialog() })
        if (isTv) {
            items.add(PanelItem("Cursor mode", if (cursorMode) "On" else "Off") {
                setCursorMode(!cursorMode)
            })
        }
        items.add(
            PanelItem("VPN (WireGuard)", if (vpn.isUp) "On" else "Off") {
                showVpnPanel()
            }
        )
        items.add(
            PanelItem(
                "Auto-play in Tela player",
                if (store.autoPlayer) "On" else "Off"
            ) {
                store.autoPlayer = !store.autoPlayer
                if (store.autoPlayer) scheduleAutoPlayerCheck()
            }
        )
        items.add(PanelItem("Reload") { webView.reload() })
        items.add(PanelItem("Home") { showHome() })
        items.add(PanelItem("Settings") { showSettings() })

        showPanel(
            webView.title ?: site,
            "$site · ${blockedOnPage.get()} blocked · " +
                "${popupsBlockedOnPage.get()} popups blocked · " +
                AdBlocker.stateLabel(),
            items
        )
    }

    private fun showHomeMenu() {
        val items = mutableListOf<PanelItem>()
        items.add(PanelItem("+ New tab") {
            tabs.add(Tab("about:blank", "Home"))
            currentTab = tabs.lastIndex
            showHome()
        })
        items.add(PanelItem("+ New private tab") {
            tabs.add(Tab("about:blank", "Private", incognito = true))
            currentTab = tabs.lastIndex
            showHome()
        })
        items.add(PanelItem("Tabs", "${tabs.size}") { showTabsDialog() })
        items.add(PanelItem("Bookmarks") { showBookmarksPanel() })
        items.add(PanelItem("History") { showHistoryPanel() })
        items.add(PanelItem("Downloads") { showDownloadsPanel() })
        items.add(
            PanelItem("VPN (WireGuard)", if (vpn.isUp) "On" else "Off") {
                showVpnPanel()
            }
        )
        items.add(PanelItem("Settings") { showSettings() })
        showPanel("Tela", AdBlocker.stateLabel(), items)
    }

    private fun showSettings() {
        val updated = if (store.lastFilterUpdate == 0L) {
            "bundled lists"
        } else {
            SimpleDateFormat("d MMM yyyy", Locale.getDefault())
                .format(Date(store.lastFilterUpdate))
        }
        val qualityLabel = if (store.qualityCap == 0) "No cap" else "${store.qualityCap}p"
        val items = listOf(
            PanelItem(
                "Ad blocking (shield)",
                if (store.shieldEnabled) "On" else "Off"
            ) {
                store.shieldEnabled = !store.shieldEnabled
                updateShieldButton()
                if (browsing) webView.reload()
                showSettings()
            },
            PanelItem("Search engine", store.searchEngine.label) {
                val values = SearchEngine.values()
                store.searchEngine = values[(store.searchEngine.ordinal + 1) % values.size]
                searchBox.hint = "Search ${store.searchEngine.label} or type an address"
                showSettings()
            },
            PanelItem(
                "Desktop sites by default",
                if (desktopUaDefault()) "On" else "Off"
            ) {
                store.desktopUaDefault = !desktopUaDefault()
                showSettings()
            },
            PanelItem(
                "Auto-play in Tela player",
                if (store.autoPlayer) "On" else "Off"
            ) {
                store.autoPlayer = !store.autoPlayer
                showSettings()
            },
            PanelItem(
                "Cursor navigation by default",
                if (cursorDefault()) "On" else "Off"
            ) {
                store.cursorByDefault = !cursorDefault()
                if (browsing) applyNavigationModeForPage(currentPageUrl)
                showSettings()
            },
            PanelItem(
                "YouTube TV interface",
                if (youtubeTvEnabled()) "On" else "Off"
            ) {
                store.youtubeTv = !youtubeTvEnabled()
                showSettings()
            },
            PanelItem("Text size", "${store.textZoom}%") {
                store.textZoom = when (store.textZoom) {
                    85 -> 100
                    100 -> 115
                    115 -> 130
                    else -> 85
                }
                webView.settings.textZoom = store.textZoom
                showSettings()
            },
            PanelItem(
                "VPN (WireGuard)",
                if (vpn.isUp) "On" else "Off"
            ) { showVpnPanel() },
            PanelItem("Private DNS / DoH") { showDnsPanel() },
            PanelItem("Video quality cap", qualityLabel) {
                store.qualityCap = when (store.qualityCap) {
                    1080 -> 720
                    720 -> 480
                    480 -> 0
                    else -> 1080
                }
                showSettings()
            },
            PanelItem(
                "Player diagnostics overlay",
                if (store.diagnostics) "On" else "Off"
            ) {
                store.diagnostics = !store.diagnostics
                showSettings()
            },
            PanelItem("Filter lists", "Update") {
                Toast.makeText(this, "Updating filter lists…", Toast.LENGTH_SHORT).show()
                AdBlocker.updateNow(this, store) { ok ->
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (ok) "Filter lists updated" else "Update failed — keeping current lists",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            },
            PanelItem("Clear browsing data") { confirmClearData() },
            PanelItem("About Tela", "0.2.0") { showAbout() }
        )
        showPanel(
            "Settings",
            "${AdBlocker.stateLabel()} · lists: $updated",
            items
        )
    }

    private fun confirmClearData() {
        AlertDialog.Builder(this)
            .setTitle("Clear browsing data?")
            .setMessage(
                "Cookies, cache, history, per-site choices and resume positions " +
                    "will be removed. Bookmarks stay."
            )
            .setPositiveButton("Clear") { _, _ ->
                CookieManager.getInstance().removeAllCookies(null)
                webView.clearCache(true)
                webView.clearHistory()
                webView.clearFormData()
                store.clearBrowsingChoices()
                try {
                    cacheDir.resolve("video-cache").deleteRecursively()
                } catch (e: Exception) {
                    // Best effort; the cache evictor will handle leftovers.
                }
                Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle("Tela 0.2.0")
            .setMessage(
                "A minimal browser for Android TV and phone. No accounts, " +
                    "no telemetry, no ads.\n\n" +
                    "Ad blocking: Brave's adblock-rust engine (MPL-2.0) with EasyList, " +
                    "EasyPrivacy, uBlock filters, Peter Lowe's list and the cookie-banner " +
                    "list. Engine: ${AdBlocker.engineVersion} — " +
                    "${AdBlocker.stateLabel()}.\n" +
                    "Self-test: ${AdBlocker.selfTest}.\n" +
                    "Fallback blocklist: ${FallbackBlocklist.size} hosts " +
                    "(${FallbackBlocklist.derivedSize} derived from lists), " +
                    "active even while the engine warms up.\n\n" +
                    "Video: Media3 ExoPlayer (Apache-2.0) with hardware decoding.\n" +
                    "VPN: official WireGuard tunnel library (Apache-2.0); " +
                    "no bundled free-VPN SDK, no data selling — import " +
                    "your own .conf." +
                    (lastCrashSummary()?.let { "\n\nLast crash: $it" } ?: "")
            )
            .setPositiveButton("OK", null)
            .show()
    }


    // ---- Bookmarks / history / downloads / find / share ---------------------

    private fun showBookmarksPanel() {
        val items = store.bookmarks().map { bookmark ->
            PanelItem(
                label = bookmark.title,
                value = Urls.hostOf(bookmark.url).removePrefix("www."),
                longAction = {
                    store.removeBookmark(bookmark.url)
                    rebuildBookmarks()
                    showBookmarksPanel()
                }
            ) { openUrl(bookmark.url) }
        }.toMutableList()
        if (items.isEmpty()) {
            items.add(PanelItem("No bookmarks yet") { })
        }
        showPanel(
            "Bookmarks",
            if (isTv) "Select to open" else "Tap to open · long-press to remove",
            items
        )
    }

    private fun showHistoryPanel() {
        val history = store.history()
        val items = history.take(60).map { entry ->
            PanelItem(
                label = entry.title.ifBlank { Urls.hostOf(entry.url) },
                value = Urls.hostOf(entry.url).removePrefix("www.")
            ) { openUrl(entry.url) }
        }.toMutableList()
        if (items.isEmpty()) {
            items.add(PanelItem("No history yet") { })
        } else {
            items.add(PanelItem("Clear history") {
                store.clearHistory()
                Toast.makeText(this, "History cleared", Toast.LENGTH_SHORT).show()
            })
        }
        showPanel("History", "Local only · private tabs are never recorded", items)
    }

    private fun showDownloadsPanel() {
        val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
        val items = mutableListOf<PanelItem>()
        for (id in store.downloadIds()) {
            try {
                val cursor = manager.query(
                    DownloadManager.Query().setFilterById(id)
                )
                cursor.use {
                    if (it.moveToFirst()) {
                        val title = it.getString(
                            it.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
                        ) ?: "Download"
                        val status = it.getInt(
                            it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                        )
                        val label = when (status) {
                            DownloadManager.STATUS_SUCCESSFUL -> "Done"
                            DownloadManager.STATUS_RUNNING -> "Downloading"
                            DownloadManager.STATUS_PENDING -> "Pending"
                            DownloadManager.STATUS_PAUSED -> "Paused"
                            else -> "Failed"
                        }
                        items.add(PanelItem(title, label) {
                            try {
                                startActivity(
                                    Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
                                )
                            } catch (e: Throwable) {
                                Toast.makeText(
                                    this, "Open the Downloads app to view it",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        })
                    }
                }
            } catch (e: Throwable) {
                // A stale id must not break the panel.
            }
        }
        if (items.isEmpty()) {
            items.add(PanelItem("No downloads yet") { })
        }
        showPanel("Downloads", "Saved by Android's DownloadManager", items)
    }

    private fun showFindInPage() {
        if (!browsing) {
            Toast.makeText(this, "Open a page first", Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(this).apply {
            hint = "Find on this page"
            setSingleLine(true)
        }
        webView.setFindListener { _, matchCount, _ ->
            if (matchCount == 0) {
                Toast.makeText(this, "No matches", Toast.LENGTH_SHORT).show()
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Find in page")
            .setView(input)
            .setPositiveButton("Find") { _, _ ->
                val query = input.text.toString()
                if (query.isNotBlank()) {
                    webView.findAllAsync(query)
                    showFindControls(query)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showFindControls(query: String) {
        val items = listOf(
            PanelItem("Next match") {
                webView.findNext(true)
                showFindControls(query)
            },
            PanelItem("Previous match") {
                webView.findNext(false)
                showFindControls(query)
            },
            PanelItem("Done") { webView.clearMatches() }
        )
        showPanel("Find: $query", "Matches are highlighted on the page", items)
    }

    private fun shareCurrentPage() {
        val url = webView.url ?: currentPageUrl
        if (url.isBlank() || url == "about:blank") return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, webView.title ?: url)
            putExtra(Intent.EXTRA_TEXT, url)
        }
        try {
            startActivity(Intent.createChooser(intent, "Share page"))
        } catch (e: Throwable) {
            Toast.makeText(this, "No app to share with", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- VPN (WireGuard) + DNS ------------------------------------------------

    private fun showVpnPanel() {
        vpn.refreshState()
        val items = mutableListOf<PanelItem>()
        if (vpn.hasConfig()) {
            items.add(
                PanelItem(
                    if (vpn.isUp) "Disconnect VPN" else "Connect VPN",
                    if (vpn.isUp) "On" else "Off"
                ) { toggleVpn() }
            )
            items.add(PanelItem("Config: ${store.vpnConfigName ?: "imported"}") {
                AlertDialog.Builder(this)
                    .setTitle("WireGuard config")
                    .setMessage(vpn.configSummary() ?: "No config")
                    .setPositiveButton("OK", null)
                    .show()
            })
            items.add(PanelItem("Remove config") {
                Thread {
                    vpn.removeConfig(store)
                    runOnUiThread {
                        Toast.makeText(
                            this, "VPN config removed", Toast.LENGTH_SHORT
                        ).show()
                        showVpnPanel()
                    }
                }.start()
            })
        }
        items.add(PanelItem("Import WireGuard .conf file…") {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(intent, REQUEST_VPN_FILE)
            } catch (e: Throwable) {
                Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT)
                    .show()
            }
        })
        items.add(PanelItem("Paste WireGuard config…") { showPasteConfigDialog() })
        items.add(PanelItem("Free VPN providers (ranked)") { showVpnProviders() })
        items.add(PanelItem("Always-on / kill switch…") {
            AlertDialog.Builder(this)
                .setTitle("Always-on VPN")
                .setMessage(
                    "Android can keep Tela's VPN always on and block " +
                        "traffic if it drops (kill switch):\n\n" +
                        "Settings → Network → VPN → Tela → Always-on VPN " +
                        "+ Block connections without VPN.\n\n" +
                        "Android allows only one VPN at a time: a system " +
                        "VPN app (Windscribe, Proton…) also covers Tela, " +
                        "and must be disconnected before Tela's own " +
                        "WireGuard can connect, and vice versa."
                )
                .setPositiveButton("Open VPN settings") { _, _ ->
                    try {
                        startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
                    } catch (e: Throwable) {
                        Toast.makeText(
                            this, "Open Settings → Network → VPN",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
                .setNegativeButton("Close", null)
                .show()
        })
        val subtitle = when {
            vpn.isUp -> "Connected · ${store.vpnConfigName ?: "WireGuard"}"
            vpn.hasConfig() -> "Config imported · not connected"
            else -> "No config yet · import a .conf or pick a provider below"
        } + (vpn.lastError?.let { " · last error: $it" } ?: "")
        showPanel("VPN (WireGuard)", subtitle, items)
    }

    private fun toggleVpn() {
        if (vpn.isUp) {
            Thread {
                vpn.disconnect()
                runOnUiThread {
                    Toast.makeText(this, "VPN disconnected", Toast.LENGTH_SHORT)
                        .show()
                    showVpnPanel()
                }
            }.start()
            return
        }
        val prepare = vpn.prepareIntent()
        if (prepare != null) {
            // System consent dialog; connect in onActivityResult.
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(prepare, REQUEST_VPN_PREPARE)
            } catch (e: Throwable) {
                Toast.makeText(
                    this, "VPN permission dialog unavailable",
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }
        connectVpnNow()
    }

    private fun connectVpnNow() {
        Toast.makeText(this, "Connecting VPN…", Toast.LENGTH_SHORT).show()
        Thread {
            val ok = vpn.connect(store)
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (ok) "VPN connected"
                    else "VPN failed: ${vpn.lastError ?: "unknown error"}",
                    Toast.LENGTH_LONG
                ).show()
                if (panelVisible) showVpnPanel()
            }
        }.start()
    }

    private fun showPasteConfigDialog() {
        val input = EditText(this).apply {
            hint = "[Interface]\nPrivateKey = …\n[Peer]\n…"
            minLines = 6
        }
        AlertDialog.Builder(this)
            .setTitle("Paste WireGuard config")
            .setView(input)
            .setPositiveButton("Import") { _, _ ->
                importVpnConfig(input.text.toString(), "pasted.conf")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun importVpnConfig(text: String, displayName: String?) {
        try {
            val summary = vpn.importConfig(text, displayName, store)
            AlertDialog.Builder(this)
                .setTitle("Config imported")
                .setMessage("$summary\n\nConnect from the VPN panel.")
                .setPositiveButton("OK") { _, _ -> showVpnPanel() }
                .show()
        } catch (e: Throwable) {
            AlertDialog.Builder(this)
                .setTitle("Config not imported")
                .setMessage(e.message ?: "That does not parse as WireGuard.")
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun showVpnProviders() {
        val items = VpnProviders.RANKED.map { provider ->
            PanelItem(
                "${provider.rank}. ${provider.name}",
                "Free"
            ) {
                AlertDialog.Builder(this)
                    .setTitle(provider.name)
                    .setMessage("${provider.bestFor}\n\nLimits: ${provider.limits}")
                    .setPositiveButton("Open website") { _, _ ->
                        openUrl(provider.url)
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
        }.toMutableList()
        items.add(PanelItem("Self-hosted WireGuard (most reliable)") {
            AlertDialog.Builder(this)
                .setTitle("Your own WireGuard server")
                .setMessage(VpnProviders.SELF_HOSTED_NOTE)
                .setPositiveButton("OK", null)
                .show()
        })
        showPanel(
            "Free VPN providers",
            "Ranked for geo/streaming · honest limits inside each",
            items
        )
    }

    private fun showDnsPanel() {
        val items = listOf(
            PanelItem("Cloudflare", "dns.cloudflare.com") { dnsGuidance("dns.cloudflare.com") },
            PanelItem("Google", "dns.google") { dnsGuidance("dns.google") },
            PanelItem("Quad9", "dns.quad9.net") { dnsGuidance("dns.quad9.net") }
        )
        showPanel(
            "Private DNS / DoH",
            "WebView has no DoH setting Tela can flip — Android Private " +
                "DNS (DNS-over-TLS) covers Tela and every app",
            items
        )
    }

    private fun dnsGuidance(hostname: String) {
        AlertDialog.Builder(this)
            .setTitle("Private DNS: $hostname")
            .setMessage(
                "Set Android's Private DNS hostname to:\n\n$hostname\n\n" +
                    "Settings → Network → Private DNS → Private DNS " +
                    "provider hostname. That encrypts DNS for Tela and " +
                    "all other apps. Note: when Tela's WireGuard VPN is " +
                    "connected, the DNS servers in your .conf are used " +
                    "for tunnel traffic instead."
            )
            .setPositiveButton("Open settings") { _, _ ->
                val opened = listOf(
                    "android.settings.PRIVATE_DNS_SETTINGS",
                    Settings.ACTION_WIRELESS_SETTINGS
                ).any { action ->
                    try {
                        startActivity(Intent(action))
                        true
                    } catch (e: Throwable) {
                        false
                    }
                }
                if (!opened) {
                    Toast.makeText(
                        this, "Open Settings → Network → Private DNS",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    @Deprecated("Activity result for VPN consent + config file picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_VPN_PREPARE -> {
                if (resultCode == RESULT_OK) {
                    connectVpnNow()
                } else {
                    Toast.makeText(
                        this, "VPN permission not granted", Toast.LENGTH_LONG
                    ).show()
                }
            }
            REQUEST_VPN_FILE -> {
                val uri = data?.data ?: return
                if (resultCode != RESULT_OK) return
                Thread {
                    try {
                        val text = contentResolver.openInputStream(uri)
                            ?.bufferedReader()?.use { it.readText() }
                            ?: throw IllegalStateException("Could not read file")
                        val name = uri.lastPathSegment ?: "imported.conf"
                        runOnUiThread { importVpnConfig(text, name) }
                    } catch (e: Throwable) {
                        runOnUiThread {
                            Toast.makeText(
                                this, "Import failed: ${e.message}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }.start()
            }
        }
    }

    // ---- Phone touch: pull-to-refresh, tab swipe, click intent -------------

    private var pullStartY = -1f
    private var pullArmed = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!isTv && browsing && !player.isActive && !panelVisible) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pullStartY = event.y
                    pullArmed = webView.scrollY <= 0
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pullArmed && pullStartY >= 0 &&
                        event.y - pullStartY > dp(130) && webView.scrollY <= 0
                    ) {
                        pullArmed = false
                        pullStartY = -1f
                        Toast.makeText(this, "Refreshing…", Toast.LENGTH_SHORT)
                            .show()
                        webView.reload()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    // A tap is intent for the auto native player, same
                    // as a remote OK press on TV.
                    lastClickIntentAt = SystemClock.uptimeMillis()
                    scheduleAutoPlayerCheck()
                    pullStartY = -1f
                    pullArmed = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    pullStartY = -1f
                    pullArmed = false
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    /** Swipe left/right on the phone bottom toolbar to switch tabs. */
    private fun installTabSwipe(bar: LinearLayout) {
        var startX = 0f
        bar.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> startX = event.x
                MotionEvent.ACTION_UP -> {
                    val dx = event.x - startX
                    if (kotlin.math.abs(dx) > dp(70) && tabs.size > 1) {
                        val next = if (dx < 0) {
                            (currentTab + 1) % tabs.size
                        } else {
                            (currentTab - 1 + tabs.size) % tabs.size
                        }
                        switchToTab(next)
                        Toast.makeText(
                            this,
                            "Tab ${next + 1}/${tabs.size}: " +
                                tabs[next].title.ifBlank {
                                    Urls.hostOf(tabs[next].url)
                                },
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            false // buttons still receive their clicks
        }
    }

    // ---- Cursor mode -------------------------------------------------------------------

    /**
     * Cursor mode: the browsing default since v0.1.3. Manual toggles
     * (menu / long-press OK) persist globally; automatic per-page
     * application (homepage, youtube.com/tv) does not.
     */
    private fun setCursorMode(
        enabled: Boolean,
        persist: Boolean = true,
        toast: Boolean = true
    ) {
        if (persist) store.cursorByDefault = enabled
        cursorMode = enabled
        if (!::cursorView.isInitialized) return
        cursorView.visibility = if (enabled) View.VISIBLE else View.GONE
        if (enabled) {
            // Visible immediately, starting centre-ish on first use or
            // if the container was not laid out when first enabled.
            if (cursorView.cursorX == 0f && browserContainer.width > 0) {
                cursorView.cursorX = browserContainer.width / 2f
                cursorView.cursorY = browserContainer.height / 2f
            }
            if (cursorView.cursorX == 0f) {
                // Container may not be laid out yet (deep-link launch):
                // centre as soon as it is, so the cursor is never
                // stranded in the corner.
                browserContainer.post {
                    if (cursorMode && cursorView.cursorX == 0f &&
                        browserContainer.width > 0
                    ) {
                        cursorView.cursorX = browserContainer.width / 2f
                        cursorView.cursorY = browserContainer.height / 2f
                        updateCursorDescription()
                        cursorView.invalidate()
                    }
                }
            }
            updateCursorDescription()
            cursorView.invalidate()
            topBar.visibility = View.GONE
            handler.removeCallbacks(hideTopBar)
            if (toast) {
                Toast.makeText(
                    this,
                    "Cursor: D-pad moves, OK clicks, hold OK for menu",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } else {
            stopCursorLoop()
            if (toast && browsing) {
                Toast.makeText(
                    this,
                    "Focus mode: D-pad moves focus, hold OK for menu",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun updateCursorDescription() {
        cursorView.contentDescription =
            "Tela cursor ${cursorView.cursorX.toInt()},${cursorView.cursorY.toInt()}"
    }

    private fun stopCursorLoop() {
        cursorHeldDirs.clear()
        cursorLoopRunning = false
        handler.removeCallbacks(cursorLoop)
    }

    /** D-pad direction pressed (cursor mode): start continuous motion. */
    private fun cursorDirectionDown(keyCode: Int) {
        if (cursorHeldDirs.isEmpty()) {
            cursorHoldStartedAt = SystemClock.uptimeMillis()
        }
        cursorHeldDirs.add(keyCode)
        if (!cursorLoopRunning) {
            cursorLoopRunning = true
            stepCursor()
            handler.postDelayed(cursorLoop, CURSOR_FRAME_MS)
        }
    }

    private fun cursorDirectionUp(keyCode: Int) {
        cursorHeldDirs.remove(keyCode)
        if (cursorHeldDirs.isEmpty()) stopCursorLoop()
    }

    /**
     * One frame of cursor motion. Speed ramps from precise to fast the
     * longer the direction is held. Near the top/bottom edge the page
     * scrolls smoothly under a cursor that stays in a generous edge
     * zone, instead of the cursor pinning to the very edge first.
     * Hover mouse-move events are dispatched so sites show hover
     * states (menus, player controls) like a real pointer.
     */
    private fun stepCursor() {
        val maxX = browserContainer.width.toFloat()
        val maxY = browserContainer.height.toFloat()
        if (maxX <= 0f || maxY <= 0f) return
        if (cursorView.cursorX == 0f && cursorView.cursorY == 0f) {
            cursorView.cursorX = maxX / 2f
            cursorView.cursorY = maxY / 2f
        }
        val heldMs = SystemClock.uptimeMillis() - cursorHoldStartedAt
        val ramp = (heldMs / 1_200f).coerceIn(0f, 1f)
        // dp per frame at ~60fps: ~300 dp/s precise -> ~1260 dp/s fast.
        val step = dp(5) + ramp * dp(16)
        var dx = 0f
        var dy = 0f
        if (KeyEvent.KEYCODE_DPAD_LEFT in cursorHeldDirs) dx -= step
        if (KeyEvent.KEYCODE_DPAD_RIGHT in cursorHeldDirs) dx += step
        if (KeyEvent.KEYCODE_DPAD_UP in cursorHeldDirs) dy -= step
        if (KeyEvent.KEYCODE_DPAD_DOWN in cursorHeldDirs) dy += step

        val edge = dp(90).toFloat()
        var scrollY = 0
        if (dy > 0 && cursorView.cursorY > maxY - edge) {
            scrollY = (dy * 1.6f).toInt()
            cursorView.cursorY = minOf(cursorView.cursorY + dy * 0.35f, maxY - dp(24))
        } else if (dy < 0 && cursorView.cursorY < edge) {
            scrollY = (dy * 1.6f).toInt()
            cursorView.cursorY = maxOf(cursorView.cursorY + dy * 0.35f, dp(24).toFloat())
        } else {
            cursorView.cursorY = (cursorView.cursorY + dy).coerceIn(0f, maxY)
        }
        cursorView.cursorX = (cursorView.cursorX + dx).coerceIn(0f, maxX)
        if (scrollY != 0) webView.scrollBy(0, scrollY)
        updateCursorDescription()
        cursorView.invalidate()
        dispatchHover()
    }

    private fun dispatchHover() {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(
            now, now, MotionEvent.ACTION_HOVER_MOVE,
            cursorView.cursorX, cursorView.cursorY, 0
        )
        event.source = InputDevice.SOURCE_MOUSE
        try {
            webView.dispatchGenericMotionEvent(event)
        } catch (e: Throwable) {
            // Hover is cosmetic; never break navigation for it.
        }
        event.recycle()
    }

    private fun cursorClick() {
        lastClickIntentAt = SystemClock.uptimeMillis()
        // The stream chip sits above the WebView; a cursor click on it
        // must hit the chip, not the page behind it.
        if (streamChip.visibility == View.VISIBLE &&
            cursorView.cursorX >= streamChip.left &&
            cursorView.cursorX <= streamChip.right &&
            cursorView.cursorY >= streamChip.top &&
            cursorView.cursorY <= streamChip.bottom
        ) {
            playStreamInPlayer()
            return
        }
        val now = SystemClock.uptimeMillis()
        val x = cursorView.cursorX
        val y = cursorView.cursorY
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, x, y, 0)
        webView.dispatchTouchEvent(down)
        webView.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        // The click may start a web video; if a stream is already
        // sniffed, this intent can auto-open the native player.
        scheduleAutoPlayerCheck()
    }

    /** Smooth page-up/down (channel keys / FF-RW outside the player). */
    private fun pageScroll(direction: Int) {
        val amount = (browserContainer.height * 0.85f * direction).toInt()
        if (amount == 0) return
        try {
            webView.flingScroll(0, amount)
        } catch (e: Throwable) {
            webView.scrollBy(0, amount)
        }
    }

    inner class CursorView(context: android.content.Context) : View(context) {
        var cursorX = 0f
        var cursorY = 0f
        private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66000000
            style = Paint.Style.FILL
        }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ACCENT
            style = Paint.Style.STROKE
            strokeWidth = dp(3).toFloat()
        }
        private val innerRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
        }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawCircle(cursorX, cursorY + dp(2), dp(17).toFloat(), shadow)
            canvas.drawCircle(cursorX, cursorY, dp(16).toFloat(), ring)
            canvas.drawCircle(cursorX, cursorY, dp(12).toFloat(), innerRing)
            canvas.drawCircle(cursorX, cursorY, dp(3).toFloat(), dot)
        }
    }

    // ---- Remote keys ----------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Back/Escape via key event: the route on older Android and TV
        // remotes. On API 33+ the system may deliver Back through
        // OnBackInvokedCallback instead (predictive back, default-on at
        // targetSdk 36) and never dispatch the key — registerBackCallback
        // covers that route; handleBackPress dedupes if both ever fire.
        if (event.action == KeyEvent.ACTION_DOWN &&
            (event.keyCode == KeyEvent.KEYCODE_BACK ||
                event.keyCode == KeyEvent.KEYCODE_ESCAPE)
        ) {
            handleBackPress(event.repeatCount, BACK_SOURCE_KEY)
            return true
        }
        if (player.isActive) {
            if (player.handleKey(event)) return true
            return super.dispatchKeyEvent(event)
        }
        if (panelVisible) {
            if (event.action == KeyEvent.ACTION_DOWN &&
                event.keyCode == KeyEvent.KEYCODE_MENU
            ) {
                hidePanel()
                return true
            }
            // Everything else (D-pad focus, OK) goes to the panel rows.
            return super.dispatchKeyEvent(event)
        }

        // Cursor direction release stops continuous motion.
        if (event.action == KeyEvent.ACTION_UP && browsing && cursorMode &&
            event.keyCode in DPAD_DIRECTIONS
        ) {
            cursorDirectionUp(event.keyCode)
            return true
        }
        if (event.action == KeyEvent.ACTION_UP &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                event.keyCode == KeyEvent.KEYCODE_ENTER)
        ) {
            if (suppressCenterUp) {
                suppressCenterUp = false
                pendingOkDownAt = 0L
                return true
            }
            if (pendingOkDownAt != 0L && browsing && fullscreenView == null) {
                // Short press: click on release, so a long press can
                // open the menu without clicking through first.
                pendingOkDownAt = 0L
                if (cursorMode) {
                    cursorClick()
                } else {
                    lastClickIntentAt = SystemClock.uptimeMillis()
                    scheduleAutoPlayerCheck()
                    val now = SystemClock.uptimeMillis()
                    webView.dispatchKeyEvent(
                        KeyEvent(now, now, KeyEvent.ACTION_DOWN, event.keyCode, 0)
                    )
                    webView.dispatchKeyEvent(
                        KeyEvent(now, now, KeyEvent.ACTION_UP, event.keyCode, 0)
                    )
                }
                return true
            }
        }
        if (event.action != KeyEvent.ACTION_DOWN) {
            return super.dispatchKeyEvent(event)
        }

        when (event.keyCode) {
            KeyEvent.KEYCODE_SETTINGS -> {
                showSettings()
                return true
            }
            KeyEvent.KEYCODE_TV, KeyEvent.KEYCODE_GUIDE,
            KeyEvent.KEYCODE_TV_INPUT -> {
                if (browsing) showBrowserMenu() else showSettings()
                return true
            }
            KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_ASSIST,
            KeyEvent.KEYCODE_VOICE_ASSIST -> {
                showHome()
                searchBox.requestFocus()
                return true
            }
            KeyEvent.KEYCODE_MENU -> {
                if (browsing) showBrowserMenu() else showSettings()
                return true
            }
            // Bonus page scroll on remotes that have channel keys (his
            // doesn't — D-pad edge auto-scroll is the real path). Scroll
            // up only ever scrolls up; it never opens chrome (v0.1.3
            // fix for the top strip stealing focus on DPAD_UP).
            KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (browsing) { pageScroll(-1); return true }
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (browsing) { pageScroll(1); return true }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (browsing) {
                    forwardMediaKey(event.keyCode)
                    return true
                }
            }
            // FF/RW double as page scroll outside the player; in-page
            // video seeking stays on the player's own keys / media keys.
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (browsing) { pageScroll(1); return true }
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (browsing) { pageScroll(-1); return true }
            }
        }

        if (!browsing || fullscreenView != null) {
            return super.dispatchKeyEvent(event)
        }

        // Long-press OK opens the browser menu, in either mode. His
        // remote has no Menu key, so this is THE way in; the
        // cursor/focus toggle lives inside the menu.
        if ((event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                event.keyCode == KeyEvent.KEYCODE_ENTER) &&
            event.repeatCount == LONG_PRESS_REPEATS
        ) {
            suppressCenterUp = true
            stopCursorLoop()
            showBrowserMenu()
            return true
        }

        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            event.keyCode == KeyEvent.KEYCODE_ENTER
        ) {
            if (event.repeatCount == 0) {
                pendingOkDownAt = SystemClock.uptimeMillis()
            }
            return true
        }

        if (cursorMode) {
            when (event.keyCode) {
                in DPAD_DIRECTIONS -> {
                    // Continuous handler-driven motion; key repeats are
                    // ignored beyond keeping the direction held.
                    if (event.repeatCount == 0) cursorDirectionDown(event.keyCode)
                    return true
                }
                else -> return super.dispatchKeyEvent(event)
            }
        }

        // Focus mode: let the WebView handle D-pad traversal. DPAD_UP
        // at page top does nothing special any more — hold OK for menu.
        return super.dispatchKeyEvent(event)
    }

    /**
     * API 33+ system Back (predictive back) bypasses dispatchKeyEvent:
     * without a registered callback the platform finishes the activity
     * instead of closing the panel / going back a page (Test Lab run 4,
     * API 36: Back with the menu panel open destroyed the activity).
     * Registering routes it into the same logic as the key-event path.
     * Older Android / TV remotes keep using dispatchKeyEvent; the
     * manifest opts in via android:enableOnBackInvokedCallback.
     */
    private fun registerBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val callback = OnBackInvokedCallback {
            handleBackPress(repeatCount = 0, source = BACK_SOURCE_CALLBACK)
        }
        backInvokedCallback = callback
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback
        )
    }

    private fun unregisterBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        backInvokedCallback?.let {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
        }
        backInvokedCallback = null
    }

    /**
     * Single entry point for every Back press, whichever route delivered
     * it. Normally exactly one route fires per press (key dispatch on
     * old Android/TV, callback on API 33+ predictive back); if some
     * device ever delivers both for one press, the second arrival via
     * the OTHER route within 500 ms is dropped so e.g. closing the
     * panel doesn't also navigate back. Same-route repeats are real
     * (long-press Back -> menu relies on repeatCount) and pass through.
     */
    private fun handleBackPress(repeatCount: Int, source: String) {
        val now = System.currentTimeMillis()
        if (source != lastBackSource && now - lastBackHandledAt < 500) return
        lastBackSource = source
        lastBackHandledAt = now
        when {
            player.isActive ->
                player.handleKey(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK))
            panelVisible -> hidePanel()
            else -> handleBack(repeatCount)
        }
    }

    private fun handleBack(repeatCount: Int = 0) {
        when {
            fullscreenView != null -> exitFullscreenVideo()
            browsing && repeatCount >= LONG_PRESS_REPEATS -> showBrowserMenu()
            browsing && webView.canGoBack() -> webView.goBack()
            browsing -> showHome()
            else -> {
                val now = System.currentTimeMillis()
                if (now - lastBackAtHome < 2_000) {
                    finish()
                } else {
                    lastBackAtHome = now
                    Toast.makeText(this, "Press Back again to exit", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun forwardMediaKey(keyCode: Int) {
        val action = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY -> "v.play()"
            KeyEvent.KEYCODE_MEDIA_PAUSE -> "v.pause()"
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "v.currentTime+=10"
            KeyEvent.KEYCODE_MEDIA_REWIND -> "v.currentTime-=10"
            else -> "v.paused?v.play():v.pause()"
        }
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(v){$action;}})()",
            null
        )
    }

    companion object {
        private const val CRASH_FILE = "last-crash.txt"
        private const val BG = 0xFF07090F.toInt()
        private const val CARD = 0xFF121826.toInt()
        private const val CARD_FOCUS = 0xFF1B2340.toInt()
        private const val ACCENT = 0xFF8B7CFF.toInt()
        private const val ACCENT2 = 0xFF38BDF8.toInt()
        private const val GREEN = 0xFF7EE2A0.toInt()
        private const val MUTED = 0xFF94A3B8.toInt()
        private const val LONG_PRESS_REPEATS = 8
        private const val CURSOR_FRAME_MS = 16L
        private val DPAD_DIRECTIONS = setOf(
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN
        )
        private const val BACK_SOURCE_KEY = "key"
        private const val BACK_SOURCE_CALLBACK = "callback"
        private const val REQUEST_VPN_PREPARE = 4101
        private const val REQUEST_VPN_FILE = 4102

        // Gradient avatar pairs (light -> deep) for bookmark cards.
        private val TILE_GRADIENTS = arrayOf(
            intArrayOf(0xFF3B2E7A.toInt(), 0xFF241B4D.toInt()),
            intArrayOf(0xFF14456B.toInt(), 0xFF0C2A44.toInt()),
            intArrayOf(0xFF0F5132.toInt(), 0xFF09331F.toInt()),
            intArrayOf(0xFF5B21B6.toInt(), 0xFF3B1478.toInt()),
            intArrayOf(0xFF831843.toInt(), 0xFF500F2A.toInt()),
            intArrayOf(0xFF115E59.toInt(), 0xFF0A3A37.toInt()),
            intArrayOf(0xFF713F12.toInt(), 0xFF472708.toInt()),
            intArrayOf(0xFF1E3A8A.toInt(), 0xFF12245C.toInt())
        )

        const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Safari/537.36"
        // TV user-agent so youtube.com/tv serves the leanback UI.
        const val TV_UA =
            "Mozilla/5.0 (SMART-TV; Linux; Tizen 7.0) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) 85.0.4183.93/7.0 TV Safari/537.36"
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 11; Android TV) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
