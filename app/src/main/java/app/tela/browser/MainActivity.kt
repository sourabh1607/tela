package app.tela.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.ActivityInfo
import android.content.res.ColorStateList
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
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
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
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
import android.text.Editable
import android.text.TextWatcher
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
    private lateinit var lockView: ImageView
    private lateinit var vpn: TelaVpn
    private var isTv = true
    private var insetTop = 0
    private var insetBottom = 0
    private var insetLeft = 0
    private var insetRight = 0
    private var findMatchSummary = ""
    private var delayedCosmeticPass: Runnable? = null
    private lateinit var panelTitle: TextView
    private lateinit var tabManagerContainer: FrameLayout
    private lateinit var tabGrid: GridLayout
    private lateinit var tabManagerTitle: TextView
    private var tabSearchQuery = ""
    private var tabPrivateOnly = false
    private lateinit var addressEditorContainer: FrameLayout
    private lateinit var addressInput: EditText
    private lateinit var suggestionRows: LinearLayout
    // Phone chrome auto-hide state (fraction 0 = shown, 1 = hidden).
    private var chromeVisible = true
    private var chromeFraction = 0f
    private var chromeAnimator: ValueAnimator? = null
    private var chromeScrollAccum = 0
    private var lastTouchY = -1f
    private var findControlsOpen = false
    private var pageLoading = false
    // Orientation/immersive saved state for fullscreen video (phone).
    private var savedOrientation: Int? = null
    private var immersiveActive = false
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
        var incognito: Boolean = false,
        // Cached thumbnail of the live page for the tab grid. Only the
        // current tab is ever rendered; hibernated tabs keep just this
        // small bitmap, never a second WebView.
        var snapshot: Bitmap? = null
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
        UiStyle.apply(Themes.byName(store.themeName))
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
            exitVideoOrientation()
            setChromeVisible(true, animate = false)
            webView.requestFocus()
        }
        AdBlocker.init(this, store)
        rebuildBookmarks()
        showHome()
        handler.post(clockTick)
        if (isTv) searchBox.requestFocus()

        registerBackCallback()

        val intentUrl = intent?.dataString
        val session = TabSession.decode(store.restoreTabs)
        if (session != null) store.restoreTabs = ""
        if (!intentUrl.isNullOrBlank()) {
            if (session != null) restoreSession(session, openCurrent = false)
            openUrl(intentUrl)
        } else if (session != null) {
            restoreSession(session, openCurrent = true)
        } else if (store.restoreUrl.isNotBlank()) {
            val restore = store.restoreUrl
            store.restoreUrl = ""
            openUrl(restore)
        }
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
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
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

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!isTv) {
            // Panel sheet height + tab grid columns follow orientation;
            // page, tabs and scroll are untouched (no recreate).
            (panelCard.layoutParams as FrameLayout.LayoutParams).height =
                (resources.displayMetrics.heightPixels * 0.78f).toInt()
            panelCard.requestLayout()
            if (tabManagerVisible) rebuildTabGrid()
            applyChromeFraction()
            root.requestApplyInsets()
        }
    }

    override fun onDestroy() {
        unregisterBackCallback()
        handler.removeCallbacksAndMessages(null)
        if (::player.isInitialized) player.release()
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    private fun appVersionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "0.2.3"
    } catch (e: Throwable) {
            "0.2.3"
    }

    // ---- UI construction -----------------------------------------------------

    private fun dp(value: Int): Int = UiStyle.dp(this, value)

    /** Cheap squash-stretch for toggles. 160ms, transform only. */
    private fun squash(view: View) {
        view.animate().scaleX(0.88f).scaleY(1.08f).setDuration(70)
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
            }.start()
    }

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

    private fun rounded(
        fill: Int,
        stroke: Int = 0,
        radius: Int = 16,
        strokeWidth: Int = 2
    ): GradientDrawable = UiStyle.rounded(this, fill, stroke, radius, strokeWidth)

    private fun focusableBackground(radius: Int = 16): StateListDrawable =
        UiStyle.focusableBackground(this, radius)

    private fun focusScale(view: View, scale: Float = 1.05f) =
        UiStyle.focusScale(view, scale)

    private fun pill(text: String, fill: Int, color: Int): TextView =
        UiStyle.pill(this, text, fill, color)

    private fun keyChip(key: String, action: String): LinearLayout =
        UiStyle.keyChip(this, key, action)

    private fun barButton(
        label: String = "",
        iconRes: Int? = null,
        iconTint: Int = TEXT,
        iconSizeDp: Int = 20,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        setTextColor(TEXT)
        textSize = 14.5f
        typeface = UiFonts.mediumOrDefault()
        isAllCaps = false
        stateListAnimator = null
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        background = if (isTv) focusableBackground(radius = 999)
        else UiStyle.focusableBackground(
            this@MainActivity,
            radius = 12,
            normalFill = Color.TRANSPARENT,
            normalStroke = Color.TRANSPARENT,
            focusFill = 0xFF1B2340.toInt(),
            focusStroke = ACCENT
        )
        if (iconRes != null) {
            val d = UiStyle.icon(this@MainActivity, iconRes, iconTint, iconSizeDp)
            if (label.isEmpty()) {
                // Top drawable centers horizontally on full-width weighted buttons.
                setCompoundDrawables(null, d, null, null)
                compoundDrawablePadding = 0
            } else {
                setCompoundDrawables(d, null, null, null)
                compoundDrawablePadding = dp(6)
            }
        }
        setPadding(dp(if (isTv) 18 else 10), dp(if (isTv) 9 else 10), dp(if (isTv) 18 else 10), dp(if (isTv) 9 else 10))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
        if (isTv) focusScale(this, 1.04f)
        setOnClickListener { onClick() }
    }

    private fun buildUi() {
        root = FrameLayout(this).apply {
            setBackgroundColor(BG)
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
            setTextColor(TEXT)
            textSize = if (isTv) 32f else 26f
            typeface = UiFonts.semiBoldOrDefault()
            letterSpacing = -0.02f
        }
        val wordmarkDot = TextView(this).apply {
            text = "."
            setTextColor(ACCENT2)
            textSize = if (isTv) 32f else 26f
            typeface = UiFonts.semiBoldOrDefault()
        }
        homeShieldPill = pill("Shield on", UiStyle.GREEN_BG, GREEN)
        clockView = TextView(this).apply {
            setTextColor(MUTED)
            textSize = 15f
            typeface = UiFonts.mediumOrDefault()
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
            val homeMenu = barButton(iconRes = R.drawable.ic_menu, iconTint = TEXT, iconSizeDp = 22) {
                showHomeMenu()
            }
            homeMenu.contentDescription = "Menu"
            (homeMenu.layoutParams as LinearLayout.LayoutParams).marginStart = dp(8)
            topRow.addView(homeMenu)
        }

        val heading = TextView(this).apply {
            text = if (isTv) "What do you want to watch?"
                else "What do you want to browse?"
            setTextColor(TEXT)
            textSize = if (isTv) 36f else 26f
            gravity = Gravity.CENTER
            letterSpacing = -0.02f
            typeface = UiFonts.semiBoldOrDefault()
            setPadding(0, dp(if (isTv) 30 else 24), 0, dp(20))
        }
        searchBox = EditText(this).apply {
            contentDescription = "Search or address"
            hint = "Search ${store.searchEngine.label} or type an address"
            setHintTextColor(MUTED)
            setTextColor(TEXT)
            textSize = if (isTv) 19f else 16.5f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            background = if (isTv) focusableBackground(radius = 999) else UiStyle.roundedStrokeDp(this@MainActivity, CARD, UiStyle.BORDER_SUBTLE, radius = 999, strokeWidthDp = 1f)
            val icon = UiStyle.icon(this@MainActivity, R.drawable.ic_search, MUTED, 20)
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(12)
            setPadding(dp(24), dp(if (isTv) 17 else 14), dp(24), dp(if (isTv) 17 else 14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (isTv) setMargins(dp(110), 0, dp(110), 0)
            }
            elevation = dp(4).toFloat()
            if (isTv) focusScale(this, 1.02f)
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
            textSize = 12f
            letterSpacing = 0.16f
            typeface = UiFonts.mediumOrDefault()
        }
        val bookmarksHint = TextView(this).apply {
            text = if (isTv) "Hold OK on a card to remove"
                else "Hold to remove"
            setTextColor(UiStyle.DIM)
            textSize = 12.5f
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
            setPadding(0, dp(6), 0, dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val hints = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
            if (isTv) {
                addView(keyChip("Hold OK", "menu"))
                addView(keyChip("D-pad", "navigate"))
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
            background = UiStyle.roundedStrokeDp(
                this@MainActivity, UiStyle.SURFACE_GLASS, UiStyle.BORDER,
                radius = 22, strokeWidthDp = 1f
            )
            elevation = dp(16).toFloat()
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            ).apply { setMargins(dp(28), dp(20), dp(28), 0) }
        }
        val backButton = barButton(
            label = if (isTv) "Back" else "",
            iconRes = R.drawable.ic_back,
            iconTint = TEXT,
            iconSizeDp = if (isTv) 18 else 22
        ) {
            if (webView.canGoBack()) webView.goBack() else showHome()
        }
        backButton.contentDescription = "Back"
        forwardButton = barButton(
            iconRes = R.drawable.ic_forward,
            iconTint = TEXT,
            iconSizeDp = 22
        ) {
            if (webView.canGoForward()) webView.goForward()
        }
        forwardButton.contentDescription = "Forward"
        reloadButton = barButton(
            iconRes = R.drawable.ic_reload,
            iconTint = TEXT,
            iconSizeDp = 20
        ) { if (pageLoading) webView.stopLoading() else webView.reload() }
        reloadButton.contentDescription = "Reload"
        lockView = ImageView(this).apply {
            setImageDrawable(UiStyle.icon(this@MainActivity, R.drawable.ic_lock, GREEN, 16))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginStart = dp(8)
            }
            contentDescription = "Secure connection"
        }
        addressView = TextView(this).apply {
            setTextColor(UiStyle.TEXT_SECONDARY)
            textSize = if (isTv) 15f else 14.5f
            typeface = UiFonts.mediumOrDefault()
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            isFocusable = true
            background = if (isTv) focusableBackground(radius = 999)
            else UiStyle.roundedStrokeDp(
                this@MainActivity, CARD, UiStyle.BORDER_SUBTLE, radius = 999, strokeWidthDp = 1f
            )
            setPadding(dp(if (isTv) 20 else 14), dp(if (isTv) 10 else 9), dp(if (isTv) 20 else 14), dp(if (isTv) 10 else 9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
            if (isTv) focusScale(this, 1.01f)
            setOnClickListener { showAddressEditor() }
        }
        shieldButton = barButton(label = if (isTv) "Shield on" else "") { squash(shieldButton); toggleShieldForCurrentSite() }
        shieldButton.contentDescription = "Shield"
        tabsButton = barButton(label = if (isTv) "Tabs" else "1") { showTabManager() }
        tabsButton.contentDescription = "Tabs"
        val menuButton = barButton(
            label = if (isTv) "Menu" else "",
            iconRes = R.drawable.ic_menu,
            iconTint = TEXT,
            iconSizeDp = if (isTv) 18 else 22
        ) {
            showBrowserMenu()
        }
        menuButton.contentDescription = "Menu"
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyle.roundedStrokeDp(
                this@MainActivity, 0xF5101624.toInt(), UiStyle.BORDER,
                radius = 0, strokeWidthDp = 0.75f
            )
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
            // Phone omnibox: full-width bar anchored to the top chrome
            // (theme surface + hairline divider), rounded pill field
            // inside it matching the homepage search pill, reload at
            // the end, thin progress line on the bar's bottom edge.
            topBar.orientation = LinearLayout.VERTICAL
            topBar.setBackgroundColor(UiStyle.SURFACE)
            topBar.elevation = dp(3).toFloat()
            topBar.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
            topBar.setPadding(0, 0, 0, 0)
            val omniRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(6), dp(8))
            }
            val pillRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                background = UiStyle.roundedStrokeDp(
                    this@MainActivity, CARD, UiStyle.BORDER_SUBTLE,
                    radius = 999, strokeWidthDp = 1f
                )
                elevation = dp(1).toFloat()
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
                setPadding(dp(10), dp(2), dp(6), dp(2))
                addressView.background = null
                addressView.textSize = 15f
                addressView.setPadding(dp(6), dp(12), dp(12), dp(12))
                addView(lockView)
                addView(addressView)
            }
            reloadButton.layoutParams =
                LinearLayout.LayoutParams(dp(52), dp(52))
            omniRow.addView(pillRow)
            omniRow.addView(reloadButton)
            topBar.addView(omniRow)
            topBar.addView(View(this).apply {
                setBackgroundColor(UiStyle.BORDER_SUBTLE)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
                )
            })
            for (button in listOf(backButton, forwardButton, tabsButton,
                shieldButton, menuButton)) {
                button.layoutParams = LinearLayout.LayoutParams(
                    0, dp(52), 1f
                ).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
                if (button === tabsButton) {
                    button.gravity = Gravity.CENTER
                    button.setPadding(0, 0, 0, 0)
                } else {
                    // Center top drawable (22dp) inside 52dp height.
                    button.gravity = Gravity.CENTER_HORIZONTAL
                    button.setPadding(0, dp(15), 0, 0)
                }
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
            progressTintList = ColorStateList.valueOf(ACCENT2)
            progressBackgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP
            ).apply {
                if (!isTv) topMargin = dp(56)
            }
            visibility = View.GONE
        }
        if (isTv) {
            browserContainer.addView(progressBar)
        } else {
            progressBar.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(2)
            )
            topBar.addView(progressBar)
        }

        streamChip = Button(this).apply {
            text = "Play in player"
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = UiFonts.mediumOrDefault()
            isAllCaps = false
            stateListAnimator = null
            setCompoundDrawables(
                UiStyle.icon(this@MainActivity, R.drawable.ic_play, Color.WHITE, 18),
                null, null, null
            )
            compoundDrawablePadding = dp(8)
            background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_focused),
                    rounded(UiStyle.ACCENT_BRIGHT, Color.WHITE, radius = 999)
                )
                addState(intArrayOf(), rounded(ACCENT, radius = 999))
            }
            elevation = dp(14).toFloat()
            setPadding(dp(24), dp(12), dp(26), dp(12))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(if (isTv) 40 else 80) }
            visibility = View.GONE
            if (isTv) focusScale(this, 1.06f)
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
            val r = dp(24).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                // TV drawer rounds left edge; phone bottom sheet rounds top edge.
                cornerRadii = if (isTv) {
                    floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
                } else {
                    floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                }
                setColor(UiStyle.SURFACE)
                setStroke(dp(1), UiStyle.BORDER)
            }
            elevation = dp(24).toFloat()
            layoutParams = if (isTv) {
                setPadding(dp(28), dp(30), dp(28), dp(24))
                FrameLayout.LayoutParams(
                    dp(440),
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.END
                )
            } else {
                // Phone: bottom sheet, thumb-reachable.
                setPadding(dp(20), dp(10), dp(20), dp(14))
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (resources.displayMetrics.heightPixels * 0.78f).toInt(),
                    Gravity.BOTTOM
                )
            }
        }
        if (!isTv) {
            // Subtle bottom-sheet grab handle.
            panelCard.addView(View(this).apply {
                background = rounded(UiStyle.BORDER, radius = 999)
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(14)
                }
            })
        }
        panelTitle = TextView(this).apply {
            setTextColor(TEXT)
            textSize = if (isTv) 24f else 21f
            typeface = UiFonts.semiBoldOrDefault()
            letterSpacing = -0.01f
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        panelSubtitle = TextView(this).apply {
            setTextColor(MUTED)
            textSize = 13f
            setPadding(0, dp(4), 0, dp(14))
        }
        val panelDivider = View(this).apply {
            setBackgroundColor(UiStyle.BORDER_SUBTLE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply { bottomMargin = dp(10) }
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
            setPadding(0, dp(14), 0, 0)
            if (isTv) {
                addView(keyChip("Back", "close"))
                addView(keyChip("D-pad + OK", "choose"))
            } else {
                visibility = View.GONE
            }
        }
        panelCard.addView(panelTitle)
        panelCard.addView(panelSubtitle)
        panelCard.addView(panelDivider)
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
        buildTabManager()
        buildAddressEditor()
        root.addView(
            tabManagerContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            addressEditorContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(playerContainer)
        root.addView(fullscreenContainer)
        if (!isTv) {
            root.setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                    )
                    insetTop = bars.top
                    insetBottom = bars.bottom
                    insetLeft = bars.left
                    insetRight = bars.right
                } else {
                    @Suppress("DEPRECATION")
                    insetTop = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    insetBottom = insets.systemWindowInsetBottom
                    @Suppress("DEPRECATION")
                    insetLeft = insets.systemWindowInsetLeft
                    @Suppress("DEPRECATION")
                    insetRight = insets.systemWindowInsetRight
                }
                applyPhoneInsets()
                insets
            }
        }
        setContentView(root)
    }

    private fun applyPhoneInsets() {
        homeContainer.setPadding(
            dp(20) + insetLeft, dp(16) + insetTop,
            dp(20) + insetRight, dp(14) + insetBottom
        )
        topBar.setPadding(insetLeft, insetTop, insetRight, 0)
        bottomBar.setPadding(
            dp(6) + insetLeft, dp(4),
            dp(6) + insetRight, dp(4) + insetBottom
        )
        panelCard.setPadding(
            dp(20) + insetLeft, dp(10),
            dp(20) + insetRight, dp(14) + insetBottom
        )
        applyChromeFraction()
        if (::tabManagerContainer.isInitialized) {
            tabManagerContainer.setPadding(
                insetLeft, insetTop, insetRight, insetBottom
            )
        }
        if (::addressEditorContainer.isInitialized) {
            addressEditorContainer.setPadding(
                insetLeft, insetTop, insetRight, 0
            )
        }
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
                0x1F38E1FF, 0x0038E1FF, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = RadialGradient(
                w * 0.08f, h * 1.15f, w * 0.7f,
                0x14FFB199, 0x00FFB199, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
        }
    }

    // ---- Phone chrome auto-hide -------------------------------------------

    private val chromeGuarded: Boolean
        get() = isTv || !browsing || panelVisible || player.isActive ||
            fullscreenView != null || findControlsOpen ||
            (::addressEditorContainer.isInitialized &&
                addressEditorContainer.visibility == View.VISIBLE) ||
            (::tabManagerContainer.isInitialized &&
                tabManagerContainer.visibility == View.VISIBLE)

    /** Position chrome + content for [chromeFraction] (0 shown, 1 hidden).
     *  Content margins shrink in sync, so the page grows smoothly into
     *  the freed space instead of jumping (Chrome-style viewport resize). */
    private fun applyChromeFraction() {
        if (isTv) return
        val f = chromeFraction
        val topH = if (topBar.height > 0) topBar.height else insetTop + dp(58)
        val bottomH = if (bottomBar.height > 0) bottomBar.height else insetBottom + dp(60)
        topBar.translationY = -topH * f
        bottomBar.translationY = bottomH * f
        topBar.visibility = if (f >= 1f) View.INVISIBLE else View.VISIBLE
        bottomBar.visibility = if (f >= 1f) View.INVISIBLE else View.VISIBLE
        if (progressBar.layoutParams is FrameLayout.LayoutParams) {
            (progressBar.layoutParams as FrameLayout.LayoutParams).topMargin =
                insetTop + (dp(56) * (1f - f)).toInt()
            progressBar.requestLayout()
        }
        (streamChip.layoutParams as FrameLayout.LayoutParams).bottomMargin =
            insetBottom + dp(24) + (dp(48) * (1f - f)).toInt()
        streamChip.requestLayout()
        if (::webView.isInitialized) {
            (webView.layoutParams as FrameLayout.LayoutParams).apply {
                topMargin = insetTop + (dp(58) * (1f - f)).toInt()
                bottomMargin = insetBottom + (dp(60) * (1f - f)).toInt()
            }
            webView.requestLayout()
        }
    }

    private fun setChromeVisible(visible: Boolean, animate: Boolean = true) {
        if (isTv) return
        chromeVisible = visible
        chromeScrollAccum = 0
        val target = if (visible) 0f else 1f
        chromeAnimator?.cancel()
        if (!animate || chromeFraction == target) {
            chromeFraction = target
            applyChromeFraction()
            return
        }
        chromeAnimator = ValueAnimator.ofFloat(chromeFraction, target).apply {
            duration = 220
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener {
                chromeFraction = it.animatedValue as Float
                applyChromeFraction()
            }
            start()
        }
    }

    /** Feed a scroll delta (positive = scrolled down) into the policy. */
    private fun onPhoneScroll(dy: Int) {
        if (chromeGuarded) return
        chromeScrollAccum += dy
        val next = ChromeHidePolicy.nextVisible(
            chromeVisible, chromeScrollAccum, webView.scrollY
        )
        if (next != chromeVisible) setChromeVisible(next)
        else if (webView.scrollY <= 0 && !chromeVisible) setChromeVisible(true)
    }

    // ---- Fullscreen orientation + true immersive (phone) -------------------

    private fun applyImmersive(on: Boolean) {
        if (isTv) return
        val window = window
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = if (on) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                }
            }
        }
        if (on) {
            window.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(Color.BLACK)
            )
            window.statusBarColor = Color.BLACK
            window.navigationBarColor = Color.BLACK
        } else {
            window.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(BG)
            )
            window.statusBarColor = BG
            window.navigationBarColor = BG
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(!on)
            window.insetsController?.let { controller ->
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (on) {
                    controller.hide(WindowInsets.Type.systemBars())
                } else {
                    controller.show(WindowInsets.Type.systemBars())
                }
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (on) {
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            } else {
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            }
        }
        immersiveActive = on
    }

    /** Enter video fullscreen: immersive + orientation from aspect.
     *  Saves the previous orientation exactly once. TV: no-op. */
    private fun enterVideoOrientation(videoWidth: Int, videoHeight: Int) {
        if (isTv) return
        if (savedOrientation == null) savedOrientation = requestedOrientation
        applyImmersive(true)
        setChromeVisible(false, animate = false)
        when (OrientationPolicy.forVideo(videoWidth, videoHeight)) {
            OrientationPolicy.Choice.SENSOR_LANDSCAPE ->
                requestedOrientation =
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            OrientationPolicy.Choice.SENSOR_PORTRAIT ->
                requestedOrientation =
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            OrientationPolicy.Choice.KEEP -> {
                // Unknown/square aspect: movies are usually landscape,
                // but never force a possibly-portrait video sideways
                // on a guess. Immersive still applies.
            }
        }
    }

    /** Exit: restore bars, cutout, window colours, orientation, chrome. */
    private fun exitVideoOrientation() {
        if (isTv) return
        applyImmersive(false)
        savedOrientation?.let { requestedOrientation = it }
        savedOrientation = null
        if (browsing) setChromeVisible(true, animate = false)
        // Insets re-apply via the root listener once bars return.
        root.requestApplyInsets()
    }

    // ---- Tab session (theme recreate) + snapshots ---------------------------

    private fun restoreSession(
        session: Triple<List<SavedTab>, Int, Boolean>,
        openCurrent: Boolean
    ) {
        tabs.clear()
        tabs.addAll(session.first.map { Tab(it.url, it.title, it.incognito) })
        currentTab = session.second
        if (openCurrent && session.third) {
            val url = tabs[currentTab].url
            if (url == "about:blank") showHome() else openUrl(url)
        } else if (openCurrent) {
            showHome()
        }
        updateShieldButton()
    }

    private fun captureTabSnapshot() {
        if (isTv || !browsing || !::webView.isInitialized) return
        if (webView.width <= 0 || webView.height <= 0) return
        try {
            val scale = 360f / webView.width
            val bmp = Bitmap.createBitmap(
                360, (webView.height * scale).toInt().coerceIn(120, 640),
                Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(bmp)
            canvas.scale(scale, scale)
            webView.draw(canvas)
            tabs.getOrNull(currentTab)?.snapshot = bmp
            // Bound thumbnail memory: keep at most 12 snapshots
            // (360x<=640 ARGB ~0.9MB worst each), recycle the rest.
            var kept = 0
            for (i in tabs.indices.reversed()) {
                val snap = tabs[i].snapshot ?: continue
                if (++kept > 12 && i != currentTab) {
                    tabs[i].snapshot = null
                    if (!snap.isRecycled) snap.recycle()
                }
            }
        } catch (e: Throwable) {
            // Thumbnail is cosmetic; never break navigation for it.
        }
    }

    private fun newTab(incognito: Boolean) {
        if (browsing) {
            captureTabSnapshot()
            webView.url?.let { tabs[currentTab].url = it }
        }
        tabs.add(
            Tab(
                "about:blank",
                if (incognito) "Private" else "Home",
                incognito = incognito
            )
        )
        currentTab = tabs.lastIndex
        hideTabManager()
        showHome()
        updateShieldButton()
        if (incognito) {
            Toast.makeText(
                this,
                "Private tab: no history, no cache. Cookies are still " +
                    "shared (WebView limit).",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    // ---- Chrome-like tab manager (phone) ------------------------------------

    private fun buildTabManager() {
        tabManagerContainer = FrameLayout(this).apply {
            setBackgroundColor(BG)
            visibility = View.GONE
            isClickable = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(12), dp(10))
        }
        // Chrome-style: big accent New Tab button top-left.
        val newTabBtn = barButton(
            iconRes = R.drawable.ic_plus, iconTint = UiStyle.ON_ACCENT, iconSizeDp = 24
        ) { newTab(incognito = false) }
        newTabBtn.contentDescription = "New tab"
        newTabBtn.background = UiStyle.roundedStrokeDp(
            this, ACCENT, ACCENT, radius = 18, strokeWidthDp = 0f
        )
        newTabBtn.layoutParams = LinearLayout.LayoutParams(dp(64), dp(56))
        // Centre pill: tab count + grid icon.
        val countPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = UiStyle.roundedStrokeDp(
                this@MainActivity, UiStyle.SURFACE, UiStyle.BORDER_SUBTLE,
                radius = 999, strokeWidthDp = 1f
            )
            setPadding(dp(18), dp(10), dp(18), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(14), 0, dp(14), 0) }
        }
        tabManagerTitle = TextView(this).apply {
            setTextColor(TEXT)
            textSize = 17f
            typeface = UiFonts.semiBoldOrDefault()
            setPadding(0, 0, dp(8), 0)
        }
        countPill.addView(tabManagerTitle)
        countPill.addView(ImageView(this).apply {
            setImageDrawable(UiStyle.icon(this@MainActivity, R.drawable.ic_grid, MUTED, 20))
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
        })
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val overflowBtn = barButton(
            iconRes = R.drawable.ic_overflow, iconTint = TEXT, iconSizeDp = 22
        ) { showTabOverflow() }
        overflowBtn.contentDescription = "Tab options"
        overflowBtn.layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
        header.addView(newTabBtn)
        header.addView(countPill)
        header.addView(spacer)
        header.addView(overflowBtn)
        // Search your tabs pill.
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyle.roundedStrokeDp(
                this@MainActivity, UiStyle.SURFACE, UiStyle.BORDER_SUBTLE,
                radius = 999, strokeWidthDp = 1f
            )
            setPadding(dp(18), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)
            ).apply { setMargins(dp(16), dp(2), dp(16), dp(8)) }
            addView(ImageView(this@MainActivity).apply {
                setImageDrawable(
                    UiStyle.icon(this@MainActivity, R.drawable.ic_search, MUTED, 20)
                )
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            })
            addView(EditText(this@MainActivity).apply {
                hint = "Search your tabs"
                setHintTextColor(MUTED)
                setTextColor(TEXT)
                textSize = 16f
                background = null
                isSingleLine = true
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                setPadding(dp(12), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun afterTextChanged(t: android.text.Editable?) {
                        tabSearchQuery = t?.toString()?.trim().orEmpty()
                        rebuildTabGrid()
                    }
                    override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun onTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
                })
            })
        }
        tabGrid = GridLayout(this).apply {
            columnCount = 2
            alignmentMode = GridLayout.ALIGN_BOUNDS
        }
        val scroll = ScrollView(this).apply {
            addView(tabGrid)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(12), dp(6), dp(12), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        column.addView(header)
        column.addView(searchRow)
        column.addView(scroll)
        tabManagerContainer.addView(column)
    }

    private val tabManagerVisible: Boolean
        get() = ::tabManagerContainer.isInitialized &&
            tabManagerContainer.visibility == View.VISIBLE

    private fun showTabManager() {
        if (isTv) {
            showTabsDialog()
            return
        }
        captureTabSnapshot()
        if (browsing) webView.url?.let { tabs[currentTab].url = it }
        rebuildTabGrid()
        tabManagerContainer.visibility = View.VISIBLE
        tabManagerContainer.alpha = 0f
        tabManagerContainer.animate().alpha(1f).setDuration(180).start()
    }

    private fun hideTabManager() {
        if (::tabManagerContainer.isInitialized) {
            tabManagerContainer.visibility = View.GONE
        }
    }

    private fun showTabOverflow() {
        val items = listOf(
            PanelItem("New private tab", iconRes = R.drawable.ic_incognito) {
                newTab(incognito = true)
            },
            PanelItem(
                if (tabPrivateOnly) "Show all tabs" else "Private tabs only",
                iconRes = R.drawable.ic_incognito
            ) {
                tabPrivateOnly = !tabPrivateOnly
                showTabManager()
            },
            PanelItem("Close all tabs", iconRes = R.drawable.ic_close,
                destructive = true) {
                tabs.clear()
                tabs.add(Tab("about:blank", "Home"))
                currentTab = 0
                hideTabManager()
                showHome()
                updateShieldButton()
            }
        )
        showPanel("Tabs", "${tabs.size} open", items)
    }

    private fun rebuildTabGrid() {
        tabManagerTitle.text = tabs.size.toString()
        tabGrid.removeAllViews()
        val widthDp = resources.displayMetrics.widthPixels /
            resources.displayMetrics.density
        val landscape = resources.configuration.orientation ==
            Configuration.ORIENTATION_LANDSCAPE
        tabGrid.columnCount = if (landscape) 3 else 2
        val cardDp = ((widthDp - 24 - tabGrid.columnCount * 16) /
            tabGrid.columnCount).toInt().coerceAtLeast(120)
        val q = tabSearchQuery.lowercase()
        var shown = 0
        tabs.forEachIndexed { index, tab ->
            if (tabPrivateOnly && !tab.incognito) return@forEachIndexed
            if (q.isNotEmpty() &&
                !tab.title.lowercase().contains(q) &&
                !Urls.hostOf(tab.url).lowercase().contains(q)
            ) return@forEachIndexed
            shown++
            tabGrid.addView(tabCard(index, tab, cardDp))
        }
        if (shown == 0) {
            tabGrid.addView(TextView(this).apply {
                text = if (q.isNotEmpty()) "No tabs match \"$tabSearchQuery\""
                else "No private tabs"
                setTextColor(MUTED)
                textSize = 15f
                gravity = Gravity.CENTER
                setPadding(dp(20), dp(48), dp(20), dp(20))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = dp(cardDp * 2 + 16)
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
            })
        }
        UiFonts.apply(tabGrid)
    }

    private fun tabCard(index: Int, tab: Tab, cardDp: Int): View {
        val current = index == currentTab
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.roundedStrokeDp(
                this@MainActivity,
                if (current) UiStyle.CARD_FOCUS
                else if (tab.incognito) UiStyle.SURFACE else CARD,
                if (current) ACCENT else UiStyle.BORDER,
                radius = 24,
                strokeWidthDp = if (current) 2f else 1f
            )
            elevation = dp(3).toFloat()
            layoutParams = GridLayout.LayoutParams().apply {
                width = dp(cardDp)
                height = dp(196)
                setMargins(dp(8), dp(8), dp(8), dp(8))
            }
            contentDescription =
                "Tab ${index + 1}: ${tab.title.ifBlank { Urls.hostOf(tab.url) }}" +
                    if (tab.incognito) " (private)" else ""
        }
        // Header row: favicon, host, close X (48dp target).
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(2), dp(2))
        }
        val favicon = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
            setImageDrawable(
                UiStyle.icon(
                    this@MainActivity,
                    if (tab.incognito) R.drawable.ic_incognito
                    else R.drawable.ic_search,
                    MUTED, 18
                )
            )
        }
        if (!tab.incognito && tab.url != "about:blank") {
            Favicons.load(this, Urls.hostOf(tab.url), favicon)
        }
        val host = TextView(this).apply {
            text = when {
                tab.incognito -> "Private"
                tab.url == "about:blank" -> "Home"
                else -> Urls.hostOf(tab.url).removePrefix("www.")
            }
            setTextColor(if (tab.incognito) ACCENT else MUTED)
            textSize = 12.5f
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        val close = barButton(
            iconRes = R.drawable.ic_close, iconTint = MUTED, iconSizeDp = 18
        ) { closeTabAt(index, fromManager = true) }
        close.contentDescription = "Close tab ${index + 1}"
        close.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        head.addView(favicon)
        head.addView(host)
        head.addView(close)
        card.addView(head)
        val title = TextView(this).apply {
            text = tab.title.ifBlank {
                if (tab.url == "about:blank") "New tab"
                else Urls.hostOf(tab.url)
            }
            setTextColor(TEXT)
            textSize = 14.5f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12), 0, dp(12), dp(8))
        }
        card.addView(title)
        // Snapshot or letter placeholder. Only the live tab is ever
        // rendered; this is a cached bitmap, not another WebView.
        val preview = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ).apply { setMargins(dp(10), 0, dp(10), dp(10)) }
            background = UiStyle.roundedStrokeDp(
                this@MainActivity, UiStyle.SURFACE, UiStyle.BORDER_SUBTLE,
                radius = 12, strokeWidthDp = 1f
            )
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(
                        0, 0, view.width, view.height, dp(12).toFloat()
                    )
                }
            }
        }
        val snapshot = tab.snapshot
        if (snapshot != null && !snapshot.isRecycled) {
            preview.addView(ImageView(this).apply {
                setImageBitmap(snapshot)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            })
        } else {
            preview.addView(TextView(this).apply {
                text = tab.title.take(1).uppercase()
                    .ifBlank { "T" }
                setTextColor(MUTED)
                textSize = 34f
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            })
        }
        if (current) {
            preview.addView(pill("Current", UiStyle.GREEN_BG, GREEN).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.START
                ).apply { setMargins(dp(8), 0, 0, dp(8)) }
            })
        }
        card.addView(preview)
        // Tap to switch; horizontal swipe dismisses (Chrome-like).
        var downX = 0f
        var downY = 0f
        var swiping = false
        card.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY; swiping = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!swiping && kotlin.math.abs(dx) > dp(24) &&
                        kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f
                    ) {
                        swiping = true
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (swiping) {
                        view.translationX = dx
                        view.alpha = 1f - (kotlin.math.abs(dx) /
                            (view.width * 1.2f)).coerceIn(0f, 0.7f)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - downX
                    when {
                        swiping && kotlin.math.abs(dx) > view.width * 0.35f -> {
                            view.animate()
                                .translationX(
                                    if (dx > 0) view.width.toFloat()
                                    else -view.width.toFloat()
                                )
                                .alpha(0f).setDuration(160)
                                .withEndAction {
                                    closeTabAt(index, fromManager = true)
                                }.start()
                        }
                        swiping -> view.animate().translationX(0f).alpha(1f)
                            .setDuration(160).start()
                        else -> {
                            hideTabManager()
                            switchToTab(index)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.animate().translationX(0f).alpha(1f)
                        .setDuration(160).start()
                    true
                }
                else -> false
            }
        }
        return card
    }

    // ---- Address editor with local suggestions (phone) -----------------------

    private fun buildAddressEditor() {
        addressEditorContainer = FrameLayout(this).apply {
            setBackgroundColor(0x99000000.toInt())
            visibility = View.GONE
            isClickable = true
            setOnClickListener { hideAddressEditor() }
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiStyle.SURFACE)
            elevation = dp(8).toFloat()
            setPadding(dp(12), dp(10), dp(8), dp(8))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
            isClickable = true
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        addressInput = EditText(this).apply {
            hint = "Search or type an address"
            setHintTextColor(MUTED)
            setTextColor(TEXT)
            textSize = 16.5f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            background = UiStyle.roundedStrokeDp(
                this@MainActivity, CARD, ACCENT, radius = 999, strokeWidthDp = 1.5f
            )
            setPadding(dp(20), dp(13), dp(52), dp(13))
            if (Build.VERSION.SDK_INT >= 29) {
                setTextCursorDrawable(GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(ACCENT)
                    setSize(dp(2), dp(20))
                })
            }
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    submitAddressInput()
                    true
                } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?, a: Int, b: Int, c: Int
                ) {}
                override fun onTextChanged(
                    s: CharSequence?, a: Int, b: Int, c: Int
                ) { refreshSuggestions(s?.toString() ?: "") }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        val cancel = TextView(this).apply {
            text = "Cancel"
            setTextColor(ACCENT)
            textSize = 15f
            typeface = UiFonts.mediumOrDefault()
            gravity = Gravity.CENTER
            minimumHeight = dp(52)
            setPadding(dp(10), 0, dp(10), 0)
            isClickable = true
            contentDescription = "Cancel editing address"
            setOnClickListener { hideAddressEditor() }
        }
        // Clear (x) lives inside the pill, shown only with text.
        val clearBtn = barButton(
            iconRes = R.drawable.ic_close, iconTint = MUTED, iconSizeDp = 18
        ) {
            addressInput.setText("")
            addressInput.requestFocus()
        }
        clearBtn.contentDescription = "Clear address"
        clearBtn.layoutParams = FrameLayout.LayoutParams(
            dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL
        ).apply { marginEnd = dp(2) }
        clearBtn.visibility = View.GONE
        addressInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                clearBtn.visibility =
                    if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        val pillFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            )
            addView(addressInput)
            addView(clearBtn)
        }
        row.addView(pillFrame)
        row.addView(cancel)
        suggestionRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        sheet.addView(row)
        sheet.addView(suggestionRows)
        addressEditorContainer.addView(sheet)
    }

    private fun refreshSuggestions(query: String) {
        if (!::suggestionRows.isInitialized) return
        suggestionRows.removeAllViews()
        // Private tabs get no history suggestions.
        val history = if (currentTabIncognito) emptyList()
        else store.history().map { it.title to it.url }
        val bookmarks = store.bookmarks().map { it.title to it.url }
        for ((title, url) in SuggestionPolicy.suggest(query, bookmarks, history)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                minimumHeight = dp(56)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = UiStyle.focusableBackground(
                    this@MainActivity, radius = 12,
                    normalFill = Color.TRANSPARENT,
                    normalStroke = Color.TRANSPARENT,
                    focusFill = CARD_FOCUS, focusStroke = ACCENT
                )
                isClickable = true
                setOnClickListener {
                    hideAddressEditor()
                    openUrl(url)
                }
                val favicon = ImageView(this@MainActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
                    setImageDrawable(
                        UiStyle.icon(
                            this@MainActivity, R.drawable.ic_search, MUTED, 18
                        )
                    )
                }
                Favicons.load(this@MainActivity, Urls.hostOf(url), favicon)
                addView(favicon)
                addView(LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                    addView(TextView(this@MainActivity).apply {
                        text = title.ifBlank { Urls.hostOf(url) }
                        setTextColor(TEXT)
                        textSize = 15f
                        setSingleLine(true)
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(TextView(this@MainActivity).apply {
                        text = Urls.hostOf(url).removePrefix("www.")
                        setTextColor(MUTED)
                        textSize = 12.5f
                        setSingleLine(true)
                    })
                })
            }
            suggestionRows.addView(row)
        }
        UiFonts.apply(suggestionRows)
    }

    private fun showAddressEditor() {
        if (isTv) {
            showAddressDialog()
            return
        }
        setChromeVisible(true, animate = false)
        addressInput.setText(webView.url ?: currentPageUrl)
        addressInput.selectAll()
        refreshSuggestions("")
        addressEditorContainer.visibility = View.VISIBLE
        // Search expand: sheet settles down, field grows to full width.
        val sheet = addressEditorContainer.getChildAt(0)
        sheet.translationY = -dp(16).toFloat()
        sheet.alpha = 0f
        sheet.animate().translationY(0f).alpha(1f).setDuration(200).start()
        addressInput.scaleX = 0.97f
        addressInput.animate().scaleX(1f).setDuration(200).start()
        addressInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE)
            as? InputMethodManager
        addressInput.post {
            imm?.showSoftInput(addressInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideAddressEditor() {
        if (!::addressEditorContainer.isInitialized) return
        addressEditorContainer.visibility = View.GONE
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE)
            as? InputMethodManager
        imm?.hideSoftInputFromWindow(addressInput.windowToken, 0)
    }

    private val addressEditorVisible: Boolean
        get() = ::addressEditorContainer.isInitialized &&
            addressEditorContainer.visibility == View.VISIBLE

    private fun submitAddressInput() {
        val text = addressInput.text.toString()
        hideAddressEditor()
        if (text.isNotBlank()) {
            openUrl(Urls.normalize(text, store.searchEngine))
        }
    }

    // ---- Long-press link/image menu (phone) -----------------------------------

    private fun installLongPressMenu() {
        if (isTv) return
        webView.setOnLongClickListener {
            val hit = webView.hitTestResult
            val extra = hit.extra
            val isImage = hit.type == WebView.HitTestResult.IMAGE_TYPE ||
                hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
            val isLink = hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
            if (extra.isNullOrBlank() || (!isLink && !isImage)) {
                false
            } else {
                val url = extra
                val items = mutableListOf<PanelItem>()
                if (isLink) {
                    items.add(PanelItem("Open in new tab") { openInNewTab(url) })
                    items.add(PanelItem("Open in private tab") {
                        captureTabSnapshot()
                        tabs.add(Tab(url, Urls.hostOf(url), incognito = true))
                        currentTab = tabs.lastIndex
                        openUrl(url)
                    })
                    items.add(PanelItem("Copy link") {
                        copyToClipboard("link", url)
                    })
                    items.add(PanelItem("Share link…") { shareText(url) })
                }
                if (isImage) {
                    items.add(PanelItem("Download image") {
                        startDownload(url, webView.settings.userAgentString, null, null)
                    })
                    items.add(PanelItem("Open image in new tab") {
                        openInNewTab(url)
                    })
                    if (!isLink) {
                        items.add(PanelItem("Copy image link") {
                            copyToClipboard("image link", url)
                        })
                    }
                }
                showPanel(Urls.hostOf(url), url, items)
                true
            }
        }
    }

    private fun copyToClipboard(label: String, text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE)
            as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    private fun shareText(text: String) {
        try {
            startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    },
                    "Share"
                )
            )
        } catch (e: Throwable) {
            Toast.makeText(this, "No app to share with", Toast.LENGTH_SHORT).show()
        }
    }

    // ---- Homepage --------------------------------------------------------------

    private fun showHome() {
        browsing = false
        stopCursorLoop()
        cursorMode = false
        if (::cursorView.isInitialized) cursorView.visibility = View.GONE
        handler.removeCallbacks(autoPlayerCheck)
        delayedCosmeticPass?.let { handler.removeCallbacks(it) }
        if (::webView.isInitialized && !player.isActive) {
            webView.onPause()
        }
        browserContainer.visibility = View.GONE
        homeContainer.visibility = View.VISIBLE
        if (!isTv) setChromeVisible(true, animate = false)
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
            homeShieldPill.text = if (!isTv && AdBlocker.state != AdBlocker.State.FAILED) "Shield on" else when (AdBlocker.state) {
                AdBlocker.State.READY -> "Shield on · ${AdBlocker.ruleCount} rules"
                AdBlocker.State.WARMING -> "Shield on · warming up"
                AdBlocker.State.FAILED -> "Shield on · fallback only"
                AdBlocker.State.NOT_STARTED -> "Shield on"
            }
            homeShieldPill.setTextColor(GREEN)
            homeShieldPill.background = UiStyle.roundedStrokeDp(
                this, UiStyle.GREEN_BG, 0xFF1E4D31.toInt(), radius = 999, strokeWidthDp = 1f
            )
        } else {
            homeShieldPill.text = "Shield off"
            homeShieldPill.setTextColor(UiStyle.DANGER)
            homeShieldPill.background = UiStyle.roundedStrokeDp(
                this, UiStyle.DANGER_BG, 0xFF54282A.toInt(), radius = 999, strokeWidthDp = 1f
            )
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
                // 4 wide cinematic cards fitted inside homepage padding without clipping.
                val available = (widthDp - 128 - 64).toInt()
                val tileDp = (available / 4).coerceAtMost(280).coerceAtLeast(110)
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
                val available = (widthDp - 40 - 32).toInt()
                val tileDp = (available / 4).coerceAtMost(110).coerceAtLeast(56)
                width = dp(tileDp)
                height = dp(104)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
        }
        focusScale(this, 1.04f)
    }

    /** Rounded-square well that holds a favicon, letter behind as fallback. */
    private fun iconWell(letter: String, colors: IntArray, iconRes: Int? = null): FrameLayout {
        val wellSize = dp(if (isTv) 58 else 52)
        val radiusPx = dp(14).toFloat()
        val well = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, colors
            ).apply { cornerRadius = radiusPx }
            layoutParams = LinearLayout.LayoutParams(wellSize, wellSize)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                }
            }
        }
        if (iconRes != null) {
            well.addView(ImageView(this).apply {
                setImageDrawable(UiStyle.icon(this@MainActivity, iconRes, TEXT_SECONDARY, 26))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
            })
        } else {
            well.addView(TextView(this).apply {
                text = letter
                setTextColor(Color.WHITE)
                textSize = if (isTv) 24f else 21f
                typeface = UiFonts.semiBoldOrDefault()
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            })
        }
        val favicon = ImageView(this).apply {
            visibility = View.GONE
            scaleType = ImageView.ScaleType.CENTER_CROP
            val innerPx = dp(if (isTv) 42 else 36)
            layoutParams = FrameLayout.LayoutParams(innerPx, innerPx, Gravity.CENTER)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(10).toFloat())
                }
            }
        }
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
                setTextColor(TEXT)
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
                setTextColor(TEXT)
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
        val well = iconWell("", intArrayOf(0xFF232C47.toInt(), 0xFF1B2340.toInt()), iconRes = R.drawable.ic_plus)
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
        webView.settings.textZoom = store.textZoom
        webView.onResume()
        webView.loadUrl(url)
        if (!isTv) setChromeVisible(true, animate = false)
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
        if (!isTv) {
            shieldButton.text = ""
            shieldButton.setCompoundDrawables(
                null,
                UiStyle.icon(
                    this,
                    if (on) R.drawable.ic_shield_on else R.drawable.ic_shield_off,
                    if (on) GREEN else UiStyle.DANGER,
                    22
                ),
                null, null
            )
            shieldButton.background = UiStyle.focusableBackground(
                this, radius = 12,
                normalFill = Color.TRANSPARENT, normalStroke = Color.TRANSPARENT,
                focusFill = CARD_FOCUS, focusStroke = ACCENT
            )
            forwardButton.isEnabled = webView.canGoForward()
            forwardButton.alpha = if (webView.canGoForward()) 1f else 0.3f
            val (lockIcon, lockTint, lockDesc) = when {
                currentTabIncognito -> Triple(R.drawable.ic_incognito, ACCENT_BRIGHT, "Private tab")
                currentPageUrl.startsWith("https://") -> Triple(R.drawable.ic_lock, GREEN, "Secure connection")
                else -> Triple(R.drawable.ic_warning, UiStyle.WARN, "Not secure")
            }
            lockView.setImageDrawable(UiStyle.icon(this, lockIcon, lockTint, 16))
            lockView.contentDescription = lockDesc
            tabsButton.text = "${tabs.size}"
            tabsButton.textSize = 11f
            tabsButton.setTextColor(TEXT)
            tabsButton.setCompoundDrawables(null, null, null, null)
            val badgeBox = UiStyle.roundedStrokeDp(
                this, Color.TRANSPARENT, TEXT_SECONDARY, radius = 6, strokeWidthDp = 1.6f
            )
            tabsButton.background = android.graphics.drawable.LayerDrawable(arrayOf(badgeBox)).apply {
                val box = dp(22)
                setLayerSize(0, box, box)
                setLayerGravity(0, Gravity.CENTER)
            }
            // Private tab is visually distinct everywhere: chrome bars
            // take the surface tint + accent edge, not the normal fill.
            val chromeFill = if (currentTabIncognito) CARD_FOCUS else UiStyle.SURFACE
            val chromeEdge = if (currentTabIncognito) ACCENT else UiStyle.BORDER_SUBTLE
            topBar.setBackgroundColor(chromeFill)
            bottomBar.background = UiStyle.roundedStrokeDp(
                this, chromeFill, chromeEdge, radius = 0, strokeWidthDp = 0.75f
            )
        } else {
            shieldButton.text = when {
                !store.shieldEnabled -> "Shield off"
                store.shieldOffFor(currentSite()) -> "Shield off · site"
                else -> "Shield on"
            }
            shieldButton.setCompoundDrawables(
                UiStyle.icon(
                    this,
                    if (on) R.drawable.ic_shield_on else R.drawable.ic_shield_off,
                    if (on) GREEN else UiStyle.DANGER,
                    18
                ),
                null, null, null
            )
            shieldButton.compoundDrawablePadding = dp(6)
            shieldButton.setTextColor(if (on) GREEN else UiStyle.DANGER)
            shieldButton.background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_focused),
                    rounded(CARD_FOCUS, ACCENT, radius = 999)
                )
                addState(
                    intArrayOf(),
                    rounded(
                        if (on) UiStyle.GREEN_BG else UiStyle.DANGER_BG,
                        radius = 999
                    )
                )
            }
            tabsButton.text = "Tabs (${tabs.size})"
        }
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
        if (!isTv) setChromeVisible(true)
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
                // Leave room for the always-visible phone chrome + insets.
                topMargin = insetTop + dp(58)
                bottomMargin = insetBottom + dp(60)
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
        if (!isTv) {
            var lastScrollY = 0
            webView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
                val dy = scrollY - lastScrollY
                lastScrollY = scrollY
                if (dy != 0) onPhoneScroll(dy)
            }
            installLongPressMenu()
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
            webView.settings.cacheMode = if (currentTabIncognito) {
                WebSettings.LOAD_NO_CACHE
            } else {
                WebSettings.LOAD_DEFAULT
            }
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
                "Page renderer restarted, reloading",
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
            // tel:, intent:, market: etc. require a user gesture so ad scripts cannot hijack the TV.
            if (!request.hasGesture()) return true
            return try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                true
            } catch (e: Exception) {
                true
            }
        }

        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            currentPageUrl = url
            currentPageTitle = ""
            blockedOnPage.set(0)
            popupsBlockedOnPage.set(0)
            AdBlocker.retryIfFailed(this@MainActivity, store)
            streamCandidate = null
            dismissedCandidates.clear()
            autoOpenedCandidates.clear()
            fullscreenIntentAt = 0L
            handler.removeCallbacks(autoPlayerCheck)
            delayedCosmeticPass?.let { handler.removeCallbacks(it) }
            streamChip.visibility = View.GONE
            applyNavigationModeForPage(url)
            errorDialogShownFor = null
            // Popup/overlay guard as early as WebView lets us inject,
            // before most page scripts run; re-injected on finish.
            injectAdGuard(url)
            addressView.text = formatAddress(url)
            tabs[currentTab].url = url
            progressBar.visibility = View.VISIBLE
            pageLoading = true
            showTopBar()
        }

        override fun onPageFinished(view: WebView, url: String) {
            currentPageUrl = url
            pageLoading = false
            progressBar.visibility = View.GONE
            addressView.text = formatAddress(url)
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
            // delayed cosmetic + guard pass, cancelled on navigation.
            delayedCosmeticPass?.let { handler.removeCallbacks(it) }
            val pass = Runnable {
                if (browsing && currentPageUrl == url) {
                    injectAdGuard(url)
                    injectCosmeticFilters(url)
                }
            }
            delayedCosmeticPass = pass
            handler.postDelayed(pass, 3_000)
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
            val loading = newProgress in 1..99
            if (loading != pageLoading) {
                pageLoading = loading
                if (!isTv) {
                    reloadButton.setCompoundDrawables(
                        null,
                        UiStyle.icon(
                            this@MainActivity,
                            if (loading) R.drawable.ic_close
                            else R.drawable.ic_reload,
                            TEXT, 20
                        ),
                        null, null
                    )
                    reloadButton.contentDescription =
                        if (loading) "Stop loading" else "Reload"
                }
            }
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
            if (!isTv) {
                // True fullscreen: bars gone, video under the cutout,
                // orientation from the video's own aspect (queried
                // from the page; unknown aspect stays put).
                enterVideoOrientation(0, 0)
                webView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video');" +
                        "return v?(v.videoWidth+'x'+v.videoHeight):'';})()"
                ) { result ->
                    val dims = result?.trim('"')?.split("x")
                    val w = dims?.getOrNull(0)?.toIntOrNull() ?: 0
                    val h = dims?.getOrNull(1)?.toIntOrNull() ?: 0
                    if (fullscreenView != null && (w > 0 && h > 0)) {
                        enterVideoOrientation(w, h)
                    }
                }
            }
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
            var destroyed = false
            fun destroyTemp() {
                if (!destroyed) {
                    destroyed = true
                    try { temp.destroy() } catch (_: Throwable) {}
                }
            }
            // Safety cleanup if the popup never triggers shouldOverrideUrlLoading.
            handler.postDelayed({ destroyTemp() }, 5_000)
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
                    destroyTemp()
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
        exitVideoOrientation()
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
                setInterval(neutraliseOverlays,1200);
                var overlayPending=0;
                try{
                  new MutationObserver(function(){
                    if(overlayPending) return;
                    overlayPending=1;
                    setTimeout(function(){ overlayPending=0; neutraliseOverlays(); },400);
                  }).observe(document.documentElement,{childList:true,subtree:true});
                }catch(e){}
              }catch(e){}
            })();
        """.trimIndent()
        val youTubeScript = if (!isYouTube) "" else YouTubeAdPolicy.script()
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

    private fun formatAddress(url: String): String =
        if (isTv) url
        else Urls.hostOf(url).removePrefix("www.").ifBlank { url }

    private fun sniffStream(url: String, pageUrl: String) {
        val kind = Urls.streamKind(url) ?: return
        val existing = streamCandidate
        if (existing?.url == url) return
        // Prefer manifests over direct files; keep the first manifest seen.
        if (existing != null) {
            val existingIsManifest = existing.kind != Urls.StreamKind.FILE
            val newIsManifest = kind != Urls.StreamKind.FILE
            if (existingIsManifest || !newIsManifest) return
        }
        streamCandidate = StreamCandidate(
            url = url,
            kind = kind,
            pageUrl = pageUrl,
            title = currentPageTitle
        )
        runOnUiThread {
            if (browsing && !player.isActive) {
                streamChip.text = "Play in player · ${kind.name}"
                streamChip.visibility = View.VISIBLE
                if (!store.autoPlayer) {
                    Toast.makeText(
                        this,
                        "Stream found: Menu, then Play in player",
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
        if (!isTv) enterVideoOrientation(0, 0)
        player.play(candidate, webView.settings.userAgentString ?: DESKTOP_UA, cookie)
    }

    // ---- Side panel (menu / settings / tabs) -----------------------------------

    private data class PanelItem(
        val label: String,
        val value: String? = null,
        val longAction: (() -> Unit)? = null,
        val iconRes: Int? = null,
        val section: String? = null,
        val description: String? = null,
        val destructive: Boolean = false,
        val chevron: Boolean = false,
        val action: () -> Unit
    )

    private fun showPanel(
        title: String, subtitle: String, items: List<PanelItem>,
        cards: Boolean = false
    ) {
        stopCursorLoop()
        // Origin-aware: TV panel grows from right edge, phone sheet from bottom.
        panelCard.pivotX = if (isTv) panelCard.width.toFloat() else panelCard.width / 2f
        panelCard.pivotY = panelCard.height.toFloat()
        panelCard.scaleX = 0.96f; panelCard.scaleY = 0.96f; panelCard.alpha = 0f
        panelCard.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180).start()
        suppressCenterUp = false
        pendingOkDownAt = 0L
        panelTitle.text = title
        panelSubtitle.text = subtitle
        panelRows.removeAllViews()
        var firstRow: View? = null
        var lastSection: String? = null
        // Settings cards mode: one solid rounded card per section,
        // title inside card top, hairline dividers between rows.
        var card: LinearLayout? = null
        var rowsInCard = 0
        for (item in items) {
            if (item.section != null && item.section != lastSection) {
                lastSection = item.section
                if (cards) {
                    rowsInCard = 0
                    card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = UiStyle.roundedStrokeDp(
                            this@MainActivity, UiStyle.SURFACE,
                            UiStyle.BORDER_SUBTLE, radius = 18, strokeWidthDp = 1f
                        )
                        setPadding(dp(6), dp(10), dp(6), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, dp(6), 0, dp(10)) }
                        addView(TextView(this@MainActivity).apply {
                            text = item.section
                            setTextColor(TEXT)
                            textSize = 13f
                            letterSpacing = 0.04f
                            typeface = UiFonts.semiBoldOrDefault()
                            setPadding(dp(12), dp(4), dp(12), dp(8))
                        })
                    }
                    panelRows.addView(card)
                } else {
                    panelRows.addView(TextView(this).apply {
                        text = item.section.uppercase()
                        setTextColor(MUTED)
                        textSize = 11.5f
                        letterSpacing = 0.14f
                        typeface = UiFonts.mediumOrDefault()
                        setPadding(dp(6), dp(16), dp(6), dp(6))
                    })
                }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                background = StateListDrawable().apply {
                    addState(
                        intArrayOf(android.R.attr.state_focused),
                        UiStyle.roundedStrokeDp(this@MainActivity, UiStyle.ROW_FOCUS, ACCENT, radius = 14, strokeWidthDp = 1.8f)
                    )
                    addState(
                        intArrayOf(android.R.attr.state_pressed),
                        UiStyle.roundedStrokeDp(this@MainActivity, UiStyle.ROW_FOCUS, ACCENT, radius = 14, strokeWidthDp = 1.4f)
                    )
                    addState(
                        intArrayOf(),
                        if (cards) android.graphics.drawable.ColorDrawable(
                            android.graphics.Color.TRANSPARENT
                        ) else UiStyle.roundedStrokeDp(
                            this@MainActivity, UiStyle.ROW_BG,
                            UiStyle.BORDER_SUBTLE, radius = 14, strokeWidthDp = 1f
                        )
                    )
                }
                if (isTv) {
                    setPadding(dp(16), dp(12), dp(14), dp(12))
                    minimumHeight = dp(56)
                } else {
                    setPadding(dp(14), dp(10), dp(12), dp(10))
                    minimumHeight = dp(56)
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, if (cards) 0 else dp(4), 0, if (cards) 0 else dp(4)) }
                focusScale(this, 1.02f)
                setOnClickListener {
                    // Toggle squash on state rows, then act.
                    if (item.value == "On" || item.value == "Off") squash(this)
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
            item.iconRes?.let { iconRes ->
                row.addView(ImageView(this).apply {
                    setImageDrawable(
                        UiStyle.icon(
                            this@MainActivity, iconRes,
                            if (item.destructive) UiStyle.DANGER else MUTED, 21
                        )
                    )
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                        .apply { marginEnd = dp(10) }
                })
            }
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                )
                addView(TextView(this@MainActivity).apply {
                    text = item.label
                    setTextColor(
                        if (item.destructive) UiStyle.DANGER else TEXT
                    )
                    textSize = 15.5f
                    setSingleLine(true)
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                item.description?.let { desc ->
                    addView(TextView(this@MainActivity).apply {
                        text = desc
                        setTextColor(MUTED)
                        textSize = 12.5f
                        setPadding(0, dp(2), dp(8), 0)
                    })
                }
            }
            row.addView(texts)
            if (item.chevron) {
                row.addView(ImageView(this).apply {
                    setImageDrawable(
                        UiStyle.icon(
                            this@MainActivity, R.drawable.ic_chevron, MUTED, 18
                        )
                    )
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
                })
            }
            if (item.value != null) {
                val (fill, color) = when (item.value) {
                    "On" -> UiStyle.GREEN_BG to GREEN
                    "Off" -> UiStyle.DANGER_BG to UiStyle.DANGER
                    else -> 0xFF1B2340.toInt() to TEXT_SECONDARY
                }
                row.addView(pill(item.value, fill, color))
            }
            if (cards && card != null) {
                if (rowsInCard > 0) {
                    card!!.addView(View(this).apply {
                        setBackgroundColor(UiStyle.BORDER_SUBTLE)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
                        ).apply { setMargins(dp(52), 0, dp(12), 0) }
                    })
                }
                rowsInCard++
                card!!.addView(row)
            } else {
                panelRows.addView(row)
            }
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
        if (findControlsOpen) {
            findControlsOpen = false
            if (::webView.isInitialized) webView.clearMatches()
        }
        if (restoreFocus && isTv) {
            if (browsing) webView.requestFocus() else searchBox.requestFocus()
        }
    }

    private val panelVisible: Boolean
        get() = panelContainer.visibility == View.VISIBLE

    // ---- Tabs (one live WebView; the rest hibernate as URL + title) ----------------

    private fun openInNewTab(url: String) {
        if (browsing) {
            captureTabSnapshot()
            webView.url?.let { tabs[currentTab].url = it }
        }
        tabs.add(Tab(url, Urls.hostOf(url)))
        currentTab = tabs.lastIndex
        openUrl(url)
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        if (index == currentTab) {
            if (!browsing && tabs[index].url != "about:blank") openUrl(tabs[index].url)
            return
        }
        if (browsing) {
            captureTabSnapshot()
            webView.url?.let { tabs[currentTab].url = it }
        }
        currentTab = index
        val target = tabs[index].url
        if (target == "about:blank") showHome() else openUrl(target)
    }

    private fun showTabsDialog() {
        if (!isTv) {
            showTabManager()
            return
        }
        val items = mutableListOf<PanelItem>()
        tabs.forEachIndexed { index, tab ->
            val label = tab.title.ifBlank { Urls.hostOf(tab.url) }
            val value = when {
                index == currentTab && tab.incognito -> "Private · Current"
                index == currentTab -> "Current"
                tab.incognito -> "Private"
                else -> Urls.hostOf(tab.url)
            }
            items.add(
                PanelItem(
                    label = label,
                    value = value,
                    longAction = { closeTabAt(index) }
                ) { switchToTab(index) }
            )
        }
        items.add(PanelItem("New tab", iconRes = R.drawable.ic_plus, section = "Tabs") {
            tabs.add(Tab("about:blank", "Home"))
            currentTab = tabs.lastIndex
            showHome()
        })
        items.add(PanelItem("New private tab", iconRes = R.drawable.ic_incognito) {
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
        items.add(PanelItem("Close current tab", iconRes = R.drawable.ic_close, destructive = true) { closeCurrentTab() })
        showPanel(
            "Tabs",
            "${tabs.size} open · only the current one uses memory" +
                if (isTv) "" else " · long-press a tab to close it",
            items
        )
    }

    private fun closeTabAt(index: Int, fromManager: Boolean = false) {
        if (index !in tabs.indices) return
        val next = TabClosePolicy.nextCurrent(tabs.size, index, currentTab)
        if (next < 0) {
            // Last tab: reset to home, never crash/exit.
            tabs[0] = Tab("about:blank", "Home")
            currentTab = 0
            hideTabManager()
            showHome()
            updateShieldButton()
            return
        }
        val wasCurrent = index == currentTab
        tabs.removeAt(index)
        currentTab = next
        updateShieldButton()
        when {
            fromManager && tabManagerVisible -> {
                // Stay in the grid like Chrome; if we closed the live
                // tab, load the neighbour behind the grid.
                if (wasCurrent) {
                    val target = tabs[currentTab].url
                    if (target == "about:blank") showHome() else openUrl(target)
                }
                rebuildTabGrid()
            }
            wasCurrent -> {
                val target = tabs[currentTab].url
                if (target == "about:blank") showHome() else openUrl(target)
            }
            panelVisible -> showTabsDialog()
        }
    }

    private fun closeCurrentTab() = closeTabAt(currentTab)

    // ---- Menu + settings -------------------------------------------------------------

    private fun showBrowserMenu() {
        AdBlocker.retryIfFailed(this, store)
        if (!browsing) {
            showSettings()
            return
        }
        val site = currentSite()
        val desktop = desktopUaDefault() != store.mobileUaFor(site)
        val items = mutableListOf<PanelItem>()
        // Page
        streamCandidate?.let {
            items.add(
                PanelItem(
                    "Play in player", it.kind.name,
                    iconRes = R.drawable.ic_play, section = "Page",
                    description = "Native player, hardware decoded"
                ) { playStreamInPlayer() }
            )
        }
        items.add(
            PanelItem(
                "Reload", iconRes = R.drawable.ic_reload,
                section = if (streamCandidate == null) "Page" else null
            ) { webView.reload() }
        )
        if (!isTv) {
            items.add(
                PanelItem("Share", iconRes = R.drawable.ic_share) {
                    shareCurrentPage()
                }
            )
            items.add(
                PanelItem("Find in page", iconRes = R.drawable.ic_find) {
                    showFindInPage()
                }
            )
        }
        items.add(
            PanelItem(
                "Desktop site", if (desktop) "On" else "Off",
                iconRes = R.drawable.ic_desktop,
                description = "Desktop layout for $site"
            ) {
                store.setMobileUaFor(site, desktop)
                applyUserAgentFor(webView.url ?: "")
                webView.reload()
            }
        )
        items.add(
            PanelItem("Bookmark this page", iconRes = R.drawable.ic_bookmark) {
                val url = webView.url ?: ""
                if (url.isNotBlank()) {
                    store.addBookmark(webView.title ?: Urls.hostOf(url), url)
                    Toast.makeText(this, "Bookmarked", Toast.LENGTH_SHORT).show()
                }
            }
        )
        // Tabs
        items.add(
            PanelItem(
                "New tab", iconRes = R.drawable.ic_plus, section = "Tabs"
            ) { newTab(incognito = false) }
        )
        items.add(
            PanelItem(
                "New private tab", iconRes = R.drawable.ic_incognito,
                description = "No history, no cache"
            ) { newTab(incognito = true) }
        )
        items.add(
            PanelItem(
                "Tab manager", "${tabs.size} open",
                iconRes = R.drawable.ic_tab, chevron = true
            ) { showTabManager() }
        )
        // Library
        items.add(
            PanelItem(
                "Bookmarks", iconRes = R.drawable.ic_bookmark,
                section = "Library", chevron = true
            ) { showBookmarksPanel() }
        )
        items.add(
            PanelItem(
                "History", iconRes = R.drawable.ic_history, chevron = true
            ) { showHistoryPanel() }
        )
        items.add(
            PanelItem(
                "Downloads", iconRes = R.drawable.ic_download, chevron = true
            ) { showDownloadsPanel() }
        )
        // Tela
        items.add(
            PanelItem(
                "Shield for $site",
                if (shieldOnForCurrentSite()) "On" else "Off",
                iconRes = if (shieldOnForCurrentSite()) {
                    R.drawable.ic_shield_on
                } else R.drawable.ic_shield_off,
                section = "Tela",
                description = "${blockedOnPage.get()} blocked on this page"
            ) { toggleShieldForCurrentSite() }
        )
        items.add(
            PanelItem(
                "VPN", if (vpn.isUp) "On" else "Off",
                iconRes = R.drawable.ic_shield_on, chevron = true,
                description = if (vpn.isUp) "WireGuard connected"
                else "WireGuard, import your own config"
            ) { showVpnPanel() }
        )
        items.add(
            PanelItem(
                "Theme", store.themeName,
                iconRes = R.drawable.ic_theme, chevron = true
            ) { showThemePicker() }
        )
        if (isTv) {
            items.add(
                PanelItem(
                    "Cursor mode", if (cursorMode) "On" else "Off",
                    iconRes = R.drawable.ic_tab,
                    description = "D-pad moves a pointer"
                ) { setCursorMode(!cursorMode) }
            )
        }
        items.add(
            PanelItem("Home", iconRes = R.drawable.ic_home) { showHome() }
        )
        items.add(
            PanelItem(
                "Settings", iconRes = R.drawable.ic_settings, chevron = true
            ) { showSettings() }
        )
        showPanel(
            webView.title ?: site,
            "$site · ${blockedOnPage.get()} blocked · " +
                "${popupsBlockedOnPage.get()} popups blocked · " +
                AdBlocker.stateLabel(),
            items
        )
    }

    private fun showHomeMenu() {
        val items = listOf(
            PanelItem(
                "New tab", iconRes = R.drawable.ic_plus, section = "Tabs"
            ) { newTab(incognito = false) },
            PanelItem(
                "New private tab", iconRes = R.drawable.ic_incognito,
                description = "No history, no cache"
            ) { newTab(incognito = true) },
            PanelItem(
                "Tab manager", "${tabs.size} open",
                iconRes = R.drawable.ic_tab, chevron = true
            ) { showTabManager() },
            PanelItem(
                "Bookmarks", iconRes = R.drawable.ic_bookmark,
                section = "Library", chevron = true
            ) { showBookmarksPanel() },
            PanelItem(
                "History", iconRes = R.drawable.ic_history, chevron = true
            ) { showHistoryPanel() },
            PanelItem(
                "Downloads", iconRes = R.drawable.ic_download, chevron = true
            ) { showDownloadsPanel() },
            PanelItem(
                "VPN", if (vpn.isUp) "On" else "Off",
                iconRes = R.drawable.ic_shield_on, section = "Tela",
                chevron = true
            ) { showVpnPanel() },
            PanelItem(
                "Theme", store.themeName,
                iconRes = R.drawable.ic_theme, chevron = true
            ) { showThemePicker() },
            PanelItem(
                "Settings", iconRes = R.drawable.ic_settings, chevron = true
            ) { showSettings() }
        )
        showPanel("Tela", AdBlocker.stateLabel(), items)
    }

    private fun showThemePicker() {
        val items = Themes.all.map { theme ->
            val selected = theme.name == store.themeName
            PanelItem(
                theme.name,
                if (selected) "Selected" else "● ● ●"
            ) {
                if (!selected) {
                    store.themeName = theme.name
                    if (browsing) {
                        webView.url?.let { tabs[currentTab].url = it }
                    }
                    store.restoreTabs = TabSession.encode(
                        tabs.map { SavedTab(it.url, it.title, it.incognito) },
                        currentTab, browsing
                    )
                    recreate()
                } else {
                    showSettings()
                }
            }
        }
        showPanel("Theme", "Applies immediately", items)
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
            // Browsing
            PanelItem(
                "Search engine", store.searchEngine.label,
                iconRes = R.drawable.ic_search, section = "Browsing",
                description = "Used when you type words, not an address"
            ) {
                val values = SearchEngine.values()
                store.searchEngine = values[(store.searchEngine.ordinal + 1) % values.size]
                searchBox.hint = "Search ${store.searchEngine.label} or type an address"
                showSettings()
            },
            PanelItem(
                "Desktop sites by default",
                if (desktopUaDefault()) "On" else "Off",
                iconRes = R.drawable.ic_desktop,
                description = "Ask sites for their desktop layout"
            ) {
                store.desktopUaDefault = !desktopUaDefault()
                showSettings()
            },
            PanelItem(
                "Text size", "${store.textZoom}%",
                iconRes = R.drawable.ic_find,
                description = "Page text scaling"
            ) {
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
                "Cursor navigation",
                if (cursorDefault()) "On" else "Off",
                iconRes = R.drawable.ic_tab,
                description = "TV remote moves a pointer"
            ) {
                store.cursorByDefault = !cursorDefault()
                if (browsing) applyNavigationModeForPage(currentPageUrl)
                showSettings()
            },
            PanelItem(
                "YouTube TV interface",
                if (youtubeTvEnabled()) "On" else "Off",
                iconRes = R.drawable.ic_play,
                description = "Leanback YouTube on the TV"
            ) {
                store.youtubeTv = !youtubeTvEnabled()
                showSettings()
            },
            // Privacy and shield
            PanelItem(
                "Ad blocking",
                if (store.shieldEnabled) "On" else "Off",
                iconRes = R.drawable.ic_shield_on,
                section = "Privacy and shield",
                description = "Ads, popups and trackers blocked"
            ) {
                store.shieldEnabled = !store.shieldEnabled
                updateShieldButton()
                if (browsing) webView.reload()
                showSettings()
            },
            PanelItem(
                "Filter lists", "Update",
                iconRes = R.drawable.ic_download,
                description = "Lists: $updated"
            ) {
                Toast.makeText(this, "Updating filter lists", Toast.LENGTH_SHORT).show()
                AdBlocker.updateNow(this, store) { ok ->
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (ok) "Filter lists updated" else "Update failed, keeping current lists",
                            Toast.LENGTH_LONG
                        ).show()
                        if (ok && panelVisible) showSettings()
                    }
                }
            },
            PanelItem(
                "Private DNS", iconRes = R.drawable.ic_lock, chevron = true,
                description = "Encrypted DNS guidance for Android"
            ) { showDnsPanel() },
            PanelItem(
                "Clear browsing data",
                iconRes = R.drawable.ic_clear, destructive = true,
                description = "Cookies, cache, history, site choices"
            ) { confirmClearData() },
            // Video
            PanelItem(
                "Auto-play in Tela player",
                if (store.autoPlayer) "On" else "Off",
                iconRes = R.drawable.ic_play, section = "Video",
                description = "Streams open in the native player"
            ) {
                store.autoPlayer = !store.autoPlayer
                showSettings()
            },
            PanelItem(
                "Video quality cap", qualityLabel,
                iconRes = R.drawable.ic_desktop,
                description = "Highest rendition the player picks"
            ) {
                store.qualityCap = when (store.qualityCap) {
                    1080 -> 720
                    720 -> 480
                    480 -> 0
                    else -> 1080
                }
                showSettings()
            },
            PanelItem(
                "Player diagnostics",
                if (store.diagnostics) "On" else "Off",
                iconRes = R.drawable.ic_find,
                description = "Buffer, codec and decoder overlay"
            ) {
                store.diagnostics = !store.diagnostics
                showSettings()
            },
            // Appearance
            PanelItem(
                "Theme", store.themeName,
                iconRes = R.drawable.ic_theme, section = "Appearance",
                description = "Ribbon, Ink, Paper, Forest, Sunset, Mono",
                chevron = true
            ) { showThemePicker() },
            // VPN
            PanelItem(
                "VPN", if (vpn.isUp) "On" else "Off",
                iconRes = R.drawable.ic_shield_on, section = "VPN",
                description = "WireGuard, import your own config",
                chevron = true
            ) { showVpnPanel() },
            // About
            PanelItem(
                "About Tela", appVersionName(),
                iconRes = R.drawable.ic_home, section = "About",
                description = AdBlocker.stateLabel(), chevron = true
            ) { showAbout() }
        )
        showPanel("Settings", AdBlocker.stateLabel(), items, cards = true)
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
            .setTitle("Tela ${appVersionName()}")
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
                cursor?.use {
                    if (it.moveToFirst()) {
                        val title = it.getString(
                            it.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE)
                        ) ?: "Download"
                        val status = it.getInt(
                            it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                        )
                        val downloaded = it.getLong(
                            it.getColumnIndexOrThrow(
                                DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR
                            )
                        )
                        val total = it.getLong(
                            it.getColumnIndexOrThrow(
                                DownloadManager.COLUMN_TOTAL_SIZE_BYTES
                            )
                        )
                        val label = when (status) {
                            DownloadManager.STATUS_SUCCESSFUL -> "Done"
                            DownloadManager.STATUS_RUNNING ->
                                if (total > 0) {
                                    "Downloading ${downloaded * 100 / total}%"
                                } else "Downloading"
                            DownloadManager.STATUS_PENDING -> "Pending"
                            DownloadManager.STATUS_PAUSED -> "Paused"
                            else -> "Failed"
                        }
                        items.add(PanelItem(title, label) {
                            openDownload(manager, id, status)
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

    private fun openDownload(
        manager: DownloadManager, id: Long, status: Int
    ) {
        if (status == DownloadManager.STATUS_SUCCESSFUL) {
            try {
                val uri = manager.getUriForDownloadedFile(id)
                val mime = manager.getMimeTypeForDownloadedFile(id)
                if (uri != null) {
                    startActivity(
                        Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, mime ?: "*/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    )
                    return
                }
            } catch (e: Throwable) {
                // Fall through to the system Downloads list.
            }
        }
        try {
            startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
        } catch (e: Throwable) {
            Toast.makeText(
                this, "Open the Downloads app to view it",
                Toast.LENGTH_SHORT
            ).show()
        }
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
        findMatchSummary = "Searching…"
        webView.setFindListener { activeOrdinal, matchCount, isDoneCounting ->
            if (!isDoneCounting) return@setFindListener
            findMatchSummary = if (matchCount == 0) "No matches"
            else "${activeOrdinal + 1} of $matchCount matches"
            if (panelVisible && panelTitle.text.startsWith("Find: ")) {
                panelSubtitle.text = findMatchSummary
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
        findControlsOpen = true
        if (!isTv) setChromeVisible(true)
        val items = listOf(
            PanelItem("Next match") {
                webView.findNext(true)
                showFindControls(query)
            },
            PanelItem("Previous match") {
                webView.findNext(false)
                showFindControls(query)
            },
            PanelItem("Done") {
                findControlsOpen = false
                webView.clearMatches()
            }
        )
        showPanel("Find: $query", findMatchSummary.ifBlank { "Matches highlighted on page" }, items)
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
                        val queriedName = try {
                            contentResolver.query(
                                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        } catch (_: Throwable) { null }
                        val name = queriedName ?: uri.lastPathSegment ?: "imported.conf"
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
        if (!isTv && browsing && !player.isActive && !panelVisible &&
            !tabManagerVisible && !addressEditorVisible
        ) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pullStartY = event.y
                    lastTouchY = event.y
                    pullArmed = webView.scrollY <= 0 && chromeVisible
                }
                MotionEvent.ACTION_MOVE -> {
                    if (lastTouchY >= 0) {
                        // Finger up = content scrolls down = hide chrome.
                        // Covers inner-scroller pages WebView.scrollY
                        // never reports.
                        onPhoneScroll((lastTouchY - event.y).toInt())
                    }
                    lastTouchY = event.y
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
                    lastTouchY = -1f
                    pullArmed = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    pullStartY = -1f
                    lastTouchY = -1f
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
            color = 0x77000000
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
        private val dotStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC07090F.toInt()
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.drawCircle(cursorX, cursorY + dp(2), dp(17).toFloat(), shadow)
            canvas.drawCircle(cursorX, cursorY, dp(16).toFloat(), ring)
            canvas.drawCircle(cursorX, cursorY, dp(12).toFloat(), innerRing)
            canvas.drawCircle(cursorX, cursorY, dp(3).toFloat(), dot)
            canvas.drawCircle(cursorX, cursorY, dp(3).toFloat(), dotStroke)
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
            if (event.action == KeyEvent.ACTION_UP &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    event.keyCode == KeyEvent.KEYCODE_ENTER) &&
                suppressCenterUp
            ) {
                suppressCenterUp = false
                pendingOkDownAt = 0L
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
            addressEditorVisible -> hideAddressEditor()
            tabManagerVisible -> hideTabManager()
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
        @Volatile
        private var crashHandlerInstalled = false
        private const val CRASH_FILE = "last-crash.txt"
        private val BG: Int get() = UiStyle.BG
        private val CARD: Int get() = UiStyle.CARD
        private val CARD_FOCUS: Int get() = UiStyle.CARD_FOCUS
        private val ACCENT: Int get() = UiStyle.ACCENT
        private val ACCENT_BRIGHT: Int get() = UiStyle.ACCENT_BRIGHT
        private val ACCENT2: Int get() = UiStyle.ACCENT2
        private val GREEN: Int get() = UiStyle.GREEN
        private val TEXT: Int get() = UiStyle.TEXT
        private val TEXT_SECONDARY: Int get() = UiStyle.TEXT_SECONDARY
        private val MUTED: Int get() = UiStyle.MUTED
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
