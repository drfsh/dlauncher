package com.therafsh.dlauncher

import android.app.Activity
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Bundle
import android.os.PowerManager
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import kotlin.math.max
import kotlin.math.roundToInt

/** The clock of the news about a finger starts again after so many seconds. */
private const val CLOCK = 2147483.648

class MainActivity : Activity() {
    lateinit var scene: FrameLayout
        private set
    /** Over the scene, only while that is not to be seen at all, see [WallpaperCopy]. */
    lateinit var proof: View
        private set
    /** Everything below the long-press menu, whose glass and shade are drawn into it. */
    private lateinit var world: SoftFrame
    /** Where that menu is. */
    lateinit var top: FrameLayout
        private set
    /** Both of them: everything below an alert. */
    private lateinit var below: SoftFrame
    /** Where alerts are. */
    lateinit var front: FrameLayout
        private set
    lateinit var stage: SoftFrame
        private set
    lateinit var overlay: FrameLayout
        private set
    lateinit var dragLayer: FrameLayout
        private set
    lateinit var home: Home
        private set
    lateinit var spotlight: Spotlight
        private set
    lateinit var shots: HomeShots
        private set
    lateinit var copy: WallpaperCopy
        private set
    private lateinit var wallpaperView: WallpaperView
    private lateinit var libraryBackdrop: LibraryBackdrop
    private lateinit var dim: View

    private var resumed = false
    val isFront get() = resumed
    private var appOpen = false
    private var stamp = ""

