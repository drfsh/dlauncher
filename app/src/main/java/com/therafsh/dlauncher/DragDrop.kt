package com.therafsh.dlauncher

import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Moving icons in edit mode, the SpringBoard way. The lifted icon (scale 1.1) follows the finger
 * in the drag layer while the scene captures the touch stream. Icons reflow around a gap with
 * the editing spring (0.85, 0.4845). Hovering over an app grows folder material behind it.
 * Dropping there makes or fills a folder, and hovering over a folder opens it after two blinks.
 * Holding at a screen edge flips the page, adding a page past the last one.
 */
class DragDrop(private val home: Home) {
    private sealed class Target {
        object None : Target()
        data class Slot(val pos: Pos) : Target()
        data class Merge(val onto: Item) : Target()
        data class InFolder(val index: Int) : Target()
    }

    var active = false
        private set
    private var view: IconView? = null
    private var item: Item? = null
    private var origin: Pos? = null
    private var source: FolderItem? = null
    private var sourceIndex = 0
    private var grabX = 0f
    private var grabY = 0f
    private var applied: Target = Target.None
    private var candidate: Target = Target.None
    private var edgeDir = 0
    private var fx = 0f
    private var fy = 0f
    private var startX = 0f
    private var startY = 0f
    private var travelled = false
    private val h = Handler(Looper.getMainLooper())
    private val pos = FloatArray(2)
    private val tmp = FloatArray(2)
    private val rect = RectF()

    private val m get() = home.m
    private val act get() = home.act

    /** [size]: how large the icon already is. */
    fun start(v: IconView, rawX: Float, rawY: Float, size: Float = 1f) {
        if (active) return
        val it = v.item ?: return
        active = true
        view = v
        item = it
        source = null
        origin = null
        if (v.inFolder) {
            val f = home.folderView.folder
            if (f != null && it is AppItem) {
                source = f
                sourceIndex = f.keys.indexOf(it.key).coerceAtLeast(0)
                f.keys.remove(it.key)
                home.folderView.forget(v)
                home.views[f]?.let { fv -> home.bind(fv, f) }
            }
        } else {
            origin = home.layout.remove(it)
        }
        Ui.offsetIn(v, act.scene, pos)
        (v.parent as? ViewGroup)?.removeView(v)
        v.inDock = false
        v.inFolder = false
        act.dragLayer.addView(v)
        v.moveTo(pos[0], pos[1], false)
        grabX = rawX - pos[0]
        grabY = rawY - pos[1]
        fx = rawX
        fy = rawY
        startX = rawX
        startY = rawY
        travelled = false
        v.setJiggle(false)
        v.setBadge(false)
        v.showLabel = false
        if (size != 1f) v.scale.snapTo(size)
        v.scale.set(IosSpec.UIKIT_DEFAULT.first, IosSpec.UIKIT_DEFAULT.second).animateTo(IosSpec.LIFT_SCALE)
        Ui.tick(v)
        applied = if (source != null) Target.InFolder(sourceIndex) else origin?.let { p -> Target.Slot(p) } ?: Target.None
        candidate = applied
        if (source == null) home.placeAll(true, origin) else home.folderView.place(true, sourceIndex)
    }

    fun move(rawX: Float, rawY: Float) {
        val v = view ?: return
        fx = rawX
        fy = rawY
        if (!travelled && hypot(rawX - startX, rawY - startY) > Ui.pt(6f)) travelled = true
        v.moveTo(rawX - grabX, rawY - grabY, false)
        val fv = home.folderView
        if (fv.isOpen) {
            centre(pos)
            fv.panelRect(rect)
            rect.inset(-Ui.pt(24f), -Ui.pt(24f))
            if (!rect.contains(pos[0], pos[1])) {
                fv.place(true, null)
                fv.close()
            }
        }
        val t = compute()
        if (t != candidate) {
            candidate = t
            h.removeCallbacks(applyCandidate)
            h.removeCallbacks(springLoad)
            val delay = when (t) {
                is Target.Merge -> 120L
                is Target.InFolder -> 60L
                else -> 100L
            }
            h.postDelayed(applyCandidate, Motion.ms(delay))
        }
        edge(rawX)
    }

    private val applyCandidate = Runnable { apply(candidate) }

    /** Centre of the dragged icon in scene coordinates: SpringBoard hit-tests with the icon, not the finger. */
    private fun centre(out: FloatArray) {
        val v = view ?: return
        out[0] = v.translationX + v.width / 2f
        out[1] = v.translationY + m.badgeRoom + m.icon / 2f
    }

