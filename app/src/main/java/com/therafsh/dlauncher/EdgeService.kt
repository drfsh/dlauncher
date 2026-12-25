package com.therafsh.dlauncher

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.LauncherApps
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Picture
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.PowerManager
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.View
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The gestures of the iPhone for the whole phone: swipe up to go home or to the app switcher, along
 * the bottom edge to the app beside, from the sides to go back. Android gives these only to the
 * launcher that came with the phone, so ours watches the edges itself as an accessibility service.
 *
 * It lives in a process of its own: nothing the launcher does can make the animation stutter. The
 * pictures of the home screen come from there through [Link].
 */
class EdgeService : AccessibilityService() {
    private lateinit var wm: WindowManager
    private lateinit var keyguard: KeyguardManager
    private lateinit var keeper: NavKeeper
    lateinit var apps: AppCards
        private set
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("pictures", Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
    val work = Handler(thread.looper)
    /**
     * While an app starts the system takes its time to answer: 30 to 100 ms for a window that comes or goes.
     * What has to wait for it waits on this thread, so the cards do not. The strips at the sides, which come and
     * go with the apps, live here altogether.
     */
    private val waiting = HandlerThread("system", Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
    private val system = Handler(waiting.looper)

    /** Needs shaders on pictures (Android 13); without them the swipes still work, unanimated. */
    private var stage: Stage? = null
    private var stageParams: LayoutParams? = null
    private var bottom: Strip? = null
    /** Only for the thread they live on. */
    private val sides = ArrayList<Side>()
    /** The screen, upright. */
    private var w = 0
    private var h = 0
    private var connected = false

    private var homeFront = false
    private var spots = HashMap<String, RectF>()
    private var held: Bundle? = null

    /** The iPhone's island, Control Center and Notification Center; null while they are not wanted. */
    private var top: TopBar? = null
    private var topWanted = false
    /** The island has a switch of its own. */
    private var isle = false
    private var shape = Shape()
    @Volatile private var hints = true
    /** Lives with the strips at the sides. */
    private var hint: BackHint? = null
    private var number = true
    private var signs: BarKeeper? = null

    /**
     * The phone's own status bar shows nothing at all, by a command from the computer (see [Access]): there our signs may
     * stand. An app cannot ask for that, but it can look. Null: nobody has looked yet.
     */
    var bare: Boolean? = null
        private set
    /** Our signs are there now, in a window over everything. */
    val ours get() = top?.let { it.ours && it.on } == true

    /**
     * Switched off and on in the middle of an update, the service is sometimes bound twice, and Android
     * then cuts the line that is in use: the strips go on, but no window is seen any more and no picture
     * can be taken. A new process does not help, only taking the service off the phone's list for a moment.
     */
    private val cutOff: Runnable = Runnable {
        if (!connected || serviceInfo != null) return@Runnable
        // the launcher has to do it: this process goes when the service does
        if (out == null) {
            checkLine()
            return@Runnable
        }
        val f = getSharedPreferences("edge", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (abs(now - f.getLong("renewed", 0)) < 60_000) return@Runnable
        f.edit().putLong("renewed", now).commit()
        Edge.log("cut off from the system")
        tell(Link.CUT)
    }

    private fun checkLine() {
        main.removeCallbacks(cutOff)
        main.postDelayed(cutOff, 2000)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        checkLine()
        if (connected) {
            Edge.log("bound again")
            hangWindows()
            return
        }
        connected = true
        Prefs.init(this)
        Ui.init(this)
        IconFactory.init(this)
        wm = getSystemService(WindowManager::class.java)
        keyguard = getSystemService(KeyguardManager::class.java)
        measure()
        topWanted = Prefs.top
        isle = Prefs.island
        shape = Prefs.shape
        hints = Prefs.backHint
        number = Prefs.percent
        Closer.wanted = Prefs.closing
        slowmo = Prefs.slowmo
        Saver.read(this)
        // the last time may have ended without a farewell
        Popups.back(this)
        IconPack.chosen = Prefs.iconPack
        apps = AppCards(this, w, h, work, main)
        apps.restore()
        apps.onChange = { stage?.invalidate() }
        apps.busy = { stage?.let { it.mode != Stage.Mode.IDLE } == true }
        hangWindows()
        val f = IntentFilter(Intent.ACTION_SCREEN_OFF)
        f.addAction(Intent.ACTION_SCREEN_ON)
        f.addAction(Intent.ACTION_USER_PRESENT)
        registerReceiver(screen, f)
        registerReceiver(thrift, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        val p = IntentFilter(Intent.ACTION_PACKAGE_REMOVED)
        p.addAction(Intent.ACTION_PACKAGE_REPLACED)
        p.addDataScheme("package")
        registerReceiver(packages, p)
        registerReceiver(homes, IntentFilter("android.intent.action.ACTION_PREFERRED_ACTIVITY_CHANGED"))
        keeper = NavKeeper(this)
        keeper.start()
        bind()
        learnWindows()
        if (Access.barPossible) signs = BarKeeper(this, wm).also { it.start(topWanted && keeper.isHome()) }
        update()
        Edge.log("connected ${w}x$h api ${Build.VERSION.SDK_INT} home=${keeper.isHome()}")
    }

    override fun onDestroy() {
        main.removeCallbacks(cutOff)
        if (connected) {
            keeper.stop()
            signs?.stop()
            for (r in listOf(screen, thrift, packages, homes)) unregisterReceiver(r)
            try { unbindService(line) } catch (e: Exception) { }
            dropWindows()
        }
        thread.quitSafely()
        waiting.quitSafely()
        super.onDestroy()
    }

    override fun onInterrupt() {}

    private fun measure() {
        val b = wm.maximumWindowMetrics.bounds
        w = minOf(b.width(), b.height())
        h = maxOf(b.width(), b.height())
    }

    private val upright get() = wm.maximumWindowMetrics.bounds.let { it.width() <= it.height() }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        if (!connected) return
        stage?.finish("the screen changed")
        top?.finish("the screen changed")
        placeStrips()
        update()
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) {
                stage?.finish("screen off")
                top?.finish("screen off")
            } else keeper.apply()
            update()
            main.postDelayed({ update() }, 400)
            lookSoon(900)
        }
    }

    private val thrift = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent) {
            if (Saver.look(this@EdgeService)) saved()
        }
    }

    /** How long motion takes, as the settings have it; [Saver] can make it shorter. */
    private var slowmo = 1f

    private fun paced() {
        val v = (slowmo * Saver.pace).toDouble().coerceIn(0.1, 500.0)
        stage?.slow = v
        top?.slow = v
    }

    /** [Saver] has changed: the windows want another rate, and what is kept was made for the other look. */
    private fun saved() {
        paced()
        Edge.log("save battery: ${Saver.stamp} pace ${Saver.pace}")
        stage?.let { s ->
            s.scene.forget()
            stageParams?.let { p ->
                p.preferredRefreshRate = wantedRate()
                try { wm.updateViewLayout(s, p) } catch (e: Exception) { }
            }
        }
        top?.saver()
        system.post { hint?.let { v -> onHint(v) { it.preferredRefreshRate = wantedRate() } } }
    }

    private inline fun onHint(v: BackHint, change: (LayoutParams) -> Unit) {
        val p = v.layoutParams as? LayoutParams ?: return
        change(p)
        try { wm.updateViewLayout(v, p) } catch (e: Exception) { }
    }

    private val packages = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent) {
            i.data?.schemeSpecificPart?.let { apps.forget(it, gone = i.action == Intent.ACTION_PACKAGE_REMOVED && !i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) }
        }
    }

    private val homes = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent) {
            keeper.apply()
            // our own signs stand only while dLauncher is the home app
            signs?.top(topWanted && keeper.isHome())
            update()
        }
    }

    // ---- the line to the launcher ---------------------------------------------------------------------

    private var out: Messenger? = null
    private val inbox = Messenger(Handler(Looper.getMainLooper()) {
        heard(it)
        true
    })
    private val line = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            out = Messenger(b)
            tell(Link.HELLO)
            tellBare()
            tellBar()
        }

        override fun onServiceDisconnected(n: ComponentName?) {
            out = null
            homeFront = false
        }

        override fun onBindingDied(n: ComponentName?) {
            out = null
            try { unbindService(this) } catch (e: Exception) { }
            main.postDelayed({ bind() }, 500)
        }
    }

    private fun bind() {
        bindService(Intent(this, HomeLink::class.java), line, Context.BIND_AUTO_CREATE)
    }

    private fun tell(what: Int, arg: Int = 0, data: Bundle? = null, more: Int = 0) {
        val m = Message.obtain(null, what, arg, more)
        m.replyTo = inbox
        if (data != null) m.data = data
        try {
            out?.send(m)
        } catch (e: RemoteException) {
            out = null
        }
    }

    private fun heard(m: Message) {
        val s = stage
        when (m.what) {
            Link.CONFIG -> {
                slowmo = m.data.getFloat("slow", 1f)
                if (Saver.set(this, m.data.getInt("saver"), m.data.getInt("saverParts", Saver.ALL))) saved() else paced()
                topWanted = m.data.getBoolean("top")
                number = m.data.getBoolean("percent", true)
                isle = m.data.getBoolean("island")
                shape = Shape.of(m.data)
                hints = m.data.getBoolean("backHint", true)
                if ((topWanted || isle) != (top != null)) {
                    if (top == null) addTop() else dropTop()
                } else top?.wear(isle, topWanted, shape)
                update()
                top?.signals?.number = number
                signs?.top(topWanted && keeper.isHome())
                Closer.wanted = m.data.getBoolean("closing", true)
                keeper.wanted = !m.data.getBoolean("buttons")
                // the permission for it may have come a moment ago
                keeper.apply()
            }
            Link.STATE -> {
                if (homeFront != (m.arg1 == 1)) {
                    homeFront = m.arg1 == 1
                    dye()
                }
                away = m.arg1 != 1
                ownPage()
                // the app that was opened covers the home screen, even if the news of its window is late or lost
                if (m.arg1 == 2) s?.appeared(false)
                if (!homeFront) checkLine()
                else if (s == null || s.mode == Stage.Mode.IDLE) putRight()
                update()
            }
            Link.SNAP -> snap()
            Link.ICONS -> m.data.getString("mark")?.let { mark ->
                val anew = m.arg1 == 1
                work.post { if (IconPack.use(this, mark, anew)) main.post { apps.repaint() } }
            }
            Link.SHAPE -> {
                shape = Shape.of(m.data)
                top?.wear(isle, topWanted, shape)
            }
            Link.SOON -> m.data.getString("key")?.let { apps.soon(it) }
            Link.LOOK -> shootBar()
            Link.SIGNS -> signs?.let {
                when (m.arg1) {
                    0, 1 -> it.set(m.arg1 == 1)
                    2, 3 -> it.pair(m.arg1 == 2)
                    4 -> it.setUp(topWanted)
                    5, 6 -> it.pairedThere(topWanted, m.arg1 == 6)
                    7 -> it.look()
                }
            }
        }
        if (s == null || Build.VERSION.SDK_INT < 33) {
            if (m.what == Link.OPEN) tell(Link.STARTED, 0)
            return
        }
        when (m.what) {
            Link.WALL -> {
                s.scene.wall = m.data.picture("wall")
                s.frost = m.data.picture("frost")?.let { Pic(it, w, h) }
                s.homeWhite = m.arg1 == 1
                dye()
            }
            Link.HOME -> {
                // a stage that is on the screen keeps the pictures it started with
                held = m.data
                if (s.mode == Stage.Mode.IDLE || s.mode == Stage.Mode.READY) hang()
            }
            Link.PRESS -> if (usable) {
                s.press()
                shootBar()
            }
            Link.RELEASE -> s.unpress()
            Link.OPEN -> {
                val a = m.data.getString("key")?.let { apps.byKey(it) }
                val r = m.data.getIntArray("from")
                if (a == null || r == null || !usable) {
                    tell(Link.STARTED, 0)
                    s.finish("no stage for this app")
                    return
                }
                val box = RectF(r[0].toFloat(), r[1].toFloat(), r[2].toFloat(), r[3].toFloat())
                // the newest one from its first moment on
                kept = false
                val fresh = if (a.closed) 1 else 0
                apps.front(a)
                left = null
                ask(a.pkg)
                tell(Link.HEARD)
                apps.whenPainted(a) { s.open(a, box, box) { tell(Link.STARTED, 1, more = fresh) } }
            }
            Link.CANCEL -> {
                apps.forgetWait()
                if (s.mode == Stage.Mode.OPEN) s.finish("the app did not start")
            }
            Link.DRAWN -> s.launcherDrawn()
            Link.TOUCHED -> s.touched()
            Link.KEY -> s.homeKey()
        }
    }

    /** The newest pictures of the home screen go on the stage. */
    private fun hang() {
        val b = held ?: return
        val s = stage ?: return
        held = null
        val first = s.scene.home == null
        s.scene.home = b.picture("home")
        s.scene.bare = b.picture("bare")
        s.scene.behind = b.picture("under")
        s.calm = b.getBoolean("calm")
        val keys = b.getStringArray("keys") ?: return
        val at = b.getFloatArray("at") ?: return
        val n = HashMap<String, RectF>()
        for (i in keys.indices) n[keys[i]] = RectF(at[i * 3], at[i * 3 + 1], at[i * 3] + at[i * 3 + 2], at[i * 3 + 1] + at[i * 3 + 2])
        spots = n
        if (first) main.postDelayed({ if (stage === s) s.warm() }, 600)
        // ready before it is needed: the stage would cover the real one
        main.removeCallbacks(barLater)
        main.postDelayed(barLater, 400)
    }

    private val barLater = Runnable { if (homeFront && stage?.mode == Stage.Mode.IDLE) shootBar() }

    private val usable get() = stage?.scene?.let { it.home != null && it.wall != null } == true && upright

    // ---- which app is in front ----------------------------------------------------------------------------

    private val pkgOf = HashMap<Int, String>()
    private var front = ""
    /** The app that was in front when the switcher or home took over; it is not in front any more. */
    private var left: String? = null
    /** An app that was started and has not shown itself yet. */
    private var asked: String? = null
    /** One that was still starting when another one was asked for. Its window may come yet, below the other one. */
    private var late: String? = null
    private var lateUntil = 0L

    private fun ask(pkg: String) {
        if (late == pkg) late = null
        if (asked != null && asked != pkg) {
            late = asked
            lateUntil = SystemClock.uptimeMillis() + 4000
        }
        asked = pkg
    }

    /**
     * After a swipe along the edge the order of the apps stays as it was, to be able to swipe on or back. As on the
     * iPhone it is put right 5 s after the new app has arrived, when that app is touched, and at home.
     */
    private var kept = false

    private val keyboard get() = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.substringBefore('/')

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (!connected) return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) return lookForBar(0)
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == SYSTEM_UI || pkg == "android") return
        val name = e.className?.toString()
        val id = e.windowId
        system.post {
            val win = windows.firstOrNull { it.id == id }
            // the strips and the stage are windows too
            val real = if (win == null) pkg != keyboard && (pkg != packageName || name == MainActivity::class.java.name)
            else win.type == AccessibilityWindowInfo.TYPE_APPLICATION
            if (real) main.post { if (connected) came(pkg, name, id) }
        }
    }

    /** A window of an app is in front. */
    private fun came(pkg: String, name: String?, id: Int) {
        val launcher = pkg == packageName && name == MainActivity::class.java.name
        if (pkgOf.size > 80) pkgOf.clear()
        pkgOf[id] = if (launcher) HOME else pkg
        if (launcher || pkg == packageName && homeFront) return
        Edge.log("window of $pkg $name")
        if (pkg == late && SystemClock.uptimeMillis() < lateUntil) return
        // the window of an activity bears its name, the empty one that is there while an app starts does not
        val splash = name == "android.widget.FrameLayout"
        if (!splash) asked = null
        val other = pkg != front
        front = pkg
        left = null
        if (locked) update()
        stage?.appeared(other, splash)
        if (other) top?.left()
        dye()
        readSoon(120, 500, 1200, 2600)
        lookSoon(maxOf(700, lookedAt + 3000 - SystemClock.uptimeMillis()))
        val a = apps.byPkg(pkg) ?: return
        if (!kept) apps.front(a)
        main.removeCallbacks(portrait)
        main.postDelayed(portrait, 900)
    }

    private fun keep(ms: Long) {
        kept = true
        main.removeCallbacks(order)
        main.postDelayed(order, ms)
    }

    private val order = Runnable { putRight() }

    /** The app in front is the newest one, or at home the one that was left. */
    private fun putRight() {
        if (!kept) return
        kept = false
        main.removeCallbacks(order)
        (if (homeFront) apps.order.firstOrNull { it.pkg == front } else frontCard())?.let { apps.front(it) }
    }

    /** Once an app has settled its picture is taken, so its card is not empty however it is left. */
    private val portrait = Runnable {
        val s = stage
        if (!homeFront && upright && s != null && s.mode == Stage.Mode.IDLE) frontCard()?.let { shootApp(it) }
    }

    private fun topApp(all: List<AccessibilityWindowInfo> = windows): AccessibilityWindowInfo? {
        val b = Rect()
        return all.firstOrNull {
            it.getBoundsInScreen(b)
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && b.width() * b.height() > w * h * 0.6f
        }
    }

    private fun frontCard(all: List<AccessibilityWindowInfo> = windows): AppCard? {
        val win = topApp(all)
        val pkg = win?.let { pkgOf[it.id] }
        if (win != null && pkg == null) learnWindows()
        return apps.byPkg(if (pkg == null || pkg == HOME) front else pkg)
    }

    /** Is an app of this package in front? */
    fun shows(pkg: String) = topApp()?.let { pkgOf[it.id] ?: front } == pkg

    /** The package of a window has to be asked from the app itself, which can take its time. */
    private fun learnWindows() {
        val all = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.id !in pkgOf }
        if (all.isNotEmpty()) work.post {
            for (q in all) {
                val p = try { q.root?.packageName?.toString() } catch (e: Exception) { null } ?: continue
                main.post {
                    if (q.id !in pkgOf) pkgOf[q.id] = p
                    if (front == "" && p != packageName) front = p
                    ownPage()
                }
            }
        }
    }

    /** The launcher has said that the home screen is not in front. */
    private var away = false

    /** The service was switched on from dLauncher's own settings: that page is in front, although no window has come. */
    private fun ownPage() {
        if (front != "" || !away || homeFront || topApp()?.let { pkgOf[it.id] } != packageName) return
        front = packageName
        dye()
        readSoon(120, 1200)
    }

    // ---- pictures ------------------------------------------------------------------------------------------------

    /** The whole screen without the island; for a [page] of the top bar also without the signs that it brings along. */
    fun shootDisplay(page: Curtain.Page = Curtain.Page.NONE, done: (Pic?) -> Unit) {
        val t = SystemClock.uptimeMillis()
        val over = top?.takeIf { it.seen }
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val b = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                r.hardwareBuffer.close()
                Edge.log("display picture after ${SystemClock.uptimeMillis() - t} ms")
                val fine = b?.takeIf { it.width <= it.height }
                if (fine == null || over == null) done(fine?.let { Pic(it, w, h) })
                else work.post {
                    val p = Pic(over.mend(fine, page), w, h)
                    main.post { done(p) }
                }
            }

            override fun onFailure(code: Int) {
                Edge.log("no display picture: $code")
                done(null)
            }
        })
    }

    /** What lies under our own windows: the app in front, or the home screen on its wallpaper. */
    fun shootUnder(done: (Behind?) -> Unit) {
        if (Build.VERSION.SDK_INT < 34) return shootDisplay { p -> done(p?.let { Behind(null, it) }) }
        val all = windows
        val win = topApp(all) ?: return done(null)
        val a = if (homeFront) null else frontCard(all)
        shotAt = SystemClock.uptimeMillis()
        takeScreenshotOfWindow(win.id, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val b = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                r.hardwareBuffer.close()
                if (b != null) read(b, a)
                val wall = if (b?.hasAlpha() == true) wallpaper?.let { Pic(it, w, h) } else null
                done(b?.takeIf { it.width <= it.height }?.let { Behind(wall, Pic(it, w)) })
            }

            override fun onFailure(code: Int) {
                Edge.log("no picture under the card: $code")
                done(null)
            }
        })
    }

    /** The home screen's wallpaper, once the launcher has sent it. */
    val wallpaper: Bitmap? get() = stage?.scene?.wall

    /** An app flies just now. */
    val busy get() = stage?.moving == true
    /** Nothing of the phone may be touched. */
    val shut get() = locked

    /** The app in front does not want to be seen in pictures. */
    val secret get() = !homeFront && frontCard()?.secure == true

    /**
     * The launcher has stepped aside: the screen shows the phone's wallpaper, unless a panel or a message lies over it.
     * The launcher has the focus, or it would not ask; so the app window with the focus is the launcher itself.
     */
    private fun snap() {
        val b = Rect()
        val covered = windows.any {
            it.getBoundsInScreen(b)
            val large = b.width() > w / 4 && b.height() > h / 12
            val own = it.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY || pkgOf[it.id] == HOME ||
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
            large && !own
        }
        if (covered || !homeFront || !upright || locked) {
            Edge.log("no picture of the wallpaper: covered=$covered")
            tell(Link.SNAPPED)
            return
        }
        val over = top?.takeIf { it.seen }
        if (over == null) snapNow(false) else {
            // the island is not a part of the wallpaper
            over.duck(true)
            main.postDelayed({ snapNow(true) { over.duck(false) } }, 70)
        }
    }

    private fun snapNow(marked: Boolean, done: () -> Unit = {}) {
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                done()
                tell(Link.SNAPPED, if (marked) 1 else 0, Bundle().apply { putParcelable("shot", r.hardwareBuffer) })
                r.hardwareBuffer.close()
                Edge.log("took a picture of the wallpaper")
            }

            override fun onFailure(code: Int) {
                done()
                Edge.log("no picture of the wallpaper: $code")
                tell(Link.SNAPPED)
            }
        })
    }

    /** The window of the app alone, for its card in the switcher and for the next opening. */
    private fun shootApp(a: AppCard, all: List<AccessibilityWindowInfo> = windows) {
        if (Build.VERSION.SDK_INT < 34) return
        val win = topApp(all) ?: return
        if (pkgOf[win.id] != a.pkg) return
        shotAt = SystemClock.uptimeMillis()
        takeScreenshotOfWindow(win.id, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val b = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                r.hardwareBuffer.close()
                a.secure = false
                if (b != null) read(b, a)
                if (b != null && b.width <= b.height) a.shot = Pic(b, w)
                stage?.invalidate()
            }

            override fun onFailure(code: Int) {
                Edge.log("no picture of ${a.pkg}: $code")
                if (code == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                    a.secure = true
                    a.shot = null
                }
            }
        })
    }

    /** When the picture of a status bar was last asked for, and that of an app: Android makes three a second of each window, no more. */
    private var lookedAt = 0L
    private var shotAt = 0L

    /** The phone's own status bar. It is not in the list when it is not to be seen, and not when a panel lies over it. */
    private fun barWindow(all: List<AccessibilityWindowInfo>): AccessibilityWindowInfo? {
        val b = Rect()
        return all.firstOrNull {
            it.getBoundsInScreen(b)
            it.type == AccessibilityWindowInfo.TYPE_SYSTEM && b.top == 0 && b.width() == w && b.height() < h / 8
        }
    }

    private fun panels(all: List<AccessibilityWindowInfo>): Int {
        val b = Rect()
        return all.count {
            it.getBoundsInScreen(b)
            it.type == AccessibilityWindowInfo.TYPE_SYSTEM && b.height() > h / 2
        }
    }

    /** Where the phone shows no status bar ours is not to be seen either. */
    private val looker = Runnable {
        val all = windows
        if (all.isEmpty()) return@Runnable
        // on the lock screen it is in no list; a panel that is pulled over it is a second window as large as the screen
        val there = barWindow(all) != null || locked && topApp(all) == null && panels(all) < 2
        val a = if (there || !shade(all)) frontCard(all) else null
        main.post {
            top?.crown?.full = !there
            if (!homeFront && stage?.moving != true && a != null && a.pkg == front) a.whole = !there
        }
    }

    private fun lookForBar(ms: Long) {
        if (top == null) return
        system.removeCallbacks(looker)
        system.postDelayed(looker, ms)
    }

    /**
     * The phone's own status bar as a picture: it stays while home screen and apps move under it. If there is nothing in it
     * ours takes its place.
     */
    private fun shootBar(a: AppCard? = null, all: List<AccessibilityWindowInfo> = windows) {
        if (Build.VERSION.SDK_INT < 34) return
        val s = stage ?: return
        val win = barWindow(all) ?: return
        lookedAt = SystemClock.uptimeMillis()
        // on the lock screen it shows other things
        val plain = !locked
        takeScreenshotOfWindow(win.id, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val now = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                r.hardwareBuffer.close()
                if (now != null) work.post {
                    val signs = signs(now)
                    if (plain && signs[0] == signs[1]) main.post { bare(!signs[0]) }
                    val white = if (signs[0] && signs[1]) isWhite(now) else null
                    if (white != null) {
                        val other = turned(now, if (white) inks.second / inks.first else inks.first / inks.second)
                        main.post {
                            s.whiteBar = Pic(if (white) now else other, w)
                            s.blackBar = Pic(if (white) other else now, w)
                            s.leftWhite = null
                            s.rightWhite = null
                            a?.whiteBar = white
                            a?.whiteEnd = white
                        }
                    }
                }
            }

            override fun onFailure(code: Int) {
                Edge.log("no status bar: $code")
                // it was asked for too soon after the last time
                if (code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) lookSoon(400)
            }
        })
    }

    private val looks: Runnable = Runnable {
        if (connected && upright && !locked) shootBar()
        // while a computer is connected its command can come at any time, and nothing tells about it
        if (top?.on == true && top?.signals?.now?.plugged == true && Access.debugging(this)) lookSoon(3000)
    }

    /** Has a command from the computer taken the phone's own signs away, or given them back? */
    fun lookSoon(ms: Long) {
        main.removeCallbacks(looks)
        main.postDelayed(looks, ms)
    }

    /** What the last look has found, when it was something else than what is known. */
    private var maybe: Boolean? = null

    private fun bare(now: Boolean) {
        if (bare == now) {
            maybe = null
            return
        }
        // the phone's signs also go for a moment by themselves: only what is seen twice counts
        if (maybe != now) {
            maybe = now
            lookSoon(400)
            return
        }
        maybe = null
        bare = now
        Edge.log("the phone's own signs are ${if (now) "gone" else "there"}")
        tellBare()
        top?.bare()
        dye()
        lookForBar(0)
        if (now) readSoon(50) else lookSoon(400)
    }

    /** dLauncher has got its permissions a moment ago. */
    fun given() = keeper.apply()

    fun tellBar() { signs?.let { tell(Link.BAR, it.state) } }

    private fun tellBare() = bare?.let { tell(Link.BARE, if (it) 1 else 0) }

    /** Our own bar as pictures: all white, white on the right only, white on the left only, all black. */
    fun bars(p: List<Pic>) {
        val s = stage ?: return
        s.whiteBar = p[0]
        s.rightWhite = p[1]
        s.leftWhite = p[2]
        s.blackBar = p[3]
        s.invalidate()
    }

    /** Are there any signs on the left and on the right in the picture of a status bar? A shade over all of it is none. */
    private fun signs(b: Bitmap): BooleanArray {
        val s = redraw(b, b.width / 4, maxOf(1, b.height / 4), Bitmap.Config.ARGB_8888, null)
        val px = IntArray(s.width * s.height)
        s.getPixels(px, 0, s.width, 0, 0, s.width, s.height)
        val ww = s.width
        s.recycle()
        return BooleanArray(2) { side ->
            val from = if (side == 0) 0 else ww * 65 / 100
            val until = if (side == 0) ww * 35 / 100 else ww
            var low = 255
            for (i in px.indices) if (i % ww in from until until) low = minOf(low, Color.alpha(px[i]))
            var n = 0
            for (i in px.indices) if (i % ww in from until until && Color.alpha(px[i]) > low + 60) n++
            n > 8
        }
    }

    // ---- black signs or white ones -----------------------------------------------------------------------------------

    /** The colour of our signs for what is in front: as it was found the last time. */
    private fun dye(now: Boolean = false) {
        val t = top ?: return
        val a = if (homeFront) null else apps.byPkg(front)
        if (t.guard && !shown()) t.crown.tone(!lockWhite, !lockEnd, now)
        else if (homeFront) (stage?.homeWhite != false).let { t.crown.tone(!it, !it, now) }
        else if (a != null) t.crown.tone(!a.whiteBar, !a.whiteEnd, now)
    }

    /** The stage draws the bar in its own pictures now; when it is about to go [a] will be in front, or the home screen. */
    fun covers(on: Boolean, a: AppCard?) {
        val t = top ?: return
        t.crown.covered = on
        if (on) return
        if (a == null) (stage?.homeWhite != false).let { t.crown.tone(!it, !it, true) }
        else t.crown.tone(!a.whiteBar, !a.whiteEnd, true)
        // as it was the last time, until the windows have been looked at
        t.crown.full = a?.whole == true
        lookForBar(500)
        readSoon(150, 700)
    }

    /** When the app in front is to be looked at. */
    private val due = ArrayList<Long>()
    private val reader = Runnable { read() }

    private fun readSoon(vararg ms: Long) {
        if (top?.ours != true) return
        val now = SystemClock.uptimeMillis()
        for (t in ms) due.add(now + t)
        plan()
    }

    private fun plan() {
        main.removeCallbacks(reader)
        due.minOrNull()?.let { main.postAtTime(reader, it) }
    }

    /** What lies behind our signs decides about their colour, as on the iPhone. So the app is looked at when it may have changed. */
    private fun read() {
        val t = top
        val now = SystemClock.uptimeMillis()
        // several at about the same time are one
        due.removeAll { it <= now + 100 }
        if (Build.VERSION.SDK_INT < 34 || t == null || !t.on || !t.ours || homeFront || t.crown.full) {
            due.clear()
            return
        }
        val wait = if (stage?.moving == true) 250 else 345 - (now - shotAt)
        if (wait > 0) due.add(now + wait) else {
            val all = windows
            frontCard(all)?.let { shootApp(it, all) }
        }
        plan()
    }

    private fun read(b: Bitmap, a: AppCard?) {
        val t = top
        if (a == null || t == null || !t.ours) return
        work.post {
            val light = t.light(b)
            main.post {
                // between the two nothing changes
                a.whiteBar = if (light[0] < 0.4f) true else if (light[0] > 0.7f) false else a.whiteBar
                a.whiteEnd = if (light[1] < 0.4f) true else if (light[1] > 0.7f) false else a.whiteEnd
                if (!homeFront && a.pkg == front) dye()
            }
        }
    }

    private var lockWhite = true
    private var lockEnd = true

    /** Is there an app over the lock screen? */
    private fun shown() = topApp() != null

    /** What lies behind our signs on the lock screen. They are in this picture themselves, which is far from enough to turn them round. */
    private fun readLock() {
        val t = top ?: return
        if (!t.guard || shown()) return
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(r: ScreenshotResult) {
                val now = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                r.hardwareBuffer.close()
                if (now != null) work.post {
                    val light = t.light(now)
                    main.post {
                        lockWhite = if (light[0] < 0.4f) true else if (light[0] > 0.7f) false else lockWhite
                        lockEnd = if (light[1] < 0.4f) true else if (light[1] > 0.7f) false else lockEnd
                        if (t.guard) dye()
                    }
                }
            }

            override fun onFailure(code: Int) = Edge.log("no picture of the lock screen: $code")
        })
    }

    /** A finger was somewhere in the app: it may scroll, or show another page. While it comes again and again, now and then is enough. */
    private fun touched() {
        if (top?.ours != true || homeFront) return
        val now = SystemClock.uptimeMillis()
        val first = maxOf(now + 400, shotAt + 1500)
        due.removeAll { it > first + 50 }
        if (due.isEmpty()) due.add(first)
        due.add(now + 1400)
        plan()
    }

    private fun redraw(b: Bitmap, ww: Int, hh: Int, c: Bitmap.Config, f: ColorMatrixColorFilter?): Bitmap {
        val p = Picture()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = f }
        val cv: Canvas = p.beginRecording(ww, hh)
        cv.drawBitmap(b, null, Rect(0, 0, ww, hh), paint)
        p.endRecording()
        return Bitmap.createBitmap(p, ww, hh, c)
    }

    /** Are the signs of this status bar white? Null when there are none. */
    private fun isWhite(b: Bitmap): Boolean? {
        val s = redraw(b, b.width / 4, maxOf(1, b.height / 4), Bitmap.Config.ARGB_8888, null)
        val px = IntArray(s.width * s.height)
        s.getPixels(px, 0, s.width, 0, 0, s.width, s.height)
        s.recycle()
        var n = 0
        var sum = 0f
        for (q in px) if (Color.alpha(q) > 90) {
            n++
            sum += Color.luminance(q)
        }
        return if (n < 12) null else sum / n > 0.35f
    }

    /** How strong this phone draws the white and the black signs of its status bar: Android's black ones let 40 % through. */
    private val inks by lazy { strength("light_mode_icon_color_single_tone", 1f) to strength("dark_mode_icon_color_single_tone", 0.6f) }

    private fun strength(color: String, usual: Float) = try {
        val r = packageManager.getResourcesForApplication(SYSTEM_UI)
        (Color.alpha(r.getColor(r.getIdentifier(color, "color", SYSTEM_UI), null)) / 255f).coerceAtLeast(0.2f)
    } catch (e: Exception) {
        usual
    }

    /** The same signs with light and dark exchanged, [strong] times as strong; colours keep their hue. */
    private fun turned(b: Bitmap, strong: Float): Bitmap {
        val r = -0.4252f
        val g = -1.4304f
        val q = -0.1444f
        val m = ColorMatrix(floatArrayOf(
            1 + r, g, q, 0f, 255f,
            r, 1 + g, q, 0f, 255f,
            r, g, 1 + q, 0f, 255f,
            0f, 0f, 0f, strong, 0f,
        ))
        return redraw(b, b.width, b.height, Bitmap.Config.HARDWARE, ColorMatrixColorFilter(m))
    }

    // ---- what the stage asks for ------------------------------------------------------------------------------------

    fun show(on: Boolean) {
        if (on) hurry()
        stage?.visibility = if (on) View.VISIBLE else View.GONE
    }

    /** The thread that hands the drawing to the graphics chip; Android makes one for each process. */
    private var painter = 0

    /**
     * The app in front gets more of the processor than a service does, and the cards have to fly just while that
     * app starts with all it has. The two threads that draw them need little, but they need it in time.
     */
    private fun hurry() {
        try {
            if (painter == 0) painter = File("/proc/self/task").listFiles().orEmpty()
                .firstOrNull { File(it, "comm").readText().trim() == "RenderThread" }?.name?.toInt() ?: 0
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            if (painter != 0) Process.setThreadPriority(painter, Process.THREAD_PRIORITY_AUDIO)
        } catch (e: Exception) {
            Edge.log("the usual speed: $e")
        }
    }

    /** While the stage rehearses, its window is there but not to be seen. */
    fun unseen(on: Boolean) {
        val p = stageParams ?: return
        val a = if (on) 0f else 1f
        if (p.alpha == a) return
        p.alpha = a
        stage?.let { wm.updateViewLayout(it, p) }
    }

    fun touchable(on: Boolean) {
        val p = stageParams ?: return
        val n = if (on) p.flags and LayoutParams.FLAG_NOT_TOUCHABLE.inv() else p.flags or LayoutParams.FLAG_NOT_TOUCHABLE
        if (n == p.flags) return
        p.flags = n
        stage?.let { wm.updateViewLayout(it, p) }
    }

    fun gap(a: AppCard): RectF? = spots[a.key]

    fun place(a: AppCard): IconBox? {
        val r = spots[a.key] ?: return null
        val pt = w / Ios.W
        return IconBox(r.left / pt, r.centerY() / pt, r.width() / pt)
    }

    /** The launcher comes to the front under the stage, without an animation of its own. */
    fun toHome(a: AppCard? = null) {
        if (a != null) front = a.pkg
        left = front
        if (homeFront) return
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(Link.SWIPE, true)
        begin(i)
    }

    private fun still() = stage?.let { Edge.still(it).toBundle() }

    private fun begin(i: Intent) {
        val o = still()
        work.post {
            try {
                startActivity(i, o)
            } catch (e: Exception) {
                Edge.log("cannot start: $e")
                main.post { stage?.finish("cannot start") }
            }
        }
    }

    fun launch(a: AppCard, sideways: Boolean) {
        // until it has arrived, see stageDone
        if (sideways) keep(8000) else kept = false
        if (!homeFront && left == null && asked == null && a.pkg == front) {
            stage?.appeared(false)
            return
        }
        ask(a.pkg)
        when {
            a.user != Process.myUserHandle() -> try {
                getSystemService(LauncherApps::class.java).startMainActivity(a.component, a.user, null, still())
            } catch (e: Exception) {
                stage?.finish("cannot start")
            }
            a.closed -> begin(Intent.makeRestartActivityTask(a.component))
            else -> begin(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(a.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_TASK_ON_HOME or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        }
    }

    fun landed() {
        tell(Link.LANDED)
        if (out == null) main.postDelayed({ stage?.launcherDrawn() }, 100)
    }

    fun peel() = tell(Link.PEEL)

    private var given = 0
    private fun ms(time: Double) = ((time * 1000).roundToLong() and 0x7fffffff).toInt()

    /** The finger had pulled the home screen down to [size] at [time]. */
    fun give(size: Double, time: Double) {
        val n = (size * 100000).roundToInt()
        if (n != given) tell(Link.PULLED, n, more = ms(time))
        given = n
    }

    /** The finger left at [time]. The home screen returns to its full size, [from] a size that the stage shows or, if that is 0, from where it is. */
    fun letGo(from: Double, time: Double = 0.0) {
        if (given == 0) return
        given = 0
        tell(Link.LET_GO, (from * 100000).roundToInt(), more = ms(time))
    }

    fun stageDone() {
        if (homeFront) putRight() else if (kept) keep(5000)
        hang()
        update()
    }

    /** A card is on its way out of the switcher. */
    fun closing(a: AppCard) {
        if (!homeFront && a.pkg == front) toHome()
    }

    fun close(a: AppCard) {
        apps.remove(a)
        // a copy of the app for another user ends with it, so that one has to be thrown away too
        if (apps.order.any { it.pkg == a.pkg }) return
        // after the home screen was asked for, see closing; opened again in the meantime it stays
        work.postDelayed({ if (a.closed) Closer.close(this, a.pkg) }, Closer.delay(this))
    }

    // ---- windows ------------------------------------------------------------------------------------------------------

    fun params(ww: Int, hh: Int, g: Int, touch: Boolean, name: String) = LayoutParams(
        ww, hh, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_LAYOUT_IN_SCREEN or LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            LayoutParams.FLAG_HARDWARE_ACCELERATED or LayoutParams.FLAG_NOT_TOUCH_MODAL or
            (if (touch) 0 else LayoutParams.FLAG_NOT_TOUCHABLE),
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = g
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        fitInsetsTypes = 0
        windowAnimations = 0
        title = "dLauncher $name"
    }

    private fun dropWindows() {
        system.post {
            for (v in sides) try { wm.removeViewImmediate(v) } catch (e: Exception) { }
            sides.clear()
            hint?.let { try { wm.removeViewImmediate(it) } catch (e: Exception) { } }
            hint = null
        }
        dropTop()
        for (v in listOfNotNull(bottom, stage)) try { wm.removeViewImmediate(v) } catch (e: Exception) { }
        bottom = null
        stage = null
    }

    /** The windows belong to one line to the system: a new line needs new ones, and the stage its pictures again. */
    private fun hangWindows() {
        val again = bottom != null
        stage?.finish("new windows")
        dropWindows()
        if (Build.VERSION.SDK_INT >= 33) addStage()
        addStrips()
        if (topWanted || isle) addTop()
        if (again) {
            tell(Link.HELLO)
            update()
        }
    }

    private val screenItself get() = getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)

    /** How many pictures a second the screen can show. */
    fun fastest() = screenItself.supportedModes.maxOf { it.refreshRate }

    /** For the windows in which something moves; 0 leaves it to the phone. */
    fun wantedRate() = if (Saver.capped) 0f else fastest()

    /** Over the stage and the strips: added after them. */
    private fun addTop() {
        if (Build.VERSION.SDK_INT < 33 || top != null) return
        top = TopBar(this, wm, w, h).also {
            it.slow = stage?.slow ?: 1.0
            it.signals.number = number
            it.wear(isle, topWanted, shape)
            it.start()
            it.bare()
        }
        dye(true)
        lookSoon(400)
    }

    private fun dropTop() {
        if (Build.VERSION.SDK_INT >= 33) top?.stop()
        top = null
    }

    /** For what the user starts with a finger on one of our windows. */
    fun mayStart(): Bundle = ActivityOptions.makeBasic().also {
        if (Build.VERSION.SDK_INT >= 34) it.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
    }.toBundle()

    private fun addStage() {
        val d = screenItself
        val mm = resources.displayMetrics.xdpi / 25.4 / (w / Ios.W)
        val s = Stage(this, w, h, mm)
        s.glass = d.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
        s.visibility = View.GONE
        val p = params(w, h, Gravity.TOP or Gravity.LEFT, false, "stage")
        p.preferredRefreshRate = wantedRate()
        stageParams = p
        stage = s
        wm.addView(s, p)
    }

    private fun addStrips() {
        bottom = Strip().also {
            val p = params(1, 1, Gravity.BOTTOM or Gravity.LEFT, true, "bottom")
            p.flags = p.flags or LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
            wm.addView(it, p)
        }
        system.post {
            for (left in listOf(true, false)) try {
                val v = Side(left)
                wm.addView(v, params(1, 1, Gravity.CENTER_VERTICAL or (if (left) Gravity.LEFT else Gravity.RIGHT), true, "side"))
                sides.add(v)
            } catch (e: Exception) {
                Edge.log("no strip at the side: $e")
            }
            try {
                val v = BackHint(this) { stage?.slow ?: 1.0 }
                val p = params(Ui.pt(BackHint.WIDE).toInt(), LayoutParams.MATCH_PARENT, Gravity.TOP or Gravity.LEFT, false, "back")
                p.preferredRefreshRate = wantedRate()
                wm.addView(v, p)
                hint = v
            } catch (e: Exception) {
                Edge.log("no arrow for the way back: $e")
            }
        }
        placeStrips()
    }

    private fun placeStrips() {
        val b = wm.maximumWindowMetrics.bounds
        fun size(v: View, ww: Int, hh: Int) {
            val p = v.layoutParams as LayoutParams
            p.width = ww
            p.height = hh
            wm.updateViewLayout(v, p)
        }
        bottom?.let { size(it, b.width(), Ui.pt(BOTTOM).toInt()) }
        system.post { for (v in sides) size(v, Ui.pt(SIDE).toInt(), (b.height() * 0.6f).toInt()) }
    }

    private val locked get() = keyguard.isKeyguardLocked

    private val again = Runnable { update() }

    /**
     * Strips are there while this app is home; not on the lock screen, but over an app that covers it.
     * A window that comes or goes keeps this thread waiting for the system, longest while an app is
     * starting: that would cost a flying card several frames, so it waits for the card.
     */
    private fun update() {
        if (!connected) return
        main.removeCallbacks(again)
        if (stage?.moving == true) {
            main.postDelayed(again, 250)
            return
        }
        val lock = locked
        val over = lock && topApp() != null
        val on = keeper.isHome() && (!lock || over)
        bottom?.visibility = if (on) View.VISIBLE else View.GONE
        val beside = if (on && !homeFront) View.VISIBLE else View.GONE
        system.post {
            for (v in sides) v.visibility = beside
            if (beside != View.VISIBLE) hint?.drop(false)
        }
        val t = top ?: return
        val was = t.guard
        t.update(on && upright && !lock, topWanted && bare == true && lock && upright && keeper.isHome() && power.isInteractive, !over)
        if (t.guard) {
            dye(!was)
            if (!was) for (ms in longArrayOf(400, 1500)) main.postDelayed({ readLock() }, ms)
        }
        if (t.guard || was) lookForBar(0)
        if (was && !t.guard) dye()
    }

    private val power by lazy { getSystemService(PowerManager::class.java) }

    /**
     * A tap on a strip belongs to the app under it. It is repeated just beside the strip: whatever
     * reaches to the edge of the screen is there too, and the strip does not hear it again.
     */
    private fun passOn(x: Float, y: Float, ms: Long) {
        val b = wm.maximumWindowMetrics.bounds
        val side = Ui.pt(SIDE) + 2f
        tap(x.coerceIn(side, b.width() - side), y.coerceAtMost(b.height() - Ui.pt(BOTTOM) - 2f), ms)
    }

    fun tap(px: Float, py: Float, ms: Long) {
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(px, py) }, 0, ms.coerceIn(30, 900))).build()
        Edge.log("tap handed on: ${dispatchGesture(g, null, null)}")
    }

    // ---- fingers ----------------------------------------------------------------------------------------------------------

    private fun time(e: MotionEvent) = if (Build.VERSION.SDK_INT >= 34) e.eventTimeNanos / 1e9 else e.eventTime / 1e3
    private fun time(e: MotionEvent, i: Int) = if (Build.VERSION.SDK_INT >= 34) e.getHistoricalEventTimeNanos(i) / 1e9 else e.getHistoricalEventTime(i) / 1e3

    /** Is the notification shade or another panel of the system over everything? */
    private fun shade(all: List<AccessibilityWindowInfo>): Boolean {
        val b = Rect()
        val q = all.firstOrNull { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY && it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD } ?: return false
        q.getBoundsInScreen(b)
        return q.type == AccessibilityWindowInfo.TYPE_SYSTEM && q.isFocused && b.height() > wm.maximumWindowMetrics.bounds.height() / 2
    }

    @SuppressLint("ClickableViewAccessibility")
    private inner class Strip : View(this@EdgeService) {
        /** Without the stage a swipe up simply does its work: on its side, over the lock screen, over the shade. */
        private var plain = false
        private var panel = false
        private var down = 0f
        private var side = 0f

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val s = stage
            when (e.actionMasked) {
                // somewhere else, Android does not say where
                MotionEvent.ACTION_OUTSIDE -> {
                    touched()
                    if (kept && !homeFront && (s == null || s.mode == Stage.Mode.IDLE || s.mode == Stage.Mode.FADE)) putRight()
                }
                MotionEvent.ACTION_DOWN -> {
                    requestUnbufferedDispatch(e)
                    down = e.rawY
                    side = e.rawX
                    if (s != null && s.flying && !locked && usable) {
                        // an app is starting right now, and every question to the system would have to wait for it
                        plain = false
                        Edge.log("finger on the edge, caught in flight ${s.mode}")
                        s.grab(time(e), e.rawX, e.rawY, null, homeFront)
                        return true
                    }
                    val all = windows
                    panel = shade(all)
                    plain = s == null || panel || locked || !usable
                    if (!plain && s != null) {
                        // on its way home the launcher is in front before the card has landed
                        val a = if (homeFront) null else frontCard(all)
                        if (a != null && !kept) apps.front(a)
                        Edge.log("finger on the edge, home=$homeFront app=${a?.pkg} ${s.mode}")
                        if (s.grab(time(e), e.rawX, e.rawY, a, homeFront)) {
                            if (a?.secure == true) s.picture(null, time(e)) else shootDisplay { s.picture(it, SystemClock.uptimeMillis() / 1e3) }
                            if (a != null) shootApp(a, all)
                        }
                        shootBar(a, all)
                    }
                }
                MotionEvent.ACTION_MOVE -> if (!plain && s != null) {
                    val dx = e.rawX - e.x
                    val dy = e.rawY - e.y
                    for (i in 0 until e.historySize) s.move(time(e, i), e.getHistoricalX(0, i) + dx, e.getHistoricalY(0, i) + dy)
                    s.move(time(e), e.rawX, e.rawY)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val cancelled = e.actionMasked == MotionEvent.ACTION_CANCEL
                    val up = down - e.rawY
                    val tap = if (plain || s == null) !cancelled && abs(up) < Ui.pt(8f) && abs(e.rawX - side) < Ui.pt(8f)
                    else s.lift(time(e), e.rawX, e.rawY, cancelled)
                    if (tap) passOn(e.rawX, e.rawY, e.eventTime - e.downTime)
                    else if (plain && !cancelled && up > Ui.pt(36f)) {
                        if (panel) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                        else if (homeFront) peel()
                        else performGlobalAction(GLOBAL_ACTION_HOME)
                    }
                }
            }
            return true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private inner class Side(private val left: Boolean) : View(this@EdgeService) {
        private var x0 = 0f
        private var y0 = 0f
        private var armed = false
        private var shows = false
        /** It has been further away than a finger that taps, even if it has come back. */
        private var went = false

        /** The arrow comes with the finger, but not for a tap and not for one that goes up or down. */
        private fun hint(d: Float, y: Float, along: Boolean) {
            val v = hint ?: return
            if (!shows) {
                if (!hints || !along || d < Ui.pt(5f)) return
                shows = true
                val g = Gravity.TOP or if (left) Gravity.LEFT else Gravity.RIGHT
                if ((v.layoutParams as LayoutParams).gravity != g) onHint(v) { it.gravity = g }
            }
            v.pull(left, maxOf(0f, d) / Ui.pt(1f), y / Ui.pt(1f), armed)
        }

        private fun away(back: Boolean) {
            if (shows) hint?.drop(back)
            shows = false
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val d = if (left) e.rawX - x0 else x0 - e.rawX
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x0 = e.rawX
                    y0 = e.rawY
                    armed = false
                    went = false
                    away(false)
                }
                MotionEvent.ACTION_MOVE -> {
                    val along = abs(e.rawY - y0) < d * 1.6f
                    val now = d > Ui.pt(BackHint.ENOUGH) && along
                    if (now && !armed) performHapticFeedback(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE)
                    armed = now
                    if (abs(d) > Ui.pt(8f) || abs(e.rawY - y0) > Ui.pt(8f)) went = true
                    hint(d, e.rawY, along)
                }
                MotionEvent.ACTION_CANCEL -> away(false)
                MotionEvent.ACTION_UP -> {
                    val back = armed
                    away(back)
                    val x = e.rawX
                    val y = e.rawY
                    val ms = e.eventTime - e.downTime
                    if (back || !went && abs(d) < Ui.pt(8f) && abs(y - y0) < Ui.pt(8f)) main.post {
                        if (!back) passOn(x, y, ms)
                        else if (stage?.onBack() != true) performGlobalAction(GLOBAL_ACTION_BACK)
                    }
                }
            }
            return true
        }
    }

    private companion object {
        const val HOME = "(home)"
        const val SYSTEM_UI = "com.android.systemui"
        /** Width of the strips that hear the swipes, in points. */
        const val BOTTOM = 22f
        const val SIDE = 14f
    }
}
