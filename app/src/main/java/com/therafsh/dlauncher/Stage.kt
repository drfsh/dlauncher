package com.therafsh.dlauncher

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One full-screen view on top of everything. While an app opens, closes or is swiped it draws what
 * SpringBoard would draw: the receding home screen, the bent card, the neighbours and the app
 * switcher. It works in iPhone points (the screen is 402 wide) and only turns to pixels when drawing.
 */
@TargetApi(33)
@SuppressLint("ViewConstructor")
class Stage(private val svc: EdgeService, private val w: Int, private val h: Int, mm: Double) : View(svc) {
    enum class Mode {
        /** nothing to see */ IDLE,
        /** a finger is down, nothing moved yet */ READY,
        /** the card hangs on the finger */ PULL,
        /** the finger pulls on the home screen, over which the last apps look in from the left */ PEEK,
        /** flying into its icon */ HOME,
        /** on its icon, waiting for the launcher underneath */ LANDED,
        /** back to the full screen */ BACK,
        /** over to the app beside it */ SIDE,
        /** out of its icon */ OPEN,
        /** the real app shows through */ FADE,
        /** the app switcher */ DECK,
        /** a card of the switcher grows to the full screen */ ROW,
        /** the cards leave, home comes back */ AWAY,
    }

    var mode = Mode.IDLE
        private set(v) {
            if (field != v) Edge.log("stage $field -> $v")
            field = v
            if (v == Mode.IDLE || v == Mode.LANDED || v == Mode.FADE) cover(false)
            else if (v != Mode.READY && (v != Mode.PULL || (live ?: app?.pic) != null)) cover(true)
        }

    /**
     * Its pictures have a status bar of their own, and the signs that lie over it go. They come back in the very moment in
     * which the stage stops drawing its bar: there is always one of them, never both.
     */
    private var covers = false
    private val barless get() = !covers && svc.ours
    private fun cover(on: Boolean) {
        if (covers == on) return
        covers = on
        svc.covers(on, if (mode == Mode.LANDED) null else app)
    }

    private val pt = w / Ios.W
    private val fpt = pt.toFloat()
    private val H = h / pt
    private val card = CardMotion(H)
    private val back = BackMotion()
    private val judge = Judge(H, mm)
    val scene = Backdrop(w, h, svc.work)
    private val paint = CardPaint(w)
    private val look = CardLook()

    /** Stretches all motion in time, to study it. */
    var slow = 1.0
    /** Radius of the glass of this phone: a full card has it, a pulled one has the iPhone's. */
    var glass = 0f

    private var app: AppCard? = null
    /** The whole display as it was when the finger touched it. */
    private var live: Pic? = null
    /** The system's status bar, with white and with black signs. */
    var whiteBar: Pic? = null
    var blackBar: Pic? = null
    /** The same with white signs on the left and black ones on the right, and the other way round. */
    var leftWhite: Pic? = null
    var rightWhite: Pic? = null
    var homeWhite = true
    private fun barOf(a: AppCard?): Pic? {
        if (a?.whole == true && svc.bare == true) return null
        val l = a?.whiteBar != false
        val r = a?.whiteEnd != false
        return (if (l == r) null else if (l) leftWhite else rightWhite) ?: if (l) whiteBar else blackBar
    }
    /** The wallpaper, strongly blurred: lies over the older cards of the switcher. */
    var frost: Pic? = null

    // ---- the clock ------------------------------------------------------------------------------

    private var posted = false
    /** Every frame counts now; a switcher at rest does not. */
    val moving get() = mode != Mode.IDLE && (mode != Mode.DECK || posted)
    /** The card a finger finds is in flight: it can be caught without a picture of the app under it. */
    val flying get() = mode == Mode.OPEN || mode == Mode.BACK || mode == Mode.SIDE
    private var last = 0L
    private val tick = Choreographer.FrameCallback { now ->
        posted = false
        frame(now)
    }

    private fun run() {
        if (!posted) {
            posted = true
            Choreographer.getInstance().postFrameCallback(tick)
        }
    }

    private fun frame(now: Long) {
        if (mode == Mode.IDLE) {
            last = 0
            return
        }
        if (Saver.early(now, last)) return run()
        val real = if (last == 0L) 1 / 120.0 else (now - last) / 1e9
        last = now
        if (Edge.paces) pace.add(now, mode.name)
        // after a hiccup the motion goes on where it was instead of jumping
        val rests = waits
        val more = step(min(real, 0.034) / slow, now / 1e9, real)
        // the same picture again would be work for nothing
        if (!rests || !waits) invalidate()
        if (more) run() else {
            last = 0
            pace.tell(display?.refreshRate ?: 60f)
        }
    }

    /** The card is where it shall be, and only the app under it is not ready yet. */
    private val waits get() = arrivedAt >= 0 && last / 1e9 - arrivedAt > 0.15 && back.settled && (mode == Mode.OPEN && card.settled || mode == Mode.ROW && rowT.near(0.001, 0.01))

    private val pace = Pace()