    private fun compute(): Target {
        centre(pos)
        val cx = pos[0]
        val cy = pos[1]
        val fv = home.folderView
        if (fv.isOpen) return Target.InFolder(fv.indexAt(cx, cy))
        val ws = home.workspace
        if (ws.pageF > home.layout.pages.size - 0.5f) return Target.None
        val app = item is AppItem
        if (cy > m.dockTop - Ui.pt(6f)) {
            if (app) mergeAt(home.dock, cx, cy)?.let { return Target.Merge(it) }
            val n = home.layout.dock.size
            if (n >= m.cols) return Target.None
            var best = 0
            var bd = Float.MAX_VALUE
            for (j in 0..n) {
                val d = abs(cx - (home.dock.slotX(j, n + 1) + m.cellW / 2f))
                if (d < bd) {
                    bd = d
                    best = j
                }
            }
            return Target.Slot(Pos(-1, best))
        }
        if (app) mergeAt(ws, cx, cy)?.let { return Target.Merge(it) }
        val page = ws.currentPage.coerceIn(0, home.layout.pages.size - 1)
        val top = m.gridTop
        val col = ((cx - m.sideInset - m.icon / 2f) / m.colPitch).roundToInt().coerceIn(0, m.cols - 1)
        val row = ((cy - top - m.icon / 2f) / m.rowPitch).roundToInt().coerceIn(0, m.rows - 1)
        val size = home.layout.page(page).size
        return Target.Slot(Pos(page, (row * m.cols + col).coerceAtMost(min(size, home.layout.capacity - 1))))
    }

    private fun mergeAt(c: ViewGroup, cx: Float, cy: Float): Item? {
        val r = m.icon * 0.36f
        for (i in 0 until c.childCount) {
            val v = c.getChildAt(i) as? IconView ?: continue
            if (v === view || v.item == null) continue
            if (c === home.workspace && !home.workspace.isOnScreen(v)) continue
            v.iconPosIn(act.scene, tmp)
            if (hypot(cx - (tmp[0] + m.icon / 2f), cy - (tmp[1] + m.icon / 2f)) < r) return v.item
        }
        return null
    }

    private fun apply(t: Target) {
        val prev = applied
        if (prev is Target.Merge && prev != t) home.views[prev.onto]?.setFolderHover(false)
        applied = t
        when (t) {
            is Target.Slot -> home.placeAll(true, t.pos)
            is Target.Merge -> {
                home.views[t.onto]?.setFolderHover(true)
                if (t.onto is FolderItem) h.postDelayed(springLoad, Motion.ms(900))
            }
            is Target.InFolder -> home.folderView.place(true, t.index)
            Target.None -> home.placeAll(true, null)
        }
    }

    /** Hovering on a folder: two quick blinks, then it opens and the drag carries on inside. */
    private val springLoad = Runnable {
        val t = applied as? Target.Merge ?: return@Runnable
        val f = t.onto as? FolderItem ?: return@Runnable
        val icon = home.views[f] ?: return@Runnable
        icon.blink(2)
        h.postDelayed({
            if (active && applied == t) {
                icon.setFolderHover(false)
                applied = Target.None
                candidate = Target.None
                home.folderView.open(f, icon)
            }
        }, Motion.ms(4 * IosSpec.FOLDER_BLINK_MS))
    }

    private fun edge(rawX: Float) {
        val zone = Ui.pt(18f)
        val dir = when {
            home.folderView.isOpen -> 0
            rawX < zone -> -1
            rawX > m.width - zone -> 1
            else -> 0
        }
        if (dir != edgeDir) {
            edgeDir = dir
            h.removeCallbacks(flip)
            if (dir != 0) h.postDelayed(flip, Motion.ms(500))
        }
    }

    private val flip: Runnable = object : Runnable {
        override fun run() {
            if (!active || edgeDir == 0) return
            val ws = home.workspace
            val target = ws.currentPage + edgeDir
            if (target < 0) return
            if (target >= home.layout.pages.size) {
                if (home.layout.pages.last().isEmpty()) return
                home.layout.page(home.layout.pages.size)
                ws.pageCount = home.layout.pages.size
                home.indicator.pages = home.layout.pages.size
            }
            ws.snapToPage(target)
            candidate = Target.None
            h.postDelayed({ if (active) move(fx, fy) }, Motion.ms(400))
            h.postDelayed(this, Motion.ms(1000))
        }
    }

    fun drop(rawX: Float, rawY: Float) {
        if (!active) return
        val v = view
        if (v == null) {
            finish()
            return
        }
        move(rawX, rawY)
        h.removeCallbacksAndMessages(null)
        edgeDir = 0
        if (!travelled) {
            // picked up and put down without moving: a tap (opens a folder in edit mode)
            val it = item
            applied.let { a -> if (a is Target.Merge) home.views[a.onto]?.setFolderHover(false) }
            back(v)
            finish()
            if (it is FolderItem) home.views[it]?.let { fv -> home.folderView.open(it, fv) }
            return
        }
        val t = candidate
        val prev = applied
        if (prev is Target.Merge && prev != t) home.views[prev.onto]?.setFolderHover(false)
        when (t) {
            is Target.Merge -> merge(v, t.onto)
            is Target.Slot -> place(v, t.pos)
            is Target.InFolder -> intoFolder(v, t.index)
            Target.None -> back(v)
        }
        finish()
    }

