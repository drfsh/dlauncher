package com.therafsh.dlauncher

import android.annotation.TargetApi
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.TelephonyManager
import android.view.MotionEvent
import android.view.VelocityTracker
import kotlin.math.abs

/** Control Center. The numbers are SpringBoard's own, or come from films of iOS 26.5; points and seconds. */
@TargetApi(33)
class ControlPage(private val bar: TopBar, private val host: Curtain) : Sheet {
    private val pt = bar.pt
    private val c get() = bar.controls

    /** 0: not there, 1: open. */
    private val open = Spr(0.0)
    /** How far it is pulled beyond that. */
    private val over = Spr(0.0)
    private val tiles = Spr(0.0).tune(1.0, TILE_TIME)
    private var shown = false
    private var closing = false
    private var held = false
    override var gone = false
        private set

    private inner class Tile(val col: Int, val row: Int, val cols: Int, val rows: Int, val name: String) {
        val box = RectF()
        val press = Spr(0.0).tune(0.75, 0.35)
        /** How far it is switched on. */
        val lit = Spr(0.0).tune(1.0, 0.25)
        val round = cols == 1 || rows == 1
    }

    private val all = listOf(
        Tile(0, 0, 2, 2, "links"), Tile(2, 0, 2, 2, "player"),
        Tile(0, 2, 1, 1, "upright"), Tile(1, 2, 1, 1, "silent"), Tile(2, 2, 1, 2, "light"), Tile(3, 2, 1, 2, "sound"),
        Tile(0, 3, 2, 1, "quiet"),
        Tile(0, 4, 1, 1, "torch"), Tile(1, 4, 1, 1, "timer"), Tile(2, 4, 1, 1, "sums"), Tile(3, 4, 1, 1, "camera"),
    )
    private var down: Tile? = null

    // what the sliders show, so that they follow the finger and not the coarse steps of the phone
    private var light = 0f
    private var sound = 0f
    private var sliding: Tile? = null

    private var carrier = Words("", 15f, Letters.SEMIBOLD, 1f)
    private var power = Words("", 15f, Letters.SEMIBOLD, 1f)
    private var charging = false
    /** How far the right side of the status bar has turned into the first line of this page, on its way down. */
    private var turned = 0f
    /** The way it has come, points, and how white the signs have become for it. */
    private var drop = 0f
    private var pale = 0f
    private val near get() = drop < 6f
    /** What was left of the time at the top when the picture of the screen came. */
    private var late = 1f
    private var focus = arrayOf(Words("", 15f, Letters.SEMIBOLD, 1f), Words("", 13f, Letters.REGULAR, 1f))
    private var song = arrayOf(Words("", 15f, Letters.SEMIBOLD, 1f), Words("", 13f, Letters.REGULAR, 1f))
    private var songOf = ""

    override fun begin() {
        gone = false
        closing = false
        shown = false
        held = true
        open.snap(0.0)
        over.snap(0.0)
        tiles.snap(0.0)
        turned = 0f
        drop = 0f
        pale = 0f
        late = 1f
        down = null
        sliding = null
        light = c.brightness
        sound = c.volume
        val b = bar.s.getSystemService(BatteryManager::class.java)
        charging = b.isCharging
        power = Words("${b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%", 15f, Letters.SEMIBOLD, 90 * pt)
        val name = try { bar.s.getSystemService(TelephonyManager::class.java)?.networkOperatorName.orEmpty() } catch (e: Exception) { "" }
        carrier = Words(name.ifEmpty { "No Service" }, 15f, Letters.SEMIBOLD, 180 * pt)
        songOf = "-"
        changed()
        for (t in all) t.lit.snap(t.lit.to)
    }

    override fun changed() {
        for (t in all) t.lit.aim(if (when (t.name) {
            "upright" -> c.upright
            "silent" -> c.silent
            "quiet" -> c.quiet
            "torch" -> c.torch
            else -> false
        }) 1.0 else 0.0)
        if (sliding?.name != "light") light = c.brightness
        if (sliding?.name != "sound") sound = c.volume
        val q = c.quiet
        focus = arrayOf(Words("Focus", 15f, Letters.SEMIBOLD, 92 * pt, color = if (q) Curtain.INK else Color.WHITE),
            Words(if (q) "Do Not Disturb" else "Off", 12f, Letters.REGULAR, 92 * pt, color = if (q) Curtain.INK else Color.WHITE))
        val p = bar.player
        val now = "${p.title}|${p.artist}"
        if (now != songOf) {
            songOf = now
            song = arrayOf(Words(p.title.ifEmpty { "Not Playing" }, 14.5f, Letters.SEMIBOLD, (WIDE - 32) * pt), Words(p.artist, 13f, Letters.REGULAR, (WIDE - 32) * pt))
        }
    }

