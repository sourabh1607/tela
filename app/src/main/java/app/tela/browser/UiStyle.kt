package app.tela.browser

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Shared visual tokens and minimal View helpers used by both MainActivity
 * and PlayerController — single source of truth for palette, pills,
 * focus rings, key-hint chips, and tinted vector icons.
 */
object UiStyle {
    var current: Palette = Themes.all[0]
    fun apply(p: Palette) {
        current = p; BG = p.bg; SURFACE = p.surface; SURFACE_GLASS = p.surface
        CARD = p.card; CARD_FOCUS = p.cardFocus; ROW_BG = p.card; ROW_FOCUS = p.cardFocus
        BORDER = p.border; BORDER_SUBTLE = p.border; ACCENT = p.accent
        ACCENT_BRIGHT = p.accent; ACCENT2 = p.accent2; TEXT = p.text
        TEXT_SECONDARY = p.text; MUTED = p.muted
    }
    var BG = 0xFF0A1030.toInt()
    const val BG_TOP = 0xFF0E1430.toInt()
    const val BG_BOTTOM = 0xFF05070D.toInt()
    var SURFACE = 0xFF0D1220.toInt()
    var SURFACE_GLASS = 0xFF101736.toInt()
    var CARD = 0xFF131A2B.toInt()
    var CARD_FOCUS = 0xFF1E2747.toInt()
    var ROW_BG = 0xFF141C30.toInt()
    var ROW_FOCUS = 0xFF232F54.toInt()
    var BORDER = 0xFF26314F.toInt()
    var BORDER_SUBTLE = 0xFF202A45.toInt()
    var ACCENT = 0xFF8B7CFF.toInt()
    val ON_ACCENT: Int
        get() {
            val lum = (0.299 * Color.red(ACCENT) + 0.587 * Color.green(ACCENT) +
                0.114 * Color.blue(ACCENT)) / 255.0
            return if (lum > 0.62) 0xFF10131A.toInt() else Color.WHITE
        }
    var ACCENT_BRIGHT = 0xFFA79BFF.toInt()
    var ACCENT2 = 0xFF38E1FF.toInt()
    const val PEACH = 0xFFFFB199.toInt()
    const val GREEN = 0xFF7EE2A0.toInt()
    const val GREEN_BG = 0xFF133020.toInt()
    const val DANGER = 0xFFF28B82.toInt()
    const val DANGER_BG = 0xFF331B1C.toInt()
    const val WARN = 0xFFFBBF24.toInt()
    const val WARN_BG = 0xFF3A2812.toInt()
    var TEXT = 0xFFF2F4F8.toInt()
    var TEXT_SECONDARY = 0xFFCBD5E1.toInt()
    var MUTED = 0xFF94A3B8.toInt()
    const val DIM = 0xFF64748B.toInt()

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun rounded(
        context: Context,
        fill: Int,
        stroke: Int = 0,
        radius: Int = 16,
        strokeWidth: Int = 2
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(context, radius).toFloat()
        setColor(fill)
        if (stroke != 0) setStroke(dp(context, strokeWidth), stroke)
    }

    fun roundedStrokeDp(
        context: Context,
        fill: Int,
        stroke: Int = 0,
        radius: Int = 16,
        strokeWidthDp: Float = 1.5f
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(context, radius).toFloat()
        setColor(fill)
        if (stroke != 0) {
            setStroke((strokeWidthDp * context.resources.displayMetrics.density).toInt().coerceAtLeast(1), stroke)
        }
    }

    fun focusableBackground(
        context: Context,
        radius: Int = 16,
        normalFill: Int = CARD,
        normalStroke: Int = BORDER_SUBTLE,
        focusFill: Int = CARD_FOCUS,
        focusStroke: Int = ACCENT
    ): StateListDrawable = StateListDrawable().apply {
        addState(
            intArrayOf(android.R.attr.state_focused),
            roundedStrokeDp(context, focusFill, focusStroke, radius, strokeWidthDp = 2f)
        )
        addState(
            intArrayOf(android.R.attr.state_pressed),
            roundedStrokeDp(context, focusFill, focusStroke, radius, strokeWidthDp = 1.5f)
        )
        addState(
            intArrayOf(),
            roundedStrokeDp(context, normalFill, normalStroke, radius, strokeWidthDp = 1f)
        )
    }

    fun focusScale(view: View, scale: Float = 1.04f) {
        view.setOnFocusChangeListener { v, hasFocus ->
            v.animate()
                .scaleX(if (hasFocus) scale else 1f)
                .scaleY(if (hasFocus) scale else 1f)
                .setDuration(140)
                .start()
            v.elevation = if (hasFocus) dp(v.context, 12).toFloat() else dp(v.context, 2).toFloat()
        }
    }

    fun pill(
        context: Context,
        text: String,
        fill: Int,
        color: Int,
        stroke: Int = 0
    ): TextView = TextView(context).apply {
        this.text = text
        setTextColor(color)
        textSize = 12.5f
        typeface = UiFonts.mediumOrDefault()
        background = roundedStrokeDp(context, fill, stroke, radius = 999, strokeWidthDp = 1f)
        setPadding(dp(context, 12), dp(context, 5), dp(context, 12), dp(context, 5))
    }

    fun keyChip(context: Context, key: String, action: String): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = key
                setTextColor(TEXT)
                textSize = 11.5f
                typeface = UiFonts.mediumOrDefault()
                background = roundedStrokeDp(context, 0xFF1B2340.toInt(), BORDER, radius = 7, strokeWidthDp = 1f)
                setPadding(dp(context, 9), dp(context, 3), dp(context, 9), dp(context, 3))
            })
            addView(TextView(context).apply {
                text = action
                setTextColor(MUTED)
                textSize = 12.5f
                setPadding(dp(context, 7), 0, dp(context, 18), 0)
            })
        }

    fun icon(context: Context, resId: Int, tint: Int = Color.WHITE, sizeDp: Int = 20): Drawable? =
        context.getDrawable(resId)?.mutate()?.also { d ->
            val px = dp(context, sizeDp)
            d.setBounds(0, 0, px, px)
            d.setTint(tint)
        }
}
