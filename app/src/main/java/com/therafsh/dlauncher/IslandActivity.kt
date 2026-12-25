package com.therafsh.dlauncher

import kotlin.math.roundToInt

/** How large the island is and where. The one at the top of the screen follows the finger. */
class IslandActivity : TablePage() {
    override fun content() {
        root.addView(text("Dynamic Island", 34f, label, Letters.BOLD).apply { setPadding(Ui.px(20f), Ui.px(12f), Ui.px(20f), Ui.px(12f)) })
        val q = Prefs.shape
        group("SIZE", "With music or while charging it is wider than this, as on the iPhone.") {
            slider("Width", 60, 300, q.w.roundToInt()) { v, last -> wear(last) { it.copy(w = v.toFloat()) } }
            slider("Height", 20, 60, q.h.roundToInt()) { v, last -> wear(last) { it.copy(h = v.toFloat()) } }
        }
        group("POSITION", "Counted from the camera. The clock and the icons keep their line and give way to the island at the sides.") {
            slider("Left and Right", -135, 135, q.x.roundToInt()) { v, last -> wear(last) { it.copy(x = v.toFloat()) } }
            slider("Up and Down", -20, 40, q.y.roundToInt()) { v, last -> wear(last) { it.copy(y = v.toFloat()) } }
        }
        group(null, if (Gestures.on) "The island at the top of the screen changes at once." else "The island comes when the iPhone Gestures are on.") {
            row("As on the iPhone", Ui.BLUE) {
                now = Shape()
                Prefs.shape = now
                Gestures.config()
                build()
            }
        }
    }

    private var now = Shape()

    override fun onResume() {
        super.onResume()
        now = Prefs.shape
    }

    private fun wear(last: Boolean, change: (Shape) -> Shape) {
        now = change(now)
        if (last) {
            Prefs.shape = now
            Gestures.config()
        } else Gestures.shape(now)
    }
}
