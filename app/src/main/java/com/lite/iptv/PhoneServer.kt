package com.lite.iptv

import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/** Mini servidor HTTP (solo mientras el diálogo QR está abierto). El celular abre la página y envía login / lista / archivo / búsqueda. */
class PhoneServer(private val key: String, private val dir: File, private val cb: Callbacks) {
    interface Callbacks {
        fun onLogin(host: String, user: String, pass: String, epg: String)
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
                method == "POST" && path == "/login" -> {
                    val f = form(body(i, len))
                    val h = f["host"]?.trim().orEmpty()
                    val u = f["user"]?.trim().orEmpty()
                    val p = f["pass"]?.trim().orEmpty()
                    if (h.isEmpty() || u.isEmpty() || p.isEmpty()) reply(o, 400, "Completa servidor, usuario y contraseña")
                    else { cb.onLogin(h, u, p, f["epg"]?.trim().orEmpty()); reply(o, 200, "OK") }
                }
                method == "POST" && path == "/add" -> {
                    val f = form(body(i, len))
                    val u = f["url"]?.trim().orEmpty()
                    if (u.isEmpty()) reply(o, 400, "Falta la URL de la lista")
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
<style>
*{box-sizing:border-box}body{font-family:system-ui,-apple-system,sans-serif;background:#0B0E14;color:#F2F5FA;margin:0;padding:18px 16px 40px}
h1{font-size:23px;margin:0 0 4px}h1 span{color:#3D8BFF}.sub{color:#8B97A8;font-size:13px;margin-bottom:16px}
.c{background:#151A23;padding:16px;border-radius:16px;margin-bottom:14px;border:1px solid #1F2735}
.c b{font-size:16px}.c small{display:block;color:#8B97A8;font-size:12px;margin:2px 0 10px}
label{display:block;font-size:12px;color:#93A0B4;margin:10px 0 4px}
input{width:100%;font-size:16px;padding:13px 14px;border-radius:10px;border:1px solid #263043;background:#0F141D;color:#fff;outline:none}
input:focus{border-color:#3D8BFF}
button{width:100%;font-size:16px;padding:14px;border-radius:10px;border:0;margin-top:14px;background:#3D8BFF;color:#fff;font-weight:700}
button.alt{background:#232C3A}
#m{min-height:22px;margin-bottom:12px;color:#7CFF9B;font-size:14px;font-weight:600}
.row{display:flex;gap:10px}.row>div{flex:1}
</style></head><body>
<h1>IPTV <span>Lite</span></h1><div class="sub">Conecta tu TV desde el celular · misma red WiFi</div>
<div id="m"></div>
<div class="c"><b>Iniciar sesión (Xtream)</b><small>Escribe el servidor y tu usuario y contraseña por separado.</small>
<label>Servidor</label><input id="h" placeholder="http://servidor:8080  o  servidor:8080" autocapitalize="off" autocorrect="off" spellcheck="false">
<div class="row"><div><label>Usuario</label><input id="u" autocapitalize="off" autocorrect="off" spellcheck="false"></div>
<div><label>Contraseña</label><input id="p" type="password" autocapitalize="off" autocorrect="off" spellcheck="false"></div></div>
<label>Guía EPG (opcional)</label><input id="le" placeholder="Se detecta sola" autocapitalize="off" autocorrect="off" spellcheck="false">
<button onclick="login()">Conectar y cargar lista</button></div>
<div class="c"><b>Lista M3U directa</b><small>Si tu proveedor te dio un enlace .m3u o get.php completo.</small>
<label>URL de la lista</label><input id="url" placeholder="http://servidor/lista.m3u" autocapitalize="off" autocorrect="off" spellcheck="false">
<label>Guía EPG (opcional)</label><input id="ue" placeholder="Se detecta sola" autocapitalize="off" autocorrect="off" spellcheck="false">
<button class="alt" onclick="add()">Cargar lista M3U</button></div>
<div class="c"><b>Archivo desde el celular</b><small>Sube un archivo .m3u que tengas en el teléfono.</small>
<input type="file" id="f" accept=".m3u,.m3u8,.txt,*/*"><button class="alt" onclick="up()">Subir archivo al TV</button></div>
<div class="c"><b>Buscar</b><small>Envía la búsqueda al TV (canales, películas y series).</small>
<input id="s" placeholder="Nombre del canal o película"><button class="alt" onclick="se()">Buscar en el TV</button></div>
<script>
var K="__K__";
function say(t,ok){var m=document.getElementById('m');m.textContent=t;m.style.color=ok===false?'#FF7A7A':'#7CFF9B'}
function v(id){return document.getElementById(id).value.trim()}
function post(p,b,msg){say('Enviando...');fetch(p+'?k='+K,{method:'POST',body:b}).then(function(r){return r.text().then(function(t){return {ok:r.ok,t:t}})}).then(function(x){say(x.ok?msg:'Error: '+x.t,x.ok)}).catch(function(){say('No se pudo conectar con el TV',false)})}
function login(){if(!v('h')||!v('u')||!v('p')){say('Completa servidor, usuario y contraseña',false);return}var b=new URLSearchParams();b.set('host',v('h'));b.set('user',v('u'));b.set('pass',v('p'));b.set('epg',v('le'));post('/login',b.toString(),'Datos enviados al TV. Cargando lista...')}
function add(){if(!v('url')){say('Escribe la URL de la lista',false);return}var b=new URLSearchParams();b.set('url',v('url'));b.set('epg',v('ue'));post('/add',b.toString(),'Lista enviada al TV. Cargando...')}
function up(){var f=document.getElementById('f').files[0];if(!f){say('Elige un archivo',false);return}post('/file',f,'Archivo enviado al TV. Cargando...')}
function se(){var q=v('s');if(!q){say('Escribe qué buscar',false);return}var b=new URLSearchParams();b.set('q',q);post('/search',b.toString(),'Búsqueda enviada al TV')}
</script></body></html>"""
    }
}
