package com.therafsh.dlauncher

/** "Save Battery": when it is on, and what it leaves out. */
class SaverActivity : TablePage() {
    override fun content() {
        root.addView(text("Save Battery", 34f, label, Letters.BOLD).apply { setPadding(Ui.px(20f), Ui.px(12f), Ui.px(20f), Ui.px(12f)) })
        group(null, "dLauncher draws less, so the phone has less to do while apps open and close. Everything goes on working.") {
            check("Off", Prefs.saver == Saver.OFF) { mode(Saver.OFF) }
            check("On", Prefs.saver == Saver.ON) { mode(Saver.ON) }
            check("With the Phone's Battery Saver", Prefs.saver == Saver.WITH_PHONE) { mode(Saver.WITH_PHONE) }
        }
        if (Prefs.saver == Saver.OFF) return
        group("WHAT TO LEAVE OUT", "Turn off what you want to keep as on the iPhone.") {
            part("No Blur", Saver.BLUR)
            part("No Liquid Glass", Saver.GLASS)
            part("60 Frames per Second at Most", Saver.RATE)
            part("Shorter Animations", Saver.SHORT)
            part("Music Bars Stand Still", Saver.MUSIC)
        }
    }

    private fun mode(v: Int) {
        Prefs.saver = v
        tell()
        build()
    }

    private fun Group.part(title: String, bit: Int) = switch(title, Prefs.saverParts and bit != 0) {
        Prefs.saverParts = if (it) Prefs.saverParts or bit else Prefs.saverParts and bit.inv()
        tell()
    }

    /** The gestures follow at once, the home screen when it comes back to the front. */
    private fun tell() {
        Saver.read(this)
        Motion.slowmo = Prefs.slowmo * Saver.pace
        Gestures.config()
    }
}
