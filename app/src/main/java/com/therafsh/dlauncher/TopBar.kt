package com.therafsh.dlauncher

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Choreographer
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import java.io.File
import java.util.Locale
import kotlin.math.min

/**
 * The top of the screen as on the iPhone; a first try, off until it is switched on in the settings. [Crown], a strip over
 * the status bar with the island in it, hears the finger before Android does. A pull on its right side brings Control
 * Center, any other one Notification Center, both on the [Curtain]; a new notification comes out from behind the island
 * as a [Banner]. Beside the island stand the iPhone's own signs, see [StatusLine], as soon as the phone's are switched off.
 *
 * The numbers were read from SpringBoard and from films of the iPhone 17 simulator (iOS 26.5).
 */
@TargetApi(33)
class TopBar(val s: EdgeService, private val wm: WindowManager, val w: Int, val h: Int) : Notices.Eye {
    /** Pixels in a point, and how many points the screen is high. */
    val pt = w / 402f
    val high = h / pt
    /** The middle of the bar, points below the edge. */
    val mid get() = base.centerY() / pt
    private val main = Handler(Looper.getMainLooper())

    /** Where the iPhone's island would be: as large as there, with this phone's camera in its middle. Pixels. */
    val base = RectF()
    /** The island at rest as the user wants it, see [Shape]. */
    val rest = RectF()
    /** How high the strip is that hears the finger, and how high it has to be for an island that is lower or larger. */
    val band: Int
    var strip = 0
        private set

    /** The island is there. */
    var isle = false
        private set
    /** Everything else is there: our signs, Control Center, Notification Center and the banners. */
    var pages = false
        private set
    var shape = Shape()
        private set

    init {
        val i = wm.maximumWindowMetrics.windowInsets
        val hole = i.displayCutout?.boundingRectTop?.takeIf { !it.isEmpty && it.width() < w / 3 }
        val ww = WIDE * pt
        val hh = HIGH * pt
        val x = hole?.exactCenterX() ?: (w / 2f)
        // the box of the hole reaches to the edge of the screen: only its lower end says where the camera is
        val y = if (hole == null) TOP * pt + hh / 2 else maxOf(hole.bottom - hole.width() / 2f, hh / 2 + 3 * pt)
        base.set(x - ww / 2, y - hh / 2, x + ww / 2, y + hh / 2)
        band = maxOf(i.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top, (base.bottom + 2 * pt).toInt())
        measure(shape)
    }

    private fun measure(q: Shape) {
        shape = q
        val hh = q.h * pt
        val y = maxOf(base.centerY() + q.y * pt, hh / 2 + pt)
        rest.set(0f, y - hh / 2, q.w * pt, y + hh / 2)
        rest.offset(centre(q.w) - rest.centerX(), 0f)
        strip = if (isle) maxOf(band, (rest.bottom + 2 * pt).toInt()) else band
    }

    /** Where the middle of the island is when it is [wide] points wide: it stays on the screen. Pixels. */
    fun centre(wide: Float): Float {
        val room = minOf(w / 2f, (wide / 2 + EDGE) * pt)
        return (base.centerX() + shape.x * pt).coerceIn(room, w - room)
    }

    /** Where the signs stand, beside the island if there is one and it is not below them; [wide]: how wide it is just now, points. */
    fun beside(p: StatusLine.Place, wide: Float = crown.reach) = if (isle && rest.top < (mid + 9) * pt) p.beside(wide, centre(wide) / pt) else p.beside(0f)

    /** What the settings say. */
    fun wear(isle: Boolean, pages: Boolean, q: Shape) {
        val all = pages != this.pages
        if (isle == this.isle && !all && q == shape) return
        this.isle = isle
        this.pages = pages
        measure(q)
        if (crown.parent == null) return
        if (!pages) finish("not wanted any more")
        resize(crown, strip, !deaf)
        crown.worn()
        if (all) bare() else {
            paint()
            curtain.invalidateAll()
        }
        popups()
    }

    /** The finger belongs to what is under the strip. */
    private val deaf get() = guard || !pages

