package com.lite.iptv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.util.concurrent.Executors

/** Cargador de imágenes mínimo: caché pequeña, 2 hilos, miniaturas reducidas (ideal para TV de poca RAM). */
object Img {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    /** minTarget: lado mínimo deseado en px (logos de fila = 96, pósters = 170, banner = 300). */
    fun load(iv: ImageView, url: String, minTarget: Int = 170) {
        val key = "$minTarget|$url"
        iv.tag = key
        iv.setImageDrawable(null)
        if (!url.startsWith("http")) return
        cache.get(key)?.let { iv.setImageBitmap(it); return }
        pool.execute {
            // Algunos servidores cierran la conexión antes de tiempo: reintentamos un par de veces.
            var bmp: Bitmap? = null
            for (attempt in 0 until 4) {
                bmp = try { fetch(url, minTarget) } catch (e: Throwable) { null }
                if (bmp != null) break
                try { Thread.sleep(150L * (attempt + 1)) } catch (e: InterruptedException) { break }
            }
            val b = bmp ?: return@execute
            cache.put(key, b)
            main.post { if (iv.tag == key) iv.setImageBitmap(b) }
        }
    }

    private fun fetch(u: String, minTarget: Int): Bitmap? {
        val c = Http.open(u, close = true)
        val bytes = try { c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1
        while (o.outWidth / (s * 2) >= minTarget && o.outHeight / (s * 2) >= minTarget) s *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = s }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2)
    }
}
