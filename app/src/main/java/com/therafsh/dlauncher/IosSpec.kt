package com.therafsh.dlauncher

/**
 * Values read out of SpringBoard itself (iOS 26.5 simulator, iPhone 17, 402×874 pt):
 * PrototypeTools settings, live CAAnimations, the view tree and SpringBoardHome's material
 * recipes. See docs/ios26-springboard-spec.md and docs/ios-extract/ for the raw data.
 * Lengths are iPhone points; [Metrics] scales them to the Android screen.
 */
object IosSpec {
    // ---- springs: (dampingRatio, response seconds) -------------------------------------------
    /** folderOpenSettings / folderCloseSettings.centralAnimationSettings (m1 k341.51 c36.96). */
    val FOLDER = 1.0f to 0.34f
    /** Blur and shade behind an opening or closing folder (fitted, rms 0.01 pt), which start a little later than the panel. */
    val FOLDER_VEIL = 0.782f to 0.2825f
    const val FOLDER_VEIL_WAIT_S = 0.0105f
    /** App zoom up from the icon and down into it (zoomUpSettings / iconZoomDownSettings). */
    val APP_ZOOM = 1.0f to 0.24f
    /** homeScreenScaleSettings: the home screen settling back after an app closes. */
    val HOME_SCALE = 0.88f to 0.7f
    /** homeScreenOpacitySettings. */
    val HOME_OPACITY = 1.0f to 0.23f
    /** backdropBlurSettings. */
    val HOME_BLUR = 0.776f to 0.574f
    /** UIScrollView paging snap, fitted to per-frame contentOffset (rms 0.4 pt). */
    val PAGE_SNAP = 0.88f to 0.39f
    /** iconEditingSettings: defaultSpringDampingRatio 0.85, duration 0.67 -> CA spring response 0.4845. */
    val REFLOW = 0.85f to 0.4845f
    /** UIKit default spring (m1 k195 c19.75): drag platter, context menu lift, label fades. */
    val UIKIT_DEFAULT = 0.7072f to 0.4499f
    /** Minus badge appearing in jiggle mode (k619.6 c44.8). */
    val BADGE = 0.9f to 0.2524f
    /** homeScreenPullToSearchSettings.pullTransitionAnimationSettings: the pill becomes the field and back (rms 0.003). */
    val SPOTLIGHT = 0.8f to 0.47f
    /** Finger tracking for pull-to-search (trackingDampingRatio/trackingResponse). */
    val SPOTLIGHT_TRACK = 0.92f to 0.08f
    /** Generic fluid tracking used by SpringBoard while a finger drives a value. */
    val TRACKING = 0.86f to 0.15f
    /** libraryPullToSearchSettings. */
    val LIBRARY_SEARCH = 1.0f to 0.4698f
    /** libraryPodOpenSettings.centralAnimationSettings: the page of an App Library category grows out of its mini grid ... */
    val LIBRARY_POD = 1.0f to 0.5f
    /** ... while each icon goes its own way on this one, the furthest from the middle first (fitted, rms 0.002). */
    val LIBRARY_POD_ICON = 1.0f to 0.4f
    const val LIBRARY_POD_STAGGER_S = 0.05f
    /** Closing, the page waits a moment for the icons. */
    const val LIBRARY_POD_CLOSE_WAIT_S = 0.025f
    /** The pods step back to 80% behind an open category. */
    const val LIBRARY_POD_BACK = 0.2f

    // ---- scales, alphas, timings ---------------------------------------------------------------
    /** homeScreenScaleInApplication: the home screen recedes to 88% while an app is open. */
    const val HOME_SCALE_IN_APP = 0.88f
    const val HOME_OPACITY_IN_APP = 0.95f
    const val HOME_DIM_IN_APP = 0.5f

    /** Icon press: a multiplyColor filter of white 0.6, set on touch, released over 0.3 s. */
    const val PRESS_MULTIPLY = 0.6f
    const val PRESS_RELEASE_MS = 300L

