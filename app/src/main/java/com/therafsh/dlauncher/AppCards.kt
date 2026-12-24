package com.therafsh.dlauncher

import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.DisplayMetrics

/** One app as the gesture process knows it: its name, its icon and its last picture. */
class AppCard(val key: String, val component: ComponentName, val user: UserHandle, val label: String) {
    val pkg: String get() = component.packageName
    /** The masked icon, for the header of its card. */
    var icon: Bitmap? = null
    /** The full square icon that covers the card near the home screen. */
    var tall: Pic? = null
    /** The app's own window, without the status bar. Only in memory, never on disk. */
    var shot: Pic? = null
    /** Before the app has a picture: its launch colour with the icon. */
    var launch: Pic? = null
    var plain = Color.BLACK
        set(v) {
            field = v
            whiteBar = Color.luminance(v) < 0.4f
            whiteEnd = whiteBar
        }
    /** The app shows the signs of the status bar in white, and those right of the island. */
    var whiteBar = true
    var whiteEnd = true
    /** The app uses the whole screen, there is no status bar over it. */
    var whole = false
    /** The app forbids pictures of itself (FLAG_SECURE). */
    var secure = false
    /** The pictures of the app are being made. */
    var coming = false
    /** Thrown away in the switcher: it starts from its first page next time. */
    @Volatile
    var closed = false

    val pic get() = if (secure) launch else shot ?: launch
}

/** The apps in the order they were last used, newest first. The system tells no launcher this order. */
class AppCards(private val c: Context, private val w: Int, private val h: Int, private val work: Handler, private val main: Handler) {
    private val launcher = c.getSystemService(LauncherApps::class.java)
    private val users = c.getSystemService(UserManager::class.java)
    private val known = HashMap<String, AppCard>()
    private val notApps = HashSet<String>()
    private val store = c.getSharedPreferences("recents", Context.MODE_PRIVATE)
    val order = ArrayList<AppCard>()
    var onChange: () -> Unit = {}

    fun restore() {
        for (k in (store.getString("keys", "") ?: "").split('\n')) if (k.isNotEmpty()) byKey(k)?.let { if (it !in order) order.add(it) }
    }

    private fun save() = store.edit().putString("keys", order.joinToString("\n") { it.key }).apply()

    fun byKey(key: String): AppCard? {
        known[key]?.let { return painted(it) }
        val cn = ComponentName.unflattenFromString(key.substringBeforeLast('#')) ?: return null
        val user = users.getUserForSerialNumber(key.substringAfterLast('#').toLongOrNull() ?: return null) ?: return null
        val info = try { launcher.getActivityList(cn.packageName, user).firstOrNull { it.componentName == cn } } catch (e: Exception) { null } ?: return null
        return add(key, info)
    }

    /** The app of a window; null for parts of the system that have no icon. */
    fun byPkg(pkg: String): AppCard? {
        if (pkg in notApps) return null
        (order.firstOrNull { it.pkg == pkg } ?: known.values.firstOrNull { it.pkg == pkg })?.let { return painted(it) }
        val me = Process.myUserHandle()
        val info = try { launcher.getActivityList(pkg, me).firstOrNull() } catch (e: Exception) { null }
        if (info == null) {
            notApps.add(pkg)
            return null
        }
        return add(info.componentName.flattenToShortString() + "#" + users.getSerialNumberForUser(me), info)
    }

    /** An app was removed, or replaced by another version (new icon, new name). */
    fun forget(pkg: String, gone: Boolean) {
        notApps.remove(pkg)
        known.values.removeAll { it.pkg == pkg }
        if (gone) {
            if (order.removeAll { it.pkg == pkg }) save()
        } else for (i in order.indices) if (order[i].pkg == pkg) byKey(order[i].key)?.let { order[i] = it }
    }

    /** The launcher has another icon pack. */
    fun repaint() {
        for (a in known.values) if (a.coming || a.tall != null) work.post { load(a) }
    }

    private fun painted(a: AppCard): AppCard {
        if (a.tall == null && !a.coming) {
            a.coming = true
            work.post { load(a) }
        }
        return a
    }

    private var touched: AppCard? = null

    /** A finger is on this app: when it opens its pictures are there. */
    fun soon(key: String) {
        touched = byKey(key) ?: return
        tidySoon()
    }

    /** Pictures are on the screen. */
    var busy: () -> Boolean = { false }
    private var untidy = false