    private fun step(dt: Double, now: Double, real: Double): Boolean {
        if (finger) watch(now, real)
        when (mode) {
            Mode.IDLE -> return false
            Mode.READY -> {
                if (fromHome && finger) { back.step(dt); sides.step(dt) }
                if (blank && now - grabbed > 0.07) { blank = false; start() }
                return finger
            }
            Mode.PULL -> {
                pull?.let { if (moved) hold(it) }
                card.step(dt); back.step(dt); sides.step(dt)
            }
            Mode.PEEK -> {
                back.step(dt); sides.step(dt)
                if (empty > 0) {
                    empty -= dt
                    if (empty <= 0) {
                        back.empty(false)
                        away.snap(0.0)
                        mode = Mode.AWAY
                    }
                }
            }
            Mode.HOME -> {
                card.step(dt); back.step(dt); sides.step(dt)
                if (card.settled && back.settled) {
                    mode = Mode.LANDED
                    landedAt = now
                    svc.landed()
                }
            }
            Mode.LANDED -> {
                card.step(dt); back.step(dt)
                if (now - landedAt > 1.6) finish("the launcher never came")
            }
            Mode.BACK -> {
                card.step(dt); back.step(dt); sides.step(dt)
                if (card.settled) fade()
            }
            Mode.SIDE -> {
                card.step(dt); back.step(dt); sides.step(dt)
                if (if (peek) sides.arrived(sideD) else card.settled) {
                    app = sideTo
                    live = null
                    card.full()
                    sideTo = null
                    sides.full()
                    peek = false
                    mode = Mode.OPEN
                    arrivedAt = now
                }
            }
            Mode.OPEN -> {
                card.step(dt); back.step(dt)
                if (card.settled) {
                    if (arrivedAt < 0) arrivedAt = now
                    if (ready(now)) swap()
                }
            }
            Mode.FADE -> {
                card.step(dt); back.step(dt)
                if (peek) sides.step(dt)
                fadeT += dt
                alpha = 1f - (if (fadeFor == Ios.SWAP) Ios.ease(fadeT / fadeFor) else Ios.easeInOut(fadeT / fadeFor)).toFloat()
                if (fadeT >= fadeFor) finish("faded")
            }
            Mode.DECK -> return deckStep(dt)
            Mode.ROW -> {
                back.step(dt); rowT.step(dt)
                var done = back.radius > 19
                for (s in slots) { s.step(dt); if (!s.settled) done = false }
                if (done) {
                    if (arrivedAt < 0) arrivedAt = now
                    if (ready(now)) {
                        app = picked?.app
                        live = null
                        card.full()
                        slots.clear()
                        picked = null
                        swap()
                    }
                }
            }
            Mode.AWAY -> {
                back.step(dt); away.step(dt)
                if (peek) sides.step(dt)
                if (away.near(1.0, 30.0) && back.settled) {
                    mode = Mode.LANDED
                    landedAt = now
                    slots.clear()
                    app = null
                    peek = false
                    svc.landed()
                }
            }
        }
        return true
    }

    /** How long the switcher stays open with nothing in it. */
    private var empty = 0.0
    private var landedAt = 0.0
    private var arrivedAt = -1.0
    private var fadeT = 0.0
    /** When the app was started, when its own window came, and whether an empty one of the system came for it. */
    private var asked = 0.0
    private var cameAt = -1.0
    private var splashed = false

    private fun await() {
        asked = SystemClock.uptimeMillis() / 1e3
        cameAt = -1.0
        splashed = false
        arrivedAt = -1.0
    }

    /** It started from nothing. */
    private val fresh get() = splashed || cameAt < 0 || cameAt - asked > 0.33

    /**
     * The app can be looked at. One that starts from nothing is covered by an empty window at first, and that one
     * fades: the picture stays until it is over, as on the iPhone.
     */
    private fun ready(now: Double) = now - arrivedAt > 3.0 || cameAt > 0 && now - cameAt > if (fresh) SPLASH_ENDS else 0.03

    /** The picture gives way to the app. The iPhone always takes [Ios.SWAP]; one that was running looks like its picture, so ours goes sooner. */
    private fun swap() = fade(if (fresh) Ios.SWAP else 0.13)

    private var fadeFor = 0.13

    private fun fade(time: Double = 0.13) {
        fadeT = 0.0
        fadeFor = time
        mode = Mode.FADE
        run()
    }

    /** A finger is on the live home screen under the stage: it must not wait for the last bit of the landing. */
    fun touched() {
        if (mode == Mode.HOME || mode == Mode.LANDED) fade(0.07)
    }

    fun finish(why: String) {
        if (mode == Mode.IDLE) return
        Edge.log("stage done: $why")
        mode = Mode.IDLE
        svc.touchable(false)
        svc.show(false)
        alpha = 1f
        app = null
        live = null
        sideTo = null
        slots.clear()
        scene.hole = null
        picked = null
        sides.full()
        peek = false
        arrivedAt = -1.0
        cameAt = -1.0
        iconless = false
        bare = false
        blank = false
        empty = 0.0
        pace.tell(display?.refreshRate ?: 60f)
        if (trial >= 0) postDelayed({ rehearse() }, 400)
        svc.stageDone()
    }

    private fun beat() {
        performHapticFeedback(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE)
    }

    // ---- opening --------------------------------------------------------------------------------

    /** An icon was touched: the window gets ready, so the zoom can start with the lift of the finger. */
    fun press() {
        if (mode != Mode.IDLE) return
        mode = Mode.READY
        fromHome = true
        appear()
    }

    fun unpress() {
        if (mode == Mode.READY && !finger) finish("no tap")
    }

    /** [r] is the icon on the screen in pixels, [gap] what to leave out of the home screen. */
    fun open(a: AppCard, r: RectF, gap: RectF?, shown: () -> Unit) {
        if (mode != Mode.IDLE && mode != Mode.READY) finish("another app opens")
        app = a
        live = null
        iconless = false
        bare = Edge.startsBare
        await()
        scene.hole = gap
        back.home()
        back.toApp()
        card.open(IconBox(r.left / pt, r.centerY() / pt, r.width() / pt))
        alpha = 1f
        appear()
        mode = Mode.OPEN
        viewTreeObserver.registerFrameCommitCallback { post(shown) }
        last = 0
        invalidate()
        run()
    }

