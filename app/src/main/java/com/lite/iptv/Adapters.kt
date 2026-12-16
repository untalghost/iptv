package com.lite.iptv

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * IMPORTANTE (bug del foco): nunca se hace notifyItemChanged sobre la fila que tiene el foco,
 * porque RecyclerView la re-vincula, el foco se pierde y Android lo manda al primer elemento.
 * Los cambios visuales (activado, estrella, guía) se aplican directamente a las vistas.
 */

/** Tarjetas tipo plataforma de streaming: pósters 2:3 (películas/series) o fichas 16:9 (en vivo/episodios). */
class PosterAdapter(
    var cardW: Int,
    var wide: Boolean,
    private val onPlay: (Channel) -> Unit,
    private val onFav: (Channel) -> Unit,
    private val isFav: (Channel) -> Boolean
) : RecyclerView.Adapter<PosterAdapter.VH>() {
    var items: List<Channel> = emptyList()
    var gap: Int = 0
    var bottomGap: Int = 0

    /** Columnas de la cuadrícula (0 = fila horizontal de Inicio, sin límites de foco). */
    var gridCols: Int = 0
    var onExitUp: (() -> Unit)? = null
    var onExitLeft: (() -> Unit)? = null

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val card: View = v.findViewById(R.id.card)
        val poster: ImageView = v.findViewById(R.id.poster)
        val ph: TextView = v.findViewById(R.id.placeholder)
        val title: TextView = v.findViewById(R.id.ptitle)
        val sub: TextView = v.findViewById(R.id.psub)
        val star: TextView = v.findViewById(R.id.pstar)
        val ring: View = v.findViewById(R.id.ring)
    }

    override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
        val v = LayoutInflater.from(p.context).inflate(R.layout.item_poster, p, false)
        val h = VH(v)
        h.card.background = Theme.cardBg()
        h.ring.background = Theme.ringBg()
        h.card.clipToOutline = true
        h.title.setTextColor(Theme.text)
        h.sub.setTextColor(Theme.dim)
        return h
    }

    fun subOf(c: Channel): String {
        if (c.type == 0) {
            if (Theme.epg) Epg.nowNext(c).first?.let { return it.title }
            return c.group
        }
        if (c.type == 2 && c.seriesId == 0) return "Episodio"
        return if (c.rating.isNotEmpty()) "★ ${c.rating}  ·  ${c.group}" else c.group
    }

    /** Actualiza la guía de las tarjetas visibles sin tocar el foco. */
    fun refreshEpg(rv: RecyclerView) {
        for (k in 0 until rv.childCount) {
            val h = rv.getChildViewHolder(rv.getChildAt(k)) as? VH ?: continue
            val pos = h.bindingAdapterPosition
            if (pos in items.indices) h.sub.text = subOf(items[pos])
        }
    }

    override fun onBindViewHolder(h: VH, i: Int) {
        val c = items[i]
        val ctx = h.itemView.context
        val d = ctx.resources.displayMetrics.density
        val lp = h.itemView.layoutParams as? ViewGroup.MarginLayoutParams
        if (lp != null) {
            lp.width = cardW
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            lp.marginEnd = gap
            lp.bottomMargin = bottomGap
            h.itemView.layoutParams = lp
        }
        val ch = if (wide) cardW * 9 / 16 else cardW * 3 / 2
        val clp = h.card.layoutParams
        clp.height = ch
        h.card.layoutParams = clp

        val isLive = c.type == 0
        val showImg = Theme.logos && c.logo.startsWith("http")
        h.poster.visibility = if (showImg) View.VISIBLE else View.GONE
        if (showImg) {
            if (isLive) {
                h.poster.setPadding((18 * d).toInt(), (18 * d).toInt(), (18 * d).toInt(), (18 * d).toInt())
                h.poster.scaleType = ImageView.ScaleType.FIT_CENTER
            } else {
                h.poster.setPadding(0, 0, 0, 0)
                h.poster.scaleType = ImageView.ScaleType.CENTER_CROP
            }
            Img.load(h.poster, c.logo, 190)
        } else {
            h.poster.tag = null
            h.poster.setImageDrawable(null)
        }
        if (showImg) {
            h.ph.visibility = View.GONE
        } else {
            h.ph.text = if (c.type == 2 && c.seriesId == 0) "▶" else (c.name.trim().firstOrNull()?.uppercase() ?: "?")
            h.ph.visibility = View.VISIBLE
        }
        h.title.text = c.name
        h.sub.text = subOf(c)
        h.star.visibility = if (isFav(c)) View.VISIBLE else View.GONE
        h.ring.isActivated = h.card.isFocused
        h.card.setOnFocusChangeListener { _, f ->
            val s = if (f) 1.05f else 1f
            h.itemView.animate().scaleX(s).scaleY(s).setDuration(110).start()
            h.title.setTextColor(if (f) Theme.accent else Theme.text)
            h.ring.isActivated = f
        }
        h.card.setOnClickListener { onPlay(c) }
        h.card.setOnLongClickListener {
            onFav(c)
            h.star.visibility = if (isFav(c)) View.VISIBLE else View.GONE
            true
        }
        // Límites del foco: sin saltos raros a la barra lateral al recorrer la cartelera.
        h.card.setOnKeyListener { _, code, e ->
            if (e.action != KeyEvent.ACTION_DOWN || gridCols <= 0) return@setOnKeyListener false
            val p = h.bindingAdapterPosition
            if (p < 0) return@setOnKeyListener false
            when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> p + gridCols >= items.size
                KeyEvent.KEYCODE_DPAD_RIGHT -> p + 1 >= items.size || (p + 1) % gridCols == 0
                KeyEvent.KEYCODE_DPAD_UP -> if (p < gridCols) { onExitUp?.invoke(); true } else false
                KeyEvent.KEYCODE_DPAD_LEFT -> if (p % gridCols == 0) { onExitLeft?.invoke(); true } else false
                else -> false
            }
        }
    }

    override fun getItemCount() = items.size
}

