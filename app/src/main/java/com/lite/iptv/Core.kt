package com.lite.iptv

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.text.Normalizer
import java.util.Collections

data class Channel(
    val name: String, val url: String, val group: String, val logo: String, val tvgId: String = ""
)

class Parsed(val channels: List<Channel>, val epg: String)

object Store {
    @Volatile var all: List<Channel> = emptyList()
    var current: List<Channel> = emptyList()
}

object Ui {
    private val diac = Regex("\\p{M}+")

    /** Lienzo fijo de 960x540 dp en cualquier pantalla (720p, 1080p, 4K). */
    fun wrap(base: Context): Context {
        val dm = base.resources.displayMetrics
        val w = maxOf(dm.widthPixels, dm.heightPixels)
        val cfg = Configuration(base.resources.configuration)
        cfg.densityDpi = (w * 160f / 960f).toInt().coerceAtLeast(120)
        return base.createConfigurationContext(cfg)
    }

    fun scale(v: View, focused: Boolean) {
        val s = if (focused) 1.04f else 1f
        v.animate().scaleX(s).scaleY(s).setDuration(110).start()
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
    const val UA = "Mozilla/5.0 (Linux; Android 9; TV) IPTVLite/1.1"

    fun open(u: String): HttpURLConnection {
        var url = u
        repeat(6) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", UA)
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
                        out.add(Channel(n, l, group.ifEmpty { "Sin grupo" }, logo, tid))
                        name = null; group = ""; logo = ""; tid = ""
                    }
                }
            }
        }
        return Parsed(out, epg)
    }
}
