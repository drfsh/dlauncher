package com.therafsh.dlauncher

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Process
import android.provider.MediaStore
import android.provider.Telephony
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * The home screen: pages, the Search capsule, the dock and the edit-mode buttons. It owns the
 * [HomeLayout] model and one [IconView] per item, and answers every icon gesture.
 */
class Home(val act: MainActivity, val m: Metrics) : FrameLayout(act), IconHost, Workspace.Listener, Apps.Listener {
    val workspace = Workspace(act)
    val indicator = PageIndicator(act, m)
    val dock = Dock(act, m)
    val library = AppLibrary(act, this)
    val folderView = FolderView(act, this)
    private val editBtn = GlassButton(act, "Edit")
    private val doneBtn = GlassButton(act, "Done")
    val dnd = DragDrop(this)

    var layout = HomeLayout(m.cols, m.rows)
    val views = HashMap<Item, IconView>()
    override var editing = false
        private set
    private var loaded = false
    private val tmp = FloatArray(2)
    private val easeInOut = PathInterpolator(0.42f, 0f, 0.58f, 1f)

    init {
        clipChildren = false
        clipToPadding = false
        addView(workspace, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        workspace.listener = this
        workspace.addView(library, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val ih = (m.pillH * 2).toInt()
        addView(indicator, LayoutParams(LayoutParams.MATCH_PARENT, ih).also { it.topMargin = (m.pillTop - m.pillH / 2f).toInt() })
        indicator.onSearch = { act.spotlight.open() }
        indicator.onPageTap = { p -> workspace.snapToPage(p.coerceIn(0, layout.pages.size - 1)) }
        addView(dock, LayoutParams(LayoutParams.MATCH_PARENT, (m.dockBottom - m.dockTop).toInt()).also { it.topMargin = m.dockTop.toInt() })
        val by = max(Ui.pt(6f), (m.insetTop - Ui.pt(IosSpec.EDIT_BUTTON_H)) / 2f).toInt()
        val side = Ui.pt(IosSpec.EDIT_BUTTON_SIDE).toInt()
        for ((b, g) in listOf(editBtn to Gravity.LEFT, doneBtn to Gravity.RIGHT)) {
            addView(b, LayoutParams(Ui.pt(IosSpec.EDIT_BUTTON_W).toInt(), Ui.pt(IosSpec.EDIT_BUTTON_H).toInt(), Gravity.TOP or g).also {
                it.topMargin = by
                it.marginStart = side
                it.marginEnd = side
            })
            b.alpha = 0f
            b.visibility = View.GONE
        }
        doneBtn.onClick = { setEditing(false) }
        editBtn.onClick = { showEditMenu() }
    }

    // ---- model <-> views -----------------------------------------------------------------------

    override fun onAppsLoaded() {
        if (!loaded) {
            loaded = true
            layout = HomeLayout.parse(Prefs.layoutJson, m.cols, m.rows) ?: defaultLayout()
        }
        val known = Apps.all.keys
        val gone = layout.placedKeys().filter { it !in known }
        gone.forEach { layout.removeKey(it) }
        val placed = layout.placedKeys()
        Apps.sorted().filter { it.key !in placed }.forEach { layout.addNew(it.key) }
        rebuild()
        save()
        library.refresh()
    }

    override fun onAppsChanged(added: List<String>, removed: List<String>) {
        if (!loaded) return
        removed.forEach { layout.removeKey(it) }
        val placed = layout.placedKeys()
        added.filter { it !in placed }.forEach { layout.addNew(it) }
        rebuild()
        save()
        library.refresh()
        folderView.refresh()
    }

    override fun onIconsChanged() = act.repaint()

    fun rebuild() {
        if (dnd.active) dnd.cancel()
        for (v in views.values) (v.parent as? ViewGroup)?.removeView(v)
        views.clear()
        layout.pages.forEach { p -> p.forEach { attach(it, workspace) } }
        layout.dock.forEach { attach(it, dock) }
        placeAll(false)
        folderView.follow()
        act.shots.changed()
    }

    fun attach(item: Item, parent: ViewGroup): IconView {
        val v = IconView(act, m, this)
        bind(v, item)
        v.inDock = parent === dock
        v.ground = { x, y -> Wallpaper.at(x % m.width, y) }
        parent.addView(v)
        views[item] = v
        if (editing) {
            v.setJiggle(true)
            v.setBadge(true, false)
        }
        return v
    }

    fun bind(v: IconView, item: Item) = when (item) {
        is AppItem -> v.bindApp(item, Apps[item.key])
        is FolderItem -> v.bindFolder(item, item.keys.mapNotNull { Apps[it] })
    }

    fun pageSlot(page: Int, index: Int, out: FloatArray) {
        out[0] = page * m.width + m.cellX(index % m.cols)
        out[1] = m.cellY(index / m.cols)
    }

    /**
     * Moves every icon to its slot. [gap] leaves a hole where a dragged icon would land (page -1
     * is the dock); a full page shows its last icon pushed on to the next one, as iOS does.
     */
    fun placeAll(animate: Boolean, gap: Pos? = null) {
        val cap = layout.capacity
        val pages = layout.pages.map { ArrayList<Item?>(it) }.toMutableList()
        if (gap != null && gap.page >= 0) {
            while (pages.size <= gap.page) pages.add(ArrayList())
            val list = pages[gap.page]
            list.add(gap.index.coerceIn(0, list.size), null)
            var p = gap.page
            while (p < pages.size) {
                while (pages[p].size > cap) {
                    if (p + 1 >= pages.size) pages.add(ArrayList())
                    pages[p + 1].add(0, pages[p].removeAt(pages[p].lastIndex))
                }
                p++
            }
        }
        pages.forEachIndexed { p, list ->
            list.forEachIndexed { i, item ->
                val v = item?.let { views[it] }
                if (v != null && v.parent === workspace) {
                    pageSlot(p, i, tmp)
                    v.moveTo(tmp[0], tmp[1], animate)
                }
            }
        }
        val d = ArrayList<Item?>(layout.dock)
        if (gap != null && gap.page == -1) d.add(gap.index.coerceIn(0, d.size), null)
        d.forEachIndexed { i, item ->
            val v = item?.let { views[it] }
            if (v != null && v.parent === dock) v.moveTo(dock.slotX(i, d.size), dock.slotY(), animate)
        }
        workspace.pageCount = layout.pages.size
        indicator.pages = layout.pages.size
    }

    fun save() {
        Prefs.layoutJson = layout.toJson()
    }

    private fun defaultLayout(): HomeLayout {
        val l = HomeLayout(m.cols, m.rows)
        val pm = act.packageManager
        fun pkgOf(i: Intent): String? = try {
            pm.resolveActivity(i, 0)?.activityInfo?.packageName?.takeIf { it != "android" }
        } catch (e: Exception) { null }
        // with two browsers on a phone the answer is a question to the user; then the one that opens links, or the first
        fun any(i: Intent) = pkgOf(i) ?: pm.queryIntentActivities(i, 0).firstOrNull()?.activityInfo?.packageName
        val wanted = listOf(
            pkgOf(Intent(Intent.ACTION_DIAL)),
            Telephony.Sms.getDefaultSmsPackage(act) ?: any(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)),
            pkgOf(Intent(Intent.ACTION_VIEW, Uri.parse("http://example.com")).addCategory(Intent.CATEGORY_BROWSABLE))
                ?: any(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)),
            any(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)),
        )
        val me = Process.myUserHandle()
        val used = HashSet<String>()
        for (pkg in wanted) {
            val a = Apps.sorted().firstOrNull { it.pkg == pkg && it.user == me } ?: continue
            if (used.add(a.key) && l.dock.size < m.cols) l.dock.add(AppItem(a.key))
        }
        Apps.sorted().filter { it.key !in used && it.pkg != act.packageName }.forEach { l.addNew(it.key) }
        if (l.pages.isEmpty()) l.pages.add(ArrayList())
        return l
    }

    // ---- edit mode -----------------------------------------------------------------------------

    fun setEditing(on: Boolean) {
        if (editing == on) return
        editing = on
        for (v in views.values) {
            v.setJiggle(on)
            v.setBadge(on)
        }
        folderView.setEditing(on)
        for (b in listOf(editBtn, doneBtn)) {
            b.animate().cancel()
            if (on) b.visibility = View.VISIBLE
            if (on && b.alpha == 0f) {
                b.scaleX = 0.01f
                b.scaleY = 0.01f
            }
            val s = if (on) 1f else 0.01f
            b.animate().alpha(if (on) 1f else 0f).scaleX(s).scaleY(s).setDuration(Motion.ms(IosSpec.EDIT_BUTTONS_FADE_MS))
                .setInterpolator(easeInOut).withEndAction { if (!editing) b.visibility = View.GONE }.start()
        }
        indicator.forceDots = on
        workspace.pullEnabled = !on
        act.setStatusBarVisible(!on)
        if (!on) {
            layout.trimEmptyPages()
            placeAll(true)
            save()
        }
    }

    private fun showEditMenu() {
        val r = RectF()
        Ui.offsetIn(editBtn, act.scene, tmp)
        r.set(tmp[0], tmp[1], tmp[0] + editBtn.width, tmp[1] + editBtn.height)
        ContextMenu.show(act, null, r, listOf(
            MenuAction("Wallpaper", Glyph.PHOTO) { act.openSettings("wallpaper") },
            MenuAction("Launcher Settings", Glyph.GEAR) { act.openSettings(null) },
        ))
    }

    // ---- for the gesture process -----------------------------------------------------------------

    /** Where the icons of the apps are on the screen: the place an app flies to when it closes. */
    fun spots(): Spots {
        val out = Spots()
        if (folderView.isOpen) {
            folderView.spots(out)
            return out
        }
        val page = workspace.currentPage
        if (page >= layout.pages.size) {
            library.spots(out)
            return out
        }
        // the small icons in a folder first: an icon of its own comes later and wins
        for (own in listOf(false, true)) for ((item, v) in views) {
            if ((item is AppItem) != own || !v.inDock && layout.find(item)?.page != page) continue
            if (own) {
                v.iconPosIn(act.scene, tmp)
                out.add((item as AppItem).key, tmp[0], tmp[1], m.icon)
            } else {
                Ui.offsetIn(v, act.scene, tmp)
                v.miniIcons { key, x, y, s -> out.add(key, tmp[0] + x, tmp[1] + y, s) }
            }
        }
        return out
    }

    // ---- icon gestures -------------------------------------------------------------------------

    override fun onIconClick(v: IconView) {
        when (val item = v.item) {
            is FolderItem -> folderView.open(item, v)
            is AppItem -> if (!editing) launch(v)
            null -> {}
        }
    }

    fun launch(v: IconView) {
        val a = v.app ?: return
        val b = v.iconBounds()
        if (Apps.launch(v, a, Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()))) act.onAppLaunched()
    }

    override fun onIconHeld(v: IconView) {
        if (v.item is AppItem) v.app?.let { ask(it) }
    }

    override fun onIconLongPress(v: IconView) {
        Ui.thump(v)
        val item = v.item ?: return
        val actions = ArrayList<MenuAction>()
        if (item is AppItem) {
            val a = v.app
            if (a != null) actions.addAll(quickActions(v, a, v.iconBounds()))
            actions.add(MenuAction("Edit Home Screen", Glyph.APPS) { setEditing(true) })
            if (a != null) actions.add(MenuAction("App Info", Glyph.INFO) { Apps.openInfo(v, a) })
            actions.add(MenuAction("Remove App", Glyph.MINUS, destructive = true) { confirmRemove(v) })
        } else if (item is FolderItem) {
            actions.add(MenuAction("Rename", Glyph.PENCIL, late = true) { folderView.open(item, v, rename = true) })
            actions.add(MenuAction("Edit Home Screen", Glyph.APPS) { setEditing(true) })
            actions.add(MenuAction("Remove Folder", Glyph.MINUS, destructive = true) { confirmRemove(v) })
        }
        ContextMenu.show(act, v.held(act.scene), null, actions)
    }

    private class Quick(val info: ShortcutInfo, val mark: Mark?)

    /** What the app of the icon under the finger offers in its menu; it takes the system and the pictures some time. */
    private var offer: Pair<String, Future<List<Quick>>>? = null

    /** The menu of [a] may open soon. */
    fun ask(a: AppInfo) {
        offer = a.key to Apps.ahead { quickOf(a) }
    }

    private fun quickOf(a: AppInfo) = shortcutsFor(a).map { Quick(it, shortcutIcon(it)?.let { d -> Mark(d) }) }

    /** The app's own shortcuts; what they open comes out of the icon at [r] in [v]. */
    fun quickActions(v: View, a: AppInfo, r: RectF): List<MenuAction> {
        val at = Rect().also { r.round(it) }
        val o = offer
        offer = null
        val quick = try {
            if (o?.first == a.key) o.second.get(60, TimeUnit.MILLISECONDS) else null
        } catch (e: Exception) { null } ?: quickOf(a)
        return quick.map {
            MenuAction(it.info.shortLabel?.toString() ?: "", null, it.mark, late = true) {
                if (Apps.launch(v, a, at, it.info)) act.onAppLaunched()
            }
        }
    }

    private fun shortcutsFor(a: AppInfo): List<ShortcutInfo> = try {
        if (!Apps.launcher.hasShortcutHostPermission()) emptyList()
        else {
            val q = LauncherApps.ShortcutQuery().setPackage(a.pkg).setActivity(a.component)
                .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST)
            (Apps.launcher.getShortcuts(q, a.user) ?: emptyList()).filter { it.isEnabled }.sortedBy { it.rank }.take(4)
        }
    } catch (e: Exception) { emptyList() }

    private fun shortcutIcon(s: ShortcutInfo) = try {
        Apps.launcher.getShortcutIconDrawable(s, act.resources.displayMetrics.densityDpi)
    } catch (e: Exception) { null }

    override fun onIconLift(v: IconView, rawX: Float, rawY: Float) {
        val size = ContextMenu.dismissForDrag()
        if (!editing) setEditing(true)
        dnd.start(v, rawX, rawY, size)
    }

    override fun onIconDrag(v: IconView, rawX: Float, rawY: Float) = dnd.move(rawX, rawY)
    override fun onIconDrop(v: IconView, rawX: Float, rawY: Float) = dnd.drop(rawX, rawY)
    override fun onBadgeClick(v: IconView) = confirmRemove(v)

    fun confirmRemove(v: IconView) {
        when (val item = v.item) {
            is AppItem -> {
                val a = v.app
                val name = a?.label ?: "App"
                val acts = ArrayList<AlertAction>()
                if (a != null && !a.isSystem) acts.add(AlertAction("Delete App", AlertAction.Style.DESTRUCTIVE) { Apps.uninstall(act, a) })
                acts.add(AlertAction("Remove from Home Screen") { if (v.inFolder) folderView.remove(item.key) else removeItem(item) })
                acts.add(AlertAction("Cancel", AlertAction.Style.CANCEL) {})
                Alert.show(act, "Remove “$name”?", "Removing from Home Screen will keep the app in your App Library.", acts)
            }
            is FolderItem -> Alert.show(act, "Remove “${item.title}”?", "The apps in this folder will stay in your App Library.", listOf(
                AlertAction("Remove from Home Screen", AlertAction.Style.DESTRUCTIVE) { removeItem(item) },
                AlertAction("Cancel", AlertAction.Style.CANCEL) {},
            ))
            null -> {}
        }
    }

    /** From the App Library's menu. */
    fun addApp(key: String) {
        layout.addNew(key)
        rebuild()
        save()
        workspace.snapToPage(layout.pages.size - 1)
    }

    fun removeItem(item: Item) {
        val v = views.remove(item)
        layout.remove(item)
        if (v != null) {
            v.animate().scaleX(0.01f).scaleY(0.01f).alpha(0f).setDuration(Motion.ms(250)).setInterpolator(easeInOut)
                .withEndAction { (v.parent as? ViewGroup)?.removeView(v) }.start()
        }
        placeAll(true)
        save()
        library.refresh()
    }

    /** iOS names a new folder after the App Store category of the apps in it. */
    fun folderTitleFor(a: AppInfo?, b: AppInfo?): String {
        val cat = a?.category?.takeIf { it >= 0 } ?: b?.category ?: -1
        return when (cat) {
            ApplicationInfo.CATEGORY_GAME -> "Games"
            ApplicationInfo.CATEGORY_AUDIO -> "Music"
            ApplicationInfo.CATEGORY_VIDEO -> "Entertainment"
            ApplicationInfo.CATEGORY_IMAGE -> "Photo & Video"
            ApplicationInfo.CATEGORY_SOCIAL -> "Social"
            ApplicationInfo.CATEGORY_NEWS -> "News"
            ApplicationInfo.CATEGORY_MAPS -> "Navigation"
            ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Productivity"
            ApplicationInfo.CATEGORY_ACCESSIBILITY -> "Utilities"
            else -> "Folder"
        }
    }

    // ---- workspace ---------------------------------------------------------------------------

    override fun onScroll(x: Float, pageF: Float) {
        // before the apps are there nothing but the wallpaper is to be seen
        val pages = layout.pages.size.coerceAtLeast(1)
        val lib = Ui.clamp01(pageF - (pages - 1))
        val shift = -lib * m.width
        dock.translationX = shift
        indicator.translationX = shift
        indicator.pageF = pageF
        library.translationX = (pages * m.width).toFloat()
        act.setLibraryProgress(lib)
        library.shifted()
        if (lib < 0.01f) library.reset()
    }

    override fun onScrollActive(active: Boolean) = indicator.setScrolling(active)
    override fun onPull(dy: Float) = act.spotlight.drag(dy)
    override fun onPullEnd(dy: Float, vy: Float) = act.spotlight.release(dy, vy)

    override fun onEmptyLongPress(x: Float, y: Float) {
        if (!editing) {
            Ui.thump(this)
            setEditing(true)
        }
    }

    override fun onEmptyTap() {
        if (editing) setEditing(false)
    }

    /** Nothing is open and the first page shows: [closeOne] has nothing to do. */
    val calm get() = !folderView.isOpen && !act.spotlight.isOpen && !editing && workspace.currentPage == 0

    /** Back / home: peel off one layer at a time. Returns false when there was nothing to close. */
    fun closeOne(): Boolean = when {
        ContextMenu.dismissIfShowing() -> true
        Alert.dismissIfShowing() -> true
        folderView.isOpen -> { folderView.close(); true }
        library.closeOne() -> true
        act.spotlight.isOpen -> { act.spotlight.close(); true }
        editing -> { setEditing(false); true }
        // from the App Library to the page beside it, from there to the first one
        workspace.currentPage != 0 -> { workspace.snapToPage(if (workspace.currentPage >= layout.pages.size) max(0, layout.pages.size - 1) else 0); true }
        else -> false
    }
}
