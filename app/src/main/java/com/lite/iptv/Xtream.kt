package com.lite.iptv

import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import java.io.File

/** API Xtream Codes: películas y series (se leen en streaming para gastar poca RAM). */
object Xtream {
    class Cred(val base: String, val user: String, val pass: String)

    fun fromUrl(u: String): Cred? {
        if (!u.contains("get.php")) return null
        val uri = Uri.parse(u)
        val un = uri.getQueryParameter("username") ?: return null
        val pw = uri.getQueryParameter("password") ?: return null
        return Cred("${uri.scheme}://${uri.authority}", un, pw)
    }

    private fun api(c: Cred, action: String, extra: String = "") =
        "${c.base}/player_api.php?username=${Uri.encode(c.user)}&password=${Uri.encode(c.pass)}&action=$action$extra"

    private fun cached(dir: File, name: String, url: String): File {
        val f = File(dir, name)
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 12 * 3600_000L) {
            val c = Http.open(url)
            val tmp = File(dir, "$name.tmp")
            c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            c.disconnect()
            tmp.renameTo(f)
        }
        return f
    }

    private fun forEachObject(f: File, block: (Map<String, String>) -> Unit) {
        JsonReader(f.inputStream().bufferedReader()).use { r ->
            if (r.peek() != JsonToken.BEGIN_ARRAY) return
            r.beginArray()
            while (r.hasNext()) {
                if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue }
                val m = HashMap<String, String>(8)
                r.beginObject()
                while (r.hasNext()) {
                    val n = r.nextName()
                    when (r.peek()) {
                        JsonToken.STRING, JsonToken.NUMBER -> m[n] = r.nextString()
                        else -> r.skipValue()
                    }
                }
                r.endObject()
                block(m)
            }
            r.endArray()
        }
    }

    private fun cats(dir: File, name: String, action: String, c: Cred): Map<String, String> {
        val m = HashMap<String, String>()
        forEachObject(cached(dir, name, api(c, action))) { m[it["category_id"] ?: ""] = it["category_name"] ?: "" }
        return m
    }

    fun vod(c: Cred, dir: File): List<Channel> {
        val cat = cats(dir, "vodcat.json", "get_vod_categories", c)
        val out = ArrayList<Channel>()
        forEachObject(cached(dir, "vod.json", api(c, "get_vod_streams"))) { m ->
            val id = m["stream_id"] ?: return@forEachObject
            val ext = m["container_extension"].takeUnless { it.isNullOrEmpty() } ?: "mp4"
            out.add(
                Channel(
                    m["name"] ?: "Película", "${c.base}/movie/${c.user}/${c.pass}/$id.$ext",
                    cat[m["category_id"] ?: ""] ?: "Películas", m["stream_icon"] ?: "", "", 1, 0
                )
            )
        }
        return out
    }

    fun series(c: Cred, dir: File): List<Channel> {
        val cat = cats(dir, "seriescat.json", "get_series_categories", c)
        val out = ArrayList<Channel>()
        forEachObject(cached(dir, "series.json", api(c, "get_series"))) { m ->
            val id = m["series_id"]?.toIntOrNull() ?: return@forEachObject
            out.add(
                Channel(
                    m["name"] ?: "Serie", "", cat[m["category_id"] ?: ""] ?: "Series",
                    m["cover"] ?: "", "", 2, id
                )
            )
        }
        return out
    }

    private fun walk(r: JsonReader, out: MutableList<Map<String, String>>) {
        when (r.peek()) {
            JsonToken.BEGIN_ARRAY -> { r.beginArray(); while (r.hasNext()) walk(r, out); r.endArray() }
            JsonToken.BEGIN_OBJECT -> {
                val m = HashMap<String, String>()
                r.beginObject()
                while (r.hasNext()) {
                    val n = r.nextName()
                    when (r.peek()) {
                        JsonToken.STRING, JsonToken.NUMBER -> m[n] = r.nextString()
                        JsonToken.BEGIN_ARRAY, JsonToken.BEGIN_OBJECT -> walk(r, out)
                        else -> r.skipValue()
                    }
                }
                r.endObject()
                if (m.containsKey("id") && m.containsKey("container_extension")) out.add(m)
            }
            else -> r.skipValue()
        }
    }

    fun episodes(c: Cred, seriesId: Int): List<Channel> {
        val conn = Http.open(api(c, "get_series_info", "&series_id=$seriesId"))
        val eps = ArrayList<Map<String, String>>()
        JsonReader(conn.inputStream.bufferedReader()).use { r ->
            if (r.peek() == JsonToken.BEGIN_OBJECT) {
                r.beginObject()
                while (r.hasNext()) {
                    if (r.nextName() == "episodes") walk(r, eps) else r.skipValue()
                }
                r.endObject()
            }
        }
        conn.disconnect()
        eps.sortWith(compareBy({ it["season"]?.toIntOrNull() ?: 0 }, { it["episode_num"]?.toIntOrNull() ?: 0 }))
        return eps.map { m ->
            Channel(
                "T${m["season"] ?: "1"} E${m["episode_num"] ?: ""}  ${m["title"] ?: ""}",
                "${c.base}/series/${c.user}/${c.pass}/${m["id"]}.${m["container_extension"]}",
                "Episodios", "", "", 2, 0
            )
        }
    }
}
