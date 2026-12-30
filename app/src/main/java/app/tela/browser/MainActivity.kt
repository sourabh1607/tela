package app.tela.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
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
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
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
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.util.UnstableApi
import java.io.ByteArrayInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tela — a minimal, remote-first Android TV browser.
 *
 * One Activity, plain Views. Homepage (search + bookmarks), WebView browsing
 * with Brave's adblock engine on by default, cursor mode as an escape hatch,
 * and native ExoPlayer handoff for sniffed streams.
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
    private lateinit var cursorView: CursorView
    private lateinit var bookmarksGrid: GridLayout
    private lateinit var searchBox: EditText
    private lateinit var player: PlayerController
    private lateinit var homeShieldPill: TextView
    private lateinit var clockView: TextView
    private lateinit var panelContainer: FrameLayout
    private lateinit var panelCard: LinearLayout
    private lateinit var panelTitle: TextView
    private lateinit var panelSubtitle: TextView
    private lateinit var panelRows: LinearLayout

    private val handler = Handler(Looper.getMainLooper())
    private var browsing = false
    private var blockedOnPage = 0
    private var streamCandidate: StreamCandidate? = null
    private var cursorMode = false
    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private var lastBackAtHome = 0L
    private var suppressCenterUp = false
    private var errorDialogShownFor: String? = null

    private data class Tab(var url: String, var title: String)

    private val tabs = mutableListOf(Tab("about:blank", "Home"))
    private var currentTab = 0

    private val hideTopBar = Runnable {
        if (browsing && !cursorMode && fullscreenView == null) {
            topBar.visibility = View.GONE
            if (!webView.hasFocus()) webView.requestFocus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        buildUi()
        setupWebView()
        player = PlayerController(this, playerContainer, store) {
            // Back from the native player: unfreeze the page.
            webView.resumeTimers()
            webView.onResume()
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            webView.requestFocus()
        }
        AdBlocker.init(this, store)
        rebuildBookmarks()
        showHome()
        handler.post(clockTick)
        searchBox.requestFocus()

        val intentUrl = intent?.dataString
        if (!intentUrl.isNullOrBlank()) openUrl(intentUrl)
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
        player.release()
        webView.destroy()
        super.onDestroy()
    }

    // ---- UI construction -----------------------------------------------------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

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
                rounded(CARD, 0xFF22303F.toInt(), radius, strokeWidth = 1)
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
                setTextColor(0xFFE6ECF2.toInt())
                textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                background = rounded(
                    0xFF1D2A38.toInt(), 0xFF33465C.toInt(), radius = 8, strokeWidth = 1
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
            setTextColor(0xFFE6ECF2.toInt())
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
                intArrayOf(0xFF101B28.toInt(), BG, 0xFF080C11.toInt())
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
            setPadding(dp(64), dp(36), dp(64), dp(28))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val wordmark = TextView(this).apply {
            text = "Tela"
            setTextColor(Color.WHITE)
            textSize = 30f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        val wordmarkDot = TextView(this).apply {
            text = "."
            setTextColor(ACCENT)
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

        val heading = TextView(this).apply {
            text = "What do you want to watch?"
            setTextColor(Color.WHITE)
            textSize = 36f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setPadding(0, dp(28), 0, dp(18))
        }
        searchBox = EditText(this).apply {
            hint = "Search Google or type an address"
            setHintTextColor(MUTED)
            setTextColor(Color.WHITE)
            textSize = 20f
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
            ).apply { setMargins(dp(110), 0, dp(110), 0) }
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
            text = "Long-press a card to remove"
            setTextColor(0xFF5E6B78.toInt())
            textSize = 13f
        }
        bookmarksHeader.addView(bookmarksLabel)
        bookmarksHeader.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bookmarksHeader.addView(bookmarksHint)
        bookmarksGrid = GridLayout(this).apply { columnCount = 6 }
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
            addView(keyChip("Menu", "browser menu"))
            addView(keyChip("OK hold", "cursor mode"))
            addView(keyChip("Back", "go back"))
        }
        homeContainer.addView(topRow)
        homeContainer.addView(heading)
        homeContainer.addView(searchBox)
        homeContainer.addView(bookmarksHeader)
        homeContainer.addView(bookmarksScroll)
        homeContainer.addView(hints)

        // Browser: WebView with a floating pill top bar and a stream chip.
        browserContainer = FrameLayout(this)
        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isFocusable = true
            isFocusableInTouchMode = true
        }
        browserContainer.addView(webView)

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(0xE6141D27.toInt(), 0xFF2A3A4D.toInt(), radius = 22, strokeWidth = 1)
            elevation = dp(16).toFloat()
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            ).apply { setMargins(dp(28), dp(20), dp(28), 0) }
        }
        val backButton = barButton("‹ Back") {
            if (webView.canGoBack()) webView.goBack() else showHome()
        }
        addressView = TextView(this).apply {
            setTextColor(0xFFC7D0D9.toInt())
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
        tabsButton = barButton("Tabs") { showTabsDialog() }
        val menuButton = barButton("☰ Menu") { showBrowserMenu() }
        topBar.addView(backButton)
        topBar.addView(addressView)
        topBar.addView(shieldButton)
        topBar.addView(tabsButton)
        topBar.addView(menuButton)
        browserContainer.addView(topBar)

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
            setTextColor(0xFF1A0E06.toInt())
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            isAllCaps = false
            stateListAnimator = null
            background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_focused),
                    rounded(0xFFFF8F5C.toInt(), Color.WHITE, radius = 999)
                )
                addState(intArrayOf(), rounded(ACCENT, radius = 999))
            }
            elevation = dp(14).toFloat()
            setPadding(dp(28), dp(13), dp(28), dp(13))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(40) }
            visibility = View.GONE
            focusScale(this, 1.06f)
            setOnClickListener { playStreamInPlayer() }
        }
        browserContainer.addView(streamChip)

        cursorView = CursorView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
            isFocusable = false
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
                setColor(0xFF101822.toInt())
                setStroke(dp(1), 0xFF26364A.toInt())
            }
            elevation = dp(24).toFloat()
            setPadding(dp(30), dp(32), dp(30), dp(24))
            layoutParams = FrameLayout.LayoutParams(
                dp(440),
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END
            )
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
            addView(keyChip("Back", "close"))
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
                0x1FFF7A45, 0x00FF7A45, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = RadialGradient(
                w * 0.08f, h * 1.15f, w * 0.7f,
                0x1A2E86AB, 0x002E86AB, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
        }
    }

    // ---- Homepage --------------------------------------------------------------

    private fun showHome() {
        browsing = false
        browserContainer.visibility = View.GONE
        homeContainer.visibility = View.VISIBLE
        rebuildBookmarks()
        updateHomeStatus()
        searchBox.requestFocus()
    }

    private val clockTick = object : Runnable {
        override fun run() {
            if (homeContainer.visibility == View.VISIBLE) updateHomeStatus()
            handler.postDelayed(this, 20_000)
        }
    }

    private fun updateHomeStatus() {
        clockView.text = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date())
        if (store.shieldEnabled) {
            homeShieldPill.text = "Shield on"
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
    }

    private fun tileLayout(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        isFocusable = true
        background = focusableBackground(radius = 18)
        elevation = dp(2).toFloat()
        setPadding(dp(12), dp(20), dp(12), dp(16))
        layoutParams = GridLayout.LayoutParams().apply {
            // Fit all 6 columns inside the homepage padding at any TV density
            // (a 1080p TV is ~960dp wide; fixed 168dp tiles would clip).
            val widthDp = resources.displayMetrics.widthPixels /
                resources.displayMetrics.density
            val tileDp = ((widthDp - 128 - 72) / 6).toInt().coerceIn(104, 168)
            width = dp(tileDp)
            height = ViewGroup.LayoutParams.WRAP_CONTENT
            setMargins(dp(6), dp(6), dp(6), dp(6))
        }
        focusScale(this, 1.05f)
    }

    private fun bookmarkTile(bookmark: Bookmark): View {
        val tile = tileLayout()
        val colors = TILE_GRADIENTS[
            Math.abs(bookmark.url.hashCode()) % TILE_GRADIENTS.size
        ]
        val letter = TextView(this).apply {
            text = bookmark.title.take(1).uppercase()
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, colors
            ).apply { shape = GradientDrawable.OVAL }
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(58))
        }
        val label = TextView(this).apply {
            text = bookmark.title
            setTextColor(0xFFE6ECF2.toInt())
            textSize = 16f
            gravity = Gravity.CENTER
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(12), 0, 0)
        }
        val domain = TextView(this).apply {
            text = Urls.hostOf(bookmark.url).removePrefix("www.")
            setTextColor(MUTED)
            textSize = 12f
            gravity = Gravity.CENTER
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }
        tile.addView(letter)
        tile.addView(label)
        tile.addView(domain)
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
                    cornerRadius = dp(18).toFloat()
                    setColor(CARD_FOCUS)
                    setStroke(dp(2), ACCENT)
                }
            )
            addState(
                intArrayOf(),
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(18).toFloat()
                    setColor(0x80141D27.toInt())
                    setStroke(dp(1), 0xFF33465C.toInt(), dp(6).toFloat(), dp(5).toFloat())
                }
            )
        }
        val plus = TextView(this).apply {
            text = "+"
            setTextColor(MUTED)
            textSize = 30f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(CARD_FOCUS)
            }
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(58))
        }
        val label = TextView(this).apply {
            text = "Add"
            setTextColor(MUTED)
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        }
        val domain = TextView(this).apply {
            text = "new bookmark"
            setTextColor(0xFF5E6B78.toInt())
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, 0)
        }
        tile.addView(plus)
        tile.addView(label)
        tile.addView(domain)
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

    private fun openUrl(url: String) {
        browsing = true
        homeContainer.visibility = View.GONE
        browserContainer.visibility = View.VISIBLE
        tabs[currentTab].url = url
        applyUserAgentFor(url)
        webView.loadUrl(url)
        showTopBar()
        webView.requestFocus()
    }

    private fun applyUserAgentFor(url: String) {
        val site = Urls.siteKey(url)
        val desktop = store.desktopUaDefault != store.mobileUaFor(site)
        webView.settings.userAgentString = if (desktop) DESKTOP_UA else MOBILE_UA
    }

    private fun currentSite(): String = Urls.siteKey(webView.url)

    private fun shieldOnForCurrentSite(): Boolean =
        store.shieldEnabled && !store.shieldOffFor(currentSite())

    private fun updateShieldButton() {
        val on = shieldOnForCurrentSite()
        shieldButton.text = when {
            !store.shieldEnabled -> "Shield off"
            store.shieldOffFor(currentSite()) -> "Shield off · site"
            else -> "Shield on"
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
        tabsButton.text = "Tabs (${tabs.size})"
        if (homeContainer.visibility == View.VISIBLE) updateHomeStatus()
    }

    private fun showTopBar() {
        topBar.visibility = View.VISIBLE
        updateShieldButton()
        handler.removeCallbacks(hideTopBar)
        handler.postDelayed(hideTopBar, 4_000)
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
        }
        AlertDialog.Builder(this)
            .setTitle("Address")
            .setView(input)
            .setPositiveButton("Go") { _, _ ->
                openUrl(Urls.normalize(input.text.toString(), store.searchEngine))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setupWebView() {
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
        settings.userAgentString = DESKTOP_UA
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
        cookies.setAcceptThirdPartyCookies(webView, true)

        webView.addJavascriptInterface(CosmeticBridge(), "__tela")
        webView.webViewClient = TelaWebViewClient()
        webView.webChromeClient = TelaChromeClient()
        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        }
    }

    private inner class CosmeticBridge {
        /** Called from injected JS with the classes/ids present on the page. */
        @JavascriptInterface
        fun hiddenCss(classes: String, ids: String, exceptions: String): String {
            if (!shieldOnForCurrentSite()) return ""
            return AdBlocker.hiddenCss(classes, ids, exceptions)
        }
    }

    private inner class TelaWebViewClient : WebViewClient() {

        override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
        ): WebResourceResponse? {
            val url = request.url.toString()
            sniffStream(url, view.url ?: "")
            if (!shieldOnForCurrentSite()) return null
            val type = Urls.requestType(url, request.isForMainFrame)
            // Never block the main document itself; a site the user opened
            // should load even if a list dislikes its domain.
            if (type == "document") return null
            val source = view.url ?: ""
            if (AdBlocker.shouldBlock(url, source, type)) {
                blockedOnPage++
                return WebResourceResponse(
                    "text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))
                )
            }
            return null
        }

        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest
        ): Boolean {
            val url = request.url.toString()
            if (url.startsWith("http://") || url.startsWith("https://") ||
                url.startsWith("about:")
            ) {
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
            blockedOnPage = 0
            streamCandidate = null
            streamChip.visibility = View.GONE
            errorDialogShownFor = null
            addressView.text = url
            tabs[currentTab].url = url
            progressBar.visibility = View.VISIBLE
            showTopBar()
        }

        override fun onPageFinished(view: WebView, url: String) {
            progressBar.visibility = View.GONE
            addressView.text = url
            tabs[currentTab].url = url
            view.title?.let { if (it.isNotBlank()) tabs[currentTab].title = it }
            updateShieldButton()
            injectCosmeticFilters(url)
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
            if (!title.isNullOrBlank()) tabs[currentTab].title = title
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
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
            if (!isUserGesture) return false // popunder: denied
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val temp = WebView(this@MainActivity)
            temp.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    tempView: WebView,
                    request: WebResourceRequest
                ): Boolean {
                    openInNewTab(request.url.toString())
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
            manager.enqueue(request)
            Toast.makeText(this, "Downloading…", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Download failed", Toast.LENGTH_SHORT).show()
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
              scan(); setTimeout(scan,1500);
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
            title = tabs.getOrNull(currentTab)?.title ?: ""
        )
        runOnUiThread {
            if (browsing && !player.isActive) {
                streamChip.text = "▶  Play in player · ${kind.name}"
                streamChip.visibility = View.VISIBLE
                Toast.makeText(
                    this,
                    "Stream found — Menu → Play in player",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun playStreamInPlayer() {
        val candidate = streamCandidate ?: run {
            Toast.makeText(this, "No stream detected on this page yet", Toast.LENGTH_SHORT).show()
            return
        }
        streamChip.visibility = View.GONE
        // Freeze the page so nothing competes with the player for CPU/network.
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
        val action: () -> Unit
    )

    private fun showPanel(title: String, subtitle: String, items: List<PanelItem>) {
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
                        rounded(0xFF24344A.toInt(), ACCENT, radius = 14)
                    )
                    addState(
                        intArrayOf(),
                        rounded(0xFF16202C.toInt(), radius = 14)
                    )
                }
                setPadding(dp(18), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(4), 0, dp(4)) }
                focusScale(this, 1.02f)
                setOnClickListener {
                    hidePanel(restoreFocus = false)
                    item.action()
                }
            }
            val label = TextView(this).apply {
                text = item.label
                setTextColor(0xFFE6ECF2.toInt())
                textSize = 16f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(label)
            if (item.value != null) {
                val (fill, color) = when (item.value) {
                    "On" -> 0xFF14301F.toInt() to GREEN
                    "Off" -> 0xFF331A1A.toInt() to 0xFFF28B82.toInt()
                    else -> 0xFF1D2A38.toInt() to 0xFFC7D0D9.toInt()
                }
                row.addView(pill(item.value, fill, color))
            }
            panelRows.addView(row)
            if (firstRow == null) firstRow = row
        }
        panelContainer.visibility = View.VISIBLE
        panelCard.translationX = dp(70).toFloat()
        panelCard.alpha = 0f
        panelCard.animate().translationX(0f).alpha(1f).setDuration(180).start()
        firstRow?.requestFocus()
    }

    private fun hidePanel(restoreFocus: Boolean = true) {
        if (panelContainer.visibility != View.VISIBLE) return
        panelContainer.visibility = View.GONE
        if (restoreFocus) {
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
            items.add(
                PanelItem(
                    label = tab.title.ifBlank { Urls.hostOf(tab.url) },
                    value = if (index == currentTab) "Current" else Urls.hostOf(tab.url)
                ) { switchToTab(index) }
            )
        }
        items.add(PanelItem("+ New tab") {
            tabs.add(Tab("about:blank", "Home"))
            currentTab = tabs.lastIndex
            showHome()
        })
        items.add(PanelItem("Close current tab") { closeCurrentTab() })
        showPanel("Tabs", "${tabs.size} open · only the current one uses memory", items)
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
        val desktop = store.desktopUaDefault != store.mobileUaFor(site)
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
        items.add(PanelItem("Tabs", "${tabs.size}") { showTabsDialog() })
        items.add(PanelItem("Cursor mode", if (cursorMode) "On" else "Off") {
            setCursorMode(!cursorMode)
        })
        items.add(PanelItem("Reload") { webView.reload() })
        items.add(PanelItem("Home") { showHome() })
        items.add(PanelItem("Settings") { showSettings() })

        showPanel(
            webView.title ?: site,
            "$site · $blockedOnPage blocked on this page",
            items
        )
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
                if (store.desktopUaDefault) "On" else "Off"
            ) {
                store.desktopUaDefault = !store.desktopUaDefault
                showSettings()
            },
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
            PanelItem("About Tela", "0.1.1") { showAbout() }
        )
        showPanel(
            "Settings",
            "${store.filterRuleCount} filter rules · $updated",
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
            .setTitle("Tela 0.1.1")
            .setMessage(
                "A minimal browser for Android TV. No accounts, no telemetry, no ads.\n\n" +
                    "Ad blocking: Brave's adblock-rust engine (MPL-2.0) with EasyList, " +
                    "EasyPrivacy, uBlock filters, Peter Lowe's list and the cookie-banner " +
                    "list. Engine: ${AdBlocker.engineVersion}.\n\n" +
                    "Video: Media3 ExoPlayer (Apache-2.0) with hardware decoding."
            )
            .setPositiveButton("OK", null)
            .show()
    }

    // ---- Cursor mode -------------------------------------------------------------------

    private fun setCursorMode(enabled: Boolean) {
        cursorMode = enabled
        cursorView.visibility = if (enabled) View.VISIBLE else View.GONE
        if (enabled) {
            if (cursorView.cursorX == 0f) {
                cursorView.cursorX = browserContainer.width / 2f
                cursorView.cursorY = browserContainer.height / 2f
            }
            cursorView.invalidate()
            topBar.visibility = View.GONE
            Toast.makeText(
                this,
                "Cursor mode: D-pad moves, OK clicks, Back exits",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun moveCursor(dx: Int, dy: Int, repeatCount: Int) {
        val speed = dp(14) + repeatCount * dp(6)
        val maxX = browserContainer.width.toFloat()
        val maxY = browserContainer.height.toFloat()
        cursorView.cursorX = (cursorView.cursorX + dx * speed).coerceIn(0f, maxX)
        cursorView.cursorY = (cursorView.cursorY + dy * speed).coerceIn(0f, maxY)
        cursorView.invalidate()
        // Scroll the page when pushing against the top/bottom edge.
        if (dy > 0 && cursorView.cursorY > maxY - dp(40)) webView.scrollBy(0, dp(120))
        if (dy < 0 && cursorView.cursorY < dp(40)) webView.scrollBy(0, -dp(120))
    }

    private fun cursorClick() {
        val now = android.os.SystemClock.uptimeMillis()
        val x = cursorView.cursorX
        val y = cursorView.cursorY
        webView.dispatchTouchEvent(
            MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        )
        webView.dispatchTouchEvent(
            MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, x, y, 0)
        )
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
        if (player.isActive) {
            if (player.handleKey(event)) return true
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (panelVisible) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE,
                    KeyEvent.KEYCODE_MENU -> {
                        hidePanel()
                        return true
                    }
                    // Everything else (D-pad focus, OK) goes to the panel rows.
                    else -> return super.dispatchKeyEvent(event)
                }
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    handleBack(event)
                    return true
                }
                KeyEvent.KEYCODE_MENU -> {
                    if (browsing) showBrowserMenu() else showSettings()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent.KEYCODE_MEDIA_PLAY,
                KeyEvent.KEYCODE_MEDIA_PAUSE,
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    if (browsing) {
                        forwardMediaKey(event.keyCode)
                        return true
                    }
                }
            }
            if (browsing && cursorMode) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> moveCursor(-1, 0, event.repeatCount)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> moveCursor(1, 0, event.repeatCount)
                    KeyEvent.KEYCODE_DPAD_UP -> moveCursor(0, -1, event.repeatCount)
                    KeyEvent.KEYCODE_DPAD_DOWN -> moveCursor(0, 1, event.repeatCount)
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> cursorClick()
                    else -> return super.dispatchKeyEvent(event)
                }
                return true
            }
            if (browsing && fullscreenView == null) {
                // Long-press OK toggles cursor mode.
                if ((event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                        event.keyCode == KeyEvent.KEYCODE_ENTER) &&
                    event.repeatCount == LONG_PRESS_REPEATS && webView.hasFocus()
                ) {
                    suppressCenterUp = true
                    setCursorMode(true)
                    return true
                }
                // D-pad Up at the very top of the page reveals the top bar.
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP &&
                    webView.hasFocus() && !webView.canScrollVertically(-1) &&
                    topBar.visibility != View.VISIBLE
                ) {
                    showTopBar()
                    shieldButton.requestFocus()
                    return true
                }
            }
        }
        if (event.action == KeyEvent.ACTION_UP && suppressCenterUp &&
            (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                event.keyCode == KeyEvent.KEYCODE_ENTER)
        ) {
            suppressCenterUp = false
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleBack(event: KeyEvent) {
        when {
            fullscreenView != null -> exitFullscreenVideo()
            cursorMode -> setCursorMode(false)
            browsing && event.repeatCount >= LONG_PRESS_REPEATS -> showBrowserMenu()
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
        private const val BG = 0xFF0B0F14.toInt()
        private const val CARD = 0xFF141D27.toInt()
        private const val CARD_FOCUS = 0xFF1D2A38.toInt()
        private const val ACCENT = 0xFFFF7A45.toInt()
        private const val GREEN = 0xFF7EE2A0.toInt()
        private const val MUTED = 0xFF8A97A5.toInt()
        private const val LONG_PRESS_REPEATS = 8

        // Gradient avatar pairs (light -> deep) for bookmark cards.
        private val TILE_GRADIENTS = arrayOf(
            intArrayOf(0xFFFF8A5C.toInt(), 0xFFE4572E.toInt()),
            intArrayOf(0xFF4CC9F0.toInt(), 0xFF2E86AB.toInt()),
            intArrayOf(0xFF7EE2A0.toInt(), 0xFF3FA46A.toInt()),
            intArrayOf(0xFFB79CED.toInt(), 0xFF7C5CBF.toInt()),
            intArrayOf(0xFFF28BB4.toInt(), 0xFFC94F7C.toInt()),
            intArrayOf(0xFF5ED4C5.toInt(), 0xFF2A9D8F.toInt()),
            intArrayOf(0xFFF4D58A.toInt(), 0xFFD9A441.toInt()),
            intArrayOf(0xFF8AD8FF.toInt(), 0xFF4361EE.toInt())
        )

        const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Safari/537.36"
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 11; Android TV) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
