package com.lite.iptv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * IMPORTANTE (bug del foco): nunca se hace notifyItemChanged sobre la fila que tiene el foco,
 * porque RecyclerView la re-vincula, el foco se pierde y Android lo manda al primer elemento.
 * Los cambios visuales (activado, estrella, guía) se aplican directamente a las vistas.
 */
class GroupAdapter(private val onPick: (Int) -> Unit) : RecyclerView.Adapter<GroupAdapter.VH>() {
    var items: List<String> = emptyList()
    var selected = 1
    private var rv: RecyclerView? = null

    class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)

    override fun onAttachedToRecyclerView(r: RecyclerView) { rv = r }

    fun select(i: Int) {
        selected = i
        val r = rv ?: return
        for (k in 0 until r.childCount) {
            val ch = r.getChildAt(k)
            ch.isActivated = r.getChildAdapterPosition(ch) == i
        }
    }

    override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
        val tv = LayoutInflater.from(p.context).inflate(R.layout.item_group, p, false) as TextView
        tv.background = Theme.itemBg()
        tv.layoutParams.height = Theme.rowPx(p.context, 44)
        return VH(tv)
    }

    override fun onBindViewHolder(h: VH, i: Int) {
        h.tv.text = items[i]
        h.tv.isActivated = i == selected
        h.tv.setOnFocusChangeListener { v, f ->
            Ui.scale(v, f)
            if (f) onPick(h.bindingAdapterPosition)
        }
        h.tv.setOnClickListener { onPick(h.bindingAdapterPosition) }
    }

    override fun getItemCount() = items.size
}

class ChannelAdapter(
    private val onPlay: (Int) -> Unit,
    private val onFav: (Channel, Int) -> Unit,
    private val isFav: (Channel) -> Boolean
) : RecyclerView.Adapter<ChannelAdapter.VH>() {
    var items: List<Channel> = emptyList()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val logo: ImageView = v.findViewById(R.id.logo)
        val name: TextView = v.findViewById(R.id.name)
        val epg: TextView = v.findViewById(R.id.epg)
        val star: TextView = v.findViewById(R.id.star)
    }

    override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
        val v = LayoutInflater.from(p.context).inflate(R.layout.item_channel, p, false)
        v.background = Theme.itemBg()
        v.layoutParams.height = Theme.rowPx(p.context, 60)
        val h = VH(v)
        h.logo.visibility = if (Theme.logos) View.VISIBLE else View.GONE
        return h
    }

    private fun bindEpg(h: VH, c: Channel) {
        val now = if (Theme.epg && c.type == 0) Epg.nowNext(c).first else null
        if (now != null) {
            h.epg.text = "${Epg.hm(now.start)}  ${now.title}"
            h.epg.visibility = View.VISIBLE
        } else h.epg.visibility = View.GONE
    }

    /** Actualiza la guía de las filas visibles sin tocar el foco. */
    fun refreshEpg(rv: RecyclerView) {
        for (k in 0 until rv.childCount) {
            val h = rv.getChildViewHolder(rv.getChildAt(k)) as? VH ?: continue
            val pos = h.bindingAdapterPosition
            if (pos in items.indices) bindEpg(h, items[pos])
        }
    }

    override fun onBindViewHolder(h: VH, i: Int) {
        val c = items[i]
        h.name.text = c.name
        bindEpg(h, c)
        h.star.visibility = if (isFav(c)) View.VISIBLE else View.GONE
        if (Theme.logos) Img.load(h.logo, c.logo)
        h.itemView.setOnFocusChangeListener { v, f -> Ui.scale(v, f) }
        h.itemView.setOnClickListener { onPlay(h.bindingAdapterPosition) }
        h.itemView.setOnLongClickListener {
            val pos = h.bindingAdapterPosition
            onFav(c, pos)
            h.star.visibility = if (isFav(c)) View.VISIBLE else View.GONE
            true
        }
    }

    override fun getItemCount() = items.size
}
