package com.lite.iptv

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

/** Guía XMLTV (soporta .gz). Solo guarda lo que se emite en las próximas 4 h para gastar poca RAM. */
object Epg {
    class Prog(val start: Long, val stop: Long, val title: String)

    @Volatile private var map: Map<String, List<Prog>> = emptyMap()
    @Volatile private var names: Map<String, String> = emptyMap()
    private val hmFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun hm(t: Long): String = hmFmt.format(t)

    private fun find(c: Channel): List<Prog>? {
        if (c.tvgId.isNotEmpty()) map[c.tvgId]?.let { return it }
        val id = names[Ui.norm(c.name)] ?: return null
        return map[id]
    }

    fun nowNext(c: Channel): Pair<Prog?, Prog?> {
        val l = find(c) ?: return Pair(null, null)
        val t = System.currentTimeMillis()
        val i = l.indexOfFirst { t >= it.start && t < it.stop }
        return if (i >= 0) Pair(l[i], l.getOrNull(i + 1)) else Pair(null, l.firstOrNull { it.start > t })
    }

    fun load(f: File) {
        val now = System.currentTimeMillis()
        val limit = now + 4 * 3600_000L
        val tmp = HashMap<String, ArrayList<Prog>>()
        val nm = HashMap<String, String>()
        val sdf = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
        val sdf2 = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        fun t(s: String?): Long = try {
            if (s == null) 0L else if (s.length > 15) sdf.parse(s.trim())!!.time else sdf2.parse(s.trim().take(14))!!.time
        } catch (e: Exception) { 0L }

        var ins: InputStream = BufferedInputStream(f.inputStream(), 65536)
        ins.mark(2)
        val b0 = ins.read(); val b1 = ins.read()
        ins.reset()
        if (b0 == 0x1f && b1 == 0x8b) ins = GZIPInputStream(ins, 65536)

        ins.use {
            val p = Xml.newPullParser()
            p.setInput(it, null)
            var ev = p.eventType
            var curChan: String? = null
            var pc: String? = null
            var ps = 0L
            var pe = 0L
            var title: String? = null
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    when (p.name) {
                        "channel" -> curChan = p.getAttributeValue(null, "id")
                        "display-name" -> { val c = curChan; if (c != null) nm.putIfAbsent(Ui.norm(p.nextText()), c) }
                        "programme" -> {
                            pc = p.getAttributeValue(null, "channel")
                            ps = t(p.getAttributeValue(null, "start"))
                            pe = t(p.getAttributeValue(null, "stop"))
                            title = null
                        }
                        "title" -> if (pc != null && title == null) title = p.nextText()
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    if (p.name == "channel") curChan = null
                    else if (p.name == "programme") {
                        val c = pc
                        if (c != null && pe > now && ps < limit) {
                            val l = tmp.getOrPut(c) { ArrayList(4) }
                            if (l.size < 6) l.add(Prog(ps, pe, title ?: ""))
                        }
                        pc = null
                    }
                }
                ev = p.next()
            }
        }
        tmp.values.forEach { l -> l.sortBy { it.start } }
        names = nm
        map = tmp
    }
}
