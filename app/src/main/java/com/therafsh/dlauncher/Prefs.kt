package com.therafsh.dlauncher

import android.content.Context
import android.content.SharedPreferences

object Prefs {
    lateinit var sp: SharedPreferences
        private set

    fun init(c: Context) {
        if (!::sp.isInitialized) sp = c.applicationContext.getSharedPreferences("dlauncher", Context.MODE_PRIVATE)
    }

    var cols: Int
        get() = sp.getInt("cols", 4)
        set(v) = sp.edit().putInt("cols", v).apply()
    var rows: Int
        get() = sp.getInt("rows", 6)
        set(v) = sp.edit().putInt("rows", v).apply()
    var labels: Boolean
        get() = sp.getBoolean("labels", true)
        set(v) = sp.edit().putBoolean("labels", v).apply()

    /** The package of the icon pack in use, "" for the apps' own icons. */
    var iconPack: String
        get() = sp.getString("icon_pack", "") ?: ""
        set(v) = sp.edit().putString("icon_pack", v).apply()

    /** The language of the setup page. */
    var guide: String
        get() = sp.getString("guide", "fa") ?: "fa"
        set(v) = sp.edit().putString("guide", v).apply()

    /** 1 = real speed, 4 = four times slower (to study the motion). */
    var slowmo: Float
        get() = sp.getFloat("slowmo", 1f)
        set(v) = sp.edit().putFloat("slowmo", v).apply()

    /** The iPhone's clock and icons, Control Center and Notification Center at the top of the screen; still a trial. */
    var top: Boolean
        get() = sp.getBoolean("top", false)
        // the island must not go along, see there
        set(v) = sp.edit().putBoolean("island", island).putBoolean("top", v).apply()

    /** The black island round the camera, with or without the rest. Up to 0.7 there was one switch for both. */
    var island: Boolean
        get() = sp.getBoolean("island", top)
        set(v) = sp.edit().putBoolean("island", v).apply()
    var shape: Shape
        get() = Shape(sp.getFloat("island_w", TopBar.WIDE), sp.getFloat("island_h", TopBar.HIGH), sp.getFloat("island_x", 0f), sp.getFloat("island_y", 0f))
        set(v) = sp.edit().putFloat("island_w", v.w).putFloat("island_h", v.h).putFloat("island_x", v.x).putFloat("island_y", v.y).apply()

    /** The round arrow that comes with the finger when it swipes in from a side, see [BackHint]. */
    var backHint: Boolean
        get() = sp.getBoolean("back_hint", true)
        set(v) = sp.edit().putBoolean("back_hint", v).apply()

    /** An app that is thrown out of the switcher really ends, see [Closer]. */
    var closing: Boolean
        get() = sp.getBoolean("closing", true)
        set(v) = sp.edit().putBoolean("closing", v).apply()

    /** [Saver.OFF], [Saver.ON] or [Saver.WITH_PHONE]. */
    var saver: Int
        get() = sp.getInt("saver", Saver.OFF)
        set(v) = sp.edit().putInt("saver", v).apply()
    /** What is left out then, the bits of [Saver]. */
    var saverParts: Int
        get() = sp.getInt("saver_parts", Saver.ALL)
        set(v) = sp.edit().putInt("saver_parts", v).apply()

    /** HyperOS's three buttons at the bottom stay away while the gestures are on. */
    var noButtons: Boolean
        get() = sp.getBoolean("no_buttons", true)
        set(v) = sp.edit().putBoolean("no_buttons", v).apply()

    /** [SetupService] has paired dLauncher, and the gesture process does not know it yet: 1, or 2 when the phone's own signs are hidden as well. */
    var paired: Int
        get() = sp.getInt("paired", 0)
        set(v) = sp.edit().putInt("paired", v).apply()

    /** The battery beside the island shows its number. */
    var percent: Boolean
        get() = sp.getBoolean("percent", true)
        set(v) = sp.edit().putBoolean("percent", v).apply()

    /** "system" (the phone's own), "generated" (from its colours), "photo", or "auto": generated until there is a picture of the phone's own. */
    var wallpaperMode: String
        get() = sp.getString("wallpaper_mode", "auto") ?: "auto"
        set(v) = sp.edit().putString("wallpaper_mode", v).apply()
    var wallpaperVersion: Int
        get() = sp.getInt("wallpaper_version", 0)
        set(v) = sp.edit().putInt("wallpaper_version", v).apply()

    /** The gesture service was taken off the phone's list and has to go back there; written at once. */
    var renewing: Boolean
        get() = sp.getBoolean("renewing", false)
        set(v) { sp.edit().putBoolean("renewing", v).commit() }

    /** How high the keyboard was last time, so Spotlight's field can go straight to its place. */
    var keyboard: Int
        get() = sp.getInt("keyboard", 0)
        set(v) = sp.edit().putInt("keyboard", v).apply()

    var layoutJson: String?
        get() = sp.getString("layout", null)
        set(v) = sp.edit().putString("layout", v).apply()
    var historyJson: String?
        get() = sp.getString("history", null)
        set(v) = sp.edit().putString("history", v).apply()

    fun requestReset() = sp.edit().putLong("reset", System.currentTimeMillis()).apply()
}
