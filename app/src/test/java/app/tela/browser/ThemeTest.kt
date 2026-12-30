package app.tela.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test
    fun sixThemesDefaultRibbon() {
        assertEquals(6, Themes.all.size)
        assertEquals("Ribbon", Themes.byName(null).name)
        assertEquals("Ribbon", Themes.byName("nope").name)
        assertEquals("Paper", Themes.byName("Paper").name)
    }

    @Test
    fun everyThemeReadableContrast() {
        for (t in Themes.all) {
            assertTrue("${t.name} text/bg", Themes.contrast(t.text, t.bg) >= 7.0)
            assertTrue("${t.name} muted/bg", Themes.contrast(t.muted, t.bg) >= 4.5)
            assertTrue("${t.name} focus/bg", Themes.contrast(t.focusRing, t.bg) >= 3.0)
        }
    }
}
