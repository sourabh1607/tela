package app.tela.browser

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/**
 * Bundled Inter (SIL OFL 1.1, licence in assets/fonts/OFL.txt) so Tela does
 * not wear the default TV font. Loaded once; applied by walking a view tree,
 * weight picked from text size so call sites stay unchanged.
 */
object UiFonts {

    lateinit var regular: Typeface
        private set
    lateinit var medium: Typeface
        private set
    lateinit var semiBold: Typeface
        private set
    lateinit var bold: Typeface
        private set

    fun init(context: Context) {
        if (::regular.isInitialized) return
        val res = context.resources
        regular = res.getFont(R.font.inter_regular)
        medium = res.getFont(R.font.inter_medium)
        semiBold = res.getFont(R.font.inter_semibold)
        bold = res.getFont(R.font.inter_bold)
    }

    fun mediumOrDefault(): Typeface =
        if (::medium.isInitialized) medium else Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun semiBoldOrDefault(): Typeface =
        if (::semiBold.isInitialized) semiBold else Typeface.create("sans-serif-medium", Typeface.BOLD)

    fun apply(root: View) {
        if (!::regular.isInitialized) return
        when (root) {
            is TextView -> {
                if (root.typeface === medium || root.typeface === semiBold || root.typeface === bold) {
                    return
                }
                val sp = root.textSize / root.resources.displayMetrics.scaledDensity
                root.typeface = when {
                    sp >= 26f -> semiBold
                    sp >= 14.5f -> medium
                    else -> regular
                }
            }
            is ViewGroup -> for (i in 0 until root.childCount) apply(root.getChildAt(i))
        }
    }
}