    override fun behind() {}

    override fun end() {
        down = null
        sliding = null
    }

    // ---- the page follows the finger --------------------------------------------------------------------

    /** Sets it as if the finger had come [way] points down from the top. */
    private fun at(way: Float) {
        open.snap(Ui.clamp01(way / PULL).toDouble())
        over.snap(Ui.rubber(maxOf(0f, way - PULL), RUBBER, 0.33f).toDouble())
    }

    override fun pull(y: Float, way: Float) {
        // it was recognised a little late: it catches up on the way instead of jumping there
        at(way - SLACK * (1f - Ui.progress(way, SLACK, PULL)))
    }

    override fun release(v: Float) {
        held = false
        settle(open.x.toFloat() * PULL + v * 0.25f > 45f, v)
    }

    private fun settle(on: Boolean, v: Float) {
        closing = !on
        open.tune(0.8, 0.55).aim(if (on) 1.0 else 0.0)
        open.v = (v / PULL).toDouble().coerceIn(-12.0, 12.0)
        if (on && open.x > 0.99) open.v = 0.0
        over.tune(0.5, 0.44).aim(0.0)
    }

    override fun close() {
        if (closing && !held) return
        held = false
        settle(false, 0f)
    }

    override fun step(dt: Double): Boolean {
        if (!held) {
            open.step(dt)
            over.step(dt)
        }
        shown = !closing && open.x > if (shown) 0.985 else 0.95
        tiles.aim(if (shown) 1.0 else 0.0).step(dt)
        for (t in all) {
            t.press.aim(if (t === down) 1.0 else 0.0).step(dt)
            t.lit.step(dt)
        }
        if (closing && !held && open.x < 0.004) gone = true
        val p = open.x.toFloat().coerceIn(0f, 1.1f)
        val came = Ui.progress(host.since.toFloat(), 0f, 0.12f)
        host.behind(BLUR * pt * p * came, Ui.progress(p, 0f, 0.15f) * came)
        lead(p, came, dt.toFloat())
        return !(open.near(0.0005) && over.near(0.05) && tiles.near(0.002) && all.all { it.press.near(0.002) && it.lit.near(0.002) } && (turned == 0f || turned == 1f))
    }

    /**
     * The right side of the status bar comes down with the finger and becomes the first line of the page. As long as it fits
     * into the strip at the top that one draws it, then this page. Both are told before they draw the same picture.
     */
    private fun lead(p: Float, came: Float, dt: Float) {
        drop = WAY * Ui.clamp01(p) + over.x.toFloat()
        pale = Ui.progress(p, 0f, 0.15f)
        // half way down it changes quickly, whatever the finger does, and it is itself again before it is back at the top
        turned = if (WAY * p > 35f) minOf(1f, turned + dt / TURN) else maxOf(0f, turned - dt / TURN)
        turned = minOf(turned, Ui.progress(p, 0.05f, 0.48f))
        // behind the page the time is a part of the blurred picture; one that comes late does not bring it back
        val time = if (host.pic != null) 1f - pale * came else 1f - Ui.progress(p, 0f, 0.35f)
        if (host.pic == null) late = time else if (came >= 1f) late = 1f
        bar.crown.along(drop, near, minOf(time, late), pale)
    }

    private val place = StatusLine.Place()

    // ---- drawing -------------------------------------------------------------------------------------------

    private val glass = PictureGlass()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val r = RectF()

