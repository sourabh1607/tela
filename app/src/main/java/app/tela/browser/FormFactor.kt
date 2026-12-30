package app.tela.browser

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/**
 * TV vs phone, one codebase. Detection is deliberately conservative:
 * a device is a TV only if it says so (UiModeManager television mode or
 * the leanback feature). Everything else — phones, tablets, Test Lab
 * virtual phones — gets the touch UI. That way a phone can never be
 * stranded with the remote-only interface, and Sourabh's Motorola
 * (leanback + TV uiMode) keeps the exact v0.1.4 behaviour.
 */
object FormFactor {

    data class Defaults(
        val desktopUaByDefault: Boolean,
        val cursorByDefault: Boolean,
        val youtubeTvByDefault: Boolean,
        val landscapeLocked: Boolean,
        val fullscreen: Boolean
    )

    fun isTv(uiModeType: Int, hasLeanback: Boolean): Boolean =
        uiModeType == Configuration.UI_MODE_TYPE_TELEVISION || hasLeanback

    fun defaults(isTv: Boolean): Defaults = if (isTv) {
        Defaults(
            desktopUaByDefault = true,
            cursorByDefault = true,
            youtubeTvByDefault = true,
            landscapeLocked = true,
            fullscreen = true
        )
    } else {
        // Phone: mobile sites, touch (no cursor), normal m.youtube —
        // the leanback /tv UI is built for a remote, not fingers.
        Defaults(
            desktopUaByDefault = false,
            cursorByDefault = false,
            youtubeTvByDefault = false,
            landscapeLocked = false,
            fullscreen = false
        )
    }

    fun detect(context: Context): Boolean {
        val uiMode = try {
            val manager =
                context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            manager?.currentModeType ?: Configuration.UI_MODE_TYPE_NORMAL
        } catch (e: Throwable) {
            Configuration.UI_MODE_TYPE_NORMAL
        }
        val leanback = try {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        } catch (e: Throwable) {
            false
        }
        return isTv(uiMode, leanback)
    }
}
