package com.lite.iptv

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

class MainActivity : Activity(), PhoneServer.Callbacks {
    companion object { var pending: String? = null }

    private val FILE = "list.m3u"
    private val SEC_HOME = 0
    private val SEC_LIVE = 1
    private val SEC_MOVIES = 2
    private val SEC_SERIES = 3
    private val MODE_LIVE = 0
    private val MODE_EPISODES = 1
    private val MODE_SEARCH = 2

    private lateinit var prefs: SharedPreferences
    private lateinit var sidebar: View
    private lateinit var nav: List<TextView>
    private lateinit var homeRv: RecyclerView
    private lateinit var liveBox: View
    private lateinit var catBox: View
    private lateinit var listTitle: TextView
    private lateinit var listSub: TextView
    private lateinit var catTitle: TextView
    private lateinit var catSub: TextView
    private lateinit var groupsRv: RecyclerView
    private lateinit var channelsRv: RecyclerView
    private lateinit var chipsRv: RecyclerView
    private lateinit var gridRv: RecyclerView
    private lateinit var status: TextView

    private lateinit var homeAd: HomeAdapter
    private lateinit var groupAd: GroupAdapter
    private lateinit var chAd: ChannelAdapter
    private lateinit var chipAd: ChipAdapter
    private lateinit var posterAd: PosterAdapter
    private val ui = Handler(Looper.getMainLooper())

    private var section = SEC_HOME
    private var listMode = MODE_LIVE
    private var groupNames = listOf<String>()
    private var chipNames = listOf<String>()
    private var favSet = HashSet<String>()
    private var pendingGroup = 1
    private var pendingChip = 0
    private var lastGridPos = 0
    private var inSeries = false
    private var seriesOrigin = SEC_HOME
    private var baseStatus = ""
    private var headerEpg = ""
    private var cred: Xtream.Cred? = null
    private var sig = ""
    @Volatile private var epgBusy = false
    private var server: PhoneServer? = null
    private var qrDlg: AlertDialog? = null

