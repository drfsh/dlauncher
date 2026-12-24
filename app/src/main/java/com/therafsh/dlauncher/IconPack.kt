package com.therafsh.dlauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import android.util.Xml
import org.xmlpull.v1.XmlPullParser

/**
 * Icon packs: apps full of pictures with a list, appfilter.xml, that says which app gets which one. The format began with
 * ADW and Nova, and every pack keeps to it. One pack can be chosen; an app it has nothing for keeps its own icon.
 *
 * Many lists are careless and give one telephone to dialers, address books and chats alike. So the picture for a job that
 * every phone has an app for goes to that one app, and any other app only gets a picture that was made for it.
 *
 * Everything but [chosen] and [installed] belongs to the thread that makes the icons; both processes have their own.
 */
object IconPack {
    /** Where the pack with the iOS icons is found that dLauncher was tested with. */
    const val PAGE = "https://github.com/SysAdminDoc/iOSIconPack/releases/latest"

    /** The package of the chosen pack, "" for the apps' own icons. */
    @Volatile
    var chosen = ""

    /** A pack is chosen, and it is there. */
    @Volatile
    var inUse = false
        private set

    private var open: Open? = null

    /** The packs on this phone: package and name. */
    fun installed(c: Context): List<Pair<String, String>> {
        val pm = c.packageManager
        val asks = listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme").map { Intent(it) } +
            Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME")
        return asks.flatMap { pm.queryIntentActivities(it, 0) }.map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }
            .map { it.packageName to it.loadLabel(pm).toString() }.sortedBy { it.second.lowercase() }
    }

    /** Something was installed or removed: the lists are read again when they are needed. */
    fun forget() {
        open = null
    }

    /** Does the coming or going of [pkg] change the icons of other apps? */
    fun turnsOn(pkg: String) = chosen.isNotEmpty() && (pkg == chosen || JOBS.any { it.isFor(pkg) })

    /** The pack and its version in one word, "" without one. */
    fun mark(c: Context) = opened(c).mark

    /** Takes over the pack of the other process; false when it is the same already, unless it shall be read [anew]. */
    fun use(c: Context, mark: String, anew: Boolean): Boolean {
        if (!anew && mark == mark(c)) return false
        chosen = mark.substringBefore('/')
        open = null
        opened(c)
        return true
    }

    /** The pack's picture for [app]; null when it keeps its own icon. */
    fun picture(c: Context, app: ComponentName, label: String): Drawable? {
        if (chosen.isEmpty()) return null
        var o = opened(c)
        if (o.res != null && app !in o.here) {
            // new since the lists were read, or only in the work profile
            open = null
            o = opened(c)
            o.here.add(app)
        }
        val res = o.res ?: return null
        return try {
            val id = res.getIdentifier(o.pick(app, label) ?: return null, "drawable", o.pkg)
            if (id == 0) null else res.getDrawableForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, null)
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    private fun opened(c: Context): Open {
        open?.let { if (it.pkg == chosen) return it }
        return read(c, chosen).also {
            open = it
            inUse = it.res != null
        }
    }

    private fun read(c: Context, pkg: String): Open {
        if (pkg.isEmpty()) return Open("", "", null, HashSet())
        val pm = c.packageManager
        return try {
            val info = pm.getPackageInfo(pkg, 0)
            val here = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .mapTo(HashSet()) { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
            Open(pkg, "$pkg/${info.lastUpdateTime}", pm.getResourcesForApplication(pkg), here).apply { read(info.longVersionCode) }
        } catch (e: Exception) {
            // it is not there any more
            Open(pkg, "", null, HashSet())
        }
    }

    /** What the pack says about the apps [here]. */
    private class Open(val pkg: String, val mark: String, val res: Resources?, val here: HashSet<ComponentName>) {
        private val exact = HashMap<ComponentName, String>()
        private val byPkg = HashMap<String, String>()
        /** The app that a picture is listed for first. */
        private val owner = HashMap<String, String>()
        /** Pictures that are listed for the apps of several makers. */
        private val shared = HashSet<String>()
        /** The pictures that are named after a job. */
        private val jobs = HashMap<Job, String>()

        fun read(version: Long) {
            val wrong = if (pkg == MISTAKEN && version <= MISTAKEN_UNTIL) MISTAKES else emptySet()
            val wanted = here.mapTo(HashSet()) { it.packageName }
            JOBS.forEach { j -> j.apps.forEach { wanted.add(it.substringBefore('/')) } }
            try {
                val x = list() ?: return
                while (true) {
                    val e = x.next()
                    if (e == XmlPullParser.END_DOCUMENT) break
                    if (e != XmlPullParser.START_TAG || x.name != "item") continue
                    val name = x.getAttributeValue(null, "drawable") ?: continue
                    val of = x.getAttributeValue(null, "component").orEmpty().substringAfter("ComponentInfo{", "").substringBefore('}')
                    val p = of.substringBefore('/')
                    if (p.isEmpty() || name in wrong) continue
                    val first = owner[name]
                    if (first == null) {
                        owner[name] = p
                        jobOf(name)?.let { jobs.putIfAbsent(it, name) }
                    } else if (maker(first) != maker(p)) shared.add(name)
                    if (p !in wanted) continue
                    byPkg.putIfAbsent(p, name)
                    ComponentName.unflattenFromString(of)?.let { exact.putIfAbsent(it, name) }
                }
            } catch (e: Exception) {
                Edge.log("the list of $pkg breaks off: $e")
            }
            // a large pack has pictures for ten thousand apps that are not here
            val used = byPkg.values + exact.values
            owner.keys.retainAll(used.toSet())
            shared.retainAll(used.toSet())
        }

        private fun list(): XmlPullParser? {
            val res = res ?: return null
            val xml = res.getIdentifier("appfilter", "xml", pkg)
            if (xml != 0) return res.getXml(xml)
            val raw = res.getIdentifier("appfilter", "raw", pkg)
            val file = if (raw != 0) res.openRawResource(raw) else res.assets.open("appfilter.xml")
            return Xml.newPullParser().apply { setInput(file, null) }
        }

        fun pick(app: ComponentName, label: String): String? {
            val listed = (exact[app] ?: byPkg[app.packageName])?.takeIf { jobOf(it) == null }
            val job = JOBS.firstOrNull { it.isFor(app) } ?: return listed?.takeIf { madeFor(app.packageName, label, it) }
            // a second gallery keeps its own icon, or nobody could tell the two apart
            if (job.apps.firstOrNull { a -> here.any { fits(a, it) } }?.let { fits(it, app) } != true) return null
            return jobs[job] ?: listed ?: job.apps.firstNotNullOfOrNull { a -> byPkg[a.substringBefore('/')]?.takeIf { jobOf(it) == null } }
        }

        private fun madeFor(app: String, label: String, name: String): Boolean {
            val first = owner[name] ?: return false
            val words = name.lowercase().split(NO_LETTERS).filter { it.length > 2 && it !in EMPTY }
            if (first == app) return name !in shared || words.isEmpty() || words.any { it in label.lowercase() || it in app.lowercase() }
            // another edition of the app that is not here itself
            return here.none { it.packageName == first } && words.any { it in label.lowercase() }
        }
    }

    /**
     * Something every phone has an app for. [names] is what the packs call its picture. [apps] are the apps that do it, the
     * phone maker's before Google's; behind a slash stands a part of the class, for packages with more than one icon.
     */
    private class Job(names: String, apps: String) {
        val names = names.split(' ')
        val apps = apps.split(' ').filter { it.isNotEmpty() }

        fun isFor(app: ComponentName) = apps.any { fits(it, app) }

        fun isFor(pkg: String) = apps.any { it.substringBefore('/') == pkg }
    }

    private fun fits(entry: String, app: ComponentName) =
        entry.substringBefore('/') == app.packageName && ('/' !in entry || app.className.contains(entry.substringAfter('/'), true))

    private val JOBS = listOf(
        Job("phone dialer telephone calls", "com.android.contacts/Dial com.android.contacts/TwelveKey com.google.android.dialer com.android.dialer com.samsung.android.dialer"),
        Job("messages message messaging imessage sms mms", "com.google.android.apps.messaging com.android.mms com.samsung.android.messaging com.android.messaging"),
        Job("contacts contact people", "com.google.android.contacts com.android.contacts com.samsung.android.app.contacts"),
        Job("safari browser", "com.mi.globalbrowser com.android.browser com.sec.android.app.sbrowser"),
        Job("camera", "com.android.camera com.google.android.GoogleCamera com.android.camera2 com.sec.android.app.camera"),
        Job("photos photo gallery", "com.miui.gallery com.sec.android.gallery3d com.google.android.apps.photos com.android.gallery3d"),
        Job("settings", "com.android.settings"),
        Job("mail email", "com.google.android.gm com.android.email com.samsung.android.email.provider"),
        Job("maps map", "com.google.android.apps.maps"),
        Job("clock alarm", "com.android.deskclock com.google.android.deskclock com.sec.android.app.clockpackage"),
        Job("weather", "com.miui.weather2 com.google.android.apps.weather com.sec.android.daemonapp"),
        Job("notes notepad", "com.miui.notes com.samsung.android.app.notes"),
        Job("calendar", "com.xiaomi.calendar com.android.calendar com.samsung.android.calendar com.google.android.calendar"),
        Job("appstore", "com.android.vending"),
        Job("facetime", ""),
        Job("music", "com.miui.player com.android.music com.sec.android.app.music com.google.android.apps.youtube.music"),
        Job("wallet", "com.google.android.apps.walletnfcrel com.samsung.android.spay"),
        Job("files filemanager fileexplorer", "com.mi.android.globalFileexplorer com.android.fileexplorer com.sec.android.app.myfiles " +
            "com.google.android.apps.nbu.files com.google.android.documentsui com.android.documentsui"),
        Job("calculator", "com.miui.calculator com.google.android.calculator com.android.calculator2 com.sec.android.app.popupcalculator"),
        Job("health", "com.mi.health com.sec.android.app.shealth com.google.android.apps.fitness"),
        Job("compass", "com.miui.compass"),
        Job("voicememos voicerecorder soundrecorder recorder", "com.android.soundrecorder com.google.android.apps.recorder com.sec.android.app.voicenote"),
    )

    /** The job a picture is named after: "ios18_messages", "ic_app_store". */
    private fun jobOf(name: String): Job? {
        val plain = name.lowercase().split('_').filter { !PREFIX.matches(it) }.joinToString("")
        return JOBS.firstOrNull { plain in it.names }
    }

    private val PREFIX = Regex("(ios|os)?\\d*|lg|tp|ic|icon|custom|apple|stock|system")
    private val NO_LETTERS = Regex("[^\\p{L}]+")
    /** Words in the names of pictures that say nothing about the app. */
    private val EMPTY = setOf("ios", "com", "org", "net", "app", "apps", "android", "google", "icon", "custom", "apple", "play")

    private fun maker(pkg: String) = pkg.split('.').take(2)

    /**
     * "iOS Icon Pack" by SysAdminDoc up to 1.2.6 has three pictures of other apps by mistake: Shortcuts for the settings, Apple
     * Music for Spotify and Safari for Google. Its sources are right since, so a later version will be too.
     */
    private const val MISTAKEN = "com.sysadmindoc.iosicons"
    private const val MISTAKEN_UNTIL = 18L
    private val MISTAKES = setOf("ios18_settings", "tp_spotify", "ios18_google_search")
}
