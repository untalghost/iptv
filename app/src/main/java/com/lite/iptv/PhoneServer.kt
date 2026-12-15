package com.lite.iptv

import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/** Mini servidor HTTP (solo mientras el diálogo QR está abierto). El celular abre la página y envía lista / archivo / búsqueda. */
class PhoneServer(private val key: String, private val dir: File, private val cb: Callbacks) {
    interface Callbacks {
        fun onList(url: String, epg: String)
        fun onFile(f: File)
        fun onSearch(q: String)
    }

    private var ss: ServerSocket? = null
    @Volatile private var running = false
    var port = 0
        private set

    fun start(): Boolean {
        for (p in 8080..8090) {
            try { ss = ServerSocket(p); port = p; break } catch (e: IOException) { }
        }
        val s = ss ?: return false
        running = true
        Thread {
            while (running) {
                try {
                    val c = s.accept()
                    Thread { handle(c) }.start()
                } catch (e: IOException) { break }
            }
        }.start()
        return true
    }

    fun stop() {
        running = false
        try { ss?.close() } catch (e: IOException) { }
    }

    private fun readLine(i: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = i.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) break
        }
        return sb.toString()
    }

    private fun form(s: String): Map<String, String> = s.split("&").filter { it.contains("=") }.associate {
        URLDecoder.decode(it.substringBefore("="), "UTF-8") to URLDecoder.decode(it.substringAfter("="), "UTF-8")
    }

    private fun body(i: BufferedInputStream, len: Long): String {
        val n = minOf(len, 8192L).toInt()
        val buf = ByteArray(n)
        var r = 0
        while (r < n) { val k = i.read(buf, r, n - r); if (k < 0) break; r += k }
        return String(buf, 0, r, Charsets.UTF_8)
    }

    private fun reply(o: OutputStream, code: Int, text: String, type: String = "text/plain; charset=utf-8") {
        val b = text.toByteArray(Charsets.UTF_8)
        val st = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 403 -> "Forbidden"; else -> "Not Found" }
        o.write("HTTP/1.1 $code $st\r\nContent-Type: $type\r\nContent-Length: ${b.size}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n".toByteArray())
        o.write(b)
        o.flush()
    }

    private fun handle(s: Socket) {
        try {
            s.soTimeout = 20000
            val i = BufferedInputStream(s.getInputStream())
            val o = s.getOutputStream()
            val req = readLine(i) ?: return
            val parts = req.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val path = parts[1].substringBefore('?')
            val query = parts[1].substringAfter('?', "")
            var len = 0L
            while (true) {
                val l = readLine(i) ?: break
                if (l.isEmpty()) break
                if (l.startsWith("content-length:", true)) len = l.substring(15).trim().toLongOrNull() ?: 0L
            }
            if (!query.split("&").contains("k=$key")) { reply(o, 403, "Acceso denegado"); return }
            when {
                method == "GET" && path == "/" -> reply(o, 200, PAGE.replace("__K__", key), "text/html; charset=utf-8")
                method == "POST" && path == "/add" -> {
                    val f = form(body(i, len))
                    val u = f["url"]?.trim().orEmpty()
                    if (u.isEmpty()) reply(o, 400, "Falta la URL")
                    else { cb.onList(u, f["epg"]?.trim().orEmpty()); reply(o, 200, "OK") }
                }
                method == "POST" && path == "/search" -> {
                    cb.onSearch(form(body(i, len))["q"].orEmpty()); reply(o, 200, "OK")
                }
                method == "POST" && path == "/file" -> {
                    val tmp = File(dir, "phone.tmp")
                    tmp.outputStream().use { out ->
                        var left = len
                        val buf = ByteArray(16384)
                        while (left > 0) {
                            val n = i.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                            if (n < 0) break
                            out.write(buf, 0, n)
                            left -= n
                        }
                    }
                    cb.onFile(tmp); reply(o, 200, "OK")
                }
                else -> reply(o, 404, "No encontrado")
            }
        } catch (e: Throwable) {
        } finally {
            try { s.close() } catch (e: IOException) { }
        }
    }

    companion object {
        private const val PAGE = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>IPTV Lite</title>
<style>body{font-family:sans-serif;background:#0E1116;color:#F2F5FA;margin:0;padding:20px}
h1{font-size:22px}.c{background:#171C24;padding:16px;border-radius:14px;margin-bottom:16px}
input,button{width:100%;box-sizing:border-box;font-size:17px;padding:14px;border-radius:10px;border:0;margin:6px 0}
input{background:#232c3a;color:#fff}button{background:#3D8BFF;color:#fff;font-weight:bold}
#m{color:#7CFF9B;min-height:24px;margin-bottom:10px}small{color:#8B97A8}</style></head><body>
<h1>IPTV Lite</h1><div id="m"></div>
<div class="c"><b>Añadir lista</b><input id="u" placeholder="URL M3U o servidor:puerto|usuario|clave" autocapitalize="off">
<input id="e" placeholder="URL de guía EPG (opcional)" autocapitalize="off">
<button onclick="add()">Enviar al TV</button></div>
<div class="c"><b>Subir archivo M3U</b><input type="file" id="f"><button onclick="up()">Subir al TV</button></div>
<div class="c"><b>Buscar canal</b><input id="s" placeholder="Nombre del canal"><button onclick="se()">Buscar en el TV</button></div>
<small>Tu celular y el TV deben estar en la misma red WiFi.</small>
<script>
var K="__K__";
function say(t){document.getElementById('m').textContent=t}
function post(p,b){say('Enviando...');fetch(p+'?k='+K,{method:'POST',body:b}).then(function(r){return r.text()}).then(function(t){say(t=='OK'?'Enviado al TV':'Error: '+t)}).catch(function(){say('No se pudo conectar con el TV')})}
function add(){var p=new URLSearchParams();p.set('url',document.getElementById('u').value);p.set('epg',document.getElementById('e').value);post('/add',p.toString())}
function up(){var f=document.getElementById('f').files[0];if(!f){say('Elige un archivo');return}post('/file',f)}
function se(){var p=new URLSearchParams();p.set('q',document.getElementById('s').value);post('/search',p.toString())}
</script></body></html>"""
    }
}
