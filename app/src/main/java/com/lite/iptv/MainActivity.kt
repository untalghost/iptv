package com.lite.iptv

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

class MainActivity : Activity(), PhoneServer.Callbacks {
    companion object { var pending: String? = null }

    private val FILE = "list.m3u"
    private lateinit var prefs: SharedPreferences
    private lateinit var groupsRv: RecyclerView
    private lateinit var chRv: RecyclerView
    private lateinit var status: TextView
    private lateinit var groupAd: GroupAdapter
    private lateinit var chAd: ChannelAdapter
    private lateinit var tabs: List<TextView>
    private val ui = Handler(Looper.getMainLooper())
    private var groupNames = listOf<String>()
    private var favSet = HashSet<String>()
    private var pendingGroup = 1
    private var baseStatus = ""
    private var headerEpg = ""
    private var section = 0
    private var inSeries = false
    private var prevList: List<Channel> = emptyList()
    private var prevStatus = ""
    private var prevPos = 0
    private var cred: Xtream.Cred? = null
    private var sig = ""
    @Volatile private var epgBusy = false
    private var server: PhoneServer? = null
    private var qrDlg: AlertDialog? = null
    private val pickRun = Runnable { showGroup(pendingGroup) }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Ui.wrap(base))

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        sig = Theme.signature(this)
        window.setBackgroundDrawable(ColorDrawable(Theme.bg))
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).setBackgroundColor(Theme.bg)
        prefs = getSharedPreferences("p", MODE_PRIVATE)
        favSet = HashSet(prefs.getStringSet("favs", emptySet()) ?: emptySet())
        groupsRv = findViewById(R.id.groups)
        chRv = findViewById(R.id.channels)
        status = findViewById(R.id.status)

        val gl = groupsRv.layoutParams
        gl.width = (Theme.groupW * resources.displayMetrics.density).toInt()
        groupsRv.layoutParams = gl

        groupAd = GroupAdapter { i ->
            groupAd.select(i)
            pendingGroup = i
            ui.removeCallbacks(pickRun)
            ui.postDelayed(pickRun, 150)
        }
        chAd = ChannelAdapter(
            onPlay = { i -> onItem(i) },
            onFav = { c, pos -> toggleFav(c, pos) },
            isFav = { c -> c.key in favSet }
        )
        for (rv in listOf(groupsRv, chRv)) {
            rv.layoutManager = LinearLayoutManager(this)
            rv.itemAnimator = null
            rv.setHasFixedSize(true)
            rv.setItemViewCacheSize(8)
        }
        groupsRv.adapter = groupAd
        chRv.adapter = chAd

        tabs = listOf(R.id.tabLive, R.id.tabMovies, R.id.tabSeries).map { findViewById<TextView>(it) }
        tabs.forEachIndexed { i, t -> t.setOnClickListener { setSection(i) } }
        val btnSearch = findViewById<TextView>(R.id.btnSearch)
        val btnSettings = findViewById<TextView>(R.id.btnSettings)
        for (t in tabs + btnSearch + btnSettings) {
            t.background = Theme.itemBg()
            t.setOnFocusChangeListener { v, f -> Ui.scale(v, f) }
        }
        btnSearch.setOnClickListener { searchDialog() }
        btnSettings.setOnClickListener { startActivityForResult(Intent(this, SettingsActivity::class.java), 9) }
        updateTabs()
        ui.postDelayed({ checkUpdate(false) }, 4000)

        if (File(cacheDir, FILE).exists()) loadFile()
        else {
            status.text = "Añade tu lista escaneando el QR con el celular"
            window.decorView.post { qrDialog() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (Theme.signature(this) != sig) { recreate(); return }
        pending?.let { pending = null; runAct(it) }
    }

    override fun onDestroy() {
        super.onDestroy()
        server?.stop()
    }

    private fun runAct(a: String) {
        when (a) {
            "qr" -> qrDialog()
            "url" -> urlDialog()
            "file" -> pickFile()
            "reload" -> reload()
            "update" -> checkUpdate(true)
        }
    }

    // ---------- Secciones / grupos ----------
    private fun itemsOf(s: Int): List<Channel> = when (s) { 0 -> Store.live; 1 -> Store.vod; else -> Store.series }
    private fun noun() = when (section) { 0 -> "canales"; 1 -> "películas"; else -> "series" }

    private fun updateTabs() { tabs.forEachIndexed { i, t -> t.isActivated = i == section } }

    private fun setSection(s: Int) {
        section = s
        inSeries = false
        updateTabs()
        val items = itemsOf(s)
        groupNames = listOf("★ Favoritos", "Todos") + items.map { it.group }.distinct()
        groupAd.items = groupNames
        groupAd.selected = 1
        groupAd.notifyDataSetChanged()
        showGroup(1)
        if (items.isEmpty()) {
            status.text = if (s == 0) "La lista no tiene canales en vivo"
            else "Sin ${noun()} en esta lista. Si tu proveedor es Xtream, añade la lista con usuario y clave."
        }
        groupsRv.post { groupsRv.layoutManager?.findViewByPosition(1)?.requestFocus() }
    }

    private fun showGroup(g: Int) {
        if (g >= groupNames.size) return
        inSeries = false
        val items = itemsOf(section)
        val list = when (g) {
            0 -> Store.all.filter { it.key in favSet }
            1 -> items
            else -> items.filter { it.group == groupNames[g] }
        }
        applyList(list, "${list.size} ${noun()}")
    }

    private fun applyList(list: List<Channel>, label: String) {
        chAd.items = list
        chAd.notifyDataSetChanged()
        chRv.scrollToPosition(0)
        baseStatus = "$label   ·   OK: abrir   ·   OK mantenido: favorito ★"
        status.text = baseStatus
    }

    private fun focusItem(pos: Int, delay: Long = 150) {
        chRv.postDelayed({ chRv.layoutManager?.findViewByPosition(pos)?.requestFocus() }, delay)
    }

    private fun onItem(i: Int) {
        val c = chAd.items.getOrNull(i) ?: return
        if (c.seriesId > 0) { openSeries(c, i); return }
        val pl = chAd.items.filter { it.seriesId == 0 }
        Store.current = pl
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("i", pl.indexOfFirst { it === c }))
    }

    private fun openSeries(c: Channel, pos: Int) {
        val cr = cred ?: run { status.text = "Series: se necesita una lista Xtream"; return }
        status.text = "Cargando episodios…"
        Thread {
            try {
                val eps = Xtream.episodes(cr, c.seriesId)
                ui.post {
                    if (eps.isEmpty()) { status.text = "Esta serie no tiene episodios"; return@post }
                    prevList = chAd.items; prevStatus = baseStatus; prevPos = pos; inSeries = true
                    applyList(eps, "${c.name}: ${eps.size} episodios   ·   Atrás: volver")
                    focusItem(0)
                }
            } catch (e: Throwable) {
                ui.post { status.text = "Error: ${e.message}" }
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (inSeries) {
            inSeries = false
            chAd.items = prevList
            chAd.notifyDataSetChanged()
            baseStatus = prevStatus
            status.text = baseStatus
            chRv.scrollToPosition(prevPos)
            focusItem(prevPos, 200)
        } else super.onBackPressed()
    }

    private fun toggleFav(c: Channel, pos: Int) {
        val k = c.key
        val added = favSet.add(k)
        if (!added) favSet.remove(k)
        prefs.edit().putStringSet("favs", HashSet(favSet)).apply()
        Toast.makeText(this, if (added) "★ Añadido a favoritos" else "Quitado de favoritos", Toast.LENGTH_SHORT).show()
        if (groupAd.selected == 0 && !inSeries) {
            showGroup(0)
            focusItem(minOf(pos, chAd.items.size - 1).coerceAtLeast(0))
        }
    }

    // ---------- Búsqueda ----------
    private fun doSearch(q: String) {
        val t = q.trim()
        if (t.isEmpty()) { showGroup(groupAd.selected); return }
        status.text = "Buscando…"
        Thread {
            val f = Ui.fold(t)
            val r = Store.all.filter { Ui.fold(it.name).contains(f) }
            ui.post {
                inSeries = false
                applyList(r, "Búsqueda «$t»: ${r.size} resultados")
                focusItem(0)
            }
        }.start()
    }

    private fun searchDialog() {
        val et = EditText(this)
        et.hint = "Nombre (vacío = quitar búsqueda)"
        et.setSingleLine()
        et.imeOptions = EditorInfo.IME_ACTION_SEARCH
        val d = AlertDialog.Builder(this).setTitle("Buscar").setView(et)
            .setPositiveButton("Buscar") { _, _ -> doSearch(et.text.toString()) }
            .setNegativeButton("Cancelar", null).create()
        et.setOnEditorActionListener { _, _, _ -> d.dismiss(); doSearch(et.text.toString()); true }
        d.show()
        Ui.wide(d, this, 520)
    }

    // ---------- Carga de lista ----------
    private fun onLoaded(p: Parsed) {
        Store.live = p.channels.filter { it.type == 0 }
        Store.vod = p.channels.filter { it.type == 1 }
        Store.series = p.channels.filter { it.type == 2 }
        headerEpg = p.epg
        if (p.channels.isEmpty()) status.text = "La lista está vacía o no es un M3U válido"
        setSection(section)
        loadEpg(epgUrl())
        loadXtream()
    }

    private fun loadFile() {
        val f = File(cacheDir, FILE)
        if (!f.exists()) return
        status.text = "Leyendo lista…"
        Thread {
            try {
                val l = M3u.parse(f)
                ui.post { onLoaded(l) }
            } catch (e: Throwable) {
                ui.post { status.text = "Error: ${e.message}" }
            }
        }.start()
    }

    private fun fetch(u: String) {
        status.text = "Descargando lista…"
        Thread {
            try {
                val c = Http.open(u)
                val tmp = File(cacheDir, "$FILE.tmp")
                c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                c.disconnect()
                tmp.renameTo(File(cacheDir, FILE))
                ui.post { loadFile() }
            } catch (e: Throwable) {
                ui.post { status.text = "Error: ${e.message}" }
            }
        }.start()
    }

    private fun reload() {
        val u = prefs.getString("url", "") ?: ""
        prefs.edit().remove("epgSrc").apply()
        for (n in listOf("vod.json", "vodcat.json", "series.json", "seriescat.json")) File(cacheDir, n).delete()
        when {
            u.isNotEmpty() -> fetch(u)
            File(cacheDir, FILE).exists() -> loadFile()
            else -> qrDialog()
        }
    }

    private fun acceptUrl(raw: String, epg: String) {
        var u = raw.trim()
        val p = u.split("|")
        if (!u.contains("://") && p.size == 3)
            u = "http://${p[0]}/get.php?username=${Uri.encode(p[1])}&password=${Uri.encode(p[2])}&type=m3u_plus&output=ts"
        if (!u.startsWith("http")) u = "http://$u"
        prefs.edit().putString("url", u).putString("epg", epg.trim()).remove("epgSrc").apply()
        for (n in listOf("vod.json", "vodcat.json", "series.json", "seriescat.json")) File(cacheDir, n).delete()
        fetch(u)
    }

    // ---------- Películas y series por API Xtream ----------
    private fun loadXtream() {
        val c = Xtream.fromUrl(prefs.getString("url", "") ?: "")
        cred = c
        if (c == null) return
        val needVod = Store.vod.isEmpty()
        val needSeries = Store.series.isEmpty()
        if (!needVod && !needSeries) return
        Thread {
            Thread.currentThread().priority = Thread.MIN_PRIORITY
            if (needVod) {
                try {
                    ui.post { status.text = "Cargando películas…" }
                    val v = Xtream.vod(c, cacheDir)
                    ui.post { Store.vod = v; if (section == 1) setSection(1) else status.text = baseStatus }
                } catch (e: Throwable) {
                    ui.post { status.text = "Películas no disponibles (${e.message})" }
                }
            }
            if (needSeries) {
                try {
                    ui.post { status.text = "Cargando series…" }
                    val s = Xtream.series(c, cacheDir)
                    ui.post { Store.series = s; if (section == 2) setSection(2) else status.text = baseStatus }
                } catch (e: Throwable) {
                    ui.post { status.text = "Series no disponibles (${e.message})" }
                }
            }
        }.start()
    }

    // ---------- Guía EPG ----------
    private fun epgUrl(): String {
        val user = prefs.getString("epg", "") ?: ""
        if (user.isNotEmpty()) return user
        if (headerEpg.isNotEmpty()) return headerEpg
        val c = Xtream.fromUrl(prefs.getString("url", "") ?: "") ?: return ""
        return "${c.base}/xmltv.php?username=${Uri.encode(c.user)}&password=${Uri.encode(c.pass)}"
    }

    private fun loadEpg(url: String) {
        if (url.isEmpty() || epgBusy) return
        epgBusy = true
        Thread {
            Thread.currentThread().priority = Thread.MIN_PRIORITY
            try {
                val f = File(cacheDir, "epg.xml")
                val same = prefs.getString("epgSrc", "") == url
                if (!f.exists() || !same || System.currentTimeMillis() - f.lastModified() > 6 * 3600_000L) {
                    val c = Http.open(url)
                    val tmp = File(cacheDir, "epg.tmp")
                    c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                    c.disconnect()
                    tmp.renameTo(f)
                    prefs.edit().putString("epgSrc", url).apply()
                }
                Epg.load(f)
                ui.post { chAd.refreshEpg(chRv) }
            } catch (e: Throwable) {
                // la guía es opcional: se ignora el error
            } finally {
                epgBusy = false
            }
        }.start()
    }

    // ---------- QR / celular ----------
    private fun qrDialog() {
        server?.stop()
        qrDlg?.dismiss()
        val key = (1..6).map { "abcdefghjkmnpqrstuvwxyz23456789".random() }.joinToString("")
        val srv = PhoneServer(key, cacheDir, this)
        val ip = Ui.localIp()
        val v = layoutInflater.inflate(R.layout.dialog_qr, null)
        val img = v.findViewById<ImageView>(R.id.qr)
        val tv = v.findViewById<TextView>(R.id.qrText)
        if (ip != null && srv.start()) {
            server = srv
            val u = "http://$ip:${srv.port}/?k=$key"
            img.setImageBitmap(Ui.qr(u, (190 * resources.displayMetrics.density).toInt()))
            tv.text = "Escanea el QR con la cámara de tu celular (misma red WiFi) y pega tu lista.\n\nO abre en el navegador:\n$u"
        } else {
            img.visibility = View.GONE
            tv.text = "No se detectó red. Conecta el TV a WiFi/Ethernet, o usa «Escribir URL»."
        }
        val d = AlertDialog.Builder(this)
            .setTitle("Añadir lista desde el celular")
            .setView(v)
            .setPositiveButton("Escribir URL") { _, _ -> urlDialog() }
            .setNeutralButton("Archivo / USB") { _, _ -> pickFile() }
            .setNegativeButton("Cerrar", null)
            .setOnDismissListener { server?.stop(); server = null }
            .create()
        qrDlg = d
        d.show()
        Ui.wide(d, this, 640)
    }

    private fun urlDialog() {
        val et = EditText(this)
        et.setText(prefs.getString("url", ""))
        et.hint = "http://servidor/lista.m3u   o   servidor:puerto|usuario|clave"
        et.setSingleLine()
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val d = AlertDialog.Builder(this).setTitle("Lista M3U / Xtream").setView(et)
            .setPositiveButton("Cargar") { _, _ -> if (et.text.isNotBlank()) acceptUrl(et.text.toString(), "") }
            .setNegativeButton("Cancelar", null).create()
        d.show()
        Ui.wide(d, this, 640)
    }

    private fun pickFile() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), 7)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Este TV no tiene explorador de archivos", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(rc: Int, res: Int, data: Intent?) {
        super.onActivityResult(rc, res, data)
        if (rc == 9 && res == RESULT_OK) pending = data?.getStringExtra("act")
        val uri = data?.data
        if (rc == 7 && res == RESULT_OK && uri != null) {
            status.text = "Copiando archivo…"
            Thread {
                try {
                    contentResolver.openInputStream(uri)!!.use { i ->
                        File(cacheDir, FILE).outputStream().use { o -> i.copyTo(o) }
                    }
                    prefs.edit().remove("url").remove("epgSrc").apply()
                    ui.post { loadFile() }
                } catch (e: Throwable) {
                    ui.post { status.text = "Error: ${e.message}" }
                }
            }.start()
        }
    }

    // ---------- Auto-actualización ----------
    private fun checkUpdate(manual: Boolean) {
        if (manual) Toast.makeText(this, "Buscando actualización…", Toast.LENGTH_SHORT).show()
        Thread {
            try {
                val i = Updater.check()
                ui.post {
                    when {
                        i != null && i.code > BuildConfig.VERSION_CODE -> updateDialog(i)
                        manual -> Toast.makeText(this, "Ya tienes la última versión (${BuildConfig.VERSION_NAME})", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Throwable) {
                if (manual) ui.post { Toast.makeText(this, "No se pudo comprobar: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun updateDialog(i: Updater.Info) {
        if (isFinishing) return
        val d = AlertDialog.Builder(this)
            .setTitle("Nueva versión disponible")
            .setMessage("Versión 1.2.${i.code - 100}  (tienes ${BuildConfig.VERSION_NAME})")
            .setPositiveButton("Actualizar") { _, _ -> doUpdate(i) }
            .setNegativeButton("Después", null)
            .create()
        d.show()
        Ui.wide(d, this, 520)
    }

    private fun doUpdate(i: Updater.Info) {
        Thread {
            try {
                val f = File(cacheDir, "update.apk")
                Updater.download(i.url, f) { p -> ui.post { status.text = "Descargando actualización… $p%" } }
                ui.post { status.text = baseStatus; install(f) }
            } catch (e: Throwable) {
                ui.post { status.text = "Error al descargar: ${e.message}" }
            }
        }.start()
    }

    private fun install(f: File) {
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            Toast.makeText(this, "Activa «Permitir de esta fuente» y vuelve a pulsar Actualizar app", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (e: Exception) { }
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fp", f)
            startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            status.text = "No se pudo abrir el instalador: ${e.message}"
        }
    }

    // Callbacks del servidor del celular
    override fun onList(url: String, epg: String) {
        ui.post { qrDlg?.dismiss(); acceptUrl(url, epg); Toast.makeText(this, "Lista recibida", Toast.LENGTH_SHORT).show() }
    }

    override fun onFile(f: File) {
        ui.post {
            qrDlg?.dismiss()
            f.renameTo(File(cacheDir, FILE))
            prefs.edit().remove("url").remove("epgSrc").apply()
            loadFile()
        }
    }

    override fun onSearch(q: String) {
        ui.post { qrDlg?.dismiss(); doSearch(q) }
    }
}