    // the home screen receding behind an opening app, and settling back when it closes
    private val homeScale = Spring(1f, IosSpec.APP_ZOOM.first, IosSpec.APP_ZOOM.second).apply {
        precision = 0.0005f
        onUpdate = { resize(it) }
    }
    private val homeAlpha = Spring(1f, IosSpec.HOME_OPACITY.first, IosSpec.HOME_OPACITY.second).apply {
        precision = 0.001f
        onUpdate = { home.alpha = it.coerceIn(0f, 1f) }
    }
    private val dimming = Spring(0f, IosSpec.HOME_OPACITY.first, IosSpec.HOME_OPACITY.second).apply {
        precision = 0.001f
        onUpdate = { dim.alpha = it.coerceIn(0f, 1f) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        Ui.init(this)
        Saver.read(this)
        Motion.slowmo = Prefs.slowmo * Saver.pace
        IconFactory.init(this)
        stamp = settingsStamp()

        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false
        if (Saver.capped) window.attributes = window.attributes.also { it.preferredRefreshRate = 60f }
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        // the phone's own wallpaper is there at once; when the copy of it is ready nobody sees the change
        if (WallpaperCopy.wanted()) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)

        val wm = windowManager.currentWindowMetrics
        val ins = bars(wm.windowInsets)
        val w = wm.bounds.width()
        val h = wm.bounds.height()
        val m = Metrics(w, h, ins.top, ins.bottom, Prefs.cols, Prefs.rows)

        scene = Scene()
        world = SoftFrame(this).apply { clipChildren = false }
        top = FrameLayout(this).apply { clipChildren = false }
        below = SoftFrame(this).apply { clipChildren = false }
        front = FrameLayout(this)
        stage = SoftFrame(this)
        wallpaperView = WallpaperView(this)
        libraryBackdrop = LibraryBackdrop()
        dim = View(this).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        overlay = FrameLayout(this).apply { clipChildren = false }
        dragLayer = object : FrameLayout(this) {
            override fun dispatchTouchEvent(ev: MotionEvent?) = false
        }.apply { clipChildren = false }
        Glass.scene = scene

        home = Home(this, m)
        home.pivotX = w / 2f
        home.pivotY = h / 2f
        spotlight = Spotlight(this)

        val mp = ViewGroup.LayoutParams.MATCH_PARENT
        stage.addView(wallpaperView, FrameLayout.LayoutParams(mp, mp))
        stage.addView(libraryBackdrop, FrameLayout.LayoutParams(mp, mp))
        stage.addView(home, FrameLayout.LayoutParams(mp, mp))
        stage.clipChildren = false
        world.addView(stage, FrameLayout.LayoutParams(mp, mp))
        world.addView(dim, FrameLayout.LayoutParams(mp, mp))
        world.addView(overlay, FrameLayout.LayoutParams(mp, mp))
        overlay.addView(spotlight, FrameLayout.LayoutParams(mp, mp))
        below.addView(world, FrameLayout.LayoutParams(mp, mp))
        below.addView(top, FrameLayout.LayoutParams(mp, mp))
        scene.addView(below, FrameLayout.LayoutParams(mp, mp))
        scene.addView(front, FrameLayout.LayoutParams(mp, mp))
        scene.addView(dragLayer, FrameLayout.LayoutParams(mp, mp))
        setContentView(scene)
        proof = Proof(this).also { it.visibility = View.GONE }
        addContentView(proof, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        scene.setOnApplyWindowInsetsListener { v, i ->
            v.removeCallbacks(refit)
            v.postDelayed(refit, 500)
            v.onApplyWindowInsets(i)
        }

        shots = HomeShots(this, w, h)
        scene.viewTreeObserver.addOnDrawListener(drawn)
        Gestures.act = this
        NavKeeper.putBack(applicationContext)
        Guard.missing(this, 10_000)
        copy = WallpaperCopy(this)
        copy.start()
        registerReceiver(power, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        updateStatusBarIcons()
        showWallpaper(null) {}
        Apps.init(this)
        Apps.addListener(home)
        Apps.reloadAll()
    }

    private val drawn = ViewTreeObserver.OnDrawListener { if (rehearsal?.busy != true) shots.changed() }

    /** The wallpaper anew; [taken] is a new picture of the phone's own. */
    fun showWallpaper(taken: Bitmap?, then: () -> Unit) {
        val b = windowManager.currentWindowMetrics.bounds
        Wallpaper.load(this, b.width(), b.height(), taken) {
            if (isDestroyed) return@load
            if (Wallpaper.system) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            else if (!copy.busy) window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            repaint()
            updateStatusBarIcons()
            shots.wall()
            then()
        }
    }

    private fun bars(i: WindowInsets) = i.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())

    private var rehearsal: Rehearsal? = null
    private val goOn = Runnable { if (resumed && quiet) rehearsal?.busy = true }

    private fun restRehearsal(goOnIn: Long) {
        val r = rehearsal ?: return
        r.busy = false
        scene.removeCallbacks(goOn)
        if (goOnIn > 0) scene.postDelayed(goOn, goOnIn)
    }

    private val prepare = Runnable { if (resumed && quiet) spotlight.prepare() }

    /** A finger is down, or the last one is up. */
    private fun touched(down: Boolean) {
        restRehearsal(if (down) 0 else 1500)
        scene.removeCallbacks(prepare)
        if (!down) scene.postDelayed(prepare, 1200)
    }

    private var patience = 0

    /** The first folder, search and menu shall be as smooth as the next ones. */
    private val rehearse: Runnable = object : Runnable {
        override fun run() {
            if (isDestroyed || Rehearsal.over || !Saver.deepGlass || rehearsal != null || !resumed) return
            // it must be covered by our own wallpaper, and in nobody's way
            if (Wallpaper.system || patience-- <= 0) return
            if (!quiet || shots.pulled || Wallpaper.sharp == null || scene.alpha < 1f) {
                scene.postDelayed(this, 1000)
                return
            }
            val v = Rehearsal(this@MainActivity) {
                Rehearsal.over = true
                rehearsal?.let { scene.removeView(it) }
                rehearsal = null
                shots.changed()
                Edge.log("the launcher has rehearsed")
            }
            rehearsal = v
            scene.addView(v, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    /** The phone's buttons came or went, or the screen has another size: the page is built anew when nothing is open on it. */
    private val refit: Runnable = object : Runnable {
        override fun run() {
            if (isDestroyed || isFinishing) return
            val b = windowManager.currentWindowMetrics.bounds
            val i = bars(scene.rootWindowInsets ?: return)
            // on the way out of an app that lies on its side
            if (b.width() > b.height()) return
            if (home.m.fits(b.width(), b.height(), i.top, i.bottom)) home.library.barsMoved()
            else if (quiet && !copy.busy) {
                Edge.log("built anew for ${b.width()}x${b.height()} with bars ${i.top} and ${i.bottom}")
                recreate()
            } else scene.postDelayed(this, 1000)
        }
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        scene.removeCallbacks(refit)
        scene.postDelayed(refit, 500)
    }

    /** Nothing is open, and no finger is moving anything. */
    val quiet get() = spotlight.visibility != View.VISIBLE && !home.folderView.isOpen && !home.editing && !home.dnd.active && !libraryShown &&
        !ContextMenu.showing && !Alert.showing

    val navigationHeight get() = scene.rootWindowInsets?.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())?.bottom ?: 0

    /** Out of the way of the phone's wallpaper, or back. */
    fun stepAside(away: Boolean, done: () -> Unit = {}) {
        // hiding the thin line of gesture navigation would bring up Android's "Viewing full screen"; it is wiped out of the picture
        val bars = if (navigationHeight > Ui.px(36f)) WindowInsets.Type.systemBars() else WindowInsets.Type.statusBars()
        window.insetsController?.let {
            // this behaviour moves the bars out in a third of a second; the other one fades them for a second and a half
            it.systemBarsBehavior = if (away) WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE else WindowInsetsController.BEHAVIOR_DEFAULT
            if (away) it.hide(bars) else it.show(WindowInsets.Type.systemBars())
        }
        scene.animate().alpha(if (away) 0f else 1f).setDuration(if (away) 120L else 250L).withEndAction(done).start()
    }

    override fun onDestroy() {
        scene.removeCallbacks(refit)
        // a new one of us gets the same window, and with it these listeners: this one would go on making its pictures
        scene.viewTreeObserver.removeOnDrawListener(drawn)
        if (Glass.scene === scene) Glass.scene = null
        shots.stop()
        copy.stop()
        unregisterReceiver(power)
        if (Gestures.act === this) Gestures.act = null
        Apps.removeListener(home)
        super.onDestroy()
    }

    private fun settingsStamp() =
        "${Prefs.cols}/${Prefs.rows}/${Prefs.labels}/${Prefs.wallpaperMode}/${Prefs.wallpaperVersion}/${Saver.stamp}/${Prefs.sp.getLong("reset", 0)}"

    override fun onResume() {
        super.onResume()
        Saver.read(this)
        Motion.slowmo = Prefs.slowmo * Saver.pace
        if (settingsStamp() != stamp) {
            if (Prefs.sp.getLong("reset", 0) != Prefs.sp.getLong("resetDone", 0)) {
                Prefs.sp.edit().putLong("resetDone", Prefs.sp.getLong("reset", 0)).apply()
                Prefs.layoutJson = null
            }
            recreate()
            return
        }
        resumed = true
        touched(false)
        if (!Rehearsal.over && rehearsal == null) {
            patience = 30
            scene.removeCallbacks(rehearse)
            scene.postDelayed(rehearse, 1200)
        }
        Gestures.act = this
        Gestures.config()
        Gestures.front(true)
        settleHome()
        // without the gesture service the phone needs its buttons
        if (!NavKeeper.serviceOn(this) && NavKeeper.isHome(this)) NavKeeper.buttons(this)
        copy.soon()
    }

    /** The phone's Battery Saver has come or gone. */
    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            Saver.look(this@MainActivity)
            Motion.slowmo = Prefs.slowmo * Saver.pace
            if (resumed && settingsStamp() != stamp) recreate()
        }
    }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        // the notification shade or a dialog is gone
        if (has && resumed) copy.soon()
    }