    val controls = Controls(s) { curtain.invalidateAll() }
    val player = Player(s) {
        crown.music()
        curtain.invalidateAll()
    }
    val line = StatusLine(s)
    val signals = Signals(s) { crown.told(); paint() }
    val curtain = Curtain(this)
    val banner = Banner(this)
    val crown = Crown(this)
    /** The strips are to be there: at home or in an app, upright, unlocked. */
    var on = false
        private set
    /** Over the lock screen our signs are only there to be seen: the finger belongs to the phone. */
    var guard = false
        private set
    private var hidden = false

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent) {
            if (on) crown.charge(signals.now.battery)
            s.lookSoon(1500)
        }
    }

    fun start() {
        val rate = s.wantedRate()
        val g = Gravity.TOP or Gravity.LEFT
        wm.addView(curtain, s.params(w, h, g, false, "curtain").also { it.preferredRefreshRate = rate })
        wm.addView(banner, s.params(w, 1, g, true, "banner").also { it.preferredRefreshRate = rate })
        // the last one is on top of the others: the island hides what passes behind it
        wm.addView(crown, s.params(w, strip, g, true, "island"))
        crown.visibility = View.GONE
        s.registerReceiver(power, IntentFilter(Intent.ACTION_POWER_CONNECTED))
        controls.start()
        signals.start()
        Notices.eye = this
        Notices.ask(s)
        crown.worn()
        Edge.log("the top bar is there: island ${if (isle) rest else "none"} strip $strip")
    }

    /** [Saver] has changed. */
    fun saver() {
        for (v in listOf(curtain, banner)) {
            val p = v.layoutParams as? WindowManager.LayoutParams ?: continue
            p.preferredRefreshRate = s.wantedRate()
            try { wm.updateViewLayout(v, p) } catch (e: Exception) { }
        }
        crown.saver()
    }

    fun stop() {
        on = false
        main.removeCallbacksAndMessages(null)
        popups()
        Notices.eye = null
        player.stop()
        controls.stop()
        signals.stop()
        s.unregisterReceiver(power)
        hold(false)
        for (v in listOf(curtain, banner, crown)) try { wm.removeViewImmediate(v) } catch (e: Exception) { }
    }

    /** [lock]: the phone is locked and awake; [name]: the lock screen itself is in front, not an app over it. */
    fun update(show: Boolean, lock: Boolean = false, name: Boolean = false) {
        if (!show && on) finish("no place for it")
        val new = crown.visibility != View.VISIBLE
        val was = guard
        on = show
        guard = lock && !show
        if (guard || was) crown.lock(guard, guard && name, new)
        val p = crown.layoutParams as WindowManager.LayoutParams
        val deaf = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val flags = if (this.deaf) p.flags or deaf else p.flags and deaf.inv()
        if (flags != p.flags) {
            p.flags = flags
            wm.updateViewLayout(crown, p)
        }
        crown.visibility = if (on || guard) View.VISIBLE else View.GONE
        popups()
    }

    /** Everything away at once. */
    fun finish(why: String) {
        if (curtain.page != Curtain.Page.NONE) Edge.log("the page goes: $why")
        notSoon()
        curtain.hide()
        banner.hide()
        crown.calm()
    }

    /** Another app is in front. */
    fun left() {
        if (curtain.page != Curtain.Page.NONE) curtain.close()
    }

    /** The island is not to be in a picture that is taken now. */
    fun duck(away: Boolean) {
        hidden = away
        crown.invalidate()
    }

    val seen get() = on && !hidden
    val ducked get() = hidden

    var slow = 1.0

    // ---- the signs beside the island ----------------------------------------------------------------

    /** Do our signs stand in the place of the phone's? */
    val ours get() = pages && s.bare == true

    /** The phone's own signs have gone, or they are back. */
    fun bare() {
        crown.aim()
        paint()
        curtain.invalidateAll()
    }

    /** Only for the thread that makes the pictures. */
    private val pen = StatusLine(s)
    private var painted = 0
    private val painter = Runnable {
        val mine = ++painted
        val q = signals.now
        val p = beside(StatusLine.Place())
        val strip = strip
        s.work.post {
            val all = List(4) { i -> Pic(pen.picture(q, p, w, strip, mid, (i and 1).toFloat(), (i shr 1).toFloat()), w) }
            main.post { if (mine == painted && ours) s.bars(all) }
        }
    }

    /** The bar as a picture, for the cards that fly: black signs or white ones, each side for itself. */
    fun paint() {
        if (!ours) return
        main.removeCallbacks(painter)
        main.postDelayed(painter, 80)
    }

    /** How light it is behind the left and the right signs in [b], the picture of a window. The squares are those that the iPhone looks at. */
    fun light(b: Bitmap): FloatArray {
        val n = 32
        val k = b.width / 402f
        val p = Picture()
        val c = p.beginRecording(2 * n, n)
        val soft = Paint(Paint.FILTER_BITMAP_FLAG)
        for (i in 0..1) {
            val x = if (i == 0) 55.667f else 309f
            val from = Rect((x * k).toInt(), maxOf(0f, (mid - 18.333f) * k).toInt(), ((x + 36.667f) * k).toInt(), ((mid + 18.333f) * k).toInt())
            c.drawBitmap(b, from, Rect(i * n, 0, i * n + n, n), soft)
        }
        p.endRecording()
        val q = Bitmap.createBitmap(p, 2 * n, n, Bitmap.Config.ARGB_8888)
        val px = IntArray(2 * n * n)
        q.getPixels(px, 0, 2 * n, 0, 0, 2 * n, n)
        q.recycle()
        val sum = FloatArray(2)
        // what is not there at all shows the dark behind it
        for (i in px.indices) px[i].let { sum[i / n % 2] += (0.2126f * Color.red(it) + 0.7152f * Color.green(it) + 0.0722f * Color.blue(it)) / 255 * Color.alpha(it) / 255 }
        return FloatArray(2) { sum[it] / (n * n) }
    }

    // ---- notifications ------------------------------------------------------------------------------

    override fun changed() {
        if (Notices.list.none { it.key == rang }) rang = null
        curtain.notices()
        banner.changed()
    }

    override fun came(n: Notice, again: Boolean) {
        if (!pages) return
        if (n.page != null && on) urgent(n)
        else if (on && curtain.page == Curtain.Page.NONE) banner.show(n)
    }

    private var rang: String? = null

    /**
     * It rings. With its pop-ups off the phone should show the page of the call by itself. If it does not we do, once:
     * whoever leaves the page while it rings wants something else.
     */
    private fun urgent(n: Notice) {
        if (rang == n.key) return
        rang = n.key
        main.postDelayed({
            if (Notices.list.none { it.key == n.key }) return@postDelayed
            val there = s.shows(n.pkg)
            Edge.log("it rings, its page is ${if (there) "there" else "missing"}")
            if (there) return@postDelayed
            try {
                n.page?.send(s, 0, null, null, null, null, s.mayStart())
            } catch (e: Exception) {
                Edge.log("no page for the call: $e")
                banner.show(n)
            }
        }, 700)
    }

    override fun allowed(on: Boolean) {
        Edge.log("notifications may be read: $on")
        if (on) player.start() else player.stop()
        popups()
    }

    /** The phone's own pop-ups are off just as long as ours come instead. */
    private fun popups() = if (on && pages && Notices.service != null) Popups.off(s) else Popups.back(s)

    // ---- the focus ------------------------------------------------------------------------------------

    private var focus: View? = null

    /**
     * As soon as a finger has come 24 dp down from the top edge Android takes it away from the window that it touches and
     * hands it to its own status bar, to pull its own panel (DisplayPolicy.requestTransientBars). It does not if the window
     * with the focus wants bars that only show up for a moment. So the focus is here for as long as a finger pulls or a page
     * is open, as it is with Android's own panel; adding a window moves it at once, any other way waits for the next picture.
     */
    fun hold(on: Boolean) {
        if (on == (focus != null)) return
        if (!on) {
            try { wm.removeViewImmediate(focus) } catch (e: Exception) { }
            focus = null
            return
        }
        val v = object : View(s) {
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                // the others, for the volume first of all, are the phone's
                if (e.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
                if (e.action == KeyEvent.ACTION_UP) curtain.close()
                return true
            }
        }
        val p = s.params(1, 1, Gravity.TOP or Gravity.LEFT, false, "focus")
        p.flags = p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        // the new way of saying it would take effect a picture later
        @Suppress("DEPRECATION")
        p.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        try {
            wm.addView(v, p)
            focus = v
        } catch (e: Exception) {
            Edge.log("no focus: $e")
        }
    }

    private var next: Runnable? = null

    /** A quick pull, [v] points a second, while an app was still on its way home: the page [p] comes when that is over. */
    fun soon(p: Curtain.Page, v: Float) {
        val until = SystemClock.uptimeMillis() + 1000
        val r = object : Runnable {
            override fun run() {
                if (s.busy && SystemClock.uptimeMillis() < until) {
                    main.postDelayed(this, 16)
                    return
                }
                next = null
                if (s.busy || s.shut || !on || curtain.page != Curtain.Page.NONE) {
                    hold(curtain.page != Curtain.Page.NONE)
                    return
                }
                banner.hide()
                curtain.prepare(p)
                curtain.begin(p)
                curtain.release(v)
            }
        }
        next = r
        r.run()
    }

    fun notSoon() {
        next?.let { main.removeCallbacks(it) }
        next = null
    }

    /** Android was quicker and pulls its own panel now, under our page. */
    fun lost() {
        Edge.log("Android has taken the finger")
        stolen = true
        main.removeCallbacks(away)
        tries = 0
        main.postDelayed(away, 100)
    }

    /** Our page goes: if Android's panel did come under it, it must not be seen now. */
    fun sweep() {
        if (!stolen) return
        stolen = false
        main.removeCallbacks(away)
        tries = 4
        away.run()
    }

    private var stolen = false

    private var tries = 0

    /** Android's panel can only be sent away once it has come, and on a busy phone that takes its time. */
    private val away = object : Runnable {
        override fun run() {
            s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            if (++tries < 8) main.postDelayed(this, 60L + 40 * tries)
        }
    }

    // ---- what the views need --------------------------------------------------------------------------

    fun resize(v: View, hh: Int, touch: Boolean) {
        val p = v.layoutParams as WindowManager.LayoutParams
        val f = if (touch) p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (p.height == hh && p.flags == f) return
        p.height = hh
        p.flags = f
        wm.updateViewLayout(v, p)
    }

    /** By sign and colour: one that is drawn twice in a picture has the looks of the last time in both places. */
    private val glyphs = HashMap<Long, Drawable>()

    /** One of the signs of Google's Material set, in [color], its middle at [x], [y]. */
    fun glyph(c: Canvas, id: Int, x: Float, y: Float, size: Float, color: Int, alpha: Float = 1f) {
        if (alpha <= 0f) return
        val d = glyphs.getOrPut(id.toLong() shl 32 or (color.toLong() and 0xFFFFFFFFL)) { s.getDrawable(id)!!.mutate() }
        val r = (size / 2).toInt()
        d.setBounds(-r, -r, r, r)
        d.setTint(color)
        d.alpha = (Color.alpha(color) * Ui.clamp01(alpha)).toInt()
        c.save()
        c.translate(x, y)
        d.draw(c)
        c.restore()
    }

    private val icons = HashMap<String, Bitmap>()

    /** The icon of an app as the launcher shows it; [Notice.icon] when it is known. */
    fun icon(n: Notice) {
        val a = s.apps.byPkg(n.pkg)
        n.icon = a?.icon ?: icons[n.pkg]
        val wanted = n.icon == null
        s.work.post {
            if (wanted) {
                val b = try {
                    IconFactory.render(s, s.packageManager.getApplicationIcon(n.pkg), n.user, false)
                } catch (e: Exception) {
                    null
                }
                if (b != null) main.post {
                    icons[n.pkg] = b
                    if (n.icon == null) n.icon = b
                    changed()
                }
            }
            if (n.extra == null) {
                n.load(s)
                if (n.extra != null) main.post { changed() }
            }
        }
    }

    /** Starts what a notification is for. */
    fun open(n: Notice) {
        try {
            n.open?.send(s, 0, null, null, null, null, s.mayStart())
            if (n.leaves) Notices.clear(n)
        } catch (e: Exception) {
            Edge.log("cannot open: $e")
        }
    }

    /** The app that plays. */
    fun openPlayer() {
        val p = player.on ?: return
        val to = p.sessionActivity
        if (to == null) s.packageManager.getLaunchIntentForPackage(p.packageName)?.let { start(it) }
        else try {
            to.send(s, 0, null, null, null, null, s.mayStart())
        } catch (e: Exception) {
            Edge.log("cannot open the player: $e")
        }
    }

    /** Where the user lets this app read the notifications. */
    fun access() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, Notices.name(s).flattenToString())

    /** The phone's own controls, or its menu for switching off. */
    fun system(controls: Boolean) {
        main.removeCallbacks(away)
        // what may have come under our page goes now: once the page has gone, sweeping would take what is opened here
        if (stolen && !controls) s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        stolen = false
        main.postDelayed({
            s.performGlobalAction(if (controls) AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS else AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
        }, 250)
    }

    private val at = Rect()
    private val place = RectF()
    private val round = Path()
    private val clear = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** The picture of a notification, [size] pixels large: the app's icon, or who has written with the icon small at the corner. */
    fun picture(c: Canvas, n: Notice, x: Float, y: Float, size: Float, alpha: Float) {
        val who = n.extra.takeIf { n.message }
        clear.alpha = (255 * Ui.clamp01(alpha)).toInt()
        val icon = n.icon
        if (who == null) {
            place.set(x, y, x + size, y + size)
            if (icon != null) c.drawBitmap(icon, null, place, clear)
            return
        }
        c.save()
        round.reset()
        round.addCircle(x + size / 2, y + size / 2, size / 2, Path.Direction.CW)
        c.clipPath(round)
        at.set(0, 0, who.width, who.height)
        place.set(x, y, x + size, y + size)
        c.drawBitmap(who, at, place, clear)
        c.restore()
        val k = size * 0.42f
        place.set(x + size - k * 0.86f, y + size - k * 0.86f, x + size + k * 0.14f, y + size + k * 0.14f)
        if (icon != null) c.drawBitmap(icon, null, place, clear)
    }

    /**
     * [b] shows the whole screen, and so the island too, which is not to move with an app or to be blurred. For a page the
     * signs that it brings itself have to go, too: Control Center takes the right ones along, Notification Center all.
     */
    fun mend(b: Bitmap, page: Curtain.Page): Bitmap {
        val k = b.width / w.toFloat()
        val p = Picture()
        val c = p.beginRecording(b.width, b.height)
        c.drawBitmap(b, 0f, 0f, null)
        fun away(r: RectF) {
            val low = (r.bottom * k).toInt() + 1
            val from = Rect((r.left * k).toInt() - 1, low, (r.right * k).toInt() + 1, low + 2)
            c.drawBitmap(b, from, Rect(from.left, (r.top * k).toInt() - 1, from.right, low), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        if (isle) away(crown.seen)
        if (ours && page != Curtain.Page.NONE) {
            val at = beside(StatusLine.Place())
            fun large(r: RectF) = RectF(r.left * pt, r.top * pt, r.right * pt, r.bottom * pt)
            away(large(pen.rightBox(signals.now, at, mid)))
            if (page == Curtain.Page.NOTICE) away(large(pen.timeBox(signals.now, at, mid)))
        }
        p.endRecording()
        return Bitmap.createBitmap(p, b.width, b.height, Bitmap.Config.HARDWARE)
    }

    fun start(i: Intent) {
        try {
            s.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), s.mayStart())
        } catch (e: Exception) {
            Edge.log("cannot start $i: $e")
        }
    }

    companion object {
        const val WIDE = 125.5f
        const val HIGH = 36.8f
        const val TOP = 14f
        /** The island comes no nearer to the edges at the sides, points. */
        const val EDGE = 4f

        /** How long ago, as the iPhone says it. */
        fun ago(c: Context, t: Long): String {
            val m = (System.currentTimeMillis() - t) / 60_000
            return when {
                m < 1 -> "now"
                m < 60 -> "${m}m ago"
                m < 24 * 60 -> "${m / 60}h ago"
                m < 48 * 60 -> "Yesterday"
                else -> DateUtils.formatDateTime(c, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR or DateUtils.FORMAT_ABBREV_MONTH)
            }
        }
    }
}

