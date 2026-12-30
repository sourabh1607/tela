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
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForText(scenario, "What do you want to watch?")
            waitForText(scenario, "BOOKMARKS")
            screenshot("01-homepage")
        }
    }

    @Test
    fun bookmarkClickLoadsPageWithoutCrashing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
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
        }
    }

    @Test
    fun deepLinkLoadsExampleThenMenuPanelThenSecondPage() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("https://example.com")
        }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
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
            scenario.onActivity { activity ->
                activity.startActivity(
                    Intent(context, MainActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.parse("https://en.wikipedia.org/wiki/Android_TV")
                        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                )
            }
            waitForWebViewUrl(scenario, "wikipedia.org")
            screenshot("05-second-page")
            assertBrowsingUi(scenario)
        }
    }

    // ---- helpers -----------------------------------------------------------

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

    private fun assertBrowsingUi(scenario: ActivityScenario<MainActivity>) {
        // The top bar auto-hides after 4s, and waitForWebViewUrl soaks for
        // 4s, so it is usually gone by assertion time. D-pad Up at the top
        // of the page re-shows it (the real remote gesture); poll briefly.
        val deadline = System.currentTimeMillis() + 6_000
        var visible = texts(scenario)
        while (System.currentTimeMillis() < deadline) {
            if (visible.any { it.contains("Shield") } &&
                visible.any { it.contains("Menu") }
            ) return
            press(KeyEvent.KEYCODE_DPAD_UP)
            Thread.sleep(400)
            visible = texts(scenario)
        }
        var diag = ""
        scenario.onActivity { activity ->
            val decor = activity.window.decorView
            diag = "webViewUrl=${findWebView(decor)?.url} " +
                "focusedView=${describe(decor.findFocus())}"
        }
        fail("browsing top bar visible after DPAD_UP re-show; saw $visible; $diag")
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