/** Pantalla de Inicio: banner destacado + filas horizontales de pósters. */
class HomeAdapter(
    private val onPlay: (Channel) -> Unit,
    private val onFav: (Channel) -> Unit,
    private val isFav: (Channel) -> Boolean,
    private val onWelcome: () -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    class Row(val title: String, val items: List<Channel>, val wide: Boolean)

    var featured: Channel? = null
    var rows: List<Row> = emptyList()
    var welcome = false

    fun setup(f: Channel?, r: List<Row>, showWelcome: Boolean) {
        featured = f
        rows = r
        welcome = showWelcome
        notifyDataSetChanged()
    }

    override fun getItemCount() = 1 + rows.size
    override fun getItemViewType(position: Int) = if (position == 0) HERO else ROW

    inner class HeroVH(v: View) : RecyclerView.ViewHolder(v) {
        val hero: View = v
        val img: ImageView = v.findViewById(R.id.heroImg)
        val fade: View = v.findViewById(R.id.heroFade)
        val badge: TextView = v.findViewById(R.id.heroBadge)
        val title: TextView = v.findViewById(R.id.heroTitle)
        val meta: TextView = v.findViewById(R.id.heroMeta)
        val plot: TextView = v.findViewById(R.id.heroPlot)
        val hint: TextView = v.findViewById(R.id.heroHint)
        val ph: TextView = v.findViewById(R.id.heroPh)
        val ring: View = v.findViewById(R.id.heroRing)
    }

    inner class RowVH(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.rowTitle)
        val rv: RecyclerView = v.findViewById(R.id.rowRv)
        var pa: PosterAdapter? = null
    }

    override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
        val ctx = p.context
        if (t == HERO) {
            val v = LayoutInflater.from(ctx).inflate(R.layout.item_hero, p, false)
            val h = HeroVH(v)
            h.hero.background = Theme.heroBg()
            h.ring.background = Theme.ringBg()
            h.hero.clipToOutline = true
            h.badge.setTextColor(Theme.accent)
            h.hint.setTextColor(Theme.accent)
            h.title.setTextColor(Theme.text)
            h.meta.setTextColor(Theme.dim)
            h.plot.setTextColor(Theme.text)
            h.plot.alpha = 0.82f
            h.hero.setOnFocusChangeListener { x, f ->
                val s = if (f) 1.02f else 1f
                x.animate().scaleX(s).scaleY(s).setDuration(120).start()
                h.ring.isActivated = f
            }
            return h
        }
        val v = LayoutInflater.from(ctx).inflate(R.layout.item_row, p, false)
        val h = RowVH(v)
        h.title.setTextColor(Theme.text)
        h.rv.layoutManager = LinearLayoutManager(ctx, RecyclerView.HORIZONTAL, false)
        h.rv.itemAnimator = null
        h.rv.overScrollMode = View.OVER_SCROLL_NEVER
        return h
    }

    private fun bindHero(h: HeroVH) {
        val surf = Theme.surface
        val transparent = surf and 0x00FFFFFF
        // La portada ocupa 440dp a la derecha: el degradado funde su borde izquierdo con el fondo.
        val heroW = 732f
        val imgLeft = ((heroW - 440f) / heroW).coerceIn(0.2f, 0.9f)
        h.fade.background = FadeDrawable(
            floatArrayOf(0f, imgLeft - 0.05f, imgLeft + 0.2f, 1f),
            intArrayOf(surf, surf, transparent, transparent)
        )
        val c = featured
        if (welcome || c == null) {
            h.badge.text = "BIENVENIDO"
            h.title.text = "Tu TV, a tu manera"
            h.meta.text = ""
            h.plot.text = "Añade tu lista desde el celular escaneando el código QR, o inicia sesión con servidor, usuario y contraseña."
            h.hint.text = "OK  ·  Añadir lista"
            h.img.tag = null
            h.img.setImageDrawable(null)
            h.img.visibility = View.GONE
            h.ph.text = "▶"
            h.ph.visibility = View.VISIBLE
            h.hero.setOnClickListener { onWelcome() }
            h.hero.setOnLongClickListener(null)
            return
        }
        val isLive = c.type == 0
        val badge = when (c.type) { 1 -> "PELÍCULA DESTACADA"; 2 -> "SERIE DESTACADA"; else -> "EN VIVO" }
        h.badge.text = badge
        h.title.text = c.name
        val meta = ArrayList<String>()
        if (c.group.isNotEmpty()) meta.add(c.group)
        if (c.rating.isNotEmpty()) meta.add("★ ${c.rating}")
        if (isLive) {
            val now = if (Theme.epg) Epg.nowNext(c).first else null
            if (now != null) meta.add("Ahora ${Epg.hm(now.start)}  ${now.title}")
        }
        h.meta.text = meta.joinToString("  ·  ")
        h.meta.visibility = if (h.meta.text.isEmpty()) View.GONE else View.VISIBLE
        val plot = when {
            c.plot.isNotBlank() -> c.plot
            isLive -> "Disfruta de ${c.name} en directo."
            else -> "Pulsa OK para ver ${c.name}."
        }
        h.plot.text = plot
        h.hint.text = if (isLive) "OK  ·  Ver canal" else "OK  ·  Ver ahora"
        val showImg = Theme.logos && c.logo.startsWith("http")
        if (showImg) {
            h.img.visibility = View.VISIBLE
            h.img.setPadding(0, 0, 0, 0)
            h.img.scaleType = ImageView.ScaleType.CENTER_CROP
            Img.load(h.img, c.logo, 300)
            h.ph.visibility = View.GONE
        } else {
            h.img.tag = null
            h.img.setImageDrawable(null)
            h.img.visibility = View.GONE
            h.ph.text = c.name.trim().firstOrNull()?.uppercase() ?: "?"
            h.ph.visibility = View.VISIBLE
        }
        h.hero.setOnClickListener { onPlay(c) }
        h.hero.setOnLongClickListener(null)
    }

    private fun bindRow(h: RowVH, row: Row) {
        h.title.text = row.title
        val d = h.itemView.resources.displayMetrics.density
        val w = if (row.wide) (200 * d).toInt() else (122 * d).toInt()
        val a = h.pa ?: PosterAdapter(w, row.wide, { c -> onPlay(c) }, { c -> onFav(c) }, { c -> isFav(c) }).also {
            h.pa = it
            h.rv.adapter = it
        }
        a.wide = row.wide
        a.cardW = w
        a.gap = (12 * d).toInt()
        a.bottomGap = (4 * d).toInt()
        a.gridCols = 0
        a.items = row.items
        a.notifyDataSetChanged()
    }

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
        if (h is HeroVH) bindHero(h)
        else if (h is RowVH) bindRow(h, rows[position - 1])
    }

    companion object {
        private const val HERO = 0
        private const val ROW = 1
    }
}
