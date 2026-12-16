package com.lite.iptv

import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.view.WindowManager
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.text.Normalizer
import java.util.Collections
import java.util.concurrent.Executors

/** type: 0 = TV en vivo, 1 = película, 2 = serie. seriesId > 0 => carpeta de serie (se abre para ver episodios). */
data class Channel(
    val name: String, val url: String, val group: String, val logo: String,
    val tvgId: String = "", val type: Int = 0, val seriesId: Int = 0,
    val rating: String = "", val plot: String = ""
) {
    val key: String get() = if (seriesId > 0) "s:$seriesId" else url
}

class Parsed(val channels: List<Channel>, val epg: String)

object Store {
    @Volatile var live: List<Channel> = emptyList()
    @Volatile var vod: List<Channel> = emptyList()
    @Volatile var series: List<Channel> = emptyList()
    val all: List<Channel> get() = live + vod + series
    var current: List<Channel> = emptyList()
}

/**
 * Copia en disco de la lista ya procesada. Al abrir la app se lee este archivo (rápido)
 * en lugar de volver a descargar/parsear el M3U y las películas/series de Xtream.
 */
object DiskCache {
    private const val FILE = "store.bin"
    private const val VER = 1
    private val pool = Executors.newSingleThreadExecutor()
    @Volatile private var gen = 0

    fun save(dir: File, live: List<Channel>, vod: List<Channel>, series: List<Channel>, epg: String) {
        try {
            val tmp = File(dir, "$FILE.tmp")
            DataOutputStream(BufferedOutputStream(tmp.outputStream(), 1 shl 16)).use { o ->
                o.writeInt(VER)
                w(o, epg)
                list(o, live)
                list(o, vod)
                list(o, series)
            }
            val f = File(dir, FILE)
            if (!tmp.renameTo(f)) {
                f.delete()
                tmp.renameTo(f)
            }
        } catch (e: Throwable) {
            File(dir, "$FILE.tmp").delete()
        }
    }

    /** Guarda en un solo hilo (en orden) y avisa al terminar. */
    fun saveAsync(dir: File, live: List<Channel>, vod: List<Channel>, series: List<Channel>, epg: String, done: (() -> Unit)? = null) {
        val g = gen
        pool.execute {
            if (g != gen) return@execute
            save(dir, live, vod, series, epg)
            done?.invoke()
        }
    }

    /** Devuelve la guía EPG guardada, o null si no había caché válida. */
    fun load(dir: File): String? {
        val f = File(dir, FILE)
        if (!f.exists()) return null
        return try {
            DataInputStream(BufferedInputStream(f.inputStream(), 1 shl 16)).use { i ->
                if (i.readInt() != VER) return null
                val epg = r(i)
                val live = list(i)
                val vod = list(i)
                val series = list(i)
                if (live.isEmpty() && vod.isEmpty() && series.isEmpty()) return null
                Store.live = live
                Store.vod = vod
                Store.series = series
                epg
            }
        } catch (e: Throwable) {
            f.delete()
            null
        }
    }

    fun clear(dir: File) {
        gen++
        File(dir, FILE).delete()
        File(dir, "$FILE.tmp").delete()
    }

    private fun list(o: DataOutputStream, l: List<Channel>) {
        o.writeInt(l.size)
        for (c in l) {
            w(o, c.name); w(o, c.url); w(o, c.group); w(o, c.logo); w(o, c.tvgId)
            o.writeInt(c.type); o.writeInt(c.seriesId); w(o, c.rating); w(o, c.plot)
        }
    }

    private fun list(i: DataInputStream): List<Channel> {
        val n = i.readInt()
        if (n < 0 || n > 2_000_000) throw IOException("caché dañada")
        val l = ArrayList<Channel>(minOf(n, 4096))
        repeat(n) {
            l.add(Channel(r(i), r(i), r(i), r(i), r(i), i.readInt(), i.readInt(), r(i), r(i)))
        }
        return l
    }

    private fun w(o: DataOutputStream, s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        o.writeInt(b.size)
        o.write(b)
    }

    private fun r(i: DataInputStream): String {
        val n = i.readInt()
        if (n < 0 || n > 4_000_000) throw IOException("caché dañada")
        val b = ByteArray(n)
        i.readFully(b)
        return String(b, Charsets.UTF_8)
    }
}

/** Credenciales Xtream separadas: servidor, usuario y contraseña. */
object Source {
    class Login(val base: String, val user: String, val pass: String)

    private val scripts = listOf("/get.php", "/player_api.php", "/xmltv.php", "/panel_api.php", "/get.php/")

    private fun baseOf(uri: Uri): String {
        var p = uri.path ?: ""
        val low = p.lowercase()
        var cut = -1
        for (s in scripts) {
            val i = low.indexOf(s)
            if (i >= 0 && (cut < 0 || i < cut)) cut = i
        }
        if (cut >= 0) p = p.substring(0, cut)
        p = p.trimEnd('/')
        return "${uri.scheme}://${uri.authority}$p"
    }

