package com.lite.iptv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class GroupAdapter(private val onPick: (Int) -> Unit) : RecyclerView.Adapter<GroupAdapter.VH>() {
    var items: List<String> = emptyList()
    var selected = 1

    class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)

    fun select(i: Int) {
        val old = selected
        selected = i
        notifyItemChanged(old)
        notifyItemChanged(i)
    }

    override fun onCreateViewHolder(p: ViewGroup, t: Int) =
        VH(LayoutInflater.from(p.context).inflate(R.layout.item_group, p, false) as TextView)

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
    private val onFav: (Channel) -> Unit,
    private val isFav: (Channel) -> Boolean
) : RecyclerView.Adapter<ChannelAdapter.VH>() {
    var items: List<Channel> = emptyList()

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val logo: ImageView = v.findViewById(R.id.logo)
        val name: TextView = v.findViewById(R.id.name)
        val epg: TextView = v.findViewById(R.id.epg)
        val star: TextView = v.findViewById(R.id.star)
    }

    override fun onCreateViewHolder(p: ViewGroup, t: Int) =
        VH(LayoutInflater.from(p.context).inflate(R.layout.item_channel, p, false))

    override fun onBindViewHolder(h: VH, i: Int) {
        val c = items[i]
        h.name.text = c.name
        val now = Epg.nowNext(c).first
        if (now != null) {
            h.epg.text = "${Epg.hm(now.start)}  ${now.title}"
            h.epg.visibility = View.VISIBLE
        } else h.epg.visibility = View.GONE
        h.star.visibility = if (isFav(c)) View.VISIBLE else View.GONE
        Img.load(h.logo, c.logo)
        h.itemView.setOnFocusChangeListener { v, f -> Ui.scale(v, f) }
        h.itemView.setOnClickListener { onPlay(h.bindingAdapterPosition) }
        h.itemView.setOnLongClickListener {
            onFav(c)
            notifyItemChanged(h.bindingAdapterPosition)
            true
        }
    }

    override fun getItemCount() = items.size
}