    private fun finish() {
        active = false
        view = null
        item = null
        val s = source
        source = null
        if (s != null && s.keys.isEmpty()) home.removeItem(s)
        home.save()
        home.library.refresh()
    }

    private fun reparent(v: IconView, to: ViewGroup) {
        val x = v.translationX
        val y = v.translationY
        act.dragLayer.removeView(v)
        Ui.offsetIn(to, act.scene, pos)
        to.addView(v)
        v.moveTo(x - pos[0] + to.scrollX, y - pos[1] + to.scrollY, false)
    }

    private fun land(v: IconView) {
        v.scale.animateTo(1f)
        v.showLabel = true
        v.setJiggle(home.editing)
        v.setBadge(home.editing)
    }

    private fun place(v: IconView, p: Pos) {
        val it = item ?: return
        home.layout.insert(p, it)
        val container: ViewGroup = if (p.page == -1) home.dock else home.workspace
        reparent(v, container)
        v.inDock = p.page == -1
        home.views[it] = v
        land(v)
        home.placeAll(true)
    }

    private fun merge(v: IconView, onto: Item) {
        val key = (item as? AppItem)?.key ?: return back(v)
        val ontoView = home.views[onto] ?: return back(v)
        ontoView.setFolderHover(false)
        val folder: FolderItem
        var created = false
        if (onto is AppItem) {
            val p = home.layout.find(onto) ?: return back(v)
            folder = FolderItem(home.folderTitleFor(Apps[onto.key], Apps[key]), mutableListOf(onto.key, key))
            if (p.page == -1) home.layout.dock[p.index] = folder else home.layout.pages[p.page][p.index] = folder
            home.views.remove(onto)
            home.views[folder] = ontoView
            created = true
        } else {
            folder = onto as FolderItem
            folder.keys.add(key)
        }
        home.views.remove(item)
        home.bind(ontoView, folder)
        // the dragged icon shrinks into its mini slot (pivot = icon centre)
        val k = (folder.keys.size - 1).coerceAtMost(8)
        val f = m.icon / Ui.pt(IosSpec.ICON)
        val inset = Ui.pt(IosSpec.MINI_GRID_INSET) * f
        val mini = Ui.pt(IosSpec.MINI_ICON) * f
        val pitch = Ui.pt(IosSpec.MINI_PITCH) * f
        ontoView.iconPosIn(act.scene, pos)
        val mcx = pos[0] + inset + (k % 3) * pitch + mini / 2f
        val mcy = pos[1] + inset + (k / 3) * pitch + mini / 2f
        v.posX.animateTo(mcx - v.width / 2f)
        v.posY.animateTo(mcy - (m.badgeRoom + m.icon / 2f))
        v.scale.set(IosSpec.REFLOW.first, IosSpec.REFLOW.second).animateTo(mini / m.icon) { act.dragLayer.removeView(v) }
        home.placeAll(true)
        if (created) h.postDelayed({ if (!active) home.folderView.open(folder, ontoView) }, Motion.ms(380))
    }

    private fun intoFolder(v: IconView, index: Int) {
        val fv = home.folderView
        val f = fv.folder
        val it = item as? AppItem
        if (f == null || it == null || !fv.isOpen) return back(v)
        f.keys.add(index.coerceIn(0, f.keys.size), it.key)
        reparent(v, fv.grid)
        fv.adopt(v)
        home.views.remove(it)
        land(v)
        fv.place(true, null)
        home.views[f]?.let { home.bind(it, f) }
    }

    private fun back(v: IconView) {
        val s = source
        if (s != null) {
            if (home.folderView.isOpen && home.folderView.folder === s) return intoFolder(v, sourceIndex)
            place(v, Pos(home.workspace.currentPage.coerceIn(0, home.layout.pages.size - 1), Int.MAX_VALUE))
            return
        }
        place(v, origin ?: Pos(home.workspace.currentPage.coerceIn(0, home.layout.pages.size - 1), Int.MAX_VALUE))
    }

    /** Abandons a drag without animation (the model is restored; the caller rebuilds the views). */
    fun cancel() {
        if (!active) return
        h.removeCallbacksAndMessages(null)
        view?.let { act.dragLayer.removeView(it) }
        val it = item
        val s = source
        if (it != null) {
            if (s != null && it is AppItem) s.keys.add(sourceIndex.coerceIn(0, s.keys.size), it.key)
            else origin?.let { o -> home.layout.insert(o, it) }
        }
        active = false
        view = null
        item = null
        source = null
    }
}
