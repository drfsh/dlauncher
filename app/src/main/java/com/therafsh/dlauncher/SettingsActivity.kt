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

        val speeds = listOf(1f to "Normal (1×)", 1.5f to "1.5× slower", 2f to "2× slower", 4f to "4× slower", 10f to "10× slower")
        group("ANIMATION SPEED", "Every spring and fade is stretched in time, so the iOS motion can be watched slowly.") {
            speeds.forEach { (v, t) -> check(t, Prefs.slowmo == v) { Prefs.slowmo = v; Motion.slowmo = v; rebuild() } }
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
            row(if (on) "Gestures are on" else "Turn On in Accessibility…", if (on) secondary else Ui.BLUE) { Access.openService(this@SettingsActivity) }
        }
    }

    /** The top of the screen: always offered, with what it still waits for. */
    private fun topBar() {
        if (!Access.topPossible) return
        val serves = NavKeeper.serviceOn(this)
        val reads = Notices.granted(this)
        val writes = Settings.System.canWrite(this)
        group("TOP BAR AND NOTIFICATIONS (TRIAL)", "Pull down on the right of the island for Control Center, anywhere else for Notification Center. While this is on, " +
            "new notifications come as the iPhone's banner instead of the phone's own.") {
            switch("Dynamic Island", Prefs.top) {
                Prefs.top = it
                Gestures.config()
                rebuild()
            }
            if (Prefs.top) {
                if (!serves) row("Turn On the Gesture Service…", Ui.BLUE) { Access.openService(this@SettingsActivity) }
                row(if (reads) "Notifications can be shown" else "Allow Notification Access…", if (reads) secondary else Ui.BLUE) {
                    Access.openNotices(this@SettingsActivity)
                }
                row(if (writes) "Brightness and rotation can be changed" else "Allow Changing Brightness and Rotation…", if (writes) secondary else Ui.BLUE) {
                    Access.openSystem(this@SettingsActivity)
                }
                Gestures.bare?.let { bare ->
                    row(if (bare) "The phone's own clock and icons are hidden" else "Hide the Phone's Own Clock and Icons…", if (bare) secondary else Ui.BLUE) { setup() }
                    if (bare) switch("Battery Percentage", Prefs.percent) {
                        Prefs.percent = it
                        Gestures.config()
                    }
                }
            } else if (Gestures.bare == true) row("Bring the Phone's Own Clock and Icons Back…", Ui.RED) { setup() }
        }
    }

    private fun setup() = startActivity(Intent(this, SetupActivity::class.java))

    private fun rebuild() = build()

    private val main = Handler(Looper.getMainLooper())

    /** The gesture service looks at the phone's status bar, and its answer may change the page. */
    private val look = object : Runnable {
        private var was = Gestures.bare
        override fun run() {
            Gestures.look()
            if (Gestures.bare != was) {
                was = Gestures.bare
                rebuild()
            }
            main.postDelayed(this, 1000)
        }
    }

    override fun onResume() {
        super.onResume()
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
    }
}
