package com.therafsh.dlauncher

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.widget.Toast

/**
 * What the phone has to allow dLauncher. Two of these things Android takes only over adb: [on] and [off] are the
 * commands for a computer, [grants] are those that dLauncher gives the phone itself once it is paired ([AdbHere]). Whoever takes a permission back gets back with the same command what dLauncher did with it, for
 * without the permission it could not do that itself: a phone with neither its buttons nor our gestures is hard to use.
 */
object Access {
    const val BUTTONS = Manifest.permission.WRITE_SECURE_SETTINGS
    const val CLOSING = Closer.PERMISSION

    /** What the top bar has changed with the permission, see [Popups]. */
    private const val POPUPS_BACK = "settings put global heads_up_notifications_enabled 1"
    /**
     * Android's own way to empty the status bar: the apps keep their room for it, and nothing lies over them. No app is
     * allowed to ask for it, only adb ([BarKeeper], or a computer), and the phone forgets it when it starts again.
     */
    const val BAR_OFF = "cmd statusbar send-disable-flag clock system-icons notification-icons"
    const val BAR_BACK = "cmd statusbar send-disable-flag none"
    /** HyperOS's switch "Background autostart" */
    private const val AUTOSTART = 10008
    private const val FALLBACK = "com.android.settings"

    fun given(c: Context, permission: String) = c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** The iPhone's island, Control Center and Notification Center need Android 13. */
    val topPossible get() = Build.VERSION.SDK_INT >= 33

