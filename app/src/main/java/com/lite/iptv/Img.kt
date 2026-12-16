package com.lite.iptv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Cargador de imágenes mínimo: caché en RAM y en disco, 2 hilos, miniaturas reducidas (ideal para TV de poca RAM). */
object Img {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var dir: File? = null
    private var saved = 0

    /** Carpeta de caché en disco (las carátulas se ven al instante al volver a abrir la app). */
    fun init(d: File) {
        if (dir == null) dir = File(d, "img").apply { mkdirs() }
    }

    /** minTarget: lado mínimo deseado en px (logos de fila = 96, pósters = 170, banner = 300). */
    fun load(iv: ImageView, url: String, minTarget: Int = 170) {
        val key = "$minTarget|$url"
        iv.tag = key
        iv.setImageDrawable(null)
        if (!url.startsWith("http")) return
        cache.get(key)?.let { iv.setImageBitmap(it); return }
        pool.execute {
            // 1) disco  2) red (con reintentos: algunos servidores cierran la conexión antes de tiempo).
            var bytes = diskRead(key)
            if (bytes == null) {
                for (attempt in 0 until 4) {
                    bytes = try { fetchBytes(url) } catch (e: Throwable) { null }
                    if (bytes != null) break
                    try { Thread.sleep(150L * (attempt + 1)) } catch (e: InterruptedException) { break }
                }
                if (bytes != null) diskSave(key, bytes)
            }
            val b = bytes?.let { decode(it, minTarget) } ?: return@execute
            cache.put(key, b)
            main.post { if (iv.tag == key) iv.setImageBitmap(b) }
        }
    }

    private fun fetchBytes(u: String): ByteArray? {
        val c = Http.open(u, close = true)
        return try { c.inputStream.use { it.readBytes() } } finally { c.disconnect() }
    }

    private fun decode(bytes: ByteArray, minTarget: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var s = 1
        while (o.outWidth / (s * 2) >= minTarget && o.outHeight / (s * 2) >= minTarget) s *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = s }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2)
    }

    private fun fileFor(key: String): File? {
        val d = dir ?: return null
        val md = MessageDigest.getInstance("MD5").digest(key.toByteArray(Charsets.UTF_8))
        val name = buildString(md.size * 2) { for (b in md) append("%02x".format(b)) }
        return File(d, name)
    }

    private fun diskRead(key: String): ByteArray? {
        return try {
            val f = fileFor(key) ?: return null
            if (f.exists()) f.readBytes() else null
        } catch (e: Throwable) { null }
    }

    private fun diskSave(key: String, bytes: ByteArray) {
        try {
            val f = fileFor(key) ?: return
            f.writeBytes(bytes)
            if (++saved % 40 == 0) prune()
        } catch (e: Throwable) { }
    }

    /** Si la carpeta crece demasiado, borra las imágenes más antiguas. */
    private fun prune() {
        val d = dir ?: return
        val files = d.listFiles() ?: return
        var total = 0L
        for (f in files) total += f.length()
        if (total <= 48L * 1024 * 1024) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= 32L * 1024 * 1024) break
            total -= f.length()
            f.delete()
        }
    }
}
