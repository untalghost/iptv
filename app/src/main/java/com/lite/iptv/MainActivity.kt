package com.lite.iptv

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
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
    private val FILE = "list.m3u"
    private lateinit var prefs: SharedPreferences
    private lateinit var groupsRv: RecyclerView
    private lateinit var chRv: RecyclerView
    private lateinit var status: TextView
    private lateinit var groupAd: GroupAdapter
    private lateinit var chAd: ChannelAdapter
    private val ui = Handler(Looper.getMainLooper())
    private var groupNames = listOf<String>()
    private var favSet = HashSet<String>()
    private var pending = 1
    private var baseStatus = ""
    private var headerEpg = ""
    @Volatile private var epgBusy = false
    private var server: PhoneServer? = null
    private var qrDlg: AlertDialog? = null
    private val pickRun = Runnable { showGroup(pending) }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Ui.wrap(base))

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences("p", MODE_PRIVATE)
        favSet = HashSet(prefs.getStringSet("favs", emptySet()) ?: emptySet())
        groupsRv = findViewById(R.id.groups)
        chRv = findViewById(R.id.channels)
        status = findViewById(R.id.status)

        groupAd = GroupAdapter { i ->
            groupAd.select(i)
            pending = i
            ui.removeCallbacks(pickRun)
            ui.postDelayed(pickRun, 120)
        }
        chAd = ChannelAdapter(
            onPlay = { i ->
                Store.current = chAd.items
                startActivity(Intent(this, PlayerActivity::class.java).putExtra("i", i))
            },
            onFav = { c -> toggleFav(c) },
            isFav = { c -> c.url in favSet }
        )
        for (rv in listOf(groupsRv, chRv)) {
            rv.layoutManager = LinearLayoutManager(this)
            rv.itemAnimator = null
            rv.setHasFixedSize(true)
            rv.setItemViewCacheSize(8)
        }
        groupsRv.adapter = groupAd
        chRv.adapter = chAd

        findViewById<TextView>(R.id.btnPhone).setOnClickListener { qrDialog() }
        findViewById<TextView>(R.id.btnSearch).setOnClickListener { searchDialog() }
        findViewById<TextView>(R.id.btnRefresh).setOnClickListener {
            val u = prefs.getString("url", "") ?: ""
            if (u.isNotEmpty()) {
                prefs.edit().remove("epgSrc").apply()
                fetch(u)
            } else qrDialog()
        }

        findViewById<TextView>(R.id.btnUpdate).setOnClickListener { checkUpdate(true) }
        ui.postDelayed({ checkUpdate(false) }, 4000)

        if (File(cacheDir, FILE).exists()) loadFile()
        else {
            status.text = "Añade tu lista escaneando el QR con el celular"
            window.decorView.post { qrDialog() }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        server?.stop()
    }

    // ---------- Favoritos / listas / búsqueda ----------
    private fun toggleFav(c: Channel) {
        if (!favSet.remove(c.url)) favSet.add(c.url)
        prefs.edit().putStringSet("favs", HashSet(favSet)).apply()
        if (groupAd.selected == 0) showGroup(0)
        Toast.makeText(this, if (c.url in favSet) "★ Añadido a favoritos" else "Quitado de favoritos", Toast.LENGTH_SHORT).show()
    }

    private fun showGroup(g: Int) {
        if (g >= groupNames.size) return
        val list = when (g) {
            0 -> Store.all.filter { it.url in favSet }
            1 -> Store.all
            else -> Store.all.filter { it.group == groupNames[g] }
        }
        applyList(list, "${list.size} canales")
    }

    private fun applyList(list: List<Channel>, label: String) {
        chAd.items = list
        chAd.notifyDataSetChanged()
        chRv.scrollToPosition(0)
        baseStatus = "$label   ·   OK: ver   ·   OK mantenido: favorito ★"
        status.text = baseStatus
    }

    private fun doSearch(q: String) {
        val t = q.trim()
        if (t.isEmpty()) { showGroup(groupAd.selected); return }
        status.text = "Buscando…"
        Thread {
            val f = Ui.fold(t)
            val r = Store.all.filter { Ui.fold(it.name).contains(f) }
            ui.post {
                applyList(r, "Búsqueda «$t»: ${r.size} resultados")
                chRv.postDelayed({ chRv.layoutManager?.findViewByPosition(0)?.requestFocus() }, 150)
            }
        }.start()
    }

    private fun searchDialog() {
        val et = EditText(this)
        et.hint = "Nombre del canal (vacío = quitar búsqueda)"
        et.setSingleLine()
        et.imeOptions = EditorInfo.IME_ACTION_SEARCH
        val d = AlertDialog.Builder(this).setTitle("Buscar canal").setView(et)
            .setPositiveButton("Buscar") { _, _ -> doSearch(et.text.toString()) }
            .setNegativeButton("Cancelar", null).create()
        et.setOnEditorActionListener { _, _, _ -> d.dismiss(); doSearch(et.text.toString()); true }
        d.show()
    }

    private fun onLoaded(p: Parsed) {
        Store.all = p.channels
        headerEpg = p.epg
        groupNames = listOf("★ Favoritos", "Todos") + p.channels.map { it.group }.distinct()
        groupAd.items = groupNames
        groupAd.selected = 1
        groupAd.notifyDataSetChanged()
        showGroup(1)
        if (p.channels.isEmpty()) status.text = "La lista está vacía o no es un M3U válido"
        groupsRv.post { groupsRv.layoutManager?.findViewByPosition(1)?.requestFocus() }
        loadEpg(epgUrl())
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

    private fun acceptUrl(raw: String, epg: String) {
        var u = raw.trim()
        val p = u.split("|")
        if (!u.contains("://") && p.size == 3)
            u = "http://${p[0]}/get.php?username=${Uri.encode(p[1])}&password=${Uri.encode(p[2])}&type=m3u_plus&output=ts"
        if (!u.startsWith("http")) u = "http://$u"
        prefs.edit().putString("url", u).putString("epg", epg.trim()).remove("epgSrc").apply()
        fetch(u)
    }

    // ---------- Guía EPG ----------
    private fun epgUrl(): String {
        val user = prefs.getString("epg", "") ?: ""
        if (user.isNotEmpty()) return user
        if (headerEpg.isNotEmpty()) return headerEpg
        val u = prefs.getString("url", "") ?: ""
        if (u.contains("get.php")) {
            val uri = Uri.parse(u)
            val un = uri.getQueryParameter("username")
            val pw = uri.getQueryParameter("password")
            if (un != null && pw != null)
                return "${uri.scheme}://${uri.authority}/xmltv.php?username=${Uri.encode(un)}&password=${Uri.encode(pw)}"
        }
        return ""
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
                    ui.post { status.text = "Descargando guía de programación…" }
                    val c = Http.open(url)
                    val tmp = File(cacheDir, "epg.tmp")
                    c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                    c.disconnect()
                    tmp.renameTo(f)
                    prefs.edit().putString("epgSrc", url).apply()
                }
                ui.post { status.text = "Procesando guía…" }
                Epg.load(f)
                ui.post { chAd.notifyDataSetChanged(); status.text = baseStatus }
            } catch (e: Throwable) {
                ui.post { status.text = "Guía no disponible (${e.message})" }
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
            img.setImageBitmap(Ui.qr(u, (200 * resources.displayMetrics.density).toInt()))
            tv.text = "Escanea el QR con la cámara del celular (misma red WiFi) y pega tu lista.\n\nO abre:\n$u"
        } else {
            img.visibility = android.view.View.GONE
            tv.text = "No se detectó red. Conecta el TV a WiFi/Ethernet, o usa «Escribir URL»."
        }
        qrDlg = AlertDialog.Builder(this)
            .setTitle("Añadir lista desde el celular")
            .setView(v)
            .setPositiveButton("Escribir URL") { _, _ -> urlDialog() }
            .setNeutralButton("Archivo / USB") { _, _ -> pickFile() }
            .setNegativeButton("Cerrar", null)
            .setOnDismissListener { server?.stop(); server = null }
            .show()
    }

    private fun urlDialog() {
        val et = EditText(this)
        et.setText(prefs.getString("url", ""))
        et.hint = "http://servidor/lista.m3u   o   servidor:puerto|usuario|clave"
        et.setSingleLine()
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        AlertDialog.Builder(this).setTitle("Lista M3U / Xtream").setView(et)
            .setPositiveButton("Cargar") { _, _ -> if (et.text.isNotBlank()) acceptUrl(et.text.toString(), "") }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun pickFile() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), 7)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Este TV no tiene explorador de archivos", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(rc: Int, res: Int, data: Intent?) {
        super.onActivityResult(rc, res, data)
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
        AlertDialog.Builder(this)
            .setTitle("Nueva versión disponible")
            .setMessage("Versión 1.1.${i.code - 100}  (tienes ${BuildConfig.VERSION_NAME})")
            .setPositiveButton("Actualizar") { _, _ -> doUpdate(i) }
            .setNegativeButton("Después", null)
            .show()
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
            Toast.makeText(this, "Activa «Permitir de esta fuente» y pulsa de nuevo «Actualizar app»", Toast.LENGTH_LONG).show()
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

    // Callbacks del servidor del celular (hilo de red -> UI)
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