    private val pickRun = Runnable { showGroup(pendingGroup) }
    private val chipRun = Runnable {
        if ((section == SEC_MOVIES || section == SEC_SERIES) && !inSeries && listMode == MODE_LIVE && catBox.visibility == View.VISIBLE)
            applyChip(pendingChip)
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Ui.wrap(base))

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Theme.load(this)
        sig = Theme.signature(this)
        window.setBackgroundDrawable(ColorDrawable(Theme.bg))
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).setBackgroundColor(Theme.bg)
        sidebar = findViewById(R.id.sidebar)
        sidebar.setBackgroundColor(Theme.side)
        prefs = getSharedPreferences("p", MODE_PRIVATE)
        favSet = HashSet(prefs.getStringSet("favs", emptySet()) ?: emptySet())

        homeRv = findViewById(R.id.homeRv)
        liveBox = findViewById(R.id.liveBox)
        catBox = findViewById(R.id.catBox)
        listTitle = findViewById(R.id.listTitle)
        listSub = findViewById(R.id.listSub)
        catTitle = findViewById(R.id.catTitle)
        catSub = findViewById(R.id.catSub)
        groupsRv = findViewById(R.id.groups)
        channelsRv = findViewById(R.id.channels)
        chipsRv = findViewById(R.id.chips)
        gridRv = findViewById(R.id.grid)
        status = findViewById(R.id.status)

        status.setTextColor(Theme.dim)
        listTitle.setTextColor(Theme.text); listSub.setTextColor(Theme.dim)
        catTitle.setTextColor(Theme.text); catSub.setTextColor(Theme.dim)
        findViewById<TextView>(R.id.brand).setTextColor(Theme.text)
        findViewById<View>(R.id.brandBar).backgroundTintList = ColorStateList.valueOf(Theme.accent)

        val gl = groupsRv.layoutParams
        gl.width = (Theme.groupW * resources.displayMetrics.density).toInt()
        groupsRv.layoutParams = gl

        // Barra lateral
        nav = listOf(R.id.navHome, R.id.navLive, R.id.navMovies, R.id.navSeries, R.id.navSearch, R.id.navSettings)
            .map { findViewById<TextView>(it) }
        val navIcons = listOf(R.drawable.ic_home, R.drawable.ic_live, R.drawable.ic_movie, R.drawable.ic_series, R.drawable.ic_search, R.drawable.ic_settings)
        nav.forEachIndexed { i, v ->
            v.background = Theme.navBg()
            v.setTextColor(Theme.navText())
            val d = resources.getDrawable(navIcons[i], theme).mutate()
            d.setTintList(Theme.navText())
            v.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null)
            v.setOnFocusChangeListener { x, f -> Ui.scale(x, f) }
            v.setOnClickListener { onNav(i) }
            // ▲ ▼ siempre recorren la barra lateral (sin saltar al contenido por geometría).
            v.nextFocusUpId = if (i > 0) nav[i - 1].id else v.id
            v.nextFocusDownId = if (i < nav.size - 1) nav[i + 1].id else v.id
        }

        // Inicio
        homeRv.layoutManager = LinearLayoutManager(this)
        homeRv.itemAnimator = null
        homeRv.clipChildren = false
        homeRv.setPadding(homeRv.paddingLeft, homeRv.paddingTop, homeRv.paddingRight, Theme.dp(24))
        homeAd = HomeAdapter(
            onPlay = { c -> onHomePlay(c) },
            onFav = { c -> toggleFav(c, -1) },
            isFav = { c -> c.key in favSet },
            onWelcome = { qrDialog() }
        )
        homeRv.adapter = homeAd

        // En vivo / episodios / búsqueda
        groupAd = GroupAdapter { i ->
            groupAd.select(i)
            pendingGroup = i
            ui.removeCallbacks(pickRun)
            ui.postDelayed(pickRun, 150)
        }
        chAd = ChannelAdapter(
            onPlay = { i -> onRowItem(i) },
            onFav = { c, pos -> toggleFav(c, pos) },
            isFav = { c -> c.key in favSet }
        )
        for (rv in listOf(groupsRv, channelsRv)) {
            rv.layoutManager = LinearLayoutManager(this)
            rv.itemAnimator = null
            rv.setHasFixedSize(true)
            rv.setItemViewCacheSize(8)
        }
        groupsRv.adapter = groupAd
        channelsRv.adapter = chAd

        // Películas / series
        chipAd = ChipAdapter { i ->
            chipAd.select(i)
            pendingChip = i
            ui.removeCallbacks(chipRun)
            ui.postDelayed(chipRun, 140)
        }
        chipsRv.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        chipsRv.itemAnimator = null
        chipsRv.clipChildren = false
        chipsRv.adapter = chipAd
        gridRv.itemAnimator = null
        gridRv.clipChildren = false
        posterAd = PosterAdapter(0, false, onPlay = { c -> onPoster(c) }, onFav = { c -> toggleFav(c, posterAd.items.indexOf(c)) }, isFav = { c -> c.key in favSet })
        gridRv.adapter = posterAd

        showHome(false)
        ui.postDelayed({ checkUpdate(false) }, 4500)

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
        ui.removeCallbacksAndMessages(null)
        server?.stop()
    }

    private fun runAct(a: String) {
        when (a) {
            "qr" -> qrDialog()
            "login" -> loginDialog()
            "url" -> urlDialog()
            "file" -> pickFile()
            "reload" -> reload()
            "update" -> checkUpdate(true)
        }
    }

    // ---------- Navegación ----------
    private fun onNav(i: Int) {
        when (i) {
            0 -> setSection(SEC_HOME, focusContent = true)
            1 -> setSection(SEC_LIVE, focusContent = true)
            2 -> setSection(SEC_MOVIES, focusContent = true)
            3 -> setSection(SEC_SERIES, focusContent = true)
            4 -> searchDialog()
            5 -> startActivityForResult(Intent(this, SettingsActivity::class.java), 9)
        }
    }

    private fun updateNav() {
        for (i in 0..3) nav[i].isActivated = i == section
        nav[4].isActivated = listMode == MODE_SEARCH
    }

    private fun setSection(s: Int, focusContent: Boolean = false) {
        section = s
        inSeries = false
        listMode = MODE_LIVE
        showGroups(true)
        updateNav()
        when (s) {
            SEC_HOME -> showHome(focusContent)
            SEC_LIVE -> showLive(resetGroup = true, focusContent = focusContent)
            SEC_MOVIES, SEC_SERIES -> showCatalog(s, focusContent = focusContent, resetChip = true)
        }
    }

    private fun itemsOf(s: Int): List<Channel> = when (s) {
        SEC_LIVE -> Store.live
        SEC_MOVIES -> Store.vod
        SEC_SERIES -> Store.series
        else -> emptyList()
    }

    private fun noun(): String = when (section) {
        SEC_LIVE -> "canales"
        SEC_MOVIES -> "películas"
        SEC_SERIES -> "series"
        else -> "resultados"
    }

    private fun showGroups(show: Boolean) {
        groupsRv.visibility = if (show) View.VISIBLE else View.GONE
        val lp = channelsRv.layoutParams as LinearLayout.LayoutParams
        val want = if (show) Theme.dp(18) else 0
        if (lp.leftMargin != want) {
            lp.leftMargin = want
            channelsRv.layoutParams = lp
        }
    }

    // ---------- Inicio ----------
    private fun featured(): Channel? {
        val pool = (Store.vod.take(600) + Store.series.take(600)).filter { it.logo.startsWith("http") }
        val rated = pool.filter { it.rating.toDoubleOrNull() != null }
        return rated.maxByOrNull { it.rating.toDoubleOrNull() ?: 0.0 }
            ?: pool.firstOrNull()
            ?: Store.vod.firstOrNull { it.logo.startsWith("http") }
            ?: Store.series.firstOrNull { it.logo.startsWith("http") }
            ?: Store.vod.firstOrNull()
            ?: Store.series.firstOrNull()
            ?: Store.live.firstOrNull { it.logo.startsWith("http") }
            ?: Store.live.firstOrNull()
    }

    private fun buildRows(): List<HomeAdapter.Row> {
        val out = ArrayList<HomeAdapter.Row>()
        if (Store.all.isEmpty()) return out
        val favs = Store.all.filter { it.key in favSet }
        if (favs.isNotEmpty()) out.add(HomeAdapter.Row("★ Mis favoritos", favs.take(20), false))
        if (Store.vod.isNotEmpty()) out.add(HomeAdapter.Row("Películas", Store.vod.take(20), false))
        if (Store.series.isNotEmpty()) out.add(HomeAdapter.Row("Series", Store.series.take(20), false))
        if (Store.live.isNotEmpty()) {
            val live = (Store.live.filter { it.key in favSet } + Store.live.filter { it.key !in favSet }).take(20)
            out.add(HomeAdapter.Row("En vivo", live, true))
        }
        return out
    }

    private fun summary(): String =
        "${Store.live.size} canales  ·  ${Store.vod.size} películas  ·  ${Store.series.size} series   ·   OK: abrir   ·   OK mantenido: ★"

    private fun showHome(focusContent: Boolean = false) {
        listMode = MODE_LIVE
        inSeries = false
        homeRv.visibility = View.VISIBLE
        liveBox.visibility = View.GONE
        catBox.visibility = View.GONE
        val hadFocus = homeRv.hasFocus()
        homeAd.setup(featured(), buildRows(), Store.all.isEmpty())
        baseStatus = if (Store.all.isEmpty()) "Sin lista: añade una desde el celular o inicia sesión" else summary()
        status.text = baseStatus
        if (focusContent || hadFocus) focusHome()
    }

    private fun focusHome() {
        homeRv.postDelayed({
            val v = homeRv.layoutManager?.findViewByPosition(0)
            if (v != null) v.requestFocus()
        }, 150)
    }

    private fun onHomePlay(c: Channel) {
        if (c.type == 2 && c.seriesId > 0) { openSeries(c, SEC_HOME); return }
        val list = when (c.type) { 0 -> Store.live; 1 -> Store.vod; 2 -> Store.series; else -> Store.all }
        openChannel(c, list)
    }

    private fun openChannel(c: Channel, list: List<Channel>) {
        val pl = list.filter { it.seriesId == 0 && it.url.isNotEmpty() }
        var idx = pl.indexOf(c)
        if (idx < 0) idx = pl.indexOfFirst { it.key == c.key }
        if (pl.isEmpty() || idx < 0) return
        Store.current = pl
        startActivity(Intent(this, PlayerActivity::class.java).putExtra("i", idx))
    }

    private fun onPoster(c: Channel) {
        if (c.type == 2 && c.seriesId > 0) openSeries(c, section)
        else openChannel(c, posterAd.items)
    }

    private fun onRowItem(i: Int) {
        val c = chAd.items.getOrNull(i) ?: return
        if (c.type == 2 && c.seriesId > 0) { openSeries(c, section); return }
        openChannel(c, chAd.items)
    }

    // ---------- En vivo ----------
    private fun showLive(resetGroup: Boolean, focusContent: Boolean = false) {
        listMode = MODE_LIVE
        inSeries = false
        section = SEC_LIVE
        updateNav()
        homeRv.visibility = View.GONE
        catBox.visibility = View.GONE
        liveBox.visibility = View.VISIBLE
        showGroups(true)
        listTitle.text = "En vivo"
        val items = Store.live
        groupNames = listOf("★ Favoritos", "Todos") + items.map { it.group }.distinct()
        if (resetGroup) pendingGroup = 1
        pendingGroup = pendingGroup.coerceIn(0, groupNames.size - 1)
        groupAd.items = groupNames
        groupAd.selected = pendingGroup
        groupAd.notifyDataSetChanged()
        showGroup(pendingGroup)
        if (items.isEmpty()) status.text = "La lista no tiene canales en vivo"
        if (focusContent) focusLive()
    }

    private fun showGroup(g: Int) {
        if (g !in groupNames.indices) return
        inSeries = false
        val items = Store.live
        val list = when (g) {
            0 -> items.filter { it.key in favSet }
            1 -> items
            else -> items.filter { it.group == groupNames[g] }
        }
        chAd.items = list
        chAd.notifyDataSetChanged()
        channelsRv.scrollToPosition(0)
        val label = "${list.size} canales"
        listSub.text = "·  $label  ·  OK: ver  ·  OK mantenido: ★"
        baseStatus = "En vivo  ·  $label"
        status.text = baseStatus
        if (list.isEmpty() && g == 0) status.text = "Aún no tienes canales favoritos (mantén pulsado OK sobre un canal para añadir ★)"
    }

    private fun focusLive() {
        groupsRv.postDelayed({
            val v = groupsRv.layoutManager?.findViewByPosition(pendingGroup)
            if (v != null) v.requestFocus() else channelsRv.layoutManager?.findViewByPosition(0)?.requestFocus()
        }, 150)
    }

    // ---------- Películas / series ----------
    private fun firstGridPos(): Int = (gridRv.layoutManager as? GridLayoutManager)?.findFirstVisibleItemPosition() ?: 0

    private fun setupGrid() {
        val dm = resources.displayMetrics
        val d = dm.density
        val avail = dm.widthPixels - (172 * d).toInt() - (56 * d).toInt()
        val gap = (11 * d).toInt()
        val minW = (146 * d).toInt()
        val span = ((avail + gap) / (minW + gap)).toInt().coerceIn(3, 6)
        val cardW = (avail / span) - gap
        val lm = gridRv.layoutManager as? GridLayoutManager
        if (lm == null || lm.spanCount != span) {
            gridRv.layoutManager = GridLayoutManager(this, span)
            gridRv.adapter = posterAd
            gridRv.scrollToPosition(0)
        } else if (gridRv.adapter !== posterAd) gridRv.adapter = posterAd
        posterAd.cardW = cardW
        posterAd.gap = gap
        posterAd.bottomGap = gap
    }

    private fun showCatalog(s: Int, focusContent: Boolean = false, resetChip: Boolean = true, restorePos: Int = -1, focusPoster: Boolean = false) {
        section = s
        inSeries = false
        listMode = MODE_LIVE
        updateNav()
        homeRv.visibility = View.GONE
        liveBox.visibility = View.GONE
        catBox.visibility = View.VISIBLE
        val items = itemsOf(s)
        catTitle.text = if (s == SEC_MOVIES) "Películas" else "Series"
        val names = listOf("Todas", "★ Favoritos") + items.map { it.group }.distinct()
        val sel = if (resetChip) 0 else pendingChip.coerceIn(0, names.size - 1)
        if (names != chipNames) {
            chipNames = names
            chipAd.items = names
            chipAd.selected = sel
            chipAd.notifyDataSetChanged()
            chipsRv.scrollToPosition(sel)
        } else chipAd.select(sel)
        setupGrid()
        applyChip(sel, if (resetChip) -1 else restorePos)
        when {
            focusPoster -> focusPosterPos(if (restorePos >= 0) restorePos else 0)
            focusContent -> focusCatalog()
        }
    }

    private fun applyChip(i: Int, restorePos: Int = -1) {
        if (i !in chipNames.indices) return
        pendingChip = i
        chipAd.select(i)
        val items = itemsOf(section)
        val list = when (i) {
            0 -> items
            1 -> items.filter { it.key in favSet }
            else -> items.filter { it.group == chipNames[i] }
        }
        posterAd.wide = false
        posterAd.items = list
        posterAd.notifyDataSetChanged()
        if (restorePos >= 0) (gridRv.layoutManager as? GridLayoutManager)?.scrollToPositionWithOffset(restorePos.coerceAtLeast(0), 0)
        else gridRv.scrollToPosition(0)
        val label = "${list.size} ${noun()}"
        catSub.text = "·  $label  ·  OK: abrir  ·  OK mantenido: ★"
        baseStatus = "${catTitle.text}  ·  $label"
        status.text = baseStatus
        if (items.isEmpty()) {
            status.text = "Sin ${noun()}. Si tu proveedor es Xtream, inicia sesión con servidor, usuario y contraseña."
        } else if (list.isEmpty() && i == 1) {
            status.text = "Aún no tienes favoritos aquí (mantén pulsado OK sobre una tarjeta para añadir ★)"
        }
    }

    private fun focusCatalog() {
        chipsRv.postDelayed({
            chipsRv.layoutManager?.findViewByPosition(pendingChip)?.requestFocus()
        }, 150)
    }

    private fun focusPosterPos(pos: Int, delay: Long = 180) {
        gridRv.postDelayed({
            val v = gridRv.layoutManager?.findViewByPosition(pos)
            val target = v?.findViewById<View>(R.id.card) ?: v
            if (target == null || !target.requestFocus()) focusCatalog()
        }, delay)
    }

    private fun focusChannel(pos: Int, delay: Long = 170) {
        channelsRv.postDelayed({
            channelsRv.layoutManager?.findViewByPosition(pos)?.requestFocus()
        }, delay)
    }

    // ---------- Series (episodios) ----------
    private fun openSeries(c: Channel, origin: Int) {
        val cr = cred ?: run {
            status.text = "Series: inicia sesión con servidor, usuario y contraseña"
            Toast.makeText(this, "Series: se necesita una lista Xtream", Toast.LENGTH_SHORT).show()
            return
        }
        if (origin == SEC_MOVIES || origin == SEC_SERIES) lastGridPos = firstGridPos()
        status.text = "Cargando episodios de ${c.name}…"
        Thread {
            try {
                val eps = Xtream.episodes(cr, c.seriesId)
                ui.post {
                    if (isFinishing) return@post
                    if (eps.isEmpty()) { status.text = "Esta serie no tiene episodios"; return@post }
                    inSeries = true
                    seriesOrigin = origin
                    listMode = MODE_EPISODES
                    homeRv.visibility = View.GONE
                    catBox.visibility = View.GONE
                    liveBox.visibility = View.VISIBLE
                    showGroups(false)
                    listTitle.text = c.name
                    listSub.text = "·  ${eps.size} episodios  ·  Atrás: volver"
                    chAd.items = eps
                    chAd.notifyDataSetChanged()
                    channelsRv.scrollToPosition(0)
                    baseStatus = "${c.name}  ·  ${eps.size} episodios"
                    status.text = "$baseStatus  ·  OK: reproducir"
                    focusChannel(0)
                }
            } catch (e: Throwable) {
                ui.post { status.text = "Error: ${e.message}" }
            }
        }.start()
    }

    private fun restoreCatalog(origin: Int) {
        if (origin == SEC_MOVIES || origin == SEC_SERIES) {
            showCatalog(origin, resetChip = false, restorePos = lastGridPos, focusPoster = true)
        } else {
            section = SEC_HOME
            updateNav()
            showHome(false)
            focusHome()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            inSeries -> {
                inSeries = false
                listMode = MODE_LIVE
                showGroups(true)
                restoreCatalog(seriesOrigin)
            }
            listMode == MODE_SEARCH -> closeSearch()
            section != SEC_HOME -> {
                setSection(SEC_HOME, focusContent = false)
                focusHome()
            }
            else -> super.onBackPressed()
        }
    }

    private fun closeSearch() {
        listMode = MODE_LIVE
        showGroups(true)
        updateNav()
        when (section) {
            SEC_LIVE -> { showLive(resetGroup = false); focusLive() }
            SEC_MOVIES, SEC_SERIES -> showCatalog(section, resetChip = false, restorePos = lastGridPos, focusPoster = true)
            else -> { showHome(false); focusHome() }
        }
    }

    private fun toggleFav(c: Channel, pos: Int) {
        val k = c.key
        val added = favSet.add(k)
        if (!added) favSet.remove(k)
        prefs.edit().putStringSet("favs", HashSet(favSet)).apply()
        Toast.makeText(this, if (added) "★ Añadido a favoritos" else "Quitado de favoritos", Toast.LENGTH_SHORT).show()
        if (inSeries) return
        if (section == SEC_LIVE && listMode == MODE_LIVE && pendingGroup == 0) {
            showGroup(0)
            focusChannel(pos.coerceAtLeast(0).coerceAtMost((chAd.items.size - 1).coerceAtLeast(0)))
        } else if ((section == SEC_MOVIES || section == SEC_SERIES) && listMode == MODE_LIVE && catBox.visibility == View.VISIBLE && pendingChip == 1) {
            applyChip(1)
            focusPosterPos(pos.coerceAtLeast(0).coerceAtMost((posterAd.items.size - 1).coerceAtLeast(0)))
        }
    }

    // ---------- Búsqueda ----------
    private fun doSearch(q: String) {
        val t = q.trim()
        if (t.isEmpty()) {
            if (listMode == MODE_SEARCH) closeSearch()
            return
        }
        if (catBox.visibility == View.VISIBLE) lastGridPos = firstGridPos()
        status.text = "Buscando «$t»…"
        Thread {
            val f = Ui.fold(t)
            val r = Store.all.filter { Ui.fold(it.name).contains(f) }.take(400)
            ui.post {
                if (isFinishing) return@post
                inSeries = false
                listMode = MODE_SEARCH
                updateNav()
                homeRv.visibility = View.GONE
                catBox.visibility = View.GONE
                liveBox.visibility = View.VISIBLE
                showGroups(false)
                listTitle.text = "Resultados"
                listSub.text = "·  «$t»: ${r.size}  ·  Atrás: volver"
                chAd.items = r
                chAd.notifyDataSetChanged()
                channelsRv.scrollToPosition(0)
                baseStatus = "Búsqueda «$t»: ${r.size} resultados"
                status.text = baseStatus
                if (r.isNotEmpty()) focusChannel(0)
            }
        }.start()
    }

    private fun searchDialog() {
        val et = EditText(this)
        et.hint = "Nombre (vacío = quitar búsqueda)"
        et.setSingleLine()
        et.imeOptions = EditorInfo.IME_ACTION_SEARCH
        et.setTextColor(Theme.text)
        et.setHintTextColor(Theme.dim)
        val d = AlertDialog.Builder(this).setTitle("Buscar").setView(et)
            .setPositiveButton("Buscar") { _, _ -> doSearch(et.text.toString()) }
            .setNegativeButton("Cancelar", null).create()
        et.setOnEditorActionListener { _, _, _ -> d.dismiss(); doSearch(et.text.toString()); true }
        d.show()
        Ui.wide(d, this, 560)
    }

    // ---------- Carga de lista ----------
    private fun playlistUrl(): String = prefs.getString("url", "") ?: ""

    private fun clearCaches() {
        for (n in listOf("vod.json", "vodcat.json", "series.json", "seriescat.json", "epg.xml")) File(cacheDir, n).delete()
    }

    private var m3uVod: List<Channel> = emptyList()
    private var m3uSeries: List<Channel> = emptyList()

    private fun onLoaded(p: Parsed) {
        Store.live = p.channels.filter { it.type == 0 }
        if (Xtream.fromUrl(playlistUrl()) != null) {
            // Con Xtream, películas y series se cargan por la API (portadas, datos y episodios reales),
            // no de las entradas sueltas que trae el M3U.
            m3uVod = p.channels.filter { it.type == 1 }
            m3uSeries = p.channels.filter { it.type == 2 }
            Store.vod = emptyList()
            Store.series = emptyList()
        } else {
            m3uVod = emptyList()
            m3uSeries = emptyList()
            Store.vod = p.channels.filter { it.type == 1 }
            Store.series = p.channels.filter { it.type == 2 }
        }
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
        val u = playlistUrl()
        prefs.edit().remove("epgSrc").apply()
        clearCaches()
        when {
            u.isNotEmpty() -> fetch(u)
            File(cacheDir, FILE).exists() -> loadFile()
            else -> qrDialog()
        }
    }

    private fun startLoad(url: String, epg: String) {
        prefs.edit().putString("url", url).putString("epg", epg.trim()).remove("epgSrc").apply()
        clearCaches()
        fetch(url)
    }

    private fun acceptLogin(hostRaw: String, userRaw: String, passRaw: String, epg: String): Boolean {
        val lg = Source.parseLogin(hostRaw, userRaw, passRaw)
        if (lg == null) {
            status.text = "Faltan servidor, usuario o contraseña"
            Toast.makeText(this, "Completa servidor, usuario y contraseña", Toast.LENGTH_LONG).show()
            return false
        }
        prefs.edit().putString("host", lg.base).putString("user", lg.user).putString("pass", lg.pass).apply()
        startLoad(Source.m3uUrl(lg), epg)
        return true
    }

    private fun acceptUrl(raw: String, epg: String) {
        var u = raw.trim()
        if (u.isEmpty()) return
        // Atajo antiguo servidor:puerto|usuario|clave
        val parts = u.split("|")
        if (parts.size == 3) {
            acceptLogin(parts[0], parts[1], parts[2], epg)
            return
        }
        // Si pegaron un enlace Xtream completo, lo tratamos como inicio de sesión
        Source.fromFullUrl(u)?.let { lg ->
            acceptLogin(lg.base, lg.user, lg.pass, epg)
            return
        }
        u = Source.normalizeUrl(u)
        prefs.edit().remove("host").remove("user").remove("pass").apply()
        startLoad(u, epg)
    }

    // ---------- Películas y series por API Xtream ----------
    private fun loadXtream() {
        val c = Xtream.fromUrl(playlistUrl())
        cred = c
        if (c == null) return
        val needVod = Store.vod.isEmpty()
        val needSeries = Store.series.isEmpty()
        if (!needVod && !needSeries) return
        Thread {
            Thread.currentThread().priority = Thread.MIN_PRIORITY
            if (needVod) {
                try {
                    val v = Xtream.vod(c, cacheDir)
                    ui.post { Store.vod = v; onCatalogUpdated(SEC_MOVIES) }
                } catch (e: Throwable) {
                    ui.post {
                        if (Store.vod.isEmpty() && m3uVod.isNotEmpty()) { Store.vod = m3uVod; onCatalogUpdated(SEC_MOVIES) }
                        status.text = "Películas no disponibles (${e.message})"
                    }
                }
            }
            if (needSeries) {
                try {
                    val s = Xtream.series(c, cacheDir)
                    ui.post { Store.series = s; onCatalogUpdated(SEC_SERIES) }
                } catch (e: Throwable) {
                    ui.post {
                        if (Store.series.isEmpty() && m3uSeries.isNotEmpty()) { Store.series = m3uSeries; onCatalogUpdated(SEC_SERIES) }
                        status.text = "Series no disponibles (${e.message})"
                    }
                }
            }
        }.start()
    }

    private fun onCatalogUpdated(sec: Int) {
        if (isFinishing) return
        if (section == SEC_HOME) { showHome(false); return }
        if (section == sec && listMode == MODE_LIVE && !inSeries) {
            val hadGridFocus = gridRv.hasFocus()
            showCatalog(sec, resetChip = false)
            if (hadGridFocus) focusPosterPos(0)
        } else if (baseStatus.isNotEmpty()) status.text = baseStatus
    }

    // ---------- Guía EPG ----------
    private fun epgUrl(): String {
        val user = prefs.getString("epg", "") ?: ""
        if (user.isNotEmpty()) return user
        if (headerEpg.isNotEmpty()) return headerEpg
        val c = Xtream.fromUrl(playlistUrl()) ?: return ""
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
                ui.post {
                    chAd.refreshEpg(channelsRv)
                    if (section == SEC_HOME && !isFinishing) showHome(false)
                }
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
        tv.setTextColor(Theme.text)
        if (ip != null && srv.start()) {
            server = srv
            val u = "http://$ip:${srv.port}/?k=$key"
            img.setImageBitmap(Ui.qr(u, (190 * resources.displayMetrics.density).toInt()))
            tv.text = "Escanea el QR con la cámara de tu celular (misma red WiFi). En la página escribe el servidor, tu usuario y tu contraseña por separado y pulsa «Conectar».\n\nO abre en el navegador:\n$u"
        } else {
            img.visibility = View.GONE
            tv.text = "No se detectó red. Conecta el TV a WiFi/Ethernet, o usa «Iniciar sesión»."
        }
        val d = AlertDialog.Builder(this)
            .setTitle("Añadir lista desde el celular")
            .setView(v)
            .setPositiveButton("Iniciar sesión") { _, _ -> loginDialog() }
            .setNeutralButton("Archivo / USB") { _, _ -> pickFile() }
            .setNegativeButton("Cerrar", null)
            .setOnDismissListener { server?.stop(); server = null }
            .create()
        qrDlg = d
        d.show()
        Ui.wide(d, this, 660)
    }

    private fun loginDialog() {
        val v = layoutInflater.inflate(R.layout.dialog_login, null)
        val host = v.findViewById<EditText>(R.id.etHost)
        val user = v.findViewById<EditText>(R.id.etUser)
        val pass = v.findViewById<EditText>(R.id.etPass)
        val epg = v.findViewById<EditText>(R.id.etEpg)
        host.setText(prefs.getString("host", ""))
        user.setText(prefs.getString("user", ""))
        pass.setText(prefs.getString("pass", ""))
        epg.setText(prefs.getString("epg", ""))
        for (e in listOf(host, user, pass, epg)) {
            e.setTextColor(Theme.text)
            e.setHintTextColor(Theme.dim)
        }
        val d = AlertDialog.Builder(this)
            .setTitle("Iniciar sesión (Xtream)")
            .setView(v)
            .setPositiveButton("Conectar", null)
            .setNeutralButton("Lista M3U", null)
            .setNegativeButton("Cancelar", null)
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val h = host.text.toString().trim()
                val u = user.text.toString().trim()
                val p = pass.text.toString().trim()
                if (h.isEmpty() || u.isEmpty() || p.isEmpty()) {
                    Toast.makeText(this, "Completa servidor, usuario y contraseña", Toast.LENGTH_LONG).show()
                } else {
                    d.dismiss()
                    acceptLogin(h, u, p, epg.text.toString())
                }
            }
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { d.dismiss(); urlDialog() }
        }
        d.show()
        Ui.wide(d, this, 660)
    }

    private fun urlDialog() {
        val v = layoutInflater.inflate(R.layout.dialog_url, null)
        val url = v.findViewById<EditText>(R.id.etUrl)
        val epg = v.findViewById<EditText>(R.id.etUrlEpg)
        url.setText(prefs.getString("url", ""))
        epg.setText(prefs.getString("epg", ""))
        for (e in listOf(url, epg)) {
            e.setTextColor(Theme.text)
            e.setHintTextColor(Theme.dim)
        }
        val d = AlertDialog.Builder(this)
            .setTitle("Lista M3U directa (URL)")
            .setView(v)
            .setPositiveButton("Cargar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val u = url.text.toString().trim()
                if (u.isEmpty()) Toast.makeText(this, "Escribe la URL de la lista", Toast.LENGTH_SHORT).show()
                else { d.dismiss(); acceptUrl(u, epg.text.toString()) }
            }
        }
        d.show()
        Ui.wide(d, this, 660)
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
                    prefs.edit().remove("url").remove("host").remove("user").remove("pass").remove("epgSrc").apply()
                    clearCaches()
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
            .setMessage("Versión 1.3.${i.code - 100}  (tienes ${BuildConfig.VERSION_NAME})")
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
    override fun onLogin(host: String, user: String, pass: String, epg: String) {
        ui.post {
            qrDlg?.dismiss()
            if (acceptLogin(host, user, pass, epg)) Toast.makeText(this, "Iniciando sesión…", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onList(url: String, epg: String) {
        ui.post {
            qrDlg?.dismiss()
            acceptUrl(url, epg)
            Toast.makeText(this, "Lista recibida", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onFile(f: File) {
        ui.post {
            qrDlg?.dismiss()
            f.renameTo(File(cacheDir, FILE))
            prefs.edit().remove("url").remove("host").remove("user").remove("pass").remove("epgSrc").apply()
            clearCaches()
            loadFile()
        }
    }

    override fun onSearch(q: String) {
        ui.post { qrDlg?.dismiss(); doSearch(q) }
    }
}
