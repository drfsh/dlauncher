package com.therafsh.dlauncher

import kotlin.math.max
import kotlin.math.min

/**
 * Home screen geometry: the iPhone 17 layout measured in SpringBoard (points), scaled to this
 * screen by width, with the rows spread over whatever height the Android screen has.
 */
class Metrics(val width: Int, val height: Int, val insetTop: Int, bottom: Int, val cols: Int, val rows: Int) {
    /** The bar at the bottom. Android sometimes tells its height only after the page has been built. */
    var insetBottom: Int = bottom
        private set

    val icon: Float = Ui.pt(if (cols >= 5) 56f else IosSpec.ICON)
    val sideInset: Float = Ui.pt(if (cols >= 5) 21f else IosSpec.SIDE_INSET)
    val colPitch: Float = if (cols > 1) (width - 2 * sideInset - icon) / (cols - 1) else 0f

    /** Room above the icon inside an IconView for the minus badge. */
    val badgeRoom: Float = Ui.pt(10f)
    val labelGap: Float = Ui.pt(IosSpec.LABEL_TOP - IosSpec.ICON)
    val labelBase: Float = Ui.pt(IosSpec.LABEL_BASE)
    val labelSize: Float = Ui.pt(IosSpec.LABEL_SP) * (icon / Ui.pt(IosSpec.ICON)).coerceIn(0.9f, 1f)
    val labelH: Float = Ui.pt(16f)
    val cellW: Float = max(colPitch, icon + Ui.pt(20f))
    val cellH: Float = badgeRoom + icon + labelGap + labelH

    // dock: inset 17 pt from the sides and the bottom (above 3-button navigation if present)
    private val buttonNav = buttons(insetBottom)
    val dockBottom: Float = height - Ui.pt(IosSpec.DOCK_BOTTOM) - if (buttonNav) insetBottom.toFloat() else 0f
    val dockTop: Float = dockBottom - Ui.pt(IosSpec.DOCK_H)
    val dockLeft: Float = Ui.pt(IosSpec.DOCK_SIDE)
    val dockRight: Float = width - Ui.pt(IosSpec.DOCK_SIDE)
    val dockCorner: Float = Ui.pt(IosSpec.DOCK_CORNER)
    val dockIconGap: Float = Ui.pt(IosSpec.DOCK_ICON_GAP)

    // search pill / page dots: 78 × 30, 20 pt above the dock
    val pillH: Float = Ui.pt(IosSpec.PILL_H)
    val pillTop: Float = dockTop - Ui.pt(IosSpec.PILL_GAP_ABOVE_DOCK) - pillH

    // rows: the first icon is 90 pt down on an iPhone 17 (874 pt high), and there are 34 pt between the last
    // label and the search pill. Screens with another shape get rows a little closer or further apart.
    val gridTop: Float = max(insetTop + Ui.pt(28f), Ui.pt(IosSpec.FIRST_ROW_Y) * height / Ui.pt(IosSpec.SCREEN_H))
    val rowPitch: Float

    init {
        val ios = Ui.pt(IosSpec.ROW_PITCH)
        val room = pillTop - Ui.pt(34f) - gridTop - Ui.pt(IosSpec.ICON_VIEW_H)
        val steps = max(1, rows - 1)
        rowPitch = when {
            rows < 2 -> ios
            room / steps >= ios -> min(room / steps, ios * 1.12f)
            else -> min((room + Ui.pt(20f)) / steps, ios)
        }
    }

    /** Top-left of the IconView (cellW × cellH) for a slot on a page. */
    fun cellX(col: Int): Float = sideInset + col * colPitch + icon / 2f - cellW / 2f
    fun cellY(row: Int): Float = gridTop + row * rowPitch - badgeRoom

    /** Dock IconView positions for [n] icons, centred with 24 pt gaps. */
    fun dockX(i: Int, n: Int): Float {
        val total = n * icon + (n - 1) * dockIconGap
        val start = (width - total) / 2f
        return start + i * (icon + dockIconGap) + icon / 2f - cellW / 2f
    }

    fun dockY(): Float = dockTop + (dockBottom - dockTop - icon) / 2f - badgeRoom

    // open folder panel (3 columns, same pitch as the home grid)
    val folderCols = 3
    val folderRows = 3
    val folderPad: Float = Ui.pt(IosSpec.FOLDER_PAD)
    val folderW: Float = 2 * folderPad + (folderCols - 1) * colPitch + icon
    val folderH: Float = Ui.pt(IosSpec.FOLDER_H) * (folderW / Ui.pt(IosSpec.FOLDER_W))
    val folderCorner: Float = Ui.pt(IosSpec.FOLDER_CORNER)
    val folderLeft: Float = (width - folderW) / 2f
    val folderTop: Float = (height - folderH) / 2f

    /** True when the page fits a screen of this size with these bars, if need be with another room at its bottom. */
    fun fits(w: Int, h: Int, top: Int, bottom: Int): Boolean {
        if (w != width || h != height || top != insetTop || buttons(bottom) != buttonNav) return false
        insetBottom = bottom
        return true
    }

    private companion object {
        fun buttons(bottom: Int) = bottom > Ui.pt(30f)
    }
}
