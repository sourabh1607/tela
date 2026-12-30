package app.tela.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Real Android Views rendering of the homepage on the JVM (Robolectric,
 * native graphics): launches MainActivity at TV size, asserts the homepage
 * content exists in the rendered tree, and draws it to a PNG so the new UI
 * is verified as rendered, not just mocked up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class HomepageRenderTest {

    @Test
    fun homepageLaunchesAndRenders() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val root = activity.window.decorView

        val texts = mutableListOf<String>()
        collectTexts(root, texts)
        assertTrue("wordmark rendered: $texts", texts.any { it == "Tela" })
        assertTrue("heading rendered: $texts",
            texts.any { it.contains("What do you want to watch?") })
        assertTrue("bookmarks rendered: $texts", texts.any { it == "YouTube" })
        assertTrue("shield pill rendered: $texts", texts.any { it.contains("Shield") })

        // Draw at 1920x1080 and keep the PNG as rendered evidence.
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1920, 1080)
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val outDir = File("build/robolectric-screenshots").apply { mkdirs() }
        FileOutputStream(File(outDir, "homepage-1920x1080.png")).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        controller.pause().stop().destroy()
    }

    private fun collectTexts(view: View, acc: MutableList<String>) {
        if (view is TextView) view.text?.toString()?.let { if (it.isNotBlank()) acc.add(it) }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) collectTexts(view.getChildAt(i), acc)
        }
    }
}