    /** Jiggle: three independent autoreversing loops with a random start in 0..1 s. */
    const val JIGGLE_ROT_RAD = 0.03f
    const val JIGGLE_ROT_HALF_S = 0.128f
    const val JIGGLE_X_PT = 0.4f
    const val JIGGLE_X_HALF_S = 0.134f
    const val JIGGLE_Y_PT = 0.4f
    const val JIGGLE_Y_HALF_S = 0.142f
    /** Timing function of the jiggle loops. */
    val JIGGLE_CURVE = floatArrayOf(0.36f, 0f, 0.63f, 1f)

    /** Drag platter lift. */
    const val LIFT_SCALE = 1.1f
    const val LONG_PRESS_MS = 500L
    const val EDIT_LIFT_DELAY_MS = 100L

    /** A finger resting on an icon: how large the icon is so many seconds after the touch (measured in a film). */
    private val HOLD = floatArrayOf(
        0.20f, 1f, 0.215f, 1.007f, 0.285f, 1.031f, 0.35f, 1.063f, 0.415f, 1.105f, 0.50f, 1.138f, 0.55f, 1.159f,
        0.62f, 1.18f, 0.69f, 1.20f, 0.765f, 1.22f, 0.813f, 1.231f, 0.86f, 1.24f,
    )
    /** From here on it is a long press: the icon brightens again, and a finger that goes up opens the menu at once ... */
    const val HOLD_SURE_S = 0.43f
    /** ... which otherwise opens here. */
    const val HOLD_MENU_S = 0.86f

    fun held(seconds: Float) = table(HOLD, seconds)

    /** [t] holds pairs of time and value; straight lines between them. */
    fun table(t: FloatArray, at: Float): Float {
        if (at <= t[0]) return t[1]
        for (i in 2 until t.size step 2) if (at < t[i]) return t[i - 1] + (t[i + 1] - t[i - 1]) * (at - t[i - 2]) / (t[i] - t[i - 2])
        return t[t.size - 1]
    }

    /** The menu comes out of the icon and goes back into it on this spring; the lifted icon settles on it too. */
    val MENU = 0.8f to 0.30f
    /** Its glass, its text and the picture of the icon in it change over on this one, which runs a little ahead ... */
    val MENU_FADE = 0.804f to 0.284f
    const val MENU_FADE_LEAD_S = 0.0125f
    /** ... and the screen behind darkens and brightens on these (all fitted, rms 0.0003 to 0.0022). */
    val MENU_DIM = 0.8f to 0.32f
    val MENU_DIM_OUT = 0.85f to 0.35f

    /** Folder forming under a hovering icon: target dims to 0.5, material grows from 1/1.2. */
    const val FOLDER_HOVER_ICON_ALPHA = 0.5f
    const val FOLDER_HOVER_MATERIAL_FROM = 0.8333f
    const val FOLDER_HOVER_MS = 225L
    /** "fastBlinkingAnimation": opacity 0.2, 0.1 s, autoreverse, twice. */
    const val FOLDER_BLINK_ALPHA = 0.2f
    const val FOLDER_BLINK_MS = 100L

    /** The folder's title fades in with ease-in, out with ease-out. */
    const val FOLDER_TITLE_IN_MS = 300L
    const val FOLDER_TITLE_IN_DELAY_MS = 100L
    const val FOLDER_TITLE_OUT_MS = 200L
    /** From the closed icon's look (its corner, its glass, no labels) to the open panel's. */
    const val FOLDER_CROSSFADE_S = 0.125f
    /** The way back as SpringBoard played it, frame by frame: seconds, share of the closed look. */
    val FOLDER_CLOSE_FADE = floatArrayOf(
        0f, 0f, 0.0062f, 0.001f, 0.0229f, 0.017f, 0.0394f, 0.057f, 0.0560f, 0.126f, 0.0727f, 0.214f, 0.0899f, 0.322f,
        0.1066f, 0.431f, 0.1232f, 0.537f, 0.1399f, 0.634f, 0.1560f, 0.716f, 0.1732f, 0.789f, 0.1899f, 0.846f, 0.2227f, 0.923f,
        0.2394f, 0.947f, 0.2560f, 0.965f, 0.2727f, 0.977f, 0.2894f, 0.986f, 0.3061f, 0.991f, 0.3228f, 0.995f, 0.3394f, 0.997f, 0.40f, 1f,
    )