    /**
     * A window of an app came to the front; [other]: not the one that was there before; [splash]: only the empty
     * one the system shows while the app starts.
     */
    fun appeared(other: Boolean, splash: Boolean = false) {
        if (splash) splashed = true
        else if (cameAt < 0 && (mode == Mode.OPEN || mode == Mode.ROW || mode == Mode.SIDE)) cameAt = SystemClock.uptimeMillis() / 1e3
        // a call or an alarm comes over the switcher
        if (mode == Mode.DECK && other && !finger && !touching) finish("another app came up")
    }

    // ---- the bottom swipe -------------------------------------------------------------------------

    private var finger = false
    private var fromHome = false
    /** No card hangs on the finger: the others lie over the home screen. */
    private var peek = false
    /** Where the finger wants the card: its first place in this gesture and the newest one. */
    private var first: Pull? = null
    private var pull: Pull? = null
    /** The newest place still has to be given to the card; that happens once per frame. */
    private var moved = false
    private var grabbed = 0.0
    /** The picture of the app is still on its way. */
    private var blank = false
    /** The app starts on an empty page, see [Edge.startsBare], so its card is empty too until there is a picture. */
    private var bare = false

    /**
     * The finger touched the bottom edge over [a] (null: a part of the system without an icon).
     * True when a picture of the display is needed; it comes to [picture].
     */
    fun grab(t: Double, x: Float, y: Float, a: AppCard?, home: Boolean): Boolean {
        finger = true
        first = null
        pull = null
        moved = false
        grabbed = t
        looks = 0
        fromHome = home && mode != Mode.OPEN && mode != Mode.BACK && mode != Mode.SIDE && mode != Mode.DECK
        judge.start(t, x / pt, y / pt, fromHome)
        when (mode) {
            // the card is caught in flight and goes on from where it is
            Mode.OPEN, Mode.BACK -> return false
            Mode.SIDE -> {
                app = sideTo
                sideTo = null
                live = null
                val (cx, v) = card.cx.x to card.cx.v
                if (peek) card.at(sides.y, sides.s)
                peek = false
                card.cx.x = sides.x(sideD); card.cx.v = sides.vx(sideD)
                sides.shift(sideD, cx, v)
                sides.back()
                scene.hole = app?.let { svc.gap(it) }
                card.back()
                mode = Mode.BACK
                return false
            }
            Mode.DECK -> return false
            Mode.IDLE -> {}
            else -> finish("the finger is back")
        }
        app = a
        live = null
        alpha = 1f
        card.full()
        sides.full()
        if (home) back.home() else {
            back.behindApp()
            scene.hole = a?.let { svc.gap(it) }
        }
        blank = !home
        mode = Mode.READY
        appear()
        run()
        return !home
    }

    /** The picture for the card arrived, or null when the system gave none. */
    fun picture(p: Pic?, now: Double) {
        // one that comes much later may already show the stage itself
        if (p != null && (now - grabbed < 0.15 || app?.pic == null)) live = p
        if (blank) {
            blank = false
            if (finger) start()
        }
        invalidate()
    }

    private fun start() {
        val p = first ?: return
        mode = Mode.PULL
        hold(p)
        moved = true
        run()
    }

    private fun hold(p: Pull) {
        moved = false
        card.pull(p)
        back.pull(p)
    }

    fun move(t: Double, x: Float, y: Float) {
        if (finger) judge.move(t, x / pt, y / pt)
    }

    /** Once per frame while the finger is down: what it means by now, and where that puts the cards. */
    private fun watch(now: Double, real: Double) {
        val knock = judge.frame(now, real)
        if (!judge.begun || mode == Mode.DECK) return
        if (knock && !(fromHome && svc.apps.order.isEmpty())) beat()
        if (judge.looks == looks) return
        looks = judge.looks
        if (fromHome) { onHome(); return }
        follow()
        sides.pull(judge)
        if (mode == Mode.OPEN || mode == Mode.BACK || mode == Mode.READY && !blank) start()
    }

    private var looks = 0

    /**
     * The finger pulls on the home screen, which gives way a little. The launcher does that itself, so
     * pages and folders stay alive, until the cards of the last apps come in over it.
     */
    private fun onHome() {
        val size = Ios.give(H, judge.ty)
        back.give(size, first == null)
        if (first == null) first = judge.place()
        sides.pull(judge)
        if (mode == Mode.READY && judge.cardsIn && svc.apps.order.isNotEmpty()) showCards()
        if (mode == Mode.PEEK) back.cards(judge.cardsIn) else svc.give(size, judge.time)
    }

    private fun showCards() {
        if (peek) return
        peek = true
        mode = Mode.PEEK
        run()
    }

    /** The finger left the home screen: into the switcher, on to the last app, or everything as it was. */
    private fun offHome(goal: Goal, time: Double) {
        val any = svc.apps.order.isNotEmpty()
        when {
            any && (goal == Goal.SWITCHER || goal == Goal.OLDER) -> {
                showCards()
                if (goal == Goal.OLDER) side(1) else deckFromApp()
                // nobody must see the launcher jump to its full size
                viewTreeObserver.registerFrameCommitCallback { post { svc.letGo(1.0) } }
            }
            goal == Goal.SWITCHER -> {
                // no app has been used yet: the iPhone opens the switcher all the same, and it closes by itself
                showCards()
                back.empty(true)
                empty = Ios.EMPTY_DECK
                viewTreeObserver.registerFrameCommitCallback { post { svc.letGo(1.0) } }
            }
            mode == Mode.PEEK -> {
                sides.home()
                back.toHome()
                if (goal == Goal.HOME && !calm) {
                    // what the launcher closes now happens under the picture of it
                    svc.letGo(back.scale.x)
                    svc.peel()
                    fade(0.25)
                } else {
                    svc.letGo(1.0)
                    away.snap(0.0)
                    mode = Mode.AWAY
                }
            }
            else -> {
                svc.letGo(0.0, time)
                if (goal == Goal.HOME) svc.peel()
                finish("on the home screen")
            }
        }
    }

