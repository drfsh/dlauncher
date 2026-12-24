package com.therafsh.dlauncher

import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.DisplayMetrics
import android.view.View
import android.widget.Toast
import org.json.JSONArray
import java.text.Collator
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Every launchable activity of every profile, with its iOS-style icon, kept in sync with installs. */
object Apps {
    interface Listener {
        fun onAppsLoaded()
        fun onAppsChanged(added: List<String>, removed: List<String>)
        /** The same apps in the same places with other pictures. */
        fun onIconsChanged()
    }

    val all = LinkedHashMap<String, AppInfo>()
    var ready = false
        private set
    val recent = ArrayList<String>()

    private val listeners = ArrayList<Listener>()
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var ctx: Context
    lateinit var launcher: LauncherApps
        private set
    private lateinit var users: UserManager
    private val collator: Collator = Collator.getInstance().apply { strength = Collator.PRIMARY }

    fun init(c: Context) {
        if (::ctx.isInitialized) return
        ctx = c.applicationContext
        launcher = ctx.getSystemService(LauncherApps::class.java)
        users = ctx.getSystemService(UserManager::class.java)
        loadHistory()
        IconPack.chosen = Prefs.iconPack
        launcher.registerCallback(callback, main)
        reloadAll()
    }

    /** Something the system has to be asked for, off the thread that draws. */
    fun <T> ahead(f: () -> T): Future<T> = exec.submit(Callable { f() })

    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    operator fun get(key: String): AppInfo? = all[key]

    fun sorted(): List<AppInfo> = all.values.toList()

    fun keyOf(cn: ComponentName, user: UserHandle) =
        cn.flattenToShortString() + "#" + users.getSerialNumberForUser(user)

    private fun buildAll(): List<AppInfo> = users.userProfiles.flatMap { user ->
        val infos = try { launcher.getActivityList(null, user) } catch (e: Exception) { emptyList() }
        infos.mapNotNull { build(it) }
    }

    /** Another icon pack was chosen, or something happened to the one in use. */
    fun refreshIcons() {
        // the settings page can be there without the home screen, which will read the choice itself
        if (!::ctx.isInitialized) return
        exec.execute {
            IconPack.forget()
            val fresh = buildAll()
            main.post {
                for (a in fresh) all[a.key]?.let {
                    it.icon = a.icon
                    it.color = a.color
                }
                listeners.toTypedArray().forEach { it.onIconsChanged() }
                tellPack(true)
            }
        }
    }

    /** The gesture process shall draw the same icons; [anew]: see [Gestures.icons]. */
    fun tellPack(anew: Boolean = false) {
        if (!::ctx.isInitialized) return
        exec.execute {
            val mark = IconPack.mark(ctx)
            main.post { Gestures.icons(mark, anew) }
        }
    }

    fun reloadAll(done: (() -> Unit)? = null) {
        exec.execute {
            val list = buildAll()
            main.post {
                all.clear()
                sortInto(list)
                ready = true
                listeners.toTypedArray().forEach { it.onAppsLoaded() }
                tellPack()
                done?.invoke()
            }
        }
    }

    private fun sortInto(list: Collection<AppInfo>) {
        val s = list.sortedWith { a, b -> collator.compare(a.label, b.label) }
        all.clear()
        s.forEach { all[it.key] = it }
    }

    private fun build(info: LauncherActivityInfo): AppInfo? = try {
        val user = info.user
        val work = user != Process.myUserHandle()
        val label = info.label?.toString()?.trim().orEmpty().ifEmpty { info.componentName.packageName }
        val packed = IconPack.picture(ctx, info.componentName, label)
        val d = packed ?: try { info.getIcon(DisplayMetrics.DENSITY_XXXHIGH) } catch (e: Exception) { null }
        val icon = IconFactory.render(ctx, d, user, work, packed != null)
        val ai = info.applicationInfo
        AppInfo(
            key = keyOf(info.componentName, user),
            component = info.componentName,
            user = user,
            label = label,
            icon = icon,
            color = IconFactory.dominant(icon),
            category = ai.category,
            installed = info.firstInstallTime,
            isWork = work,
            isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0,
        )
    } catch (e: Exception) {
        null
    }

    private fun reloadPackage(pkg: String, user: UserHandle) {
        exec.execute {
            val infos = try { launcher.getActivityList(pkg, user) } catch (e: Exception) { emptyList() }
            val built = infos.mapNotNull { build(it) }
            main.post {
                val suffix = "#" + users.getSerialNumberForUser(user)
                val keep = built.map { it.key }.toSet()
                val removed = all.keys.filter { it.startsWith("$pkg/") && it.endsWith(suffix) && it !in keep }
                val added = built.filter { !all.containsKey(it.key) }.map { it.key }
                removed.forEach { all.remove(it) }
                val merged = ArrayList(all.values)
                merged.removeAll { it.key in keep }
                merged.addAll(built)
                sortInto(merged)
                recent.removeAll { it in removed }
                listeners.toTypedArray().forEach { it.onAppsChanged(added, removed) }
            }
        }
    }

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = moved(packageName, user)
        override fun onPackageAdded(packageName: String, user: UserHandle) = moved(packageName, user)
        override fun onPackageChanged(packageName: String, user: UserHandle) {
            reloadPackage(packageName, user)
            if (packageName == IconPack.chosen) refreshIcons()
        }