    const val EDIT_BUTTONS_FADE_MS = 200L

    /** Pull down for Spotlight (points). */
    const val PULL_ACTIVATION = 75f
    const val PULL_BLUR_DISTANCE = 150f
    const val PULL_BLUR_END = 0.75f
    const val PULL_CONTENT_FADE_START = 0.1f
    const val PULL_AFFORDANCE_MAX_SX = 1.2f
    const val PULL_AFFORDANCE_MAX_SY = 1.23f
    const val PULL_AFFORDANCE_MAX_OFFSET = 75f

    /** The pods behind the App Library's list of all apps: blur in points, and how much darker they get. */
    const val LIBRARY_SEARCH_BLUR = 29.5f
    const val LIBRARY_SEARCH_DIM = 0.25f

    /** UIScrollView rubber band constant. */
    const val RUBBER_BAND = 0.55f

    // ---- geometry (iPhone 17, points) ----------------------------------------------------------
    const val SCREEN_W = 402f
    const val SCREEN_H = 874f
    const val ICON = 64f
    /** Continuous-corner radius / icon size (16.64 / 64). */
    const val ICON_CORNER = 0.26f
    const val ICON_VIEW_H = 78f
    const val LABEL_TOP = 67f
    const val LABEL_SP = 12f
    /** From the lower edge of an icon to the line its label stands on. */
    const val LABEL_BASE = 16.25f
    const val COL_PITCH = 92.57f
    const val ROW_PITCH = 100.33f
    const val SIDE_INSET = 30.33f
    const val FIRST_ROW_Y = 90f

    const val DOCK_SIDE = 17f
    const val DOCK_H = 103.33f
    const val DOCK_BOTTOM = 17f
    const val DOCK_CORNER = 39f
    const val DOCK_ICON_GAP = 24f

    const val PILL_W = 78f
    const val PILL_H = 30f
    const val PILL_GAP_ABOVE_DOCK = 20f
    const val PILL_FONT = 12f
    const val PILL_TEXT_ALPHA = 0.7f
    const val DOT = 6.35f
    const val DOT_PITCH = 14f
    /** The dots of the pages that are not shown, and how long the one of the last page takes to turn like them. */
    const val DOT_ALPHA = 0.45f
    const val DOT_FADE_MS = 250L
    /** The word "Search" and the page dots change places: out, then dots in, or the word with this speed (1/s). */
    const val PILL_OUT_S = 0.083f
    const val PILL_DOTS_S = 0.15f
    const val PILL_WORD_RATE = 8.2f
    /** ... how long after "Done", and after the pages have stopped (0.85 s after the finger has left). */
    const val PILL_AFTER_EDIT_MS = 750L
    const val PILL_AFTER_SCROLL_MS = 350L

    const val FOLDER_W = 305.67f
    const val FOLDER_H = 353f
    const val FOLDER_CORNER = 38f
    const val FOLDER_PAD = 28.33f
    const val FOLDER_TITLE_SP = 24f
    const val FOLDER_TITLE_GAP = 7.7f
    const val FOLDER_TITLE_H = 62f
    const val MINI_GRID_INSET = 9.67f
    const val MINI_ICON = 13f
    const val MINI_PITCH = 16f

    /** Spotlight's field and the plate under its suggestions; heights count from the first icon row, 90 pt down. */
    const val FIELD_W = 386f
    const val FIELD_H = 48f
    const val FIELD_GAP = 8f
    const val PLATE_SIDE = 16f
    const val PLATE_TOP = 8f
    const val PLATE_H = 114f
    const val PLATE_ROW = 94f
    const val PLATE_CORNER = 30f
    const val PLATE_ICON_X = 32.3f
    const val PLATE_ICON_Y = 24.3f
    /** Spotlight's content comes down this far as it appears. */
    const val SPOTLIGHT_SLIDE = 24f

    /** App Library pods: size, corner, from one row to the next. */
    const val POD = 164.33f
    const val POD_CORNER = 27.94f
    const val POD_PITCH = 200.67f