/** How large the island is, and how far away from the camera its middle is; points. Without anything it is the iPhone's. */
data class Shape(val w: Float = TopBar.WIDE, val h: Float = TopBar.HIGH, val x: Float = 0f, val y: Float = 0f) {
    fun put(b: Bundle) = b.putFloatArray("shape", floatArrayOf(w, h, x, y))

    companion object {
        fun of(b: Bundle) = b.getFloatArray("shape")?.takeIf { it.size == 4 }?.let { Shape(it[0], it[1], it[2], it[3]) } ?: Shape()
    }
}

/**
 * The phone's own pop-up notifications. While they are off the setting would stay so for ever if this app were removed, so
 * it is written down who did it, and put back when the service ends and whenever the launcher starts without it.
 */
object Popups {
    private const val KEY = "heads_up_notifications_enabled"
    /** A file and not a setting of this app: its two processes would not see each other's changes. */
    private fun mark(c: Context) = File(c.filesDir, "popups_off")

    fun off(c: Context) {
        if (!NavKeeper.allowed(c) || Settings.Global.getInt(c.contentResolver, KEY, 1) == 0) return
        try { mark(c).createNewFile() } catch (e: Exception) { return }
        write(c, 0)
    }

    fun back(c: Context) {
        if (!mark(c).exists() || !NavKeeper.allowed(c)) return
        write(c, 1)
        mark(c).delete()
    }

