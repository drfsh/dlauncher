package com.therafsh.dlauncher

import android.app.ActivityOptions
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.window.SplashScreen
import kotlin.math.roundToInt

/**
 * Log lines of the gesture process. They name apps, so they stay silent until a computer asks:
 * adb shell setprop log.tag.dl.gesture DEBUG   (what happens)
 * adb shell setprop log.tag.dl.frames DEBUG    (how evenly each motion went)
 * adb shell setprop log.tag.dl.frames VERBOSE  (the numbers of every drawn frame; this alone costs some smoothness)
 */
object Edge {
    private const val TAG = "dl.gesture"
    private const val FRAMES = "dl.frames"

    val frames: Boolean get() = Log.isLoggable(FRAMES, Log.VERBOSE)
    val paces: Boolean get() = Log.isLoggable(FRAMES, Log.DEBUG)

    fun log(s: String) {
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "${SystemClock.uptimeMillis()} $s")
    }

    fun frame(s: String) {
        Log.v(FRAMES, s)
    }

    fun pace(s: String) {
        Log.d(FRAMES, s)
    }

    /**
     * How apps and the launcher start under the stage. Android moves a whole task even when it is told to use no
     * animation, for half a second, longer than the stage is there. Growing from the full screen to the full screen
     * moves nothing. [v] is any view of a window as large as the screen.
     */
    fun still(v: View): ActivityOptions = v.resources.displayMetrics.let { m ->
        noIcon(ActivityOptions.makeScaleUpAnimation(v, 0, 0, maxOf(v.width, m.widthPixels), maxOf(v.height, m.heightPixels)))
    }

    /** While an app starts Android shows its own icon, which is another one than the icon pack's: then none, as on the iPhone. */
    val startsBare get() = Build.VERSION.SDK_INT >= 33 && IconPack.inUse

    fun noIcon(o: ActivityOptions) = o.apply {
        if (startsBare) setSplashScreenStyle(SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR)
    }
}

/**
 * How evenly the stage moves, one line for each motion: when it began, what happened, and for every frame how many
 * refreshes of the screen it took (a point for one). Written down after the motion, so it does not slow it.
 */
class Pace {
    private val at = LongArray(3000)
    private val what = Array(3000) { "" }
    private var n = 0

    fun add(now: Long, mode: String) {
        if (n == at.size) return
        at[n] = now
        what[n++] = mode
    }

    fun tell(refresh: Float) {
        if (n > 3) {
            val b = StringBuilder("P %.3f ".format(at[0] / 1e9))
            for (i in 0 until n) if (i == 0 || what[i] != what[i - 1]) b.append(if (i == 0) "" else ">").append(what[i])
            b.append(" $n ")
            for (i in 1 until n) {
                val k = ((at[i] - at[i - 1]) / 1e9 * refresh).roundToInt()
                b.append(if (k <= 1) '.' else if (k < 10) '0' + k else '#')
            }
            Edge.pace(b.toString())
        }
        n = 0
    }
}