    /** On the home screen nothing is open and it shows its first page. */
    var calm = true

    private fun follow() {
        val p = judge.place()
        if (first == null) first = p
        pull = p
        moved = true
    }

    /** True when it was no gesture at all but a tap that belongs to the app. */
    fun lift(t: Double, x: Float, y: Float, cancelled: Boolean): Boolean {
        if (!finger) return false
        finger = false
        val goal = if (cancelled) Goal.STAY else judge.end(t, x / pt, y / pt)
        // a flick can begin and end between two frames
        if (judge.begun) {
            if (fromHome) onHome()
            else if (first == null) follow()
        }
        Edge.log("lift: $goal v=${judge.vx.toInt()},${judge.vy.toInt()} moved=${judge.tx.toInt()},${judge.ty.toInt()} mode=$mode")
        when (mode) {
            Mode.DECK -> {
                if (goal == Goal.HOME || -judge.ty > 60) leaveDeck()
                return false
            }
            Mode.PULL -> {}
            Mode.PEEK -> { offHome(goal, t); return false }
            Mode.READY -> {
                if (fromHome && judge.begun) { offHome(goal, t); return false }
                if (goal == Goal.STAY || first == null) {
                    finish("no gesture")
                    return !cancelled && abs(judge.wayX) < 8 && abs(judge.wayY) < 8
                }
                // the finger was faster than the picture
                blank = false
                start()
            }
            else -> return false
        }
        when (goal) {
            Goal.HOME -> goHome()
            Goal.SWITCHER -> deckFromApp()
            Goal.OLDER -> side(1)
            Goal.NEWER -> side(-1)
            Goal.STAY -> comeBack()
        }
        return false
    }

    private fun comeBack() {
        mode = Mode.BACK
        card.back()
        back.toApp()
        sides.back()
        run()
    }

    private var iconless = false

    private fun goHome() {
        val a = app
        val box = a?.let { svc.place(it) }
        iconless = box == null
        mode = Mode.HOME
        scene.hole = if (box != null) svc.gap(a) else null
        if (box != null) card.home(box, judge.vx, judge.vy) else card.homeWithoutIcon(judge.vx, judge.vy)
        back.toHome()
        sides.home()
        svc.toHome(a)
        run()
    }

    /** The launcher has drawn its home screen, with the icon in place. */
    fun launcherDrawn() {
        if (mode == Mode.LANDED) finish("landed")
    }

    // ---- the neighbours beside the card -------------------------------------------------------------

    private val sides = SideMotion(H)
    private var sideTo: AppCard? = null

    private fun neighbour(d: Int): AppCard? {
        val o = svc.apps.order
        if (peek) return o.getOrNull(d - 1)
        val i = o.indexOf(app ?: return null)
        return if (i < 0) null else o.getOrNull(i + d)
    }

    /** The finger went sideways along the edge: +1 the app before this one, -1 the one after. */
    private fun side(d: Int) {
        val n = neighbour(d)
        if (n == null) {
            comeBack()
            return
        }
        sideTo = n
        sideD = d
        mode = Mode.SIDE
        await()
        card.toDeck(Ios.W / 2 + d * (Ios.W + Ios.GAP), H / 2, 1.0)
        for (q in arrayOf(card.cx, card.cy, card.s)) q.tune(Ios.SLIDE[0], Ios.SLIDE[1])
        sides.slide(d)
        back.toApp()
        svc.launch(n, sideways = true)
        run()
    }

    private var sideD = 1

    // ---- the app switcher -----------------------------------------------------------------------------

    private inner class Slot(val app: AppCard, i: Int) {
        val idx = Spr(i.toDouble())
        /** How far the card still is from its place in the deck. */
        val dx = Spr(0.0)
        val dy = Spr(0.0)
        val ds = Spr(0.0)
        val up = Spr(0.0)
        /** The place itself; in [Mode.ROW] these springs lead. */
        val cx = Spr(0.0)
        val cy = Spr(0.0)
        val s = Spr(1.0)
        val bar = Spr(0.0)
        var gone = false
        val p get() = pos - idx.x + nudge(this)
        val settled get() = cx.near(0.4, 12.0) && s.near(0.0012, 0.03)

        fun step(dt: Double) {
            idx.step(dt); up.step(dt); bar.step(dt)
            dx.step(dt); dy.step(dt); ds.step(dt)
            if (mode == Mode.ROW) { cx.step(dt); cy.step(dt); s.step(dt) } else place()
        }

        fun place() {
            val q = p
            s.x = DeckShape.scale(q) + ds.x
            cx.x = DeckShape.centreX(q) + dx.x
            cy.x = DeckShape.centreY(H) + dy.x + up.x
        }

        /** From where the card is now, with the speed it has, to its place. */
        fun fromPose(x: Double, y: Double, scale: Double, vx: Double, vy: Double, vs: Double) {
            dx.snap(x - DeckShape.centreX(p)); dx.v = vx
            dy.snap(y - DeckShape.centreY(H)); dy.v = vy
            ds.snap(scale - DeckShape.scale(p)); ds.v = vs
            for (q in arrayOf(dx, dy, ds)) q.tune(Ios.TO_DECK[0], Ios.TO_DECK[1]).aim(0.0)
        }
    }

