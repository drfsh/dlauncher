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

    /** The iPhone's island, Control Center and Notification Center at the top of the screen; still a trial. */
    var top: Boolean
        get() = sp.getBoolean("top", false)
        set(v) = sp.edit().putBoolean("top", v).apply()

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
