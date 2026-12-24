package com.therafsh.dlauncher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min

/**
 * The phone's own wallpaper. Android no longer lets an app read it, but it can be seen: the launcher steps aside
 * for half a second, the gesture service takes a picture of the screen, and from then on that picture is the
 * launcher's wallpaper, with glass, gestures and everything. It happens again when the wallpaper changes.
 */
class WallpaperCopy(private val act: MainActivity) {
    private val main = Handler(Looper.getMainLooper())
    private val manager = WallpaperManager.getInstance(act)
    private var stamp = ""
    private var tries = 0
    private var takenAt = 0L
    /** How many pictures in a row still showed the launcher. */
    private var early = 0

    /** The launcher is out of the way now; touches do nothing. */
    var busy = false
        private set

    // the colours of a new wallpaper arrive a little after the wallpaper itself
    private val colours = WallpaperManager.OnColorsChangedListener { _, which ->
        if (which and WallpaperManager.FLAG_SYSTEM == 0 || !wanted()) return@OnColorsChangedListener
        if (SystemClock.uptimeMillis() - takenAt < 5_000) remember() else check()
    }

    fun start() = manager.addOnColorsChangedListener(colours, main)

    fun stop() {
        manager.removeOnColorsChangedListener(colours)
        main.removeCallbacksAndMessages(null)
    }

    private val look = Runnable { check() }

    /** [check], once everything has settled. */
    fun soon() {
        main.removeCallbacks(look)
        main.postDelayed(look, 700)
    }

    /** Is there a picture of what the phone shows now? If not, takes one if the home screen is at rest. */
    fun check() {
        if (busy || tries >= 5 || !act.isFront || !Gestures.on || !wanted()) return
        exec.execute {
            val s = stamp(act)
            val k = kept(act)
            Edge.log("wallpaper $s, picture of $k")
            if (s != k) main.post { begin(s) }
        }
    }

    private fun begin(s: String) {
        if (busy || !act.isFront || !act.hasWindowFocus() || !act.quiet) {
            Edge.log("no picture now: busy $busy, front ${act.isFront}, focus ${act.hasWindowFocus()}, quiet ${act.quiet}")
            return
        }
        busy = true
        tries++
        early = 0
        stamp = s
        act.window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        act.stepAside(true)
        main.postDelayed(::ask, 550)
        main.postDelayed(giveUp, 4000)
    }

    /** A busy phone needs longer than that: the picture may only be taken once the empty screen has really been drawn. */
    private fun ask() {
        if (!busy) return
        if (act.scene.alpha > 0f) {
            main.postDelayed(::ask, 100)
            return
        }
        act.proof.visibility = View.VISIBLE
        act.scene.viewTreeObserver.registerFrameCommitCallback { snap(50) }
        act.scene.invalidate()
    }

    private fun snap(ms: Long) = main.postDelayed({ if (busy) Gestures.send(Link.SNAP) }, ms)

    /** The answer to [Link.SNAP]; null when something lay over the wallpaper. [strip]: the strip at the top has made itself empty for it, too. */
    fun taken(b: Bitmap?, strip: Boolean) {
        if (!busy) return
        if (b == null || !act.isFront || !act.hasWindowFocus()) {
            end()
            main.postDelayed(look, 2000L * tries)
            return
        }
        main.removeCallbacks(giveUp)
        val bar = act.navigationHeight
        exec.execute {
            val soft = b.copy(Bitmap.Config.ARGB_8888, true)
            val x = Proof.x(soft.width)
            val y = soft.height / 2
            val gone = Proof.isIn(soft, x, y)
            val stripGone = strip && Proof.isIn(soft, Proof.stripX(soft.width), Proof.STRIP_Y)
            // the mark could be hidden by something for ever: after two seconds the picture is right without it, too
            if ((!gone || strip && !stripGone) && ++early < 5) {
                Edge.log("the picture came too early: launcher ${!gone}, strip ${strip && !stripGone}")
                main.post {
                    main.removeCallbacks(giveUp)
                    main.postDelayed(giveUp, 4000)
                    snap(400)
                }
                return@execute
            }
            if (gone) Proof.wipe(soft, x, y)
            if (stripGone) Proof.wipe(soft, Proof.stripX(soft.width), Proof.STRIP_Y)
            if (bar in 1..Ui.px(36f)) wipeLine(soft, bar)
            main.post {
                takenAt = SystemClock.uptimeMillis()
                tries = 0
                act.showWallpaper(soft) { end() }
            }
            val f = file(act)
            val part = File(f.path + ".part")
            part.outputStream().use { soft.compress(Bitmap.CompressFormat.JPEG, 97, it) }
            part.renameTo(f)
            Prefs.sp.edit().putString(key(act), stamp).apply()
        }
    }

