package com.lite.iptv

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable

/** Ajustes de interfaz (guardados en prefs "ui"). */
object Theme {
    val ACC_N = listOf("Azul", "Verde", "Naranja", "Rojo", "Morado", "Turquesa")
    private val ACC = intArrayOf(0xFF3D8BFF.toInt(), 0xFF2ECC71.toInt(), 0xFFFF8A3D.toInt(), 0xFFE5484D.toInt(), 0xFF9B6BFF.toInt(), 0xFF1FC8C8.toInt())
    val BG_N = listOf("Oscuro", "Negro", "Azul noche", "Gris")
    private val BG = intArrayOf(0xFF0E1116.toInt(), 0xFF000000.toInt(), 0xFF0B1426.toInt(), 0xFF1B1B1F.toInt())
    val ZOOM_N = listOf("80%", "90%", "100%", "115%", "130%")
    private val ZOOM = floatArrayOf(0.8f, 0.9f, 1f, 1.15f, 1.3f)
    val DENS_N = listOf("Compacta", "Normal", "Amplia")
    private val DENS = floatArrayOf(0.85f, 1f, 1.2f)
    val WIDTH_N = listOf("Estrecho", "Normal", "Ancho")
    private val WIDTH = intArrayOf(180, 220, 280)
    val YN = listOf("No", "Sí")

    val OPTS: Map<String, List<String>> = linkedMapOf(
        "zoom" to ZOOM_N, "accent" to ACC_N, "bg" to BG_N, "dens" to DENS_N,
        "width" to WIDTH_N, "logos" to YN, "epg" to YN
    )
    private val DEF = mapOf("zoom" to 2, "accent" to 0, "bg" to 0, "dens" to 1, "width" to 1, "logos" to 1, "epg" to 1)

    var accent = ACC[0]
    var bg = BG[0]
    var surface = 0
    var rowScale = 1f
    var groupW = 220
    var logos = true
    var epg = true
    private var radius = 20f
    private var cs: Drawable.ConstantState? = null

    private fun prefs(c: Context) = c.getSharedPreferences("ui", Context.MODE_PRIVATE)
    fun get(c: Context, k: String): Int = prefs(c).getInt(k, DEF[k]!!).coerceIn(0, OPTS[k]!!.size - 1)
    fun set(c: Context, k: String, v: Int) { prefs(c).edit().putInt(k, v).apply() }
    fun reset(c: Context) { prefs(c).edit().clear().apply() }
    fun zoomOf(c: Context): Float = ZOOM[get(c, "zoom")]
    fun signature(c: Context): String = OPTS.keys.joinToString(",") { get(c, it).toString() }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(x: Int, y: Int) = (x + (y - x) * t).toInt()
        return Color.argb(255, ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
    }

    fun load(c: Context) {
        accent = ACC[get(c, "accent")]
        bg = BG[get(c, "bg")]
        surface = mix(bg, Color.WHITE, 0.14f)
        rowScale = DENS[get(c, "dens")]
        groupW = WIDTH[get(c, "width")]
        logos = get(c, "logos") == 1
        epg = get(c, "epg") == 1
        radius = 10f * c.resources.displayMetrics.density
        cs = null
    }

    private fun shape(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = radius }

    fun itemBg(): Drawable {
        var s = cs
        if (s == null) {
            val d = StateListDrawable()
            d.addState(intArrayOf(android.R.attr.state_focused), shape(accent))
            d.addState(intArrayOf(android.R.attr.state_activated), shape(surface))
            d.addState(intArrayOf(), shape(Color.TRANSPARENT))
            s = d.constantState
            cs = s
        }
        return s!!.newDrawable()
    }

    fun rowPx(c: Context, baseDp: Int): Int = (baseDp * c.resources.displayMetrics.density * rowScale).toInt()
}