    private fun write(c: Context, v: Int) = try {
        Settings.Global.putInt(c.contentResolver, KEY, v)
    } catch (e: Exception) {
        Edge.log("pop-ups: $e")
    }
}

/** What lies under a page: a window alone, and the wallpaper if that shows through it. */
class Behind(private val wall: Pic?, private val front: Pic) {
    val shader: Shader = if (wall == null) front.shader else ComposeShader(wall.shader, front.shader, BlendMode.SRC_OVER)

    /** A copy at 1 / [down] of the size, blurred by [points], of its upper [until] pixels. It takes some milliseconds: not for the thread that draws. */
    @TargetApi(33)
    fun soft(w: Int, h: Int, points: Float, down: Int, until: Int = h): Pic {
        val sw = w / down
        val sh = until / down
        val p = Picture()
        val c = p.beginRecording(sw, sh)
        c.scale(sw / w.toFloat(), sh / until.toFloat())
        c.drawRect(0f, 0f, w.toFloat(), until.toFloat(), Paint().also { it.shader = shader })
        p.endRecording()
        val b = Bitmap.createBitmap(p, sw, sh, Bitmap.Config.ARGB_8888)
        return Pic(Wallpaper.blur(b, Ui.pt(points) / down), w, until)
    }
}

/** Calls [step] before every picture with the seconds since the last one, for as long as it answers that something moves. */
class Beat(private val slow: () -> Double, private val step: (Double) -> Boolean) {
    private var last = 0L
    private var on = false
    private val call: Choreographer.FrameCallback = Choreographer.FrameCallback { t ->
        if (Saver.early(t, last)) {
            on = false
            run()
            return@FrameCallback
        }
        // after a picture that came late the motion goes on, it does not jump
        val dt = if (last == 0L) 0.008 else min(0.034, (t - last) / 1e9)
        last = t
        on = false
        if (step(dt / slow())) run() else last = 0
    }