    private val slots = ArrayList<Slot>()
    private val line = DeckRow()
    private val pos get() = line.pos
    private val heads = Spr(0.0)
    private val rowT = Spr(0.0)
    private val away = Spr(0.0)
    private var picked: Slot? = null

    private fun fill(first: AppCard?) {
        slots.clear()
        val list = ArrayList(svc.apps.order)
        if (first != null) { list.remove(first); list.add(0, first) }
        list.forEachIndexed { i, a -> slots.add(Slot(a, i)) }
        line.end = end
        // from the home screen the last app comes to the middle
        line.place(if (peek) 0.0 else DeckShape.start(slots.size))
        heads.snap(0.0)
        heads.tune(1.0, 0.5).aim(1.0)
        picked = null
    }

    private fun deckFromApp() {
        val a = app
        val kept = live
        fill(a)
        if (slots.isEmpty()) { comeBack(); return }
        if (a != null && a.shot == null) a.shot = kept
        slots.forEachIndexed { i, s ->
            val k = if (a == null) i + 1 else i
            if (k == 0) s.fromPose(card.cx.x, card.cy.x, card.s.x, card.cx.v, card.cy.v, card.s.v)
            // beside the card when they had come in, otherwise in a row that ends at the left edge
            else s.fromPose(sides.x(k), sides.y.x, sides.s.x, sides.vx(k), sides.y.v, sides.s.v)
            // on the cards of the switcher the status bar fades away
            s.bar.snap(1.0)
            s.bar.tune(1.0, 0.4).aim(0.0)
        }
        peek = false
        mode = Mode.DECK
        scene.hole = null
        for (s in slots) s.place()
        back.toDeck()
        svc.touchable(true)
        run()
    }

    private fun deckStep(dt: Double): Boolean {
        back.step(dt); heads.step(dt)
        line.end = end
        var busy = line.step(dt, SystemClock.uptimeMillis()) || touching || !back.settledFor(12.0) || !heads.near(0.004, 0.1)
        val it = slots.iterator()
        while (it.hasNext()) {
            val s = it.next()
            s.step(dt)
            if (s.gone && s.up.x < -H * 0.98) { it.remove(); svc.close(s.app); continue }
            if (!s.dx.near(0.1, 3.0) || !s.dy.near(0.1, 3.0) || !s.up.near(0.1, 3.0) || !s.idx.near(0.001, 0.02) || !s.bar.near(0.01, 0.1)) busy = true
        }
        if (slots.isEmpty()) { leaveDeck(); return true }
        return busy
    }

    private fun BackMotion.settledFor(radius: Double) = abs(blur.x - radius) < 0.1 && scale.near(0.0008, 0.02) && wall.near(0.0008, 0.02)

    /** Older cards move up a little while a newer one is lifted. */
    private fun nudge(s: Slot): Double {
        var n = 0.0
        for (q in slots) if (!q.gone && q !== s && q.up.x < 0 && q.idx.x < s.idx.x) n += min(1.0, -q.up.x / H * 0.7)
        return n
    }

    private fun pick(s: Slot) {
        picked = s
        svc.touchable(false)
        val k = slots.indexOf(s)
        slots.forEachIndexed { i, q ->
            q.place()
            for (v in arrayOf(q.cx, q.cy, q.s)) { v.tune(Ios.DECK_OPEN[0], Ios.DECK_OPEN[1]); v.v = 0.0 }
            q.cx.aim(Ios.W / 2 + (k - i) * (Ios.W + Ios.GAP))
            q.cy.aim(H / 2)
            q.s.aim(1.0)
        }
        s.bar.tune(1.0, 0.3).aim(1.0)
        mode = Mode.ROW
        rowT.snap(0.0)
        rowT.tune(1.0, 0.25).aim(1.0)
        await()
        back.toApp()
        svc.launch(s.app, sideways = false)
        run()
    }

    private fun leaveDeck() {
        if (mode != Mode.DECK) return
        mode = Mode.AWAY
        svc.touchable(false)
        away.snap(0.0)
        away.tune(Ios.DECK_HOME[0], Ios.DECK_HOME[1]).aim(-AWAY)
        back.toHome()
        svc.toHome()
        run()
    }

    /** The home screen was asked for in another way: the switcher must not stay in front of it. */
    fun homeKey() {
        if (mode == Mode.DECK && !finger) leaveDeck()
    }

    /** The back swipe closes the switcher. True when it was open. */
    fun onBack(): Boolean {
        if (mode == Mode.DECK) leaveDeck()
        return mode == Mode.AWAY || mode == Mode.DECK
    }

    // ---- touches in the switcher --------------------------------------------------------------------------

    private var touching = false
    private var axis = 0
    private var fx = 0.0
    private var fy = 0.0
    private var held: Slot? = null
    private var hit: Slot? = null
    private var vt: VelocityTracker? = null

    private fun edge(s: Slot) = s.cx.x - s.s.x * Ios.W / 2

    private fun at(x: Double, y: Double) = slots.firstOrNull {
        !it.gone && x > edge(it) && x < it.cx.x + it.s.x * Ios.W / 2 && abs(y - it.cy.x) < it.s.x * H / 2 + 20
    }

