package com.lite.iptv

import org.json.JSONObject
import java.io.File

/** Consulta la release "latest" del repo en GitHub (el repo debe ser público). */
object Updater {
    class Info(val code: Int, val url: String)

    fun check(): Info? {
        if (BuildConfig.REPO.isEmpty()) return null
        val c = Http.open("https://api.github.com/repos/${BuildConfig.REPO}/releases/tags/latest")
        val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        c.disconnect()
        val code = Regex("code=(\\d+)").find(j.optString("body"))?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val assets = j.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.getString("name").endsWith(".apk")) return Info(code, a.getString("browser_download_url"))
        }
        return null
    }

    fun download(url: String, dest: File, onProgress: (Int) -> Unit) {
        val c = Http.open(url)
        val total = c.contentLength.toLong()
        var done = 0L
        var last = -1
        c.inputStream.use { i ->
            dest.outputStream().use { o ->
                val buf = ByteArray(32768)
                while (true) {
                    val n = i.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val p = (done * 100 / total).toInt()
                        if (p != last) { last = p; onProgress(p) }
                    }
                }
            }
        }
        c.disconnect()
    }
}
