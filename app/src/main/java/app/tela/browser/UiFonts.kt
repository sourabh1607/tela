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

    fun apply(root: View) {
        if (!::regular.isInitialized) return
        when (root) {
            is TextView -> root.typeface = when {
                root.textSize / root.resources.displayMetrics.scaledDensity >= 26f -> semiBold
                root.textSize / root.resources.displayMetrics.scaledDensity >= 14.5f -> medium
                else -> regular
            }
            is ViewGroup -> for (i in 0 until root.childCount) apply(root.getChildAt(i))
        }
    }
}