    /** The home screen and what is open on it are [size] times as large as the screen; the wallpaper stays. */
    private fun resize(size: Float) {
        for (v in arrayOf(home, overlay)) {
            v.scaleX = size
            v.scaleY = size
        }
        for (p in panes) p.zoom(size, scene.width / 2f, scene.height / 2f)
        if (pane != null) applyBlur()
    }

    private val give = Give()
    private var giving = false
    private var given = 0L
    private val giver = Choreographer.FrameCallback { now ->
        giving = false
        if (Saver.early(now, given)) return@FrameCallback giveOn()
        given = now
        val size = give.size(now / 1e9 % CLOCK)
        resize(size?.toFloat() ?: 1f)
        if (size != null) giveOn() else given = 0
    }

    private fun giveOn() {
        if (giving) return
        giving = true
        Choreographer.getInstance().postFrameCallback(giver)
    }

    /** At [time] a finger at the bottom edge had pulled on the home screen, which gives way down to [size]. */
    fun pulled(size: Double, time: Double) {
        if (!shots.pulled) {
            shots.fresh()
            shots.pulled = true
        }
        give.pull(size, time)
        giveOn()
    }

    /** The finger is gone since [time]; [from] is the size to come back from, 0 for the one it has. */
    fun letGo(from: Double, time: Double) {
        if (!shots.pulled) return
        shots.pulled = false
        if (from > 0) give.set(from, System.nanoTime() / 1e9 % CLOCK) else give.letGo(time)
        giveOn()
        // behind the cards of the switcher there is no hurry
        if (from == 1.0) shots.changed(900)
    }

    /** The app is closing: the home screen settles back from 0.88 / 0.95 with its own springs. */
    private fun settleHome() {
        if (!appOpen) return
        appOpen = false
        homeScale.set(IosSpec.HOME_SCALE.first, IosSpec.HOME_SCALE.second).animateTo(1f)
        homeAlpha.set(IosSpec.HOME_OPACITY.first, IosSpec.HOME_OPACITY.second).animateTo(1f)
        dimming.animateTo(0f)
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        touched(true)
        shots.away()
        copy.end()
        Gestures.front(false)
    }