        private fun moved(pkg: String, user: UserHandle) {
            reloadPackage(pkg, user)
            if (IconPack.turnsOn(pkg)) refreshIcons()
        }

        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {
            packageNames.forEach { reloadPackage(it, user) }
        }

        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {
            if (!replacing) packageNames.forEach { reloadPackage(it, user) }
        }
    }

    // ---- launching -------------------------------------------------------------------------

    /** Opens [a], or its [shortcut], the window zooming out of [within] (view coordinates, default: the whole view). */
    fun launch(v: View, a: AppInfo, within: Rect? = null, shortcut: ShortcutInfo? = null): Boolean {
        val local = within ?: Rect(0, 0, v.width, v.height)
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        val screen = Rect(loc[0] + local.left, loc[1] + local.top, loc[0] + local.right, loc[1] + local.bottom)
        // the gesture process draws the zoom when it is there; the app then starts without one of its own
        if (Gestures.open(a, screen) { staged, fresh ->
                // under the stage nobody sees the icon light up again, and the zoom needs the time
                if (staged) (v as? IconView)?.setPressed(on = false, animate = false)
                start(v, a, shortcut, screen, local, staged, fresh)
            }) return true
        return start(v, a, shortcut, screen, local, false, false)
    }

    /** [staged]: the zoom is drawn already. [fresh]: from its first page, even if the app was not ended when it was thrown away. */
    private fun start(v: View, a: AppInfo, shortcut: ShortcutInfo?, screen: Rect, local: Rect, staged: Boolean, fresh: Boolean): Boolean {
        val opts = if (staged) Edge.still(v.rootView) else Edge.noIcon(ActivityOptions.makeScaleUpAnimation(
            v, local.left, local.top, local.width().coerceAtLeast(1), local.height().coerceAtLeast(1),
        ))
        return try {
            if (shortcut != null) launcher.startShortcut(shortcut, screen, opts.toBundle())
            else if (fresh && a.user == Process.myUserHandle()) ctx.startActivity(Intent.makeRestartActivityTask(a.component), opts.toBundle())
            else launcher.startMainActivity(a.component, a.user, screen, opts.toBundle())
            record(a.key)
            true
        } catch (e: Exception) {
            Gestures.send(Link.CANCEL)
            Toast.makeText(ctx, "Can't open ${a.label}", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun openInfo(v: View?, a: AppInfo) {
        val r = Rect()
        v?.getGlobalVisibleRect(r)
        try {
            launcher.startAppDetailsActivity(a.component, a.user, r, null)
        } catch (e: Exception) {
            Toast.makeText(ctx, "Can't open app info", Toast.LENGTH_SHORT).show()
        }
    }

    fun uninstall(c: Context, a: AppInfo) {
        val i = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", a.pkg, null))
            .putExtra(Intent.EXTRA_USER, a.user)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            c.startActivity(i)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(c, "Can't delete ${a.label}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun record(key: String) {
        recent.remove(key)
        recent.add(0, key)
        while (recent.size > 32) recent.removeAt(recent.lastIndex)
        Prefs.historyJson = JSONArray(recent).toString()
    }

    private fun loadHistory() {
        recent.clear()
        try {
            val a = JSONArray(Prefs.historyJson ?: return)
            for (i in 0 until a.length()) recent.add(a.getString(i))
        } catch (e: Exception) {
        }
    }

    /** Siri Suggestions: recently opened first, then a stable pick of the rest. */
    fun suggestions(n: Int): List<AppInfo> {
        val out = ArrayList<AppInfo>()
        for (k in recent) {
            all[k]?.let { out.add(it) }
            if (out.size == n) return out
        }
        for (a in all.values) {
            if (out.size == n) break
            if (a !in out && !a.isSystem) out.add(a)
        }
        for (a in all.values) {
            if (out.size == n) break
            if (a !in out) out.add(a)
        }
        return out
    }

    fun search(q: String): List<AppInfo> {
        val s = q.trim().lowercase()
        if (s.isEmpty()) return emptyList()
        val starts = ArrayList<AppInfo>()
        val words = ArrayList<AppInfo>()
        val contains = ArrayList<AppInfo>()
        for (a in all.values) {
            val l = a.label.lowercase()
            when {
                l.startsWith(s) -> starts.add(a)
                l.split(' ', '-', '_').any { it.startsWith(s) } -> words.add(a)
                l.contains(s) || a.pkg.lowercase().contains(s) -> contains.add(a)
            }
        }
        return starts + words + contains
    }
}