    /** May a computer give commands? */
    fun debugging(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1

    /** The phone's own status bar can be looked at from Android 14 on, and only then ours may take its place. */
    val barPossible get() = Build.VERSION.SDK_INT >= 34

    /**
     * How many of the things are missing that dLauncher cannot do without; for the top bar only while that is on. Whose clock stands
     * there is a matter of taste, with a switch of its own.
     */
    fun missing(c: Context): Int = listOfNotNull(
        NavKeeper.serviceOn(c),
        NavKeeper.isHome(c),
        given(c, BUTTONS).takeIf { NavKeeper.isXiaomi(c) },
        given(c, CLOSING).takeIf { Prefs.closing },
        autostart(c),
        Notices.granted(c).takeIf { topPossible && (Prefs.top || Prefs.island) },
        Settings.System.canWrite(c).takeIf { topPossible && Prefs.top },
    ).count { !it }

    /** Changes when anything on the page about it does. */
    fun state(c: Context) = listOf(
        NavKeeper.serviceOn(c), NavKeeper.isHome(c), given(c, BUTTONS), given(c, CLOSING), autostart(c), Notices.granted(c), Settings.System.canWrite(c), developer(c), Gestures.bare,
    ).toString()

    /** May the system start dLauncher's service again by itself? Null where there is no such switch, or it cannot be read. */
    @SuppressLint("DiscouragedPrivateApi")
    fun autostart(c: Context): Boolean? = if (!NavKeeper.isXiaomi(c)) null else try {
        val number = Int::class.javaPrimitiveType
        AppOpsManager::class.java.getMethod("checkOpNoThrow", number, number, String::class.java)
            .invoke(c.getSystemService(AppOpsManager::class.java), AUTOSTART, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        null
    }

    /** Are the developer options there at all? */
    fun developer(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0

    // ---- commands for the computer ------------------------------------------------------------------------

    fun on(c: Context, permission: String) = shell(listOf("pm grant ${c.packageName} $permission"))

    fun allOn(c: Context) = shell(permissions(c) + listOfNotNull(BAR_OFF.takeIf { barPossible && Prefs.top }))

    private fun permissions(c: Context) = listOfNotNull(
        "pm grant ${c.packageName} $BUTTONS",
        "pm grant ${c.packageName} $CLOSING",
        "cmd appops set ${c.packageName} $AUTOSTART allow".takeIf { NavKeeper.isXiaomi(c) },
    )

    /** What dLauncher tells the phone's own adb when it sets itself up; for the top bar only while that is on. */
    fun grants(c: Context) = permissions(c) + listOfNotNull(
        "cmd appops set ${c.packageName} WRITE_SETTINGS allow".takeIf { topPossible && Prefs.top },
        "cmd notification allow_listener ${Notices.name(c).flattenToShortString()}".takeIf { topPossible && (Prefs.top || Prefs.island) },
    )

    fun barOn() = shell(listOf(BAR_OFF))

    fun barBack() = shell(listOf(BAR_BACK))

    fun off(c: Context, permission: String) = shell(listOfNotNull(
        "pm revoke ${c.packageName} $permission",
        POPUPS_BACK.takeIf { permission == BUTTONS },
        // with another home app the phone has its own gestures, and they stay; the phone looks itself, for the command may be an old copy
        "cmd package resolve-activity -a ${Intent.ACTION_MAIN} -c ${Intent.CATEGORY_HOME} | grep -q ${c.packageName} && settings put global ${NavKeeper.FULL} 0"
            .takeIf { permission == BUTTONS && NavKeeper.isXiaomi(c) },
    ))

    /** The home app that came with the phone, as (its name, how a command calls it). */
    fun oldHome(c: Context): Pair<String, String>? {
        val pm = c.packageManager
        val a = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo }.filter { it.packageName != c.packageName && it.packageName != FALLBACK }
            .maxByOrNull { if (it.applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) 1 else 0 } ?: return null
        return a.applicationInfo.loadLabel(pm).toString() to "${a.packageName}/${a.name}"
    }

    /** The phone as it was before dLauncher, which stays installed. An app that is stopped also loses its accessibility service. */
    fun allOff(c: Context) = shell(listOfNotNull(
        oldHome(c)?.let { "cmd package set-home-activity ${it.second}" },
        // while it may read notifications Android starts it again at once
        "cmd notification disallow_listener ${Notices.name(c).flattenToShortString()}".takeIf { topPossible },
        "cmd appops set ${c.packageName} WRITE_SETTINGS default".takeIf { topPossible },
        "cmd appops set ${c.packageName} $AUTOSTART ignore".takeIf { NavKeeper.isXiaomi(c) },
        "am force-stop ${c.packageName}",
        "pm revoke ${c.packageName} $BUTTONS",
        "pm revoke ${c.packageName} $CLOSING",
        POPUPS_BACK,
        BAR_BACK.takeIf { barPossible },
        // HyperOS looks at the new home app first, then it gets its gestures back
        "sleep 1; settings put secure ${NavKeeper.MODE} 2; settings put global ${NavKeeper.FULL} 1".takeIf { NavKeeper.isXiaomi(c) },
    ))

    private fun shell(parts: List<String>) = parts.joinToString("; ").let { if (';' in it) "adb shell \"$it\"" else "adb shell $it" }

    // ---- pages of the phone's own settings -----------------------------------------------------------------

    fun openService(a: Activity) = open(a, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    fun openHome(a: Activity) = open(a, Intent(Settings.ACTION_HOME_SETTINGS))

    fun openNotices(a: Activity) = open(a, Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, Notices.name(a).flattenToString()), Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))

    fun openSystem(a: Activity) = open(a, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, us(a)), Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS))

    fun openInfo(a: Activity) = open(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, us(a)))

    /** HyperOS's list of the apps that may start by themselves; the same switch is on the app's own page. */
    fun openAutostart(a: Activity) = open(a, Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, us(a)))

    /** The phone's page for wireless debugging, by the way of its tile in Quick Settings; it has no other address. */
    fun openWireless(a: Activity) = open(a,
        Intent("android.service.quicksettings.action.QS_TILE_PREFERENCES").setPackage(FALLBACK)
            .putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(FALLBACK, "$FALLBACK.development.qstile.DevelopmentTiles\$WirelessDebugging")),
        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).putExtra(":settings:fragment_args_key", "toggle_adb_wireless"))

    fun openDeveloper(a: Activity) = open(a, Intent(if (developer(a)) Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS else Settings.ACTION_DEVICE_INFO_SETTINGS))

    private fun us(a: Activity) = Uri.fromParts("package", a.packageName, null)

    /** The first of these pages that the phone has. */
    private fun open(a: Activity, vararg pages: Intent) {
        for (i in pages) try {
            a.startActivity(i)
            return
        } catch (e: Exception) {
            Edge.log("no page for ${i.action}")
        }
        Toast.makeText(a, "Open the phone's Settings", Toast.LENGTH_SHORT).show()
    }
}