    override fun draw(c: Canvas) {
        val p = open.x.toFloat().coerceIn(0f, 1.1f)
        // without a picture of the screen nothing can be blurred: then darker
        val veil = if (host.pic != null) 0.6f else if (Saver.noBlur) 0.94f else 0.86f
        c.drawColor(Color.argb((255 * veil * Ui.clamp01(p)).toInt(), 17, 17, 17))
        val top = bar.mid + 4.6f
        val row = (top + 67 * Ui.clamp01(p) + over.x.toFloat()) * pt
        val a = Ui.progress(p, 0.25f, 0.45f)
        if (bar.ours) {
            if (!near) {
                c.save()
                c.scale(pt, pt)
                bar.line.header(c, bar.signals.now, bar.beside(place), bar.mid + drop, turned, bar.crown.dark * (1 - pale))
                c.restore()
            }
        } else if (a > 0f) {
            var x = 44f
            if (this.c.wifi) {
                bar.glyph(c, R.drawable.glyph_wifi, (x + 9) * pt, row, 18 * pt, Color.WHITE, a)
                x += 25f
            }
            carrier.draw(c, x * pt, row, a)
            power.draw(c, 358 * pt - power.wide, row, a)
            if (charging) bar.glyph(c, R.drawable.glyph_bolt, 358 * pt - power.wide - 10 * pt, row, 18 * pt, Color.rgb(48, 209, 88), a)
        }
        val b = Ui.progress(p, 0.6f, 0.85f)
        bar.glyph(c, R.drawable.glyph_add, 45 * pt, top * pt, 24 * pt, Color.WHITE, b)
        bar.glyph(c, R.drawable.glyph_power_settings_new, 357 * pt, top * pt, 24 * pt, Color.WHITE, b)
        val seen = Ui.clamp01(tiles.x.toFloat())
        if (seen > 0.004f) for (t in all) tile(c, t, seen)
    }

    private fun place(t: Tile) {
        val spread = SPREAD * Ui.clamp01(over.x.toFloat() / 100f) * t.row / 4f
        val x = LEFT + t.col * STEP
        val y = TOP + t.row * STEP + over.x.toFloat() + spread
        t.box.set(x * pt, y * pt, (x + t.cols * STEP - GAP) * pt, (y + t.rows * STEP - GAP) * pt)
        val k = 0.05f * t.press.x.toFloat()
        t.box.inset(-t.box.width() * k / 2, -t.box.height() * k / 2)
    }

    private fun tile(c: Canvas, t: Tile, a: Float) {
        place(t)
        val b = t.box
        val k = 1f + 0.05f * t.press.x.toFloat()
        val corner = if (t.round) minOf(b.width(), b.height()) / 2f else CORNER * pt * k
        val back = host.soft
        if (back != null) c.drawRect(b.left - 2, b.top - 2, b.right + 2, b.bottom + 2,
            glass.paint(back.shader, b, corner / pt / k, GlassLook.TILE, a, sx = pt * k, sy = pt * k))
        else {
            fill.color = if (Saver.noBlur) Color.argb((245 * a).toInt(), 62, 62, 66) else Color.argb((60 * a).toInt(), 255, 255, 255)
            c.drawPath(Ui.continuous(b, corner, path), fill)
        }
        val lit = Ui.clamp01(t.lit.x.toFloat())
        if (lit > 0f) {
            fill.color = Color.argb((242 * a * lit).toInt(), 255, 255, 255)
            c.drawPath(Ui.continuous(b, corner, path), fill)
        }
        c.save()
        c.scale(k, k, b.centerX(), b.centerY())
        r.set(b)
        r.inset(b.width() * (1 - 1 / k) / 2, b.height() * (1 - 1 / k) / 2)
        val x = r.centerX()
        val y = r.centerY()
        fun sign(id: Int, tint: Int) {
            bar.glyph(c, id, x, y, 30 * pt, Color.WHITE, a * (1 - lit))
            bar.glyph(c, id, x, y, 30 * pt, tint, a * lit)
        }
        when (t.name) {
            "links" -> links(c, a)
            "player" -> player(c, a)
            "upright" -> sign(R.drawable.glyph_screen_lock_rotation, RED)
            "silent" -> sign(if (lit > 0.5f) R.drawable.glyph_notifications_off else R.drawable.glyph_notifications, RED)
            "torch" -> sign(R.drawable.glyph_flashlight_on, Ui.BLUE)
            "timer" -> sign(R.drawable.glyph_timer, 0)
            "sums" -> sign(R.drawable.glyph_calculate, 0)
            "camera" -> sign(R.drawable.glyph_photo_camera, 0)
            "quiet" -> {
                bar.glyph(c, R.drawable.glyph_dark_mode, r.left + 35 * pt, y, 28 * pt, Color.WHITE, a * (1 - lit))
                bar.glyph(c, R.drawable.glyph_dark_mode, r.left + 35 * pt, y, 28 * pt, INDIGO, a * lit)
                focus[0].draw(c, r.left + 58 * pt, y - 8 * pt, a)
                focus[1].draw(c, r.left + 58 * pt, y + 10 * pt, a * 0.7f)
            }
            "light" -> slider(c, light, R.drawable.glyph_light_mode, a)
            "sound" -> slider(c, sound, if (sound <= 0f) R.drawable.glyph_volume_off else R.drawable.glyph_volume_up, a)
        }
        c.restore()
    }

