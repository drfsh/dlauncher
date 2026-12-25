package com.therafsh.dlauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Picture
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** Where icons are on the screen, in pixels. */
class Spots {
    val keys = ArrayList<String>()
    val at = ArrayList<Float>()

    fun add(key: String, left: Float, top: Float, size: Float) {
        keys.add(key)
        at.add(left)
        at.add(top)
        at.add(size)
    }
}

/**
 * Pictures of the home screen for the gesture process, made while nothing moves: one as it is, and
 * one without the artwork of the icons, so the icon that is on its way can be left out.
 */
class HomeShots(private val act: MainActivity, private val w: Int, private val h: Int) {
    companion object {
        /** While a picture is recorded icons are drawn at rest, and shades that must not scale are left out. */
        var still = false
            private set
        /** ... and the artwork of the icons too. */
        var bare = false
            private set
        private val exec = Executors.newSingleThreadExecutor()
        private const val LOW = 4
    }

    private val main = Handler(Looper.getMainLooper())
    private var version = 0
    private var taken = -1
    private var busy = 0
    private var then: (() -> Unit)? = null
    /** A finger pulls on the home screen: it changes its size, and pictures do not show that. */
    var pulled = false
    private val soon = Runnable { take() }

    private var over = false

    fun stop() {
        over = true
        main.removeCallbacks(soon)
    }

    /** Something on the home screen looks different now. */
    fun changed(wait: Long = if (act.isFront) 300 else 900) {
        if (pulled || over) return
        version++
        main.removeCallbacks(soon)
        main.postDelayed(soon, wait)
    }

    /** An app is starting: a picture that is still to be taken can wait until it is there. */
    fun away() {
        if (version != taken) changed()
    }

    /** Before a touch changes anything: the pictures must show what is on the screen now. */
    fun fresh() {
        if (version != taken) take()
    }

    fun whenSent(run: () -> Unit) {
        if (busy == 0) run() else then = run
    }

    private fun record(ww: Int, hh: Int, noArt: Boolean = false, draw: (Canvas) -> Unit): Picture {
        val p = Picture()
        still = true
        bare = noArt
        try {
            draw(p.beginRecording(ww, hh))
        } finally {
            still = false
            bare = false
            p.endRecording()
        }
        return p
    }

    private fun hard(p: Picture) = Bitmap.createBitmap(p, p.width, p.height, Bitmap.Config.HARDWARE)

    fun take() {
        main.removeCallbacks(soon)
        val home = act.home
        if (over || !Gestures.on || home.editing || home.dnd.active) return
        act.layoutNow(w, h)
        if (home.width == 0) return
        taken = version
        busy++
        val veil = act.veil()
        val under = when {
            // not blurred it has to be as sharp as the live one
            veil != null && Saver.noBlur -> record(w, h) {
                act.drawUnder(it, true)
                it.drawColor(act.plainShade())
            }
            veil != null -> record(w / LOW, h / LOW) {
                it.scale(1f / LOW, 1f / LOW)
                act.drawUnder(it, true)
            }
            act.libraryShown -> record(w, h) { act.drawUnder(it, false) }
            else -> null
        }
        val pane = if (veil != null) act.pane else null
        val front = record(w, h) { act.drawFront(it) }
        val empty = record(w, h, noArt = true) { act.drawFront(it) }
        val spots = home.spots()
        val calm = home.calm
        val flat = Saver.noBlur
        val shade = act.plainShade()
        exec.execute {
            val u = if (under == null) null else if (veil == null || flat) hard(under) else soft(under, veil, pane, shade)
            val f = hard(front)
            val e = hard(empty)
            main.post {
                Gestures.send(Link.HOME) {
                    putParcelable("home", f.hardwareBuffer)
                    putParcelable("bare", e.hardwareBuffer)
                    if (u != null) putParcelable("under", u.hardwareBuffer)
                    putStringArray("keys", spots.keys.toTypedArray())
                    putFloatArray("at", spots.at.toFloatArray())
                    putBoolean("calm", calm)
                }
                f.recycle()
                e.recycle()
                u?.recycle()
                busy--
                if (busy == 0) then?.let { then = null; it() }
            }
        }
    }

    /** The home screen behind a folder or Spotlight: toned, blurred and shaded, small; or with the glass that belongs in it. */
    private fun soft(p: Picture, m: IosSpec.Material, pane: Pane?, plain: Int): Bitmap {
        val raw = Bitmap.createBitmap(p, p.width, p.height, Bitmap.Config.ARGB_8888)
        val b = Wallpaper.blur(if (m.lum != null && pane != null) Wallpaper.tone(raw, m) else raw, Ui.pt(m.blur) / LOW)
        if (pane != null && Saver.deepGlass) {
            val full = Picture()
            full.beginRecording(w, h).drawRect(0f, 0f, w.toFloat(), h.toFloat(), pane.paint(b, w, h))
            full.endRecording()
            return hard(full)
        }
        Canvas(b).drawColor(plain)
        return b.copy(Bitmap.Config.HARDWARE, false)
    }

    /** The wallpaper as the launcher shows it, and what lies over the older cards of the app switcher. */
    fun wall() {
        val sharp = Wallpaper.sharp ?: return
        val white = Wallpaper.darkTop
        val p = record(w, h) { Wallpaper.draw(it, sharp, w, h) }
        exec.execute {
            val b = hard(p)
            val f = Wallpaper.frost(sharp).copy(Bitmap.Config.HARDWARE, false)
            main.post {
                Gestures.send(Link.WALL, if (white) 1 else 0) {
                    putParcelable("wall", b.hardwareBuffer)
                    putParcelable("frost", f.hardwareBuffer)
                }
                b.recycle()
                f.recycle()
            }
        }
    }
}