    override fun onStop() {
        super.onStop()
        Gestures.covered()
        home.library.covered()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(Link.SWIPE)) {
            // the gesture process shows the way home; the launcher is already there
            appOpen = false
            homeScale.snapTo(1f)
            homeAlpha.snapTo(1f)
            dimming.snapTo(0f)
            return
        }
        Gestures.send(Link.KEY)
        // the home button while already home peels off one layer (or goes back to page one).
        // The system pauses us before delivering the intent, so window focus is the test (as in Launcher3).
        val alreadyHome = hasWindowFocus() && (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0
        if (alreadyHome) home.closeOne()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != Spotlight.VOICE || result != RESULT_OK) return
        data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { spotlight.heard(it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        home.closeOne()
    }

    /** An app is opening from an icon: the home screen recedes like SpringBoard's. */
    fun onAppLaunched() {
        if (Gestures.on) return
        appOpen = true
        homeScale.set(IosSpec.APP_ZOOM.first, IosSpec.APP_ZOOM.second).animateTo(IosSpec.HOME_SCALE_IN_APP)
        homeAlpha.set(IosSpec.APP_ZOOM.first, IosSpec.APP_ZOOM.second).animateTo(IosSpec.HOME_OPACITY_IN_APP)
        dimming.animateTo(IosSpec.HOME_DIM_IN_APP)
        // if nothing opened after all, come back
        scene.postDelayed({
            if (appOpen && resumed && hasWindowFocus()) settleHome()
        }, Motion.ms(1500))
    }

    fun setStatusBarVisible(visible: Boolean) {
        val c = window.insetsController ?: return
        if (visible) c.show(WindowInsets.Type.statusBars())
        else {
            c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsets.Type.statusBars())
        }
    }

    private fun updateStatusBarIcons() {
        val darkText = if (Wallpaper.system) {
            val colors = try {
                WallpaperManager.getInstance(this).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            } catch (e: Exception) { null }
            colors != null && (colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT) != 0
        } else !Wallpaper.darkTop
        window.insetsController?.setSystemBarsAppearance(
            if (darkText) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
        )
    }

    // ---- blur behind folders and Spotlight (gaussian sigma in points), and the menu ----------------

    /** The open folder's blur or panel has changed. */
    fun folderMoved() = applyBlur()

    /** The shade and the glass of the long-press menu, drawn into the screen behind it; null: there is none. */
    fun menuMoved(p: MenuPane?) = world.cover(p?.let { it::draw })

    /** The same for an alert, behind which a menu may still be on its way out. */
    fun alertMoved(p: MenuPane?) = below.cover(p?.let { it::draw })