    private fun slider(c: Canvas, v: Float, id: Int, a: Float) {
        val level = r.bottom - r.height() * Ui.clamp01(v)
        c.save()
        c.clipPath(Ui.continuous(r, r.width() / 2, path))
        fill.color = Color.argb((235 * a).toInt(), 255, 255, 255)
        c.drawRect(r.left, level, r.right, r.bottom, fill)
        c.restore()
        val y = r.bottom - 32 * pt
        // the sign is dark as far as the white reaches
        c.save()
        c.clipRect(r.left, r.top, r.right, level)
        bar.glyph(c, id, r.centerX(), y, 28 * pt, Color.WHITE, a)
        c.restore()
        c.save()
        c.clipRect(r.left, level, r.right, r.bottom)
        bar.glyph(c, id, r.centerX(), y, 28 * pt, Color.rgb(90, 90, 95), a)
        c.restore()
    }

    /** The middles of the four round switches of the first tile. */
    private fun spot(i: Int, out: FloatArray) {
        out[0] = r.centerX() + (if (i % 2 == 0) -1 else 1) * 35.5f * pt
        out[1] = r.centerY() + (if (i < 2) -1 else 1) * 35.5f * pt
    }

    private val at = FloatArray(2)

    private fun links(c: Canvas, a: Float) {
        for (i in 0..3) {
            spot(i, at)
            val on = when (i) { 0 -> this.c.plane; 1 -> this.c.data; 2 -> this.c.wifi; else -> this.c.bluetooth }
            fill.color = if (on) COLORS[i] else Color.WHITE
            fill.alpha = ((if (on) 255 else 38) * a).toInt()
            c.drawCircle(at[0], at[1], 29 * pt, fill)
            bar.glyph(c, SIGNS[i], at[0], at[1], 27 * pt, Color.WHITE, a)
        }
    }

    private fun player(c: Canvas, a: Float) {
        val p = bar.player
        val left = r.left + 16 * pt
        val art = p.art
        val s = 44 * pt
        path.reset()
        Ui.continuous(left, r.top + 16 * pt, s, s, 9 * pt, path)
        if (art != null) {
            c.save()
            c.clipPath(path)
            fill.alpha = (255 * a).toInt()
            val side = minOf(art.width, art.height)
            src.set((art.width - side) / 2, (art.height - side) / 2, (art.width + side) / 2, (art.height + side) / 2)
            dst.set(left, r.top + 16 * pt, left + s, r.top + 16 * pt + s)
            c.drawBitmap(art, src, dst, fill)
            c.restore()
        } else {
            fill.color = Color.argb((38 * a).toInt(), 255, 255, 255)
            c.drawPath(path, fill)
        }
        song[0].draw(c, left, r.top + 75 * pt, a)
        song[1].draw(c, left, r.top + 93 * pt, a * 0.7f)
        val live = if (p.on == null) 0.35f else 1f
        val y = r.bottom - 28 * pt
        bar.glyph(c, R.drawable.glyph_fast_rewind, r.centerX() - 44 * pt, y, 30 * pt, Color.WHITE, a * live)
        bar.glyph(c, if (p.playing) R.drawable.glyph_pause else R.drawable.glyph_play_arrow, r.centerX(), y, 36 * pt, Color.WHITE, a * live)
        bar.glyph(c, R.drawable.glyph_fast_forward, r.centerX() + 44 * pt, y, 30 * pt, Color.WHITE, a * live)
    }

    private val src = android.graphics.Rect()
    private val dst = RectF()

    // ---- fingers ----------------------------------------------------------------------------------------------

    private var x0 = 0f
    private var y0 = 0f
    private var from = 0f
    private var pan = false
    private var value = 0f

