package app.tela.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Real favicons for bookmark cards: memory + bounded disk cache, fetched
 * off the UI thread, every failure silent (the letter fallback stays).
 * Only domains the user bookmarked are ever requested.
 */
object Favicons {

    private const val MAX_CACHE_BYTES = 8L * 1024 * 1024
    private val executor = Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "tela-favicon").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())
    private val memory = HashMap<String, Bitmap>()

    fun load(context: Context, host: String, into: ImageView) {
        if (host.isBlank()) return
        synchronized(memory) { memory[host] }?.let {
            into.setImageBitmap(it)
            into.visibility = android.view.View.VISIBLE
            return
        }
        val appContext = context.applicationContext
        into.tag = host
        executor.execute {
            val bitmap = try {
                loadBlocking(appContext, host)
            } catch (e: Throwable) {
                null
            } ?: return@execute
            synchronized(memory) { memory[host] = bitmap }
            main.post {
                if (into.tag == host) {
                    into.setImageBitmap(bitmap)
                    into.visibility = android.view.View.VISIBLE
                }
            }
        }
    }

    private fun loadBlocking(context: Context, host: String): Bitmap? {
        val dir = File(context.filesDir, "favicons").apply { mkdirs() }
        val file = File(dir, host.replace(Regex("[^A-Za-z0-9.-]"), "_") + ".png")
        if (file.exists() && file.length() > 0) {
            BitmapFactory.decodeFile(file.path)?.let { return it }
            file.delete()
        }
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(
                "https://www.google.com/s2/favicons?domain=$host&sz=128"
            ).openConnection() as HttpURLConnection
            connection.connectTimeout = 6_000
            connection.readTimeout = 6_000
            connection.setRequestProperty("User-Agent", "Tela/0.1 (Android TV)")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val bytes = connection.inputStream.use { it.readBytes() }
            if (bytes.size < 100) return null
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: return null
            trimCache(dir)
            file.writeBytes(bytes)
            bitmap
        } catch (e: Throwable) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun trimCache(dir: File) {
        try {
            val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
            var total = files.sumOf { it.length() }
            for (file in files) {
                if (total <= MAX_CACHE_BYTES) break
                total -= file.length()
                file.delete()
            }
        } catch (e: Throwable) {
            // Cache trimming is best-effort.
        }
    }
}