    /** The colours of the screen as from far away, for that glass: a tiny picture. */
    fun surroundings(): Bitmap {
        val w = 28
        val k = w / scene.width.toFloat()
        val b = Bitmap.createBitmap(w, max(1, (scene.height * k).roundToInt()), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        val r = RectF(0f, 0f, w.toFloat(), b.height.toFloat())
        val back = if (libraryShown) Wallpaper.mist else Wallpaper.thin
        if (back == null) c.drawColor(if (Ui.isDark(this)) 0xFF333333.toInt() else 0xFFAAAAAA.toInt())
        else {
            c.drawBitmap(back, null, r, p)
            if (!libraryShown && Wallpaper.shade < 1f) c.drawColor(Ui.withAlpha(Color.BLACK, 1f - Wallpaper.shade))
        }
        val s = home.spots()
        for (i in s.keys.indices) {
            p.color = Apps[s.keys[i]]?.color ?: continue
            val x = s.at[3 * i] * k
            val y = s.at[3 * i + 1] * k
            val size = s.at[3 * i + 2] * k
            c.drawRect(x, y, x + size, y + size, p)
        }
        return Wallpaper.blur(b, Ui.pt(GlassLook.FAR) * k)
    }

    /** Spotlight's backdrop, plate or field has changed. */
    fun spotlightMoved() = applyBlur()

    private fun applyBlur() {
        val sigma = Ui.pt(max(home.folderView.blur, spotlight.veil * IosSpec.SPOTLIGHT_LIGHT.blur))
        // a folder may be open under Spotlight's last frames, never the other way round
        val pane: Pane? = if (Saver.deepGlass) spotlight.pane ?: home.folderView.pane else null
        stage.cover(when {
            pane != null -> { c, s -> pane.draw(c, s, sigma) }
            sigma > 0.6f && !Saver.noBlur -> { c, s ->
                val seen = s.faint(sigma)
                if (seen < 1f) s.sharp(c)
                if (seen > 0f) s.blurred(c, seen)
            }
            else -> null
        })
    }

    fun setLibraryProgress(p: Float) {
        libraryBackdrop.alpha = p
        libraryBackdrop.visibility = if (p > 0.001f) View.VISIBLE else View.INVISIBLE
    }

    /** The App Library's list of all apps comes or goes. */
    fun setLibrarySearch(p: Float) {
        libraryBackdrop.list = p
    }

    fun openSettings(section: String?) {
        startActivity(Intent(this, SettingsActivity::class.java).putExtra("section", section))
    }

    // ---- pictures for the gesture process -----------------------------------------------------------

    val libraryShown get() = libraryBackdrop.visibility == View.VISIBLE

    /** The blur and shade over the home screen while a folder or Spotlight is open. */
    fun veil(): IosSpec.Material? = when {
        spotlight.isOpen -> if (Ui.isDark(this)) IosSpec.SPOTLIGHT_DARK else IosSpec.SPOTLIGHT_LIGHT
        home.folderView.isOpen -> IosSpec.FOLDER_BACKDROP
        else -> null
    }

    /** The shade over the home screen where there is no glass: what [Spotlight] and [FolderView] draw then. */
    fun plainShade() = if (spotlight.isOpen) Ui.withAlpha(Color.BLACK, spotlight.plainShade) else home.folderView.plainShade

    private val panes get() = listOfNotNull(spotlight.glass, home.folderView.glass)

    /** The glass that belongs to it. */
    val pane: Pane? get() = if (spotlight.isOpen) spotlight.pane else home.folderView.pane

    fun drawUnder(c: Canvas, withHome: Boolean) {
        wallpaperView.draw(c)
        if (libraryShown) {
            c.saveLayerAlpha(0f, 0f, scene.width.toFloat(), scene.height.toFloat(), (libraryBackdrop.alpha * 255).toInt())
            libraryBackdrop.draw(c)
            c.restore()
        }
        if (withHome) home.draw(c)
    }

    fun drawFront(c: Canvas) = if (veil() != null) overlay.draw(c) else home.draw(c)

    /** A stopped activity gets no layout passes; new icons still need their places. */
    fun layoutNow(w: Int, h: Int) {
        if (resumed || !scene.isLayoutRequested) return
        scene.measure(Ui.exactly(w), Ui.exactly(h))
        scene.layout(0, 0, w, h)
    }

    /** Everything on the page anew: another wallpaper, other icons. */
    fun repaint() {
        invalidateTree(scene)
        shots.changed()
    }

    private fun invalidateTree(v: View) {
        v.invalidate()
        if (v is ViewGroup) for (i in 0 until v.childCount) invalidateTree(v.getChildAt(i))
    }

    /** Root view: while an icon is being dragged it takes the whole touch stream. */
    private inner class Scene : FrameLayout(this@MainActivity) {
        init {
            clipChildren = false
            // cleared focus lands here, never on a text field
            isFocusable = true
            isFocusableInTouchMode = true
            descendantFocusability = FOCUS_BEFORE_DESCENDANTS
        }

        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (copy.busy) return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touched(true)
                    Gestures.send(Link.TOUCHED)
                    if (spotlight.isOpen || libraryShown) Gestures.press()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touched(false)
                    post { Gestures.release() }
                }
            }
            val d = home.dnd
            if (d.active) {
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> d.move(e.rawX, e.rawY)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> d.drop(e.rawX, e.rawY)
                }
                return true
            }
            return super.dispatchTouchEvent(e)
        }
    }

    /** The App Library's backdrop: the wallpaper, blurred, and blurred more and darker behind its list of all apps. */
    private inner class LibraryBackdrop : View(this@MainActivity) {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()
        /** How far the list is there. */
        var list = 0f
            set(v) {
                if (field == v) return
                field = v
                invalidate()
            }

        init {
            visibility = View.INVISIBLE
        }

        override fun onDraw(c: Canvas) {
            dst.set(0f, 0f, width.toFloat(), height.toFloat())
            val near = Wallpaper.mist
            val far = Wallpaper.deep
            if (near == null || far == null) {
                // the phone's own wallpaper lies behind the window and cannot be blurred
                c.drawColor(Ui.withAlpha(Color.BLACK, 0.25f + 0.25f * list))
                return
            }
            paint.alpha = 255
            c.drawBitmap(near, null, dst, paint)
            if (list > 0f) {
                paint.alpha = (255 * list).toInt()
                c.drawBitmap(far, null, dst, paint)
            }
        }
    }
}
