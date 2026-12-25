package com.therafsh.dlauncher

import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import java.io.FileOutputStream

/** The launcher's settings. */
class SettingsActivity : TablePage() {
    override fun content() {
        root.addView(text("dLauncher", 34f, label, Letters.BOLD).apply { setPadding(Ui.px(20f), Ui.px(12f), Ui.px(20f), Ui.px(12f)) })

        val role = getSystemService(RoleManager::class.java)
        val isHome = role?.isRoleHeld(RoleManager.ROLE_HOME) == true
        group(null, null) {
            row(if (isHome) "dLauncher is your Home app" else "Set as Default Home App", if (isHome) secondary else Ui.BLUE) {
                if (!isHome && role != null) startActivityForResult(role.createRequestRoleIntent(RoleManager.ROLE_HOME), 2)
            }
            val missing = Access.missing(this@SettingsActivity)
            link("Setup and Permissions", if (missing == 0) "All Set" else "$missing missing", if (missing == 0) secondary else Ui.RED) {
                setup()
            }
        }

        gestures()
        topBar()
        group(null, "Less blur, glass and motion, for a longer battery. You choose what to leave out.") {
            link("Save Battery", when (Prefs.saver) { Saver.ON -> "On"; Saver.WITH_PHONE -> "Automatic"; else -> "Off" }, secondary) {
                startActivity(Intent(this@SettingsActivity, SaverActivity::class.java))
            }
        }

        val speeds = listOf(1f to "Normal (1×)", 1.5f to "1.5× slower", 2f to "2× slower", 4f to "4× slower", 10f to "10× slower")
        group("ANIMATION SPEED", "Every spring and fade is stretched in time, so the iOS motion can be watched slowly.") {
            speeds.forEach { (v, t) -> check(t, Prefs.slowmo == v) { Prefs.slowmo = v; Motion.slowmo = v * Saver.pace; rebuild() } }
        }

        val gestures = NavKeeper.serviceOn(this)
        val own = Prefs.wallpaperMode == "system" || Prefs.wallpaperMode == "auto" && gestures
        val wallpaper = group("WALLPAPER", if (gestures) "Android does not let an app read the phone's wallpaper. The gesture service takes a picture of it instead: the home screen is empty for a moment whenever the wallpaper has changed."
            else "Without the gesture service the phone's wallpaper can only be shown as it is; glass in the dock, folders and menus then has no blur.") {
            check("The Phone's Wallpaper", own) { setWallpaper("system") }
            check("Its Colors", Prefs.wallpaperMode == "generated" || Prefs.wallpaperMode == "auto" && !own) { setWallpaper("generated") }
            check("Photo…", Prefs.wallpaperMode == "photo") {
                startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), 1)
            }
        }

        val packs = IconPack.installed(this)
        val pack = Prefs.iconPack.takeIf { p -> packs.any { it.first == p } }.orEmpty()
        group("APP ICONS", if (packs.isEmpty()) "The iOS icons come from an icon pack, a free app of its own. Get it, install it, and choose it here."
            else "Apps that the icon pack has no picture for keep their own icon.") {
            (listOf("" to "The Apps' Own") + packs).forEach { (p, t) ->
                check(t, pack == p) {
                    Prefs.iconPack = p
                    IconPack.chosen = p
                    Apps.refreshIcons()
                    rebuild()
                }
            }
            if (packs.isEmpty()) link("iOS Icon Pack", "Get", Ui.BLUE) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(IconPack.PAGE)))
                } catch (e: Exception) {
                    toast("No browser on this phone")
                }
            }
        }

        val grids = listOf(Triple(4, 6, "4 × 6 (iPhone)"), Triple(4, 5, "4 × 5"), Triple(5, 6, "5 × 6"))
        group("HOME SCREEN", null) {
            grids.forEach { (c, r, t) ->
                check(t, Prefs.cols == c && Prefs.rows == r) {
                    Prefs.cols = c
                    Prefs.rows = r
                    rebuild()
                }
            }
            switch("Show App Names", Prefs.labels) { Prefs.labels = it }
        }

        group(null, null) {
            row("Reset Home Screen Layout", Ui.RED) {
                AlertDialog.Builder(this@SettingsActivity).setTitle("Reset Home Screen?")
                    .setMessage("Your home screen goes back to its first layout. Folders are removed; apps stay installed.")
                    .setPositiveButton("Reset") { _, _ -> Prefs.requestReset(); toast("Home Screen will be reset") }
                    .setNegativeButton("Cancel", null).show()
            }
        }

        group(null, "Install new versions from here, not from a file manager: then Android leaves the gesture service on.") {
            row("Install New Version…", Ui.BLUE) { update() }
        }

        root.addView(text("Springs, materials and geometry were measured from iOS 26.5 SpringBoard.\nVersion " +
            packageManager.getPackageInfo(packageName, 0).versionName, 13f, secondary, Letters.REGULAR).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.px(24f), Ui.px(24f), Ui.px(24f), 0)
        })
        if (page?.scrollY == 0 && intent.getStringExtra("section") == "wallpaper") page?.let { p ->
            intent.removeExtra("section")
            p.post { p.smoothScrollTo(0, wallpaper.top - Ui.px(24f)) }
        }
    }

    private fun gestures() {
        val on = NavKeeper.serviceOn(this)
        group("IPHONE GESTURES", "Swipe up from the bottom edge to go home, hold for the app switcher, swipe along the edge " +
            "to the app beside, swipe in from a side to go back.") {
            if (NavKeeper.allowed(this@SettingsActivity)) {
                switch("iPhone Gestures", on) { if (it) NavKeeper.service(this@SettingsActivity, true) else leave() }
                if (on && NavKeeper.isXiaomi(this@SettingsActivity)) switch("Hide the Bottom Buttons", Prefs.noButtons) {
                    Prefs.noButtons = it
                    Gestures.config()
                }
                if (on) switch("Arrow When Going Back", Prefs.backHint) {
                    Prefs.backHint = it
                    Gestures.config()
                }
            } else if (on) row("Gestures are on", secondary) { Access.openService(this@SettingsActivity) }
            else row("Set Up…", Ui.BLUE) { setup() }
        }
        group(null, "An app that you throw out of the app switcher ends, its music too. With this off it only loses its card and goes on in the background.") {
            if (Access.given(this@SettingsActivity, Access.CLOSING)) switch("Really Close Apps", Prefs.closing) {
                Prefs.closing = it
                Gestures.config()
            } else link("Really Close Apps", "Not allowed yet", Ui.RED) { setup() }
        }
    }

    private fun leave() {
        if (Gestures.bare == true) toast("One moment…")
        Gestures.leave(applicationContext) { signs ->
            if (!signs) toast("The phone's own clock comes back after a restart")
            if (!isDestroyed) rebuild()
        }
    }

    /** The top of the screen: always offered, with what it still waits for. */
    private fun topBar() {
        if (!Access.topPossible) return
        val serves = NavKeeper.serviceOn(this)
        val reads = Notices.granted(this)
        val writes = Settings.System.canWrite(this)
        // what is fine needs no row; it stands on the setup page
        fun Group.needs() {
            if (!serves) row("Needs the iPhone Gestures", secondary) {}
            if (!reads) row("Allow Notification Access…", Ui.BLUE) { Access.openNotices(this@SettingsActivity) }
        }
        group("TOP OF THE SCREEN (TRIAL)", "The black island round the camera, with the music and the charging in it. Without it everything else stays.") {
            switch("Dynamic Island", Prefs.island) {
                Prefs.island = it
                Gestures.config()
                rebuild()
            }
            if (Prefs.island) {
                link("Size and Position", if (Prefs.shape == Shape()) "iPhone" else "Custom", secondary) {
                    startActivity(Intent(this@SettingsActivity, IslandActivity::class.java))
                }
                needs()
            }
        }
        group(null, "The iPhone's clock and icons, Control Center (pull down at the top right), Notification Center (anywhere else at the top) and " +
            "its banners for new notifications. Without it the phone's own come back.") {
            switch("iPhone Top Bar", Prefs.top) {
                Prefs.top = it
                Gestures.config()
                rebuild()
            }
            if (Prefs.top) {
                if (!Prefs.island) needs()
                if (!writes) row("Allow Changing Brightness and Rotation…", Ui.BLUE) { Access.openSystem(this@SettingsActivity) }
                Gestures.bare?.let { bare ->
                    if (!bare && !NavKeeper.isHome(this@SettingsActivity)) row("The phone's own clock goes when dLauncher is your Home app", secondary) {}
                    else if (Gestures.bar != null && NavKeeper.allowed(this@SettingsActivity) && Access.developer(this@SettingsActivity)) signs(bare)
                    else row(if (bare) "The phone's own clock and icons are hidden" else "Hide the Phone's Own Clock and Icons…", if (bare) secondary else Ui.BLUE) { setup() }
                    if (bare) switch("Battery Percentage", Prefs.percent) {
                        Prefs.percent = it
                        Gestures.config()
                    }
                }
            } else if (Gestures.bare == true) row("Bring the Phone's Own Clock and Icons Back…", Ui.RED) {
                // after a pairing it happens by itself, unless there was no Wi-Fi
                if (BarKeeper.mustPair(Gestures.bar)) setup() else Gestures.signs(false)
            }
        }
    }

    /** Without a computer, over the phone's own wireless debugging, see [BarKeeper]. */
    private fun Group.signs(bare: Boolean) {
        val state = Gestures.bar
        switch("Hide the Phone's Clock and Icons", bare) { if (BarKeeper.mustPair(state)) pair(it) else Gestures.signs(it) }
        when (state) {
            BarKeeper.WORKING -> "One moment…"
            BarKeeper.NO_WIFI -> "Waits for Wi-Fi. After a restart the phone's own are back in any case."
            BarKeeper.ASKING -> "Allow wireless debugging on this network"
            BarKeeper.FAILED -> "Did not work. Is Wi-Fi on?"
            BarKeeper.FORGOTTEN -> "Not paired with this phone any more"
            BarKeeper.REFUSED -> "The phone did not give all permissions, see Setup and Permissions"
            else -> null
        }?.let { add(text(it, 15f, secondary, Letters.REGULAR).apply { setPadding(Ui.px(16f), Ui.px(12f), Ui.px(16f), Ui.px(12f)) }) }
        if (state == BarKeeper.FORGOTTEN) row("Pair Again…", Ui.BLUE) { pair(bare) }
        if (!BarKeeper.mustPair(state)) switch("Never Forget the Pairing", BarKeeper.forGood(this@SettingsActivity)) { if (it) keepPairing() else BarKeeper.forGood(this@SettingsActivity, false) }
    }

    private fun pair(hide: Boolean) = AlertDialog.Builder(this).setTitle("Pair Once")
        .setMessage("Android takes this command only over debugging. Be on a Wi-Fi network you trust.\n\n1. On the page that opens, turn on Wireless debugging and allow the network, best with “Always allow”.\n" +
            "2. Tap “Pair device with pairing code”.\n3. Type its six digits on the pad that comes at the top.\n\nFrom then on dLauncher turns wireless debugging on for a few seconds when it needs it, after every restart.")
        .setPositiveButton("Continue") { _, _ ->
            Gestures.pair(hide)
            Access.openWireless(this)
        }
        .setNegativeButton("Cancel") { _, _ -> rebuild() }
        .setOnCancelListener { rebuild() }.show()

    private fun keepPairing() = AlertDialog.Builder(this).setTitle("Never Forget?")
        .setMessage("Android forgets a pairing after seven days, and it has to be done again then. This turns that off for everything that may debug this phone, also for computers you have allowed.")
        .setPositiveButton("Never Forget") { _, _ -> BarKeeper.forGood(this, true) }
        .setNegativeButton("Cancel") { _, _ -> rebuild() }
        .setOnCancelListener { rebuild() }.show()

    private fun setup() = startActivity(Intent(this, SetupActivity::class.java))

    /** First Android has to allow dLauncher to install anything, once. */
    @Suppress("DEPRECATION")
    private fun update() = try {
        if (packageManager.canRequestPackageInstalls()) chooseUpdate()
        else startActivityForResult(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)), 3)
    } catch (e: Exception) {
        toast("Allow dLauncher to install unknown apps in the phone's Settings")
    }

    /** Every kind of file: some apps do not say that theirs is an app. */
    @Suppress("DEPRECATION")
    private fun chooseUpdate() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 4)

    private fun rebuild() = build()

    private val main = Handler(Looper.getMainLooper())

    /** The gesture service looks at the phone's status bar, and its answer may change the page. */
    private val look = object : Runnable {
        private var was: Any? = null
        private fun state() = Triple(Gestures.bare, Gestures.bar, NavKeeper.serviceOn(this@SettingsActivity))
        override fun run() {
            Gestures.look()
            val now = state()
            // the page has just been built for the first one
            val new = was != null && now != was
            was = now
            if (new) rebuild()
            main.postDelayed(this, 1000)
        }
    }

    override fun onResume() {
        super.onResume()
        Gestures.check()
        main.post(look)
    }

    override fun onPause() {
        main.removeCallbacks(look)
        super.onPause()
    }

    private fun setWallpaper(mode: String) {
        // chosen once more: a new picture of it
        if (mode == "system") WallpaperCopy.forget()
        Prefs.wallpaperMode = mode
        Prefs.wallpaperVersion = Prefs.wallpaperVersion + 1
        rebuild()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            Thread {
                try {
                    val dm = resources.displayMetrics
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    var sample = 1
                    while (opts.outWidth / (sample * 2) >= dm.widthPixels && opts.outHeight / (sample * 2) >= dm.heightPixels) sample *= 2
                    val bmp = contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                    } ?: throw IllegalStateException()
                    FileOutputStream(Wallpaper.file(this)).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    runOnUiThread { setWallpaper("photo") }
                } catch (e: Exception) {
                    runOnUiThread { toast("Couldn't use that picture") }
                }
            }.start()
        } else if (requestCode == 2) rebuild()
        else if (requestCode == 3) {
            if (packageManager.canRequestPackageInstalls()) chooseUpdate()
        } else if (requestCode == 4 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            Thread {
                val wrong = Updater.install(applicationContext, uri)
                if (wrong != null) runOnUiThread { toast(wrong) }
            }.start()
        }
    }
}