    fun run() {
        if (on) return
        on = true
        Choreographer.getInstance().postFrameCallback(call)
    }

    fun stop() {
        on = false
        last = 0
        Choreographer.getInstance().removeFrameCallback(call)
    }
}

/** A few lines of text of [size] points, laid out once for [width] pixels. */
class Words(text: CharSequence, size: Float, weight: Int, width: Float, lines: Int = 1, private val color: Int = Color.WHITE, step: Float = 0f) {
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).also { Letters.set(it, size, weight) }
    private val cap = paint.textSize * 0.727f
    private val at: StaticLayout
    val lines: Int
    /** The widest line. */
    val wide: Float

    init {
        val t = if (lines == 1) TextUtils.ellipsize(text.toString().replace('\n', ' '), paint, width, TextUtils.TruncateAt.END) else text
        val rtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(t, 0, t.length)
        val right = TextUtils.getLayoutDirectionFromLocale(Locale.getDefault()) == View.LAYOUT_DIRECTION_RTL
        val m = paint.fontMetrics
        at = StaticLayout.Builder.obtain(t, 0, t.length, paint, width.toInt().coerceAtLeast(1)).setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
            .setAlignment(if (rtl == right) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE)
            .setLineSpacing(if (step > 0f) step - (m.descent - m.ascent) else 0f, 1f).build()
        this.lines = at.lineCount
        wide = (0 until at.lineCount).maxOfOrNull { at.getLineWidth(it) } ?: 0f
    }

    /** The capitals of the first line have their middle at [y]. */
    fun draw(c: Canvas, x: Float, y: Float, alpha: Float = 1f, tint: Int = color) {
        paint.color = tint
        paint.alpha = (Color.alpha(tint) * Ui.clamp01(alpha)).toInt()
        c.save()
        c.translate(x, y + cap / 2 - at.getLineBaseline(0))
        at.draw(c)
        c.restore()
    }
}