    /**
     * The thin line of gesture navigation, somewhere in the lowest [bar] pixels, goes out of the picture: its place is
     * filled with the colours just above and below it.
     */
    private fun wipeLine(b: Bitmap, bar: Int) {
        val w = b.width
        val n = bar + Ui.px(6f)
        val top = b.height - n
        if (top < 0) return
        val px = IntArray(w * n)
        b.getPixels(px, 0, w, 0, top, w, n)
        val gap = Ui.px(6f)
        // how different a pixel is from the one a little higher and the one a little lower, whichever is nearer to it
        fun far(x: Int, y: Int): Int {
            val p = px[y * w + x]
            fun d(q: Int) = (16 downTo 0 step 8).sumOf { abs(((p shr it) and 255) - ((q shr it) and 255)) }
            return min(d(px[(y - gap).coerceAtLeast(0) * w + x]), d(px[(y + gap).coerceAtMost(n - 1) * w + x]))
        }
        // the rows that stand out in the middle of the screen
        val middle = (w * 5 / 12) until (w * 7 / 12) step 4
        val rows = (1 until n - 1).filter { y -> middle.count { far(it, y) > 24 } > middle.count() * 3 / 4 }
        if (rows.isEmpty() || rows.last() - rows.first() > Ui.px(7f)) return
        val y0 = (rows.first() - 2).coerceAtLeast(0)
        val y1 = (rows.last() + 2).coerceAtMost(n - 1)
        val y = (rows.first() + rows.last()) / 2
        var left = w / 2
        while (left > 0 && far(left, y) > 12) left--
        var right = w / 2
        while (right < w - 1 && far(right, y) > 12) right++
        for (x in (left - gap).coerceAtLeast(0)..(right + gap).coerceAtMost(w - 1)) {
            val a = px[y0 * w + x]
            val c = px[y1 * w + x]
            for (i in y0 + 1 until y1) {
                val t = (i - y0) / (y1 - y0).toFloat()
                fun mix(s: Int) = (Ui.lerp(((a shr s) and 255).toFloat(), ((c shr s) and 255).toFloat(), t) + 0.5f).toInt() shl s
                px[i * w + x] = (0xFF shl 24) or mix(16) or mix(8) or mix(0)
            }
        }
        b.setPixels(px, 0, w, 0, top, w, n)
        Edge.log("wiped the navigation line: rows ${top + y0}..${top + y1}, columns $left..$right")
    }

    /** Only the colours came late: the picture is right, it needs their name. Another wallpaper needs another picture. */
    private fun remember() = exec.execute {
        val s = stamp(act)
        val k = kept(act)
        Edge.log("late colours $s, picture of $k")
        if (k != null && s.substringBefore('/') == k.substringBefore('/')) Prefs.sp.edit().putString(key(act), s).apply()
        else main.post { check() }
    }

    private val giveUp = Runnable { end() }

    /** The launcher comes back, with or without a new picture. */
    fun end() {
        if (!busy) return
        busy = false
        act.proof.visibility = View.GONE
        main.removeCallbacks(giveUp)
        // the real wallpaper stays behind until the launcher's own picture of it covers the screen again
        act.stepAside(false) {
            if (!busy && !Wallpaper.system) act.window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        }
    }

    companion object {
        private val exec = Executors.newSingleThreadExecutor()

        /** Does the user want the phone's wallpaper? "auto": as soon as there can be a picture of it. */
        fun wanted() = Prefs.wallpaperMode == "system" || Prefs.wallpaperMode == "auto"

        // a phone may show its wallpaper darker in dark mode
        private fun key(c: Context) = if (Ui.isDark(c)) "phone_dark" else "phone_light"
        fun file(c: Context) = File(c.filesDir, key(c) + ".jpg")
        private fun kept(c: Context) = if (file(c).exists()) Prefs.sp.getString(key(c), null) else null

        /** There is a picture, and the phone still shows the same wallpaper. */
        fun ready(c: Context) = kept(c)?.let { it == stamp(c) } == true

        fun forget() = Prefs.sp.edit().remove("phone_dark").remove("phone_light").apply()

        /** Changes with the wallpaper: its number, and its colours unless it is a moving one. */
        private fun stamp(c: Context): String {
            val m = WallpaperManager.getInstance(c)
            val live = m.wallpaperInfo?.packageName
            val colours = if (live == null || live.startsWith("com.miui")) try {
                m.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.let {
                    listOf(it.primaryColor, it.secondaryColor, it.tertiaryColor).joinToString(",") { k -> k?.toArgb()?.toString(16) ?: "-" }
                }
            } catch (_: Exception) { null } else null
            return "${m.getWallpaperId(WallpaperManager.FLAG_SYSTEM)}/$live/$colours"
        }
    }
}
