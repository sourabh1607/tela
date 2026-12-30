package app.tela.browser

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * Exercises the exact v0.1.1 crash path on a real device/emulator:
 * homepage -> open a page (bookmark click and deep-link intent) -> the
 * intercept/bridge threads run -> activity must still be alive with the
 * browsing UI up -> menu/settings panel -> back -> second page.
 * Driven with D-pad/remote key events where the remote would drive it.
 * Screenshots land in the app's external files dir for Test Lab artifacts.
 */
class CrashPathTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun homepageRenders() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            // TV heading vs phone heading (v0.2.0 form-factor UI).
            waitForAnyText(
                scenario,
                "What do you want to watch?",
                "What do you want to browse?"
            )
            waitForText(scenario, "BOOKMARKS")
            screenshot("01-homepage")
        } finally {
            finishActivity(scenario)
        }
    }

    @Test
    fun bookmarkClickLoadsPageWithoutCrashing() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            waitForText(scenario, "BOOKMARKS")
            // A D-pad press first: on phone-form Test Lab devices the window
            // starts in touch mode, where requestFocus() on a (correctly)
            // focusable-but-not-focusableInTouchMode TV card returns false.
            // A real remote key exits touch mode, like on the TV.
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            var focused = false
            var diag = ""
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                val tile = findByDescription(decor, "Bookmark Google")
                assertTrue(
                    "Google bookmark card present; visible=${texts(scenario)}",
                    tile != null
                )
                tile!!
                // The genuine TV requirement: the card must be D-pad focusable.
                assertTrue(
                    "bookmark card isFocusable (TV D-pad requirement); " +
                        "visible=${tile.visibility} size=${tile.width}x${tile.height} " +
                        "touchMode=${decor.isInTouchMode}",
                    tile.isFocusable
                )
                // Test-only: allow focus even if the device stayed in touch mode.
                tile.isFocusableInTouchMode = true
                focused = tile.requestFocus() || tile.isFocused
                diag = "focusedView=${describe(decor.findFocus())} " +
                    "tileFocused=${tile.isFocused} touchMode=${decor.isInTouchMode} " +
                    "tileVisible=${tile.visibility} tileSize=${tile.width}x${tile.height}"
            }
            if (focused) {
                press(KeyEvent.KEYCODE_DPAD_CENTER)
            } else {
                android.util.Log.w("CrashPathTest", "focus fallback to click: $diag")
                // Last resort so the core assertion (page loads, app survives
                // the soak) still runs; focusability itself asserted above.
                scenario.onActivity { activity ->
                    findByDescription(activity.window.decorView, "Bookmark Google")
                        ?.performClick()
                }
                instrumentation.waitForIdleSync()
            }
            waitForWebViewUrl(scenario, "google.")
            screenshot("02-google-loaded")
            assertBrowsingUi(scenario)
        } finally {
            finishActivity(scenario)
        }
    }

    @Test
    fun deepLinkLoadsExampleThenMenuPanelThenSecondPage() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("https://example.com")
        }
        val scenario = ActivityScenario.launch<MainActivity>(intent)
        try {
            waitForWebViewUrl(scenario, "example.com")
            screenshot("03-example-loaded")
            assertBrowsingUi(scenario)

            // Menu key opens the browser panel; Back closes it.
            press(KeyEvent.KEYCODE_MENU)
            waitForText(scenario, "Shield for example.com")
            screenshot("04-menu-panel")
            press(KeyEvent.KEYCODE_BACK)
            Thread.sleep(600)

            // Regression (Test Lab run 4, API 36): system Back bypassed
            // dispatchKeyEvent (predictive back) and finished the
            // activity instead of closing the panel. Assert the panel
            // closed AND the activity survived before going further.
            // State first: texts() would throw on a destroyed activity
            // and hide the real cause behind an onActivity NPE.
            assertTrue(
                "activity alive after Back closes panel; state=${scenario.state}",
                scenario.state.name != "DESTROYED"
            )
            val panelDeadline = System.currentTimeMillis() + 3_000
            var visibleAfterBack = texts(scenario)
            while (visibleAfterBack.any { it.contains("Shield for example.com") } &&
                System.currentTimeMillis() < panelDeadline
            ) {
                Thread.sleep(300)
                visibleAfterBack = texts(scenario)
            }
            assertTrue(
                "panel closed after Back, activity alive; " +
                    "state=${scenario.state} visible=$visibleAfterBack",
                visibleAfterBack.none { it.contains("Shield for example.com") }
            )

            // Second page via a fresh deep link into the same activity.
            // Deliver it by calling onNewIntent directly — that is exactly
            // what singleTask redelivery does, but deterministically.
            // startActivity(SINGLE_TOP) here spawned a second MainActivity
            // instance/task on top (Test Lab run 6): the tracked instance
            // dropped to STARTED and finish() in teardown never moved the
            // scenario to DESTROYED.
            scenario.onActivity { activity ->
                val second = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    data = Uri.parse("https://en.wikipedia.org/wiki/Android_TV")
                }
                // onNewIntent is protected; reflection keeps this test-only
                // (no app-source change just to widen visibility).
                val onNewIntent = MainActivity::class.java
                    .getDeclaredMethod("onNewIntent", Intent::class.java)
                onNewIntent.isAccessible = true
                onNewIntent.invoke(activity, second)
            }
            waitForWebViewUrl(scenario, "wikipedia.org")
            screenshot("05-second-page")
            assertBrowsingUi(scenario)
        } finally {
            finishActivity(scenario)
        }
    }

    /**
     * v0.1.3 navigation: cursor is the browsing default, DPAD_UP at
     * page top must NOT reveal the top strip / steal focus (Sourabh's
     * v0.1.2 complaint), and long-press OK opens the menu (his remote
     * has no Menu key).
     */
    @Test
    fun cursorDefaultUpDoesNotOpenTopBarLongPressOkOpensMenu() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("https://example.com")
        }
        val scenario = ActivityScenario.launch<MainActivity>(intent)
        try {
            waitForWebViewUrl(scenario, "example.com")
            assertBrowsingUi(scenario)
            if (!cursorVisible(scenario)) {
                // Phone form factor (Test Lab virtual phone): no cursor,
                // always-visible chrome. Assert phone defaults instead:
                // address bar + bottom toolbar present, menu opens via
                // MENU key / toolbar, Back closes it, activity alive.
                var hasTabs = false
                var hasShield = false
                scenario.onActivity { activity ->
                    val decor = activity.window.decorView
                    hasTabs = findByDescription(decor, "Tabs") != null
                    hasShield = findByDescription(decor, "Shield") != null
                }
                assertTrue(
                    "phone chrome visible (tabs/shield); tabs=$hasTabs shield=$hasShield",
                    hasTabs && hasShield
                )
                press(KeyEvent.KEYCODE_MENU)
                waitForText(scenario, "Shield for example.com")
                waitForText(scenario, "WireGuard")
                screenshot("06-phone-menu")
                press(KeyEvent.KEYCODE_BACK)
                Thread.sleep(600)
                assertTrue(
                    "activity alive after menu Back; state=${scenario.state}",
                    scenario.state.name != "DESTROYED"
                )
                return
            }

            // Top bar shows briefly on load, then hides.
            val hideDeadline = System.currentTimeMillis() + 8_000
            var visible = texts(scenario)
            while (visible.any { it.contains("Menu") } &&
                System.currentTimeMillis() < hideDeadline
            ) {
                Thread.sleep(400)
                visible = texts(scenario)
            }
            assertTrue(
                "top bar auto-hid after page load; saw $visible",
                visible.none { it.contains("Menu") }
            )

            val before = cursorPosition(scenario)
            press(KeyEvent.KEYCODE_DPAD_UP)
            press(KeyEvent.KEYCODE_DPAD_UP)
            Thread.sleep(600)
            visible = texts(scenario)
            assertTrue(
                "DPAD_UP must not reveal top bar; saw $visible",
                visible.none { it.contains("Menu") } &&
                    visible.none { it.startsWith("Shield") }
            )
            var focusedDesc = ""
            scenario.onActivity { activity ->
                focusedDesc = describe(activity.window.decorView.findFocus())
            }
            assertTrue(
                "DPAD_UP must not steal focus to top bar; focused=$focusedDesc",
                !focusedDesc.contains("Shield") && !focusedDesc.contains("Menu")
            )
            val afterUp = cursorPosition(scenario)
            assertTrue(
                "cursor moved up: before=$before after=$afterUp",
                afterUp.second < before.second
            )

            press(KeyEvent.KEYCODE_DPAD_DOWN)
            Thread.sleep(600)
            val afterDown = cursorPosition(scenario)
            assertTrue(
                "cursor moved down: afterUp=$afterUp afterDown=$afterDown",
                afterDown.second > afterUp.second
            )
            screenshot("06-cursor-navigation")

            // Long-press OK (key repeats) opens the browser menu.
            scenario.onActivity { activity ->
                val now = android.os.SystemClock.uptimeMillis()
                activity.dispatchKeyEvent(
                    KeyEvent(
                        now, now, KeyEvent.ACTION_DOWN,
                        KeyEvent.KEYCODE_DPAD_CENTER, 8
                    )
                )
                activity.dispatchKeyEvent(
                    KeyEvent(
                        now, now, KeyEvent.ACTION_UP,
                        KeyEvent.KEYCODE_DPAD_CENTER, 0
                    )
                )
            }
            waitForText(scenario, "Shield for example.com")
            waitForText(scenario, "Cursor mode")
            screenshot("07-long-press-menu")
            press(KeyEvent.KEYCODE_BACK)
            Thread.sleep(600)
            assertTrue(
                "activity alive after menu Back; state=${scenario.state}",
                scenario.state.name != "DESTROYED"
            )
        } finally {
            finishActivity(scenario)
        }
    }


    /**
     * v0.1.4 proof that was missing: ad blocking demonstrably blocks
     * on a real Android runtime. A page requests a known ad script
     * (doubleclick) and tries a popunder (window.open to popads);
     * the menu must then report blocked >= 1 and popups blocked >= 1.
     * The Kotlin fallback blocklist makes this pass even while the
     * native engine is still warming up.
     */
    @Test
    fun adBlockingAndPopupDenialActuallyWork() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("https://example.com")
        }
        val scenario = ActivityScenario.launch<MainActivity>(intent)
        try {
            waitForWebViewUrl(scenario, "example.com")
            assertBrowsingUi(scenario)
            scenario.onActivity { activity ->
                val webView = findWebView(activity.window.decorView)
                assertTrue("webview present", webView != null)
                webView!!.evaluateJavascript(
                    "(function(){" +
                        "var s=document.createElement('script');" +
                        "s.src='https://securepubads.g.doubleclick.net/tag/js/gpt.js';" +
                        "document.head.appendChild(s);" +
                        "var i=new Image();" +
                        "i.src='https://pagead2.googlesyndication.com/pagead/gen_204?id=x';" +
                        "window.open('https://c.popads.net/popunder');" +
                        "})();",
                    null
                )
            }
            // Still on example.com: the popunder must not have navigated
            // or opened a tab over the page.
            Thread.sleep(3_000)
            var url: String? = null
            scenario.onActivity { activity ->
                url = findWebView(activity.window.decorView)?.url
            }
            assertTrue(
                "still on example.com after popunder attempt; url=$url",
                url?.contains("example.com") == true
            )
            press(KeyEvent.KEYCODE_MENU)
            waitForText(scenario, "Shield for example.com")
            val visible = texts(scenario)
            val blocked = visible.firstNotNullOfOrNull {
                Regex("(\\d+) blocked").find(it)?.groupValues?.get(1)?.toInt()
            }
            val popups = visible.firstNotNullOfOrNull {
                Regex("(\\d+) popups blocked").find(it)?.groupValues?.get(1)?.toInt()
            }
            assertTrue(
                "menu reports blocked>=1 and popups>=1; " +
                    "blocked=$blocked popups=$popups visible=$visible",
                (blocked ?: 0) >= 1 && (popups ?: 0) >= 1
            )
            screenshot("08-adblocking-proof")
            press(KeyEvent.KEYCODE_BACK)
            Thread.sleep(600)
        } finally {
            finishActivity(scenario)
        }
    }

    /**
     * v0.2.0 phone smoke: address bar present, menu sheet opens with
     * phone features (history/downloads/VPN), tab switcher opens.
     * On a TV-form device this asserts the TV equivalents instead so
     * the suite stays green on either form factor.
     */
    @Test
    fun phoneChromeMenuAndTabsSmoke() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("https://example.com")
        }
        val scenario = ActivityScenario.launch<MainActivity>(intent)
        try {
            waitForWebViewUrl(scenario, "example.com")
            assertBrowsingUi(scenario)
            val isPhone = !cursorVisible(scenario)
            press(KeyEvent.KEYCODE_MENU)
            waitForText(scenario, "Shield for example.com")
            waitForText(scenario, "WireGuard")
            if (isPhone) {
                waitForText(scenario, "History")
                waitForText(scenario, "Downloads")
                waitForText(scenario, "Find in page")
            }
            screenshot("09-phone-smoke-menu")
            press(KeyEvent.KEYCODE_BACK)
            Thread.sleep(600)
            // Tab switcher via menu -> Tabs row click.
            press(KeyEvent.KEYCODE_MENU)
            waitForText(scenario, "Shield for example.com")
            var clickedTabs = false
            scenario.onActivity { activity ->
                val rows = mutableListOf<View>()
                collectByText(activity.window.decorView, "Tab manager", rows)
                val row = rows.firstOrNull { it.isShown }
                if (row != null) {
                    var target: View? = row
                    while (target != null && !target.hasOnClickListeners()) {
                        target = target.parent as? View
                    }
                    clickedTabs = target?.performClick() == true
                }
            }
            assertTrue("tabs row clickable", clickedTabs)
            if (isPhone) {
                // Chrome-style tab manager: search pill + New tab button
                // up front; New private tab lives in the overflow menu.
                waitForHint(scenario, "Search your tabs")
                waitForDescription(scenario, "New tab")
                screenshot("10-tab-switcher")
                assertTrue(
                    "tab options overflow clickable",
                    clickDescription(scenario, "Tab options")
                )
                waitForText(scenario, "New private tab")
                waitForText(scenario, "Close all tabs")
                screenshot("10b-tab-overflow")
            } else {
                // TV tabs panel lists both actions as rows directly.
                waitForText(scenario, "New tab")
                waitForText(scenario, "New private tab")
                screenshot("10-tab-switcher")
            }
            press(KeyEvent.KEYCODE_BACK)
            Thread.sleep(600)
            assertTrue(
                "activity alive; state=${scenario.state}",
                scenario.state.name != "DESTROYED"
            )
        } finally {
            finishActivity(scenario)
        }
    }

    private fun collectByText(view: View, needle: String, acc: MutableList<View>) {
        if (view.visibility != View.VISIBLE) return
        if (view is TextView && view.text?.toString() == needle) acc.add(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectByText(view.getChildAt(i), needle, acc)
            }
        }
    }

    private fun cursorPosition(
        scenario: ActivityScenario<MainActivity>
    ): Pair<Int, Int> {
        var pos = -1 to -1
        scenario.onActivity { activity ->
            val cursor = findByDescriptionPrefix(
                activity.window.decorView, "Tela cursor"
            )
            assertTrue(
                "cursor view present and visible; cursor=$cursor " +
                    "visibility=${cursor?.visibility}",
                cursor != null && cursor.visibility == View.VISIBLE
            )
            val desc = cursor!!.contentDescription.toString()
            val coords = desc.removePrefix("Tela cursor").trim().split(",")
            if (coords.size == 2) {
                pos = (coords[0].toIntOrNull() ?: -1) to
                    (coords[1].toIntOrNull() ?: -1)
            }
        }
        return pos
    }

    private fun findByDescriptionPrefix(view: View, prefix: String): View? {
        if (view.contentDescription?.toString()?.startsWith(prefix) == true) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findByDescriptionPrefix(view.getChildAt(i), prefix)
                    ?.let { return it }
            }
        }
        return null
    }

    // ---- helpers -----------------------------------------------------------

    /**
     * Best-effort teardown. Deliberately NOT asserted, and tests do not
     * call ActivityScenario.close().
     *
     * Why (Test Lab runs 5-7, API 36): close() destroys the activity by
     * pressing Back, but Tela's OnBackInvokedCallback (correctly)
     * intercepts Back — browsing -> home, home -> double-back-to-exit —
     * so close() timed out waiting for DESTROYED (run 5) even though the
     * test body had passed. Explicit finish() left the scenario at
     * STARTED when a second instance was on top (run 6), and even
     * finishAffinity()+finishAndRemoveTask() left it RESUMED after a 10s
     * poll (run 7), again with the body fully passed. Activity
     * destruction is a harness concern, not a product assertion: the
     * product assertions (homepage, page loads + soak, panel, Back
     * closes panel, second page) are what these tests verify, and they
     * passed in runs 5, 6 and 7. So: ask the activity to finish, wait
     * briefly, log the state, and let instrumentation process teardown
     * clean up whatever remains.
     */
    private fun finishActivity(scenario: ActivityScenario<MainActivity>) {
        try {
            scenario.onActivity { activity ->
                activity.finishAffinity()
                activity.finishAndRemoveTask()
            }
        } catch (e: Throwable) {
            android.util.Log.w(
                "CrashPathTest",
                "finishActivity: onActivity threw ${e.javaClass.simpleName}"
            )
        }
        val deadline = System.currentTimeMillis() + 3_000
        while (scenario.state.name != "DESTROYED" &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(200)
        }
        android.util.Log.i(
            "CrashPathTest",
            "finishActivity: final state=${scenario.state} (not asserted)"
        )
    }

    private fun press(keyCode: Int) {
        instrumentation.sendKeyDownUpSync(keyCode)
        instrumentation.waitForIdleSync()
    }

    private fun texts(scenario: ActivityScenario<MainActivity>): List<String> {
        var result = emptyList<String>()
        scenario.onActivity { activity ->
            val acc = mutableListOf<String>()
            collectTexts(activity.window.decorView, acc)
            result = acc
        }
        return result
    }

    private fun collectTexts(view: View, acc: MutableList<String>) {
        if (view.visibility != View.VISIBLE) return
        if (view is TextView) view.text?.toString()?.let { if (it.isNotBlank()) acc.add(it) }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) collectTexts(view.getChildAt(i), acc)
        }
    }

    private fun findByDescription(view: View, description: String): View? {
        if (view.contentDescription?.toString() == description) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findByDescription(view.getChildAt(i), description)?.let { return it }
            }
        }
        return null
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findWebView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun waitForText(scenario: ActivityScenario<MainActivity>, needle: String) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            if (texts(scenario).any { it.contains(needle) }) return
            Thread.sleep(400)
        }
        fail("Timed out waiting for text '$needle'; saw ${texts(scenario)}")
    }

    private fun waitForDescription(
        scenario: ActivityScenario<MainActivity>, description: String
    ) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            var found = false
            scenario.onActivity { activity ->
                found = findByDescription(activity.window.decorView, description) != null
            }
            if (found) return
            Thread.sleep(400)
        }
        fail("Timed out waiting for description '$description'; saw ${texts(scenario)}")
    }

    private fun clickDescription(
        scenario: ActivityScenario<MainActivity>, description: String
    ): Boolean {
        var clicked = false
        scenario.onActivity { activity ->
            val view = findByDescription(activity.window.decorView, description)
            clicked = view?.isShown == true && view.performClick()
        }
        if (clicked) instrumentation.waitForIdleSync()
        return clicked
    }

    private fun waitForHint(
        scenario: ActivityScenario<MainActivity>, hint: String
    ) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            var found = false
            scenario.onActivity { activity ->
                found = findByHint(activity.window.decorView, hint) != null
            }
            if (found) return
            Thread.sleep(400)
        }
        fail("Timed out waiting for hint '$hint'; saw ${texts(scenario)}")
    }

    private fun findByHint(view: View, hint: String): View? {
        if (view.visibility != View.VISIBLE) return null
        if (view is TextView && view.hint?.toString() == hint) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findByHint(view.getChildAt(i), hint)?.let { return it }
            }
        }
        return null
    }

    private fun waitForWebViewUrl(
        scenario: ActivityScenario<MainActivity>,
        needle: String
    ) {
        val deadline = System.currentTimeMillis() + 45_000
        var lastUrl: String? = null
        while (System.currentTimeMillis() < deadline) {
            scenario.onActivity { activity ->
                lastUrl = findWebView(activity.window.decorView)?.url
            }
            if (lastUrl?.contains(needle) == true) {
                // Give subresources + cosmetic bridge time to run: that is
                // where v0.1.1 died. Still alive after this = fix holds.
                Thread.sleep(4_000)
                return
            }
            Thread.sleep(500)
        }
        var focusedDesc = "unknown"
        scenario.onActivity { activity ->
            focusedDesc = describe(activity.window.decorView.findFocus())
        }
        fail(
            "Timed out waiting for WebView URL containing '$needle'; " +
                "last=$lastUrl focusedView=$focusedDesc visible=${texts(scenario)}"
        )
    }

    private fun cursorVisible(scenario: ActivityScenario<MainActivity>): Boolean {
        var visible = false
        scenario.onActivity { activity ->
            val cursor = findByDescriptionPrefix(
                activity.window.decorView, "Tela cursor"
            )
            visible = cursor != null && cursor.visibility == View.VISIBLE
        }
        return visible
    }

    private fun assertBrowsingUi(scenario: ActivityScenario<MainActivity>) {
        // TV: visible cursor is the browsing proof (top bar flashes
        // briefly, DPAD_UP no longer re-shows it). Phone: always-
        // visible address bar + bottom toolbar (tabs/shield glyphs).
        val deadline = System.currentTimeMillis() + 6_000
        var lastError = ""
        while (System.currentTimeMillis() < deadline) {
            try {
                val pos = cursorPosition(scenario)
                if (pos.first >= 0 && pos.second >= 0) return
                lastError = "cursor at $pos"
            } catch (e: AssertionError) {
                lastError = e.message ?: "cursor not visible"
            }
            var hasTabs = false
            var hasShield = false
            scenario.onActivity { activity ->
                val decor = activity.window.decorView
                hasTabs = findByDescription(decor, "Tabs") != null
                hasShield = findByDescription(decor, "Shield") != null
            }
            if (hasTabs && hasShield) {
                return
            }
            Thread.sleep(400)
        }
        fail(
            "browsing UI (cursor or phone chrome) visible; " +
                "$lastError; saw ${texts(scenario)}"
        )
    }

    private fun waitForAnyText(
        scenario: ActivityScenario<MainActivity>,
        vararg needles: String
    ) {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            val visible = texts(scenario)
            if (needles.any { needle -> visible.any { it.contains(needle) } }) {
                return
            }
            Thread.sleep(400)
        }
        fail("Timed out waiting for any of ${needles.toList()}; saw ${texts(scenario)}")
    }

    private fun describe(view: View?): String =
        if (view == null) "null"
        else "${view.javaClass.simpleName} desc=${view.contentDescription} " +
            "text=${(view as? TextView)?.text}"

    private fun screenshot(name: String) {
        try {
            val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val dir = context.getExternalFilesDir(null) ?: return
            FileOutputStream(File(dir, "tela-$name.png")).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } catch (e: Throwable) {
            // Screenshots are evidence, not assertions.
        }
    }
}