    override fun touch(e: MotionEvent, v: VelocityTracker) {
        val x = e.rawX / pt
        val y = e.rawY / pt
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = x
                y0 = y
                pan = false
                // caught on its way: it goes on from where it is
                val t = if (shown) all.firstOrNull { it.box.contains(e.rawX, e.rawY) } else null
                down = t
                sliding = t?.takeIf { it.name == "light" || it.name == "sound" }
                value = if (t?.name == "light") light else sound
                from = if (over.x > 1.0) PULL else open.x.toFloat() * PULL
                if (t == null && !shown) held = true
            }
            MotionEvent.ACTION_MOVE -> {
                val q = sliding
                if (q != null) {
                    if (q.name == "light" && !c.mayWrite) return
                    val n = Ui.clamp01(value - (y - y0) / (2 * STEP - GAP))
                    if (q.name == "light") {
                        light = n
                        c.brightness = n
                    } else {
                        sound = n
                        c.volume = n
                    }
                    return
                }
                if (!pan && (abs(y - y0) > 10f || abs(x - x0) > 14f)) {
                    pan = true
                    down = null
                    held = true
                    y0 = y
                }
                if (pan) at(from + (y - y0) * if (y < y0) PULL / 110f else 1f)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.computeCurrentVelocity(1000)
                val vy = v.yVelocity / pt
                val t = down
                val slid = sliding != null
                down = null
                sliding = null
                held = false
                when {
                    pan -> settle(open.x.toFloat() * PULL + vy * 0.25f > PULL - 45f, vy)
                    e.actionMasked == MotionEvent.ACTION_CANCEL -> settle(!closing, 0f)
                    slid -> if (t?.name == "light" && !c.mayWrite) allow()
                    t != null -> tap(t, e.rawX, e.rawY)
                    y < bar.strip / pt && x < 80 -> {
                        // the phone's own controls, for all that an app may not switch
                        close()
                        bar.system(true)
                    }
                    y < bar.strip / pt && x > 320 -> {
                        close()
                        bar.system(false)
                    }
                    else -> close()
                }
            }
        }
    }

    /** Only the user can allow the settings that belong to the phone. */
    private fun allow() = leave(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + bar.s.packageName)))

    private fun leave(i: Intent) {
        close()
        bar.start(i)
    }

    private fun tap(t: Tile, x: Float, y: Float) {
        Ui.tick(host)
        when (t.name) {
            "links" -> {
                r.set(t.box)
                val i = (0..3).minByOrNull { spot(it, at); (at[0] - x) * (at[0] - x) + (at[1] - y) * (at[1] - y) }
                leave(Intent(when (i) {
                    0 -> Settings.ACTION_AIRPLANE_MODE_SETTINGS
                    1 -> Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                    2 -> Settings.Panel.ACTION_WIFI
                    else -> Settings.ACTION_BLUETOOTH_SETTINGS
                }))
            }
            "player" -> {
                val d = (x - t.box.centerX()) / pt
                val p = bar.player
                if (y > t.box.bottom - 56 * pt) when {
                    d < -22 -> p.back()
                    d > 22 -> p.next()
                    else -> p.toggle()
                } else if (p.on != null) {
                    close()
                    bar.openPlayer()
                }
            }
            "upright" -> if (c.mayWrite) c.upright = !c.upright else allow()
            "silent" -> c.silent = !c.silent
            "quiet" -> if (Notices.service != null) c.quiet = !c.quiet else leave(bar.access())
            "torch" -> if (c.hasTorch) c.torch(!c.torch)
            "timer" -> leave(Intent(AlarmClock.ACTION_SHOW_TIMERS))
            "sums" -> leave(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR))
            "camera" -> leave(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        }
        changed()
        // some of them answer a little later
        host.postDelayed({ host.invalidateAll() }, 250)
    }

    companion object {
        const val BLUR = 7.8f
        /** From the first picture to the open page, and what the finger needs to be recognised. */
        const val PULL = 100f
        const val SLACK = 10f
        /** How far the first line comes down, points, and how long it takes to change, seconds. */
        const val WAY = 71.67f
        const val TURN = 0.22f
        const val RUBBER = 184f
        const val TILE_TIME = 0.25
        const val LEFT = 37.9f
        const val TOP = 154.5f
        const val GAP = 15f
        const val STEP = 85.3f
        const val WIDE = 2 * STEP - GAP
        const val CORNER = 38f
        const val SPREAD = 15f
        val RED = Color.rgb(255, 69, 58)
        val INDIGO = Color.rgb(94, 92, 230)
        private val COLORS = intArrayOf(Color.rgb(255, 159, 10), Color.rgb(48, 209, 88), Ui.BLUE, Ui.BLUE)
        private val SIGNS = intArrayOf(R.drawable.glyph_airplanemode_active, R.drawable.glyph_signal_cellular_alt, R.drawable.glyph_wifi, R.drawable.glyph_bluetooth)
    }
}
