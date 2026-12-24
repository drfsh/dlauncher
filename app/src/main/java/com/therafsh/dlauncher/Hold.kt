package com.therafsh.dlauncher

import android.os.SystemClock

/**
 * A finger resting on an icon, as on the iPhone: after a fifth of a second the icon starts to grow under it ([soon] there
 * may be a menu, and [grew] says how large the icon is), a little later it is [sure] to be a long press, and then the menu [open]s, at the latest when the
 * finger goes up. The times are those of the finger, so slow motion does not stretch them.
 */
class Hold(private val soon: () -> Unit, private val grew: (Float) -> Unit, private val sure: () -> Unit, private val open: () -> Unit) {
    /** Whatever the finger does now, it will not be a tap any more. */
    var certain = false
        private set
    /** The menu is there. */
    var opened = false
        private set
    private var waiting = false
    private var told = false
    private var since = 0L
    private val back = Spring(1f, 1f, 0.3f).also {
        it.precision = 0.001f
        it.onUpdate = grew
    }
    private val tick: (Float) -> Unit = { step() }

    val size get() = back.value

    fun down() {
        leave()
        since = SystemClock.uptimeMillis()
        waiting = true
        told = false
        Motion.addTicker(tick)
    }

    private fun step() {
        val t = (SystemClock.uptimeMillis() - since) / 1000f
        val s = IosSpec.held(t)
        if (s > 1f && !told) {
            told = true
            soon()
        }
        if (s > back.value || certain) back.snapTo(s)
        if (!certain && t >= IosSpec.HOLD_SURE_S) {
            certain = true
            sure()
        }
        if (t >= IosSpec.HOLD_MENU_S) show()
    }

    private fun stop() {
        if (waiting) Motion.removeTicker(tick)
        waiting = false
    }

    private fun show() {
        stop()
        opened = true
        open()
        // the menu has its own picture of the icon
        back.snapTo(1f)
    }

    /** The finger is up; true: it was no tap. */
    fun up(): Boolean {
        if (waiting && certain) show()
        else if (waiting) cancel()
        return certain
    }

    /** The finger moves away. */
    fun cancel() {
        stop()
        if (!opened && back.value != 1f) back.animateTo(1f)
    }

    /** All over: another touch, or someone else shows the icon from now on. */
    fun leave() {
        stop()
        certain = false
        opened = false
        back.snapTo(1f)
    }
}
