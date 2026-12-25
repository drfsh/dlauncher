package com.therafsh.dlauncher

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.provider.Settings
import android.telecom.TelecomManager

/**
 * Ends an app whose card was thrown out of the switcher. As on the iPhone everything it does stops, its music too, but its
 * alarms still ring and its messages still arrive.
 *
 * Since Android 14 an app may not end another one: killBackgroundProcesses only reaches the caller itself. One way is left. When
 * an app becomes the "debug app" of the developer options the system ends it first, and does not mark it as stopped, which
 * would silence it. That needs a permission that only adb can give, once, see [SetupService]:
 *
 *     adb shell pm grant com.therafsh.dlauncher android.permission.SET_DEBUG_APP
 */
object Closer {
    const val PERMISSION = "android.permission.SET_DEBUG_APP"
    private const val SETTINGS = "com.android.settings"
    private const val MANAGER = "android.app.IActivityManager"

    private val setDebugApp by lazy { Framework.number("L${MANAGER.replace('.', '/')}\$Stub;", "TRANSACTION_setDebugApp") }

    /** The user's choice; without it an app that is thrown away only loses its card. */
    @Volatile var wanted = true

    /** Does an app that is thrown away really end on this phone? */
    fun allowed(c: Context) = c.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** The old way only reaches apps in the background, and one that was in front a moment ago is not there yet. */
    fun delay(c: Context) = if (allowed(c)) 0L else 600L

    /** Takes a moment: not for the thread that draws. */
    fun close(c: Context, pkg: String) {
        val am = c.getSystemService(ActivityManager::class.java)
        try {
            when {
                // the page of our own settings; the launcher and the gestures live in the same app
                pkg == c.packageName -> am.appTasks.filter { it.taskInfo?.baseIntent?.component?.className == SettingsActivity::class.java.name }
                    .forEach { it.finishAndRemoveTask() }
                !wanted -> Edge.log("$pkg goes on, closing is off")
                needed(c, pkg) -> Edge.log("$pkg goes on, the phone needs it")
                allowed(c) -> {
                    debugApp(pkg)
                    // and then nobody is it any more, or the app would start as one the next time
                    debugApp(null)
                    Edge.log("closed $pkg")
                }
                else -> am.killBackgroundProcesses(pkg)
            }
        } catch (e: Exception) {
            Edge.log("cannot close $pkg: ${e.cause ?: e}")
        }
    }

    /**
     * What `adb shell am set-debug-app` does. The command itself is only for computers, on phones with newer security updates; the
     * call behind it goes by the permission.
     */
    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun debugApp(pkg: String?) {
        val number = checkNotNull(setDebugApp) { "this phone does not tell how" }
        val system = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "activity") as IBinder
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(MANAGER)
            data.writeString(pkg)
            // it does not wait for a debugger, and it is over when the phone restarts
            data.writeInt(0)
            data.writeInt(0)
            system.transact(number, data, reply, 0)
            reply.readException()
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    /**
     * On the iPhone a keyboard or a VPN is a program beside its app and goes on without it. Here it would stop with the app, and
     * some of these the system does not even start again: the assistant would be gone until the phone restarts.
     */
    private fun needed(c: Context, pkg: String): Boolean {
        val pm = c.packageManager
        fun named(key: String) = Settings.Secure.getString(c.contentResolver, key).orEmpty().split(':').any { it.startsWith("$pkg/") }
        return asked {
            val app = pm.getApplicationInfo(pkg, 0)
            // parts of the system itself: the menu of the SIM card lives inside the telephone and would take the line with it
            app.flags and ApplicationInfo.FLAG_PERSISTENT != 0 || pkg != SETTINGS && app.uid % 100_000 < Process.FIRST_APPLICATION_UID
        } || asked { named(Settings.Secure.DEFAULT_INPUT_METHOD) }
            || asked { named(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) }
            || asked { named("voice_interaction_service") }
            // it has to ring, also on phones that do not let an ended app start again by itself
            || asked { c.getSystemService(AlarmManager::class.java).nextAlarmClock?.showIntent?.creatorPackage == pkg }
            || asked { WallpaperManager.getInstance(c).wallpaperInfo?.packageName == pkg }
            || asked {
                c.getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL &&
                    c.getSystemService(TelecomManager::class.java)?.defaultDialerPackage == pkg
            } || asked {
                val net = c.getSystemService(ConnectivityManager::class.java)
                @Suppress("DEPRECATION")
                net.allNetworks.any { net.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true } &&
                    pm.queryIntentServices(Intent(VpnService.SERVICE_INTERFACE).setPackage(pkg), 0).isNotEmpty()
            }
    }

    /** A phone that does not answer one of these questions must not keep every app from being closed. */
    private inline fun asked(question: () -> Boolean) = try {
        question()
    } catch (e: Exception) {
        Edge.log("not known: $e")
        false
    }
}