    /** The pictures of an app take 3 MB of graphics memory: only the apps of the switcher keep them, and the touched one. */
    private val tidy = Runnable {
        untidy = false
        if (busy()) tidySoon()
        else for (a in known.values) if (a.tall != null && a !== touched && a !in order) {
            a.tall = null
            a.launch = null
            a.shot = null
        }
    }

    private fun tidySoon() {
        if (untidy) return
        untidy = true
        main.postDelayed(tidy, 3000)
    }

    private var awaited: AppCard? = null
    private var then: (() -> Unit)? = null
    private val goOn = Runnable {
        val f = then
        forgetWait()
        f?.invoke()
    }

    /** Does [go] as soon as the pictures of [a] are there, at the latest in an eighth of a second. */
    fun whenPainted(a: AppCard, go: () -> Unit) {
        forgetWait()
        if (a.tall != null) return go()
        awaited = a
        then = go
        main.postDelayed(goOn, 125)
    }

    fun forgetWait() {
        main.removeCallbacks(goOn)
        awaited = null
        then = null
    }

    private fun add(key: String, info: LauncherActivityInfo): AppCard {
        val a = AppCard(key, info.componentName, info.user, info.label?.toString()?.trim().orEmpty())
        known[key] = a
        return painted(a)
    }

    /** The app came to the front. */
    fun front(a: AppCard) {
        a.closed = false
        if (order.firstOrNull() === a) return
        order.remove(a)
        order.add(0, a)
        while (order.size > MAX) order.removeAt(order.lastIndex).shot = null
        for (i in PICTURES until order.size) order[i].shot = null
        tidySoon()
        save()
    }

    fun remove(a: AppCard) {
        order.remove(a)
        a.shot = null
        a.closed = true
        save()
    }

    private fun load(a: AppCard) {
        try {
            val info = launcher.getActivityList(a.pkg, a.user).first { it.componentName == a.component }
            val d = info.getIcon(DisplayMetrics.DENSITY_XXXHIGH)
            val badge = a.user != Process.myUserHandle()
            val packed = IconPack.picture(c, a.component, a.label)
            val tall = hard(IconFactory.tall(packed ?: d, h / w.toFloat(), packed != null))
            val icon = IconFactory.render(c, packed ?: d, a.user, badge, packed != null)
            val color = launchColor(info)
            // Android starts the app with the app's own icon, if it shows one
            val shown = if (packed == null || Edge.startsBare) icon else IconFactory.render(c, d, a.user, badge)
            val launch = hard(launchPicture(color, shown, !Edge.startsBare))
            main.post {
                a.coming = false
                a.icon = icon
                a.tall = Pic(tall, w)
                a.plain = color
                a.launch = Pic(launch, w)
                if (awaited === a) goOn.run()
                onChange()
            }
        } catch (e: Exception) {
            Edge.log("no icon for ${a.pkg}: $e")
            main.post { a.coming = false }
        }
    }

    private fun hard(b: Bitmap): Bitmap {
        val q = b.copy(Bitmap.Config.HARDWARE, false) ?: return b
        b.recycle()
        return q
    }

    private fun launchColor(info: LauncherActivityInfo): Int {
        val plain = if (Ui.isDark(c)) Color.BLACK else Color.WHITE
        return try {
            val pc = c.createPackageContext(info.componentName.packageName, 0)
            val ai = c.packageManager.getActivityInfo(info.componentName, 0)
            val t = pc.resources.newTheme()
            t.applyStyle(ai.themeResource, true)
            val a = t.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground, android.R.attr.windowSplashScreenBackground))
            val splash = a.getColor(1, 0)
            val bg = (try { a.getDrawable(0) } catch (e: Exception) { null } as? ColorDrawable)?.color ?: 0
            a.recycle()
            if (Color.alpha(splash) == 255) splash else if (Color.alpha(bg) == 255) bg else plain
        } catch (e: Exception) {
            plain
        }
    }

    private fun launchPicture(color: Int, icon: Bitmap, round: Boolean): Bitmap {
        val bw = w / 2
        val bh = h / 2
        val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        cv.drawColor(color)
        val r = Ui.dp(56f) / 2f
        val box = RectF(bw / 2f - r, bh / 2f - r, bw / 2f + r, bh / 2f + r)
        if (round) {
            cv.clipPath(Path().apply { addOval(box, Path.Direction.CW) })
            // Android shows the icon as a circle here; ours has cut corners, so it is drawn a little larger
            box.inset(-r * 0.08f, -r * 0.08f)
        }
        cv.drawBitmap(icon, null, box, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return b
    }

    private companion object {
        const val MAX = 14
        /** A full-size picture takes about 10 MB of graphics memory. */
        const val PICTURES = 9
    }
}
