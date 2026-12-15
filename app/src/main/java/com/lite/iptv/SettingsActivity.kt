package com.lite.iptv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class SettingsActivity : Activity() {
    // kind: 0 = título de sección, 1 = acción (devuelve a la pantalla principal), 2 = opción que cambia
    class Row(val title: String, val kind: Int, val key: String = "")

    private lateinit var rv: RecyclerView
    private var rows = listOf<Row>()
    private var lastPos = 1

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Ui.wrap(base))

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Theme.load(this)
        window.setBackgroundDrawable(ColorDrawable(Theme.bg))
        setContentView(R.layout.activity_settings)
        findViewById<View>(R.id.sroot).setBackgroundColor(Theme.bg)
        findViewById<TextView>(R.id.stitleTop).setTextColor(Theme.text)
        findViewById<TextView>(R.id.ssub).setTextColor(Theme.dim)

        rows = listOf(
            Row("LISTA Y APLICACIÓN", 0),
            Row("Añadir lista con QR (celular)", 1, "qr"),
            Row("Iniciar sesión: servidor, usuario y contraseña", 1, "login"),
            Row("Lista M3U directa (URL)", 1, "url"),
            Row("Archivo / USB", 1, "file"),
            Row("Recargar lista", 1, "reload"),
            Row("Actualizar app", 1, "update"),
            Row("INTERFAZ", 0),
            Row("Zoom de la interfaz", 2, "zoom"),
            Row("Color de acento", 2, "accent"),
            Row("Fondo", 2, "bg"),
            Row("Densidad de filas", 2, "dens"),
            Row("Ancho de categorías (En vivo)", 2, "width"),
            Row("Mostrar logos e imágenes", 2, "logos"),
            Row("Mostrar guía (EPG)", 2, "epg"),
            Row("Restablecer interfaz", 1, "resetui"),
            Row("IPTV Lite ${BuildConfig.VERSION_NAME}", 0)
        )
        rv = findViewById(R.id.srv)
        rv.layoutManager = LinearLayoutManager(this)
        rv.itemAnimator = null
        rv.adapter = Ad()
        val pos = s?.getInt("pos", 1) ?: 1
        rv.post {
            rv.scrollToPosition(pos)
            rv.postDelayed({ rv.layoutManager?.findViewByPosition(pos)?.requestFocus() }, 120)
        }
    }

    override fun onSaveInstanceState(o: Bundle) {
        super.onSaveInstanceState(o)
        o.putInt("pos", lastPos)
    }

    private fun change(key: String, dir: Int) {
        val n = Theme.OPTS[key]!!.size
        Theme.set(this, key, (Theme.get(this, key) + dir + n) % n)
        recreate()
    }

    private fun act(a: String) {
        if (a == "resetui") { Theme.reset(this); recreate(); return }
        setResult(RESULT_OK, Intent().putExtra("act", a))
        finish()
    }

    inner class Ad : RecyclerView.Adapter<Ad.VH>() {
        inner class VH(v: View) : RecyclerView.ViewHolder(v)

        override fun getItemViewType(p: Int) = rows[p].kind

        override fun onCreateViewHolder(p: ViewGroup, t: Int): VH {
            if (t == 0) {
                val tv = TextView(p.context)
                tv.setTextColor(Theme.accent)
                tv.textSize = 12.5f
                tv.setPadding(Theme.dp(6), Theme.rowPx(p.context, 14), 0, Theme.rowPx(p.context, 4))
                tv.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                return VH(tv)
            }
            val v = LayoutInflater.from(p.context).inflate(R.layout.item_setting, p, false)
            v.background = Theme.itemBg()
            v.findViewById<TextView>(R.id.stitle).setTextColor(Theme.rowText())
            v.findViewById<TextView>(R.id.sval).setTextColor(Theme.subText())
            return VH(v)
        }

        override fun onBindViewHolder(h: VH, i: Int) {
            val r = rows[i]
            if (r.kind == 0) { (h.itemView as TextView).text = r.title; return }
            val v = h.itemView
            v.findViewById<TextView>(R.id.stitle).text = r.title
            val sv = v.findViewById<TextView>(R.id.sval)
            if (r.kind == 2) sv.text = "◄  ${Theme.OPTS[r.key]!![Theme.get(this@SettingsActivity, r.key)]}  ►" else sv.text = ""
            v.setOnFocusChangeListener { x, f -> Ui.scale(x, f); if (f) lastPos = h.bindingAdapterPosition }
            v.setOnClickListener { if (r.kind == 2) change(r.key, 1) else act(r.key) }
            v.setOnKeyListener { _, code, e ->
                if (r.kind == 2 && e.action == KeyEvent.ACTION_DOWN) {
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> { change(r.key, -1); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { change(r.key, 1); true }
                        else -> false
                    }
                } else false
            }
        }

        override fun getItemCount() = rows.size
    }
}