    /** Acepta "servidor:puerto", "http://servidor:puerto", una URL get.php?... o "servidor|usuario|clave". */
    fun parseLogin(hostRaw: String, userRaw: String, passRaw: String): Login? {
        var raw = hostRaw.trim()
        if (raw.isEmpty()) return null
        var user = userRaw.trim()
        var pass = passRaw.trim()
        val parts = raw.split("|")
        if (parts.size == 3) {
            raw = parts[0].trim()
            if (user.isEmpty()) user = parts[1].trim()
            if (pass.isEmpty()) pass = parts[2].trim()
        }
        if (!raw.contains("://")) raw = "http://$raw"
        val uri = try { Uri.parse(raw) } catch (e: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: "http"
        if (scheme != "http" && scheme != "https") return null
        val auth = uri.authority
        if (auth.isNullOrEmpty()) return null
        if (user.isEmpty()) user = uri.getQueryParameter("username") ?: ""
        if (pass.isEmpty()) pass = uri.getQueryParameter("password") ?: ""
        if (user.isEmpty() || pass.isEmpty()) return null
        return Login(baseOf(uri), user, pass)
    }

    fun m3uUrl(l: Login): String =
        "${l.base}/get.php?username=${Uri.encode(l.user)}&password=${Uri.encode(l.pass)}&type=m3u_plus&output=ts"

    /** Si la URL pegada es un enlace Xtream completo (get.php / player_api.php con usuario y clave), devuelve las credenciales. */
    fun fromFullUrl(raw: String): Login? {
        val u = raw.trim()
        if (!u.contains("username=") || !u.contains("password=")) return null
        val full = if (u.contains("://")) u else "http://$u"
        val uri = try { Uri.parse(full) } catch (e: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.authority.isNullOrEmpty()) return null
        val path = (uri.path ?: "").lowercase()
        if (!path.contains("get.php") && !path.contains("player_api.php")) return null
        val un = uri.getQueryParameter("username") ?: return null
        val pw = uri.getQueryParameter("password") ?: return null
        if (un.isEmpty() || pw.isEmpty()) return null
        return Login(baseOf(uri), un, pw)
    }

    fun normalizeUrl(raw: String): String {
        var u = raw.trim()
        if (!u.contains("://")) u = "http://$u"
        return u
    }
}

object Ui {
    private val diac = Regex("\\p{M}+")

    /** Lienzo base de 960x540 dp (dividido por el zoom elegido) en cualquier pantalla: 720p, 1080p, 4K. */
    fun wrap(base: Context): Context {
        val dm = base.resources.displayMetrics
        val w = maxOf(dm.widthPixels, dm.heightPixels)
        val cfg = Configuration(base.resources.configuration)
        cfg.densityDpi = (w * 160f * Theme.zoomOf(base) / 960f).toInt().coerceAtLeast(120)
        return base.createConfigurationContext(cfg)
    }

    fun scale(v: View, focused: Boolean) {
        val s = if (focused) 1.04f else 1f
        v.animate().scaleX(s).scaleY(s).setDuration(110).start()
    }

    /** Hace el diálogo más ancho para que no se corte el texto. */
    fun wide(d: AlertDialog, c: Context, dp: Int = 600) {
        val dm = c.resources.displayMetrics
        d.window?.setLayout(
            minOf((dp * dm.density).toInt(), (dm.widthPixels * 0.92f).toInt()),
            WindowManager.LayoutParams.WRAP_CONTENT
        )
    }

    fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(diac, "").lowercase()
    fun norm(s: String): String = fold(s).filter { it.isLetterOrDigit() }

    fun localIp(): String? = try {
        Collections.list(NetworkInterface.getNetworkInterfaces())
            .flatMap { Collections.list(it.inetAddresses) }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
            ?.hostAddress
    } catch (e: Exception) { null }

    fun qr(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 1))
        val px = IntArray(size * size) { if (m[it % size, it / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }
}

object Http {
    const val UA = "Mozilla/5.0 (Linux; Android 9; TV) IPTVLite/1.3"

    fun open(u: String, close: Boolean = false): HttpURLConnection {
        var url = u
        repeat(6) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", UA)
            // En imágenes: evita reutilizar conexiones que algunos servidores cierran antes de tiempo.
            if (close) c.setRequestProperty("Connection", "close")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirección inválida")
                url = URL(URL(url), loc).toString()
                c.disconnect()
            } else if (code >= 400) {
                throw IOException("HTTP $code")
            } else return c
        }
        throw IOException("Demasiadas redirecciones")
    }
}

object M3u {
    private val attrRe = Regex("([A-Za-z0-9_-]+)=\"([^\"]*)\"")
    private val vodExt = listOf(".mp4", ".mkv", ".avi", ".mov", ".m4v", ".wmv")

    fun classify(url: String): Int {
        val u = url.substringBefore('?').lowercase()
        return when {
            "/series/" in u -> 2
            "/movie/" in u -> 1
            vodExt.any { u.endsWith(it) } -> 1
            else -> 0
        }
    }

    fun parse(file: File): Parsed {
        val out = ArrayList<Channel>()
        var name: String? = null
        var group = ""
        var logo = ""
        var tid = ""
        var epg = ""
        file.bufferedReader().useLines { lines ->
            for (raw in lines) {
                val l = raw.trim()
                if (l.isEmpty()) continue
                if (l.startsWith("#EXTINF")) {
                    val a = attrRe.findAll(l).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    group = a["group-title"] ?: ""
                    logo = a["tvg-logo"] ?: ""
                    tid = a["tvg-id"] ?: ""
                    val comma = l.indexOf(',', maxOf(l.lastIndexOf('"'), 0))
                    val n = if (comma >= 0) l.substring(comma + 1).trim() else ""
                    name = n.ifEmpty { a["tvg-name"] ?: "Canal" }
                } else if (l.startsWith("#EXTM3U")) {
                    val a = attrRe.findAll(l).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    epg = (a["url-tvg"] ?: a["x-tvg-url"] ?: a["tvg-url"] ?: "").split(",").first().trim()
                } else if (l.startsWith("#EXTGRP:")) {
                    group = l.substring(8).trim()
                } else if (!l.startsWith("#")) {
                    val n = name
                    if (n != null) {
                        out.add(Channel(n, l, group.ifEmpty { "Sin grupo" }, logo, tid, classify(l)))
                        name = null; group = ""; logo = ""; tid = ""
                    }
                }
            }
        }
        return Parsed(out, epg)
    }
}