    private fun under(x: Double) = slots.firstOrNull { !it.gone && edge(it) < x } ?: slots.last()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (mode != Mode.DECK) return true
        val x = e.rawX / pt
        val y = e.rawY / pt
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                stopped = line.stop(e.eventTime)
                axis = 0
                fx = x; fy = y
                hit = at(x, y)
                vt = VelocityTracker.obtain().also { it.addMovement(e) }
                run()
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                if (axis == 0 && max(abs(x - fx), abs(y - fy)) > 10) {
                    axis = if (abs(x - fx) >= abs(y - fy) || hit == null) 1 else 2
                    if (axis == 1) under(x).let { held = it; line.grab(x, pos - it.p, e.eventTime) } else fy = y
                } else if (axis == 1) drag(x, e.eventTime)
                if (axis == 2) hit?.up?.snap(if (y < fy) y - fy else -rub(fy - y, 200.0))
                run()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                val v = vt ?: return true
                v.addMovement(e)
                v.computeCurrentVelocity(1000)
                val vy = v.yVelocity / pt
                v.recycle()
                vt = null
                val s = hit
                when {
                    axis == 1 -> line.letGo(e.eventTime)
                    axis == 2 && s != null ->
                        if (s.up.x + 0.15 * vy < -0.22 * H && e.actionMasked == MotionEvent.ACTION_UP) dismiss(s, vy)
                        else { s.up.tune(0.86, 0.4).aim(0.0); s.up.v = vy }
                    e.actionMasked == MotionEvent.ACTION_CANCEL || stopped && s == null -> {}
                    s != null -> pick(s)
                    else -> leaveDeck()
                }
                run()
            }
        }
        return true
    }

    private var stopped = false
    private fun rub(x: Double, d: Double) = if (x <= 0) 0.0 else (1 - 1 / (x * 0.55 / d + 1)) * d
    private val end get() = max(0, slots.count { !it.gone } - 1).toDouble()

    private fun drag(x: Double, now: Long) {
        val s = held ?: return
        // going left the newer cards run over the finger and take it
        val top = under(x)
        val newer = slots.indexOf(top) < slots.indexOf(s)
        line.drag(x, pos - s.p, if (newer) pos - top.p else Double.NaN, now)
        if (newer) held = top
    }

    private fun dismiss(s: Slot, vy: Double) {
        s.gone = true
        s.up.tune(1.0, 0.36).aim(-H * 1.25)
        s.up.v = min(vy, -900.0)
        var i = 0
        for (q in slots) if (!q.gone) q.idx.tune(1.0, 0.5).aim((i++).toDouble())
        line.end = end
        if (pos > end) line.back(end, 0.5)
        svc.closing(s.app)
    }

    // ---- drawing --------------------------------------------------------------------------------------------

    private val barPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        Letters.set(this, 15f, Letters.SEMIBOLD, fpt)
    }
    private val shadow: Bitmap by lazy { makeShadow() }
    private val box = RectF()

    override fun onDraw(c: Canvas) {
        if (mode == Mode.IDLE && trial >= 0) { rehearse(c); return }
        if (mode == Mode.IDLE || mode == Mode.READY) return
        val a = app
        var p = live ?: a?.pic
        // without a picture the real app stays in view
        if (mode == Mode.PULL && p == null) return
        if (bare && p === a?.launch) p = null
        scene.draw(c, back, fpt)
        if (peek) drawBeside(c)
        else if (mode == Mode.DECK || mode == Mode.ROW || mode == Mode.AWAY) {
            for (i in slots.indices.reversed()) if (slots[i] !== picked) drawSlot(c, slots[i])
            picked?.let { drawSlot(c, it) }
        } else if (!(mode == Mode.LANDED && a == null)) {
            if (mode == Mode.PULL || mode == Mode.SIDE || mode == Mode.BACK || mode == Mode.HOME) drawBeside(c)
            drawCard(c, p, a)
        }
        drawBar(c)
        if (mode != Mode.LANDED && mode != Mode.FADE) cover(true)
        if (Edge.frames) note()
    }

    private fun round(s: Double, r: Double): Float {
        // the full card has the corner of this phone's glass, so nothing jumps when it takes over
        val t = Ios.clamp01((1 - s) / 0.06)
        return (Ios.lerp(glass / pt, r, t) * pt).toFloat()
    }

    private fun drawCard(c: Canvas, p: Pic?, a: AppCard?) {
        val k = look
        k.flat()
        k.left = (card.left * pt).toFloat()
        k.top = (card.top * pt).toFloat()
        k.width = (card.w * pt).toFloat()
        k.height = (card.h * pt).toFloat()
        k.content = (card.content * pt).toFloat()
        k.corner = round(card.s.x, card.corner.x)
        card.bend(k.bend)
        k.pic = p
        k.plain = a?.plain ?: Color.BLACK
        k.bar = barOf(a)
        k.barAlpha = if (p != null && p === live || barless) 0f else 1f
        k.icon = a?.tall
        k.iconAlpha = if (iconless && mode != Mode.OPEN || a?.tall == null) 0f else card.iconAlpha.toFloat()
        // without an icon to land on the card dissolves
        if (iconless && (mode == Mode.HOME || mode == Mode.LANDED)) k.alpha = (1 - Ios.clamp01((card.b.x - 0.35) / 0.4)).toFloat()
        paint.draw(c, k)
    }

    private fun flatCard(c: Canvas, cx: Double, cy: Double, s: Double, p: Pic?, a: AppCard, bar: Double, until: Float = Float.MAX_VALUE) {
        val k = look
        k.width = (Ios.W * s * pt).toFloat()
        k.height = (H * s * pt).toFloat()
        k.left = (cx * pt).toFloat() - k.width / 2
        k.top = (cy * pt).toFloat() - k.height / 2
        k.content = h.toFloat()
        k.corner = round(s, Ios.CORNER)
        k.pic = p
        k.plain = a.plain
        k.bar = barOf(a)
        k.barAlpha = if (barless) 0f else bar.toFloat()
        k.wall = frost
        if (k.left > w || k.left + k.width < 0) return
        drawShadow(c, k)
        paint.draw(c, k, until)
    }

    private fun drawBeside(c: Canvas) {
        if (sides.alpha.x < 0.004) return
        for (d in intArrayOf(2, 1, -1)) {
            val a = (if (mode == Mode.SIDE && d == sideD) sideTo else neighbour(d)) ?: continue
            look.flat()
            look.alpha = sides.alpha.x.toFloat()
            flatCard(c, sides.x(d), sides.y.x, sides.s.x, a.pic, a, 1.0)
        }
    }

    /** From where on, in pixels, the newer cards hide the one at [i]: only a strip of most cards is to be seen. */
    private fun hidden(i: Int, shift: Double): Float {
        val s = slots[i]
        for (k in i - 1 downTo 0) {
            val n = slots[k]
            if (n === picked || DeckShape.alpha(n.p, n.idx.x) < 0.999) continue
            if (n.cy.x - n.s.x * H / 2 > s.cy.x - s.s.x * H / 2 || n.cy.x + n.s.x * H / 2 < s.cy.x + s.s.x * H / 2) continue
            // the corner reaches 1.53 radii along the edges
            return ((edge(n) + shift + 1.6 * Ios.CORNER * n.s.x) * pt).toFloat()
        }
        return Float.MAX_VALUE
    }

    private fun drawSlot(c: Canvas, s: Slot) {
        val row = rowT.x * (if (mode == Mode.ROW) 1 else 0)
        val shift = if (mode == Mode.AWAY) away.x else 0.0
        val p = s.p
        val i = s.idx.x
        val k = look
        k.flat()
        k.alpha = Ios.lerp(DeckShape.alpha(p, i), 1.0, row).toFloat()
        k.black = (DeckShape.black(p, i) * (1 - row)).toFloat()
        k.frost = (DeckShape.frost(p, i) * (1 - row)).toFloat()
        val x = s.cx.x + shift
        val i0 = slots.indexOf(s)
        flatCard(c, x, s.cy.x, s.s.x, s.app.pic, s.app, s.bar.x, if (s === picked) Float.MAX_VALUE else hidden(i0, shift))
        val head = DeckShape.head(p) * heads.x * (1 - row) * k.alpha
        if (head > 0.01) drawHead(c, s, x, head, DeckShape.title(p, i))
    }

    private fun drawHead(c: Canvas, s: Slot, cx: Double, a: Double, label: Double) {
        val z = s.s.x / 0.7
        val left = (cx - s.s.x * Ios.W / 2) * pt
        val top = (s.cy.x - s.s.x * H / 2) * pt
        if (left > w) return
        c.save()
        c.translate(left.toFloat(), top.toFloat())
        c.scale(z.toFloat(), z.toFloat())
        // the header is 60 points high and ends at the card; in it icon 26 at (24, 8), title from 58
        val y = -34f * fpt
        s.app.icon?.let {
            box.set(24 * fpt, y, 50 * fpt, y + 26 * fpt)
            iconPaint.alpha = (a * 255).toInt().coerceIn(0, 255)
            c.drawBitmap(it, null, box, iconPaint)
        }
        val ta = a * label
        if (ta > 0.01) {
            title.alpha = (ta * 255).toInt().coerceIn(0, 255)
            val t = TextUtils.ellipsize(s.app.label, title, 240 * fpt, TextUtils.TruncateAt.END)
            c.drawText(t, 0, t.length, 58 * fpt, y + 13 * fpt - (title.ascent() + title.descent()) / 2, title)
        }
        c.restore()
    }

    private fun drawBar(c: Canvas) {
        val b = (if (homeWhite) whiteBar else blackBar) ?: return
        if (barless) return
        val a = Ios.clamp01(back.bar)
        if (a < 0.004) return
        barPaint.alpha = (a * 255).toInt()
        box.set(0f, 0f, w.toFloat(), b.height)
        c.drawBitmap(b.bitmap, null, box, barPaint)
    }

    /** Black, opacity .18, blur 30, no offset, in card points. */
    private fun makeShadow(): Bitmap {
        val q = 8
        val m = (90 * pt / q).toInt()
        val b = Bitmap.createBitmap(w / q + 2 * m, h / q + 2 * m, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 0, 0, 0) }
        val r = (62 * pt / q).toFloat()
        Canvas(b).drawRoundRect(m.toFloat(), m.toFloat(), (m + w / q).toFloat(), (m + h / q).toFloat(), r, r, p)
        return Wallpaper.blur(b, (30 * pt / q).toFloat()).copy(Bitmap.Config.HARDWARE, false)
    }

    private fun drawShadow(c: Canvas, k: CardLook) {
        val m = 90 * fpt * k.width / w
        box.set(k.left - m, k.top - m, k.left + k.width + m, k.top + k.height + m)
        iconPaint.alpha = (k.alpha * 255).toInt()
        c.drawBitmap(shadow, null, box, iconPaint)
    }

    // ---- first use and measuring ------------------------------------------------------------------------------

    /** The step of the rehearsal that comes next; negative: none is due. */
    private var trial = -1
    private val trialBack by lazy { BackMotion() }

    /**
     * Goes once through everything the stage can draw, while its window is not to be seen. The graphics
     * driver builds a program for each kind of drawing when it first meets it, several for the blur alone,
     * and that would cost the first real opening its smoothness.
     */
    fun warm() {
        trial = 0
        rehearse()
    }

    /** The window is needed for real. */
    private fun appear() {
        scene.forget()
        if (trial >= 0) svc.unseen(false)
        svc.show(true)
    }

    private fun rehearse() {
        if (trial < 0 || mode != Mode.IDLE) return
        svc.unseen(true)
        svc.show(true)
        invalidate()
    }

    private fun rehearse(c: Canvas) {
        val n = trial++
        // the last one is empty: the window must not show the rehearsal when it goes
        if (n < BLURS.size * 2) rehearse(c, n)
        post {
            if (mode != Mode.IDLE) return@post
            if (n < BLURS.size * 2) {
                alpha = if (trial in BLURS.size until BLURS.size * 2) 0.5f else 1f
                invalidate()
            } else {
                trial = -1
                svc.show(false)
                svc.unseen(false)
                Edge.log("rehearsed")
            }
        }
    }

    private fun rehearse(c: Canvas, n: Int) {
        fun odd(bit: Int) = n shr bit and 1 == 1
        val m = trialBack
        m.home()
        m.blur.snap(BLURS[n % BLURS.size])
        if (!odd(1)) { m.scale.snap(0.96); m.alpha.snap(0.97) }
        if (n > 0) m.dim.snap(0.3)
        if (odd(2)) m.wall.snap(1.05)
        scene.hole = if (odd(0)) RectF(200.4f, 300.4f, 400.7f, 500.7f) else null
        scene.draw(c, m, fpt)
        scene.hole = null
        val list = svc.apps.order.take(3).ifEmpty { listOf(null) }
        for (bent in listOf(false, true)) for ((i, a) in list.withIndex()) for (p in listOf(a?.shot, a?.launch, null)) {
            val k = look
            k.flat()
            if (bent) k.bend.grow = 1.001
            // once with all its edges on the screen, once as the full screen
            val z = if (odd(0)) 0.6f else 1f
            k.left = if (odd(0)) 200.3f + 40 * i else 0f
            k.top = if (odd(0)) 400.3f else 0f
            k.width = w * z
            k.height = h * z
            k.content = h.toFloat()
            k.corner = 100f
            k.pic = p
            k.plain = a?.plain ?: Color.BLACK
            k.bar = if (odd(2)) null else barOf(a)
            k.barAlpha = 1f
            k.icon = if (odd(1)) a?.tall else null
            k.iconAlpha = if (k.icon == null) 0f else 0.5f
            k.wall = if (odd(3)) frost else null
            k.frost = 0.3f
            k.alpha = if (odd(2)) 0.5f else 1f
            drawShadow(c, k)
            paint.draw(c, k)
        }
        c.save()
        c.translate(300.3f, 380.3f)
        val z = if (odd(0)) 1f else 1.03f
        c.scale(z, z)
        iconPaint.alpha = if (odd(1)) 120 else 255
        title.alpha = iconPaint.alpha
        box.set(24 * fpt, 0f, 50 * fpt, 26 * fpt)
        list[0]?.icon?.let { c.drawBitmap(it, null, box, iconPaint) }
        c.drawText("dLauncher", 58 * fpt, 13 * fpt, title)
        c.restore()
        for (b in listOf(whiteBar, blackBar)) if (b != null) {
            barPaint.alpha = if (odd(1)) 120 else 255
            box.set(0f, 0f, w.toFloat(), b.height)
            c.drawBitmap(b.bitmap, null, box, barPaint)
        }
    }

    private var noted = StringBuilder()

    /** One line per frame with the numbers that were drawn; only while a computer asks for it. */
    private fun note() {
        val b = noted
        b.setLength(0)
        b.append("F %.4f %s C %.2f %.2f %.2f %.2f bh=%.2f cr=%.2f I %.3f H %.4f %.3f B %.3f D %.3f S %.3f W %.4f".format(
            last / 1e9, mode, card.left, card.top, card.w, card.h, card.content, card.corner.x, card.iconAlpha,
            back.scale.x, back.alpha.x, back.radius, back.dim.x, back.bar, back.wall.x))
        if (slots.isEmpty()) b.append(" N %.1f %.1f %.4f %.2f".format(sides.x(1), sides.y.x, sides.s.x, sides.alpha.x))
        if (slots.isNotEmpty()) {
            b.append(" P %.4f".format(pos))
            for (s in slots.take(5)) b.append(" | %.1f %.1f %.1f".format(edge(s) + (if (mode == Mode.AWAY) away.x else 0.0), s.cy.x - s.s.x * H / 2, s.s.x * Ios.W))
        }
        Edge.frame(b.toString())
    }

    private companion object {
        /** How far the cards of the switcher slide out of the screen. */
        const val AWAY = 421.0
        /**
         * From the first sign of an app that starts from nothing until the system's empty window over it has faded.
         * Android's was filmed on the emulator; HyperOS's is an estimate from one film of the phone.
         */
        val SPLASH_ENDS = if (Build.MANUFACTURER.equals("Xiaomi", true)) 0.15 else 0.35
        /** In points: up to 3 one for each width of the filter, then one for each halving of the picture. */
        val BLURS = doubleArrayOf(0.0, 0.12, 0.37, 0.62, 0.87, 1.12, 1.36, 1.61, 1.86, 2.11, 2.36, 2.6, 2.85, 3.4, 4.4, 6.0, 8.5, 12.0, 16.0, 20.0)
    }
}
