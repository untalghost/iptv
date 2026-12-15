package com.lite.iptv

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable

/** Degradado horizontal con paradas exactas (para fundir la portada del banner con el fondo). */
class FadeDrawable(private val stops: FloatArray, private val colors: IntArray) : Drawable() {
    private val paint = Paint()
    override fun onBoundsChange(bounds: Rect) {
        if (bounds.width() <= 0) return
        paint.shader = LinearGradient(bounds.left.toFloat(), 0f, bounds.right.toFloat(), 0f, colors, stops, Shader.TileMode.CLAMP)
    }
    override fun draw(canvas: Canvas) { canvas.drawRect(bounds, paint) }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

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
    var surface2 = 0
    var side = 0
    var text = 0xFFF2F5FA.toInt()
    var dim = 0xFF93A0B4.toInt()
    var rowScale = 1f
    var groupW = 220
    var logos = true
    var epg = true
    private var radius = 20f
    private var dens = 1f
    private var itemCs: Drawable.ConstantState? = null
    private var navCs: Drawable.ConstantState? = null
    private var cardCs: Drawable.ConstantState? = null
    private var chipCs: Drawable.ConstantState? = null
    private var heroCs: Drawable.ConstantState? = null
    private var labelCs: ColorStateList? = null
    private var actCs: ColorStateList? = null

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
        surface = mix(bg, Color.WHITE, 0.09f)
        surface2 = mix(bg, Color.WHITE, 0.18f)
        side = mix(bg, Color.WHITE, 0.035f)
        rowScale = DENS[get(c, "dens")]
        groupW = WIDTH[get(c, "width")]
        logos = get(c, "logos") == 1
        epg = get(c, "epg") == 1
        dens = c.resources.displayMetrics.density
        radius = 12f * dens
        itemCs = null; navCs = null; cardCs = null; chipCs = null; heroCs = null; ringCs = null
        labelCs = null; actCs = null; subCs = null
    }

    fun dp(v: Int): Int = (v * dens).toInt()

    private fun shape(color: Int, r: Float = radius) = GradientDrawable().apply { setColor(color); cornerRadius = r }

    private fun selector(focused: Drawable, activated: Drawable, normal: Drawable): Drawable {
        val d = StateListDrawable()
        d.addState(intArrayOf(android.R.attr.state_focused), focused)
        d.addState(intArrayOf(android.R.attr.state_activated), activated)
        d.addState(intArrayOf(), normal)
        return d
    }

    /** Filas (canales, ajustes, episodios). */
    fun itemBg(): Drawable {
        var s = itemCs
        if (s == null) {
            s = selector(shape(accent), shape(surface2), shape(Color.TRANSPARENT)).constantState
            itemCs = s
        }
        return s!!.newDrawable()
    }

    /** Botones de la barra lateral. */
    fun navBg(): Drawable {
        var s = navCs
        if (s == null) {
            s = selector(shape(accent), shape(surface2), shape(Color.TRANSPARENT)).constantState
            navCs = s
        }
        return s!!.newDrawable()
    }

    /** Tarjetas de póster. */
    fun cardBg(): Drawable {
        var s = cardCs
        if (s == null) {
            s = selector(shape(mix(surface2, accent, 0.22f)), shape(surface2), shape(surface)).constantState
            cardCs = s
        }
        return s!!.newDrawable()
    }

    private var ringCs: Drawable.ConstantState? = null

    /** Aro de foco que se dibuja encima de la tarjeta; se activa con ring.isActivated desde el listener de foco. */
    fun ringBg(): Drawable {
        var s = ringCs
        if (s == null) {
            val ring = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                setStroke(dp(3), accent)
                cornerRadius = radius
            }
            val clear = shape(Color.TRANSPARENT)
            s = selector(clear, ring, clear).constantState
            ringCs = s
        }
        return s!!.newDrawable()
    }

    /** Chips de categorías. */
    fun chipBg(): Drawable {
        var s = chipCs
        if (s == null) {
            s = selector(shape(accent), shape(surface2), shape(mix(bg, Color.WHITE, 0.07f))).constantState
            chipCs = s
        }
        return s!!.newDrawable()
    }

    /** Banner destacado de Inicio. */
    fun heroBg(): Drawable {
        var s = heroCs
        if (s == null) {
            s = selector(shape(mix(surface, accent, 0.12f)), shape(surface), shape(surface)).constantState
            heroCs = s
        }
        return s!!.newDrawable()
    }

    private fun labelColors(): ColorStateList {
        var c = labelCs
        if (c == null) {
            c = ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_focused),
                    intArrayOf(android.R.attr.state_activated),
                    intArrayOf()
                ),
                intArrayOf(Color.WHITE, accent, text)
            )
            labelCs = c
        }
        return c
    }

    /** Texto e iconos de la barra lateral / chips. */
    fun navText(): ColorStateList = labelColors()

    private var subCs: ColorStateList? = null

    /** Texto secundario (EPG, valores): blanco sobre el foco, gris si no. */
    fun subText(): ColorStateList {
        var c = subCs
        if (c == null) {
            c = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                intArrayOf(Color.WHITE, dim)
            )
            subCs = c
        }
        return c
    }

    /** Texto de las filas (canal, ajustes). */
    fun rowText(): ColorStateList {
        var c = actCs
        if (c == null) {
            c = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()),
                intArrayOf(Color.WHITE, text)
            )
            actCs = c
        }
        return c
    }

    fun rowPx(c: Context, baseDp: Int): Int = (baseDp * c.resources.displayMetrics.density * rowScale).toInt()
}
