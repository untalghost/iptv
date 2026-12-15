package com.lite.iptv

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ProgressBar
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var pv: PlayerView
    private lateinit var info: TextView
    private lateinit var msg: TextView
    private lateinit var spinner: ProgressBar
    private val h = Handler(Looper.getMainLooper())
    private var idx = 0
    private var tries = 0
    private var hls = false
    private var num = ""
    private val hideInfo = Runnable { info.visibility = View.GONE }
    private val retry = Runnable { play(idx) }
    private val jump = Runnable {
        val n = num.toIntOrNull()
        num = ""
        if (n != null && n >= 1) zapTo(minOf(n, Store.current.size) - 1) else showInfo()
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Ui.wrap(base))

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_player)
        if (Store.current.isEmpty()) { finish(); return }
        pv = findViewById(R.id.pv)
        info = findViewById(R.id.info)
        msg = findViewById(R.id.msg)
        spinner = findViewById(R.id.spinner)
        pv.useController = false
        pv.setShutterBackgroundColor(Color.BLACK)
        idx = intent.getIntExtra("i", 0).coerceAtLeast(0)
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(f: Boolean) {
        super.onWindowFocusChanged(f)
        if (f) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    override fun onStart() {
        super.onStart()
        if (Store.current.isEmpty()) return
        val lc = DefaultLoadControl.Builder()
            .setBufferDurationsMs(10000, 30000, 1500, 3000)
            .setTargetBufferBytes(24 * 1024 * 1024)
            .build()
        val rf = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(Http.UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)
        val p = ExoPlayer.Builder(this, rf)
            .setLoadControl(lc)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(http))
            .build()
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(s: Int) {
                spinner.visibility = if (s == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (s == Player.STATE_READY) { tries = 0; msg.visibility = View.GONE }
            }

            override fun onPlayerError(e: PlaybackException) {
                tries++
                spinner.visibility = View.GONE
                if (tries <= 4) {
                    if (tries >= 2 && live()) hls = !hls
                    msg.text = "Reintentando ($tries/4)…"
                    msg.visibility = View.VISIBLE
                    h.postDelayed(retry, 1500)
                } else {
                    msg.text = "No disponible\n↑ ↓ para cambiar"
                    msg.visibility = View.VISIBLE
                }
            }
        })
        pv.player = p
        player = p
        play(idx)
    }

    private fun live() = Store.current.getOrNull(idx)?.type == 0

    private fun play(i: Int) {
        val list = Store.current
        idx = ((i % list.size) + list.size) % list.size
        val ch = list[idx]
        h.removeCallbacks(retry)
        val mi = MediaItem.Builder().setUri(ch.url)
        if (hls || ch.url.substringBefore('?').contains(".m3u8", true)) mi.setMimeType(MimeTypes.APPLICATION_M3U8)
        player?.apply {
            setMediaItem(mi.build())
            prepare()
            playWhenReady = true
        }
        showInfo()
    }

    private fun zapTo(i: Int) {
        tries = 0
        hls = false
        msg.visibility = View.GONE
        play(i)
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        val hh = s / 3600
        val mm = (s % 3600) / 60
        val ss = s % 60
        return if (hh > 0) "%d:%02d:%02d".format(hh, mm, ss) else "%d:%02d".format(mm, ss)
    }

    private fun showInfo() {
        val c = Store.current[idx]
        var t: String
        if (!live()) {
            val p = player
            val pos = p?.currentPosition ?: 0L
            val d = p?.duration ?: C.TIME_UNSET
            t = c.name + "\n" + (if (p?.playWhenReady == false) "Pausa   " else "") + fmt(pos) +
                (if (d != C.TIME_UNSET && d > 0) " / " + fmt(d) else "") + "\n◄ ►  adelantar / atrasar"
        } else {
            val (now, next) = Epg.nowNext(c)
            t = "${idx + 1}/${Store.current.size}   ${c.name}"
            if (now != null) t += "\nAhora  ${Epg.hm(now.start)}-${Epg.hm(now.stop)}  ${now.title}"
            if (next != null) t += "\nDespués  ${Epg.hm(next.start)}  ${next.title}"
            if (now == null && next == null) t += "\n${c.group}"
        }
        info.text = t
        info.visibility = View.VISIBLE
        h.removeCallbacks(hideInfo)
        h.postDelayed(hideInfo, 4000)
    }

    private fun digit(k: Int): Int = when (k) {
        in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> k - KeyEvent.KEYCODE_0
        in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> k - KeyEvent.KEYCODE_NUMPAD_0
        else -> -1
    }

    private fun seek(ms: Long, e: KeyEvent) {
        val p = player ?: return
        val step = if (e.repeatCount > 2) ms * 4 else ms
        p.seekTo((p.currentPosition + step).coerceAtLeast(0))
        showInfo()
    }

    override fun onKeyDown(k: Int, e: KeyEvent): Boolean {
        val d = digit(k)
        if (d >= 0) {
            num = (num + d).takeLast(4)
            info.text = "Número  $num"
            info.visibility = View.VISIBLE
            h.removeCallbacks(hideInfo)
            h.removeCallbacks(jump)
            h.postDelayed(jump, 1500)
            return true
        }
        return when (k) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> { zapTo(idx + 1); true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> { zapTo(idx - 1); true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND ->
                if (!live()) { seek(-10_000, e); true } else super.onKeyDown(k, e)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ->
                if (!live()) { seek(10_000, e); true } else super.onKeyDown(k, e)
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                player?.let { it.playWhenReady = !it.playWhenReady }; showInfo(); true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_MENU -> {
                if (num.isNotEmpty()) { h.removeCallbacks(jump); jump.run() }
                else {
                    if (!live() && (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER))
                        player?.let { it.playWhenReady = !it.playWhenReady }
                    showInfo()
                }
                true
            }
            else -> super.onKeyDown(k, e)
        }
    }

    override fun onStop() {
        super.onStop()
        h.removeCallbacksAndMessages(null)
        pv.player = null
        player?.release()
        player = null
    }
}
