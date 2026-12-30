package app.tela.browser

/** Central palette tokens. One accent used sparingly; solid surfaces. */
data class Palette(
    val name: String,
    val bg: Int, val surface: Int, val card: Int, val cardFocus: Int,
    val border: Int, val text: Int, val muted: Int,
    val accent: Int, val accent2: Int, val focusRing: Int
)

object Themes {
    val all: List<Palette> = listOf(
        Palette("Ribbon", 0xFF0A1030.toInt(), 0xFF0D1433.toInt(), 0xFF131A3D.toInt(), 0xFF1E2A5C.toInt(),
            0xFF2A3766.toInt(), 0xFFF2F4F8.toInt(), 0xFFA8B6D8.toInt(), 0xFF38E1FF.toInt(), 0xFFFFB199.toInt(), 0xFF38E1FF.toInt()),
        Palette("Ink", 0xFF0B0B0C.toInt(), 0xFF121214.toInt(), 0xFF1A1A1D.toInt(), 0xFF26262B.toInt(),
            0xFF333338.toInt(), 0xFFF5EFE4.toInt(), 0xFFB8B2A4.toInt(), 0xFFF5A623.toInt(), 0xFFF5A623.toInt(), 0xFFF5A623.toInt()),
        Palette("Paper", 0xFFF6F1E7.toInt(), 0xFFFFFBF2.toInt(), 0xFFFFFFFF.toInt(), 0xFFE8F0EE.toInt(),
            0xFFD8CFBC.toInt(), 0xFF1C2422.toInt(), 0xFF5A6660.toInt(), 0xFF0F766E.toInt(), 0xFF0F766E.toInt(), 0xFF0F766E.toInt()),
        Palette("Forest", 0xFF07150E.toInt(), 0xFF0B2016.toInt(), 0xFF10291C.toInt(), 0xFF1A3D29.toInt(),
            0xFF245239.toInt(), 0xFFEDF7EE.toInt(), 0xFFA9C4AE.toInt(), 0xFF6EE7A8.toInt(), 0xFFD9F99D.toInt(), 0xFF6EE7A8.toInt()),
        Palette("Sunset", 0xFF1D0F18.toInt(), 0xFF2A1622.toInt(), 0xFF381E2E.toInt(), 0xFF4E2A40.toInt(),
            0xFF5F3750.toInt(), 0xFFFFF1E8.toInt(), 0xFFD8B4A6.toInt(), 0xFFFF7A59.toInt(), 0xFFFFB199.toInt(), 0xFFFF7A59.toInt()),
        Palette("Mono", 0xFF000000.toInt(), 0xFF0A0A0A.toInt(), 0xFF161616.toInt(), 0xFF262626.toInt(),
            0xFF3A3A3A.toInt(), 0xFFFFFFFF.toInt(), 0xFFBDBDBD.toInt(), 0xFFFFFFFF.toInt(), 0xFFBDBDBD.toInt(), 0xFFFFFFFF.toInt())
    )
    fun byName(name: String?): Palette = all.firstOrNull { it.name == name } ?: all[0]

    /** Relative luminance 0..1 (sRGB approx) for contrast sanity tests. */
    fun luminance(color: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((color shr 16) and 0xFF) + 0.7152 * ch((color shr 8) and 0xFF) + 0.0722 * ch(color and 0xFF)
    }
    fun contrast(a: Int, b: Int): Double {
        val (hi, lo) = if (luminance(a) >= luminance(b)) luminance(a) to luminance(b) else luminance(b) to luminance(a)
        return (hi + 0.05) / (lo + 0.05)
    }
}
