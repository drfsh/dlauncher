package com.therafsh.dlauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The soft shadow of the icon that a long-press menu belongs to.
 *
 * With Paint.setShadowLayer the graphics chip makes a new picture for every size the icon has on its way, and keeps them
 * all: after a few menus there is no room left for the icons themselves, and they are loaded anew for every picture. This
 * one is made once, an eighth as large, and nobody can tell.
 */
object LiftShade {
    private const val LOW = 8
    private var of = 0f
    private var mask: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val at = RectF()

    /** The icon is at [icon]; what is behind the icon itself has to be left out by the caller. */
    fun draw(c: Canvas, icon: RectF, alpha: Float) {
        val b = mask?.takeIf { of == icon.width() } ?: make(icon.width())
        val half = b.width * LOW / 2f
        at.set(icon.centerX() - half, icon.centerY() - half, icon.centerX() + half, icon.centerY() + half)
        paint.alpha = (255 * alpha).roundToInt()
        c.drawBitmap(b, null, at, paint)
    }

    private fun make(size: Float): Bitmap {
        val soft = Ui.pt(IosSpec.MENU_LIFT_SHADOW) / LOW
        val reach = ceil(3 * soft).toInt()
        val n = ceil(size / LOW).toInt() + 2 * reach
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ALPHA_8)
        Canvas(b).apply {
            translate(n / 2f, n / 2f)
            scale(1f / LOW, 1f / LOW)
            drawPath(Ui.squircle(-size / 2f, -size / 2f, size), Paint(Paint.ANTI_ALIAS_FLAG))
        }
        val row = b.rowBytes
        val bytes = ByteArray(row * n)
        b.copyPixelsToBuffer(ByteBuffer.wrap(bytes))
        // making it small and large again blurs it a little, too
        val s = sqrt(soft * soft - 0.25f)
        val weight = FloatArray(reach + 1) { exp(-it * it / (2 * s * s)) }
        val sum = 2 * weight.sum() - weight[0]
        var from = FloatArray(n * n) { (bytes[it / n * row + it % n].toInt() and 255) / sum }
        // along the rows, and turned over the diagonal: twice, and it is the right way round again
        repeat(2) { pass ->
            val to = FloatArray(n * n)
            for (y in 0 until n) for (x in 0 until n) {
                var v = weight[0] * from[y * n + x]
                for (d in 1..reach) {
                    if (x >= d) v += weight[d] * from[y * n + x - d]
                    if (x + d < n) v += weight[d] * from[y * n + x + d]
                }
                to[x * n + y] = if (pass == 0) v / sum else v
            }
            from = to
        }
        for (i in 0 until n * n) bytes[i / n * row + i % n] = from[i].roundToInt().coerceIn(0, 255).toByte()
        b.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
        mask = b
        of = size
        return b
    }
}