    const val BADGE_SIZE = 26f
    const val BADGE_OFFSET = -10f
    const val EDIT_BUTTON_W = 66f
    const val EDIT_BUTTON_H = 28f
    const val EDIT_BUTTON_Y = 19f
    const val EDIT_BUTTON_SIDE = 39f

    const val MENU_W = 250f
    const val MENU_ROW_H = 42f
    /** Above the first row, below the last and beside the mark on a pressed one. */
    const val MENU_PAD = 10f
    const val MENU_FONT = 17f
    const val MENU_TEXT_X = 64f
    const val MENU_GLYPH_X = 40f
    /** Between the menu and the lifted icon, which is a little larger. */
    const val MENU_GAP = 8f
    const val MENU_LIFT = 1.151f
    const val MENU_CORNER = 30.7f
    /** The menu starts as something of the icon's size at this scale. */
    const val MENU_START = 0.4f
    /** Blur of what changes over in it. */
    const val MENU_SOFT = 4f
    /** Shade over the screen behind it: rgba(0.086, 0.082, 0.165, 0.21). */
    const val MENU_BACKDROP = 0x3616152A
    /** Alerts: a card of the same glass in the middle of what the bars leave free. Points. */
    const val ALERT_W = 320f
    const val ALERT_CORNER = 34f
    const val ALERT_TEXT_X = 30f
    const val ALERT_PAD = 16f
    const val ALERT_BUTTON_H = 48f
    const val ALERT_BUTTON_GAP = 8f
    /** Black over everything else, more of it in dark mode. */
    const val ALERT_DIM = 0x33000000
    const val ALERT_DIM_DARK = 0x7A000000
    /** It shrinks from this size while it fades in, and only fades out, both on this spring (rms 0.0004). */
    const val ALERT_FROM = 1.2f
    val ALERT = 1f to 0.275f
    /** The whole card gives a little under a finger. */
    const val ALERT_PRESSED = 1.012f

    /** The lifted icon's own shadow: softness, opacity. */
    const val MENU_LIFT_SHADOW = 20f
    const val MENU_LIFT_SHADE = 0.3f

    // ---- materials (blur radii are gaussian sigma in points) -----------------------------------
    class Material(
        val blur: Float, val saturation: Float, val brightness: Float,
        val lumAmount: Float, val lum: FloatArray?, val tint: Int = 0,
    )

    val DOCK_LIGHT = Material(30f, 1.8f, 0.08f, 0.5f, floatArrayOf(0.3f, 0.5f, 1f, 0.77f))
    val DOCK_DARK = Material(30f, 1.6f, 0f, 0.5f, floatArrayOf(0.29f, -0.2f, 0.375f, 0.65f))
    val FOLDER_LIGHT = Material(30f, 1.8f, 0.12f, 0.5f, floatArrayOf(0.3f, 0.5f, 1f, 0.77f))
    val FOLDER_DARK = Material(30f, 1.6f, -0.02f, 0.5f, floatArrayOf(0.29f, -0.2f, 0.375f, 0.65f))
    val FOLDER_OPEN_LIGHT = Material(30f, 1.9f, 0.12f, 0.5f, floatArrayOf(0.3f, 0.5f, 1f, 0.65f))
    val FOLDER_OPEN_DARK = Material(35f, 1.6f, -0.02f, 0.5f, floatArrayOf(0.29f, -0.2f, 0.375f, 0.65f))
    /** Behind an open folder: blur 9 (it starts and ends at 0.9) and 25% of white 0.157. */
    const val FOLDER_BLUR_MIN = 0.9f
    /** A radius of less than a point is not to be seen on the iPhone; here it goes from the first of these to the second. */
    val BLUR_SEEN = 0.92f to 1.8f
    val FOLDER_BACKDROP = Material(9f, 1f, 0f, 0f, null, tint = 0x40282828)
    /** Behind Spotlight: a flat luminance curve takes the contrast out, then saturation, then the blur. */
    val SPOTLIGHT_LIGHT = Material(29.5f, 1.35f, 0f, 0.47f, floatArrayOf(0f, 0.13f, 0.13f, 0f))
    val SPOTLIGHT_DARK = Material(29.5f, 1.45f, 0f, 0.57f, floatArrayOf(-0.1f, 0.03f, 0.03f, -0.1f))
}
