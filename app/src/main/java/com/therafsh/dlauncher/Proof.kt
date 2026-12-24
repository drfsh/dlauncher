package com.therafsh.dlauncher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View

/**
 * A mark of a few pixels in a window that has made itself empty. A busy phone goes on showing the old window for a while;
 * a picture of the screen in which the mark is to be seen was taken after that. Then the mark goes out of the picture.
 */
class Proof(c: Context) : View(c) {
    override fun onDraw(c: Canvas) = draw(c, x(width), height / 2)

    companion object {
        private const val CELL = 2
        private const val SIDE = 3 * CELL
        private val ink = Paint()
        private val MAGENTA = Color.rgb(255, 0, 255)
        private val GREEN = Color.rgb(0, 255, 0)

        /** Where it stands in the launcher's window; the height is the middle of the screen. */
        fun x(width: Int) = width / 8

        /** And in the strip at the top. */
        fun stripX(width: Int) = width / 4
        const val STRIP_Y = 2

        fun draw(c: Canvas, x: Int, y: Int) {
            for (i in 0 until 9) {
                ink.color = if (i % 2 == 0) MAGENTA else GREEN
                val l = (x + i % 3 * CELL).toFloat()
                val t = (y + i / 3 * CELL).toFloat()
                c.drawRect(l, t, l + CELL, t + CELL, ink)
            }
        }

        fun isIn(b: Bitmap, x: Int, y: Int): Boolean {
            if (x < 0 || y < 0 || x + SIDE > b.width || y + SIDE > b.height) return false
            val px = IntArray(SIDE * SIDE)
            b.getPixels(px, 0, SIDE, x, y, SIDE, SIDE)
            // the colours of a screen are not quite those that were drawn
            return px.indices.all { i ->
                val magenta = (i % SIDE / CELL + i / SIDE / CELL * 3) % 2 == 0
                val r = Color.red(px[i])
                val g = Color.green(px[i])
                val v = Color.blue(px[i])
                if (magenta) r > 170 && v > 170 && g < 100 else g > 170 && r < 150 && v < 100
            }
        }

        /** What is just beside the mark takes its place. */
        fun wipe(b: Bitmap, x: Int, y: Int) {
            val px = IntArray(SIDE * SIDE)
            b.getPixels(px, 0, SIDE, x + SIDE, y, SIDE, SIDE)
            b.setPixels(px, 0, SIDE, x, y, SIDE, SIDE)
        }
    }
}
