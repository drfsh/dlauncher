package com.therafsh.dlauncher

import android.content.ComponentName
import android.graphics.Bitmap
import android.os.UserHandle
import org.json.JSONArray
import org.json.JSONObject

/** One launchable activity. key = "package/class#userSerial". */
class AppInfo(
    val key: String,
    val component: ComponentName,
    val user: UserHandle,
    var label: String,
    var icon: Bitmap,
    var color: Int,
    val category: Int,
    val installed: Long,
    val isWork: Boolean,
    val isSystem: Boolean,
) {
    val pkg: String get() = component.packageName

    /** [icon] in half and in a quarter of its size, made when they are first wanted. */
    private val less = arrayOfNulls<Bitmap>(2)
    private var lessOf: Bitmap? = null

    /**
     * The icon for a place [px] pixels wide. A picture drawn at less than half its size loses some of its pixels, and
     * others at every step of the way: the small icons of a folder were jagged and flickered while it closed.
     */
    fun iconFor(px: Float): Bitmap {
        if (lessOf !== icon) {
            less.fill(null)
            lessOf = icon
        }
        var b = icon
        for (i in less.indices) {
            if (px * 2f > b.width) break
            b = less[i] ?: IconFactory.half(b).also { less[i] = it }
        }
        return b
    }
}

sealed class Item {
    val id = nextId++

    private companion object {
        var nextId = 1L
    }
}

class AppItem(val key: String) : Item()

class FolderItem(var title: String, val keys: MutableList<String>) : Item()

/** page == -1 means the dock. */
data class Pos(val page: Int, val index: Int)

/**
 * The home screen the way iOS keeps it: ordered pages that fill row by row (no free placement),
 * plus the dock. Inserting into a full page pushes its last icon onto the next page; removing
 * an icon only closes the gap on its own page.
 */
class HomeLayout(var cols: Int, var rows: Int) {
    val pages = ArrayList<ArrayList<Item>>()
    val dock = ArrayList<Item>()
    val capacity get() = cols * rows

    fun page(i: Int): ArrayList<Item> {
        while (pages.size <= i) pages.add(ArrayList())
        return pages[i]
    }

    fun find(item: Item): Pos? {
        dock.indexOf(item).let { if (it >= 0) return Pos(-1, it) }
        pages.forEachIndexed { p, list -> list.indexOf(item).let { if (it >= 0) return Pos(p, it) } }
        return null
    }

    fun remove(item: Item): Pos? {
        val pos = find(item) ?: return null
        if (pos.page == -1) dock.removeAt(pos.index) else pages[pos.page].removeAt(pos.index)
        return pos
    }

    fun insert(pos: Pos, item: Item) {
        if (pos.page == -1) {
            dock.add(pos.index.coerceIn(0, dock.size), item)
        } else {
            val list = page(pos.page)
            list.add(pos.index.coerceIn(0, list.size), item)
            cascade(pos.page)
        }
    }

    fun cascade(from: Int = 0) {
        var p = from
        while (p < pages.size) {
            val list = pages[p]
            while (list.size > capacity) page(p + 1).add(0, list.removeAt(list.lastIndex))
            p++
        }
    }

    /** Where a newly installed app goes: the end of the last page, or a new page. */
    fun addNew(key: String) {
        val last = pages.lastOrNull()
        if (last != null && last.size < capacity) last.add(AppItem(key)) else page(pages.size).add(AppItem(key))
    }

    fun placedKeys(): HashSet<String> {
        val out = HashSet<String>()
        fun add(i: Item) {
            when (i) {
                is AppItem -> out.add(i.key)
                is FolderItem -> out.addAll(i.keys)
            }
        }
        dock.forEach(::add)
        pages.forEach { it.forEach(::add) }
        return out
    }

    /** Drops [key] everywhere (also inside folders); a folder left empty is removed. */
    fun removeKey(key: String): Boolean {
        var changed = false
        fun clean(list: ArrayList<Item>) {
            val it = list.iterator()
            while (it.hasNext()) {
                when (val i = it.next()) {
                    is AppItem -> if (i.key == key) { it.remove(); changed = true }
                    is FolderItem -> if (i.keys.remove(key)) {
                        changed = true
                        if (i.keys.isEmpty()) it.remove()
                    }
                }
            }
        }
        clean(dock)
        pages.forEach(::clean)
        return changed
    }

    fun trimEmptyPages() {
        pages.removeAll { it.isEmpty() }
        if (pages.isEmpty()) pages.add(ArrayList())
    }

    fun toJson(): String {
        val o = JSONObject()
        o.put("v", 1)
        o.put("dock", JSONArray().apply { dock.forEach { put(itemJson(it)) } })
        o.put("pages", JSONArray().apply {
            pages.forEach { p -> put(JSONArray().apply { p.forEach { put(itemJson(it)) } }) }
        })
        return o.toString()
    }

    private fun itemJson(i: Item): JSONObject = when (i) {
        is AppItem -> JSONObject().put("a", i.key)
        is FolderItem -> JSONObject().put("f", i.title).put("k", JSONArray(i.keys))
    }

    companion object {
        fun parse(s: String?, cols: Int, rows: Int): HomeLayout? {
            if (s.isNullOrEmpty()) return null
            return try {
                val o = JSONObject(s)
                val l = HomeLayout(cols, rows)
                val d = o.getJSONArray("dock")
                for (i in 0 until d.length()) itemFrom(d.getJSONObject(i))?.let { l.dock.add(it) }
                val ps = o.getJSONArray("pages")
                for (p in 0 until ps.length()) {
                    val arr = ps.getJSONArray(p)
                    val list = ArrayList<Item>()
                    for (i in 0 until arr.length()) itemFrom(arr.getJSONObject(i))?.let { list.add(it) }
                    l.pages.add(list)
                }
                if (l.pages.isEmpty()) l.pages.add(ArrayList())
                l.cascade()
                l
            } catch (e: Exception) {
                null
            }
        }

        private fun itemFrom(o: JSONObject): Item? {
            if (o.has("a")) return AppItem(o.getString("a"))
            if (o.has("f")) {
                val k = o.getJSONArray("k")
                val keys = ArrayList<String>()
                for (i in 0 until k.length()) keys.add(k.getString(i))
                return FolderItem(o.optString("f", "Folder"), keys)
            }
            return null
        }
    }
}
