package com.therafsh.dlauncher

import android.content.res.Resources
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import android.util.TypedValue
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * The launcher's letters. San Francisco may only be used on Apple's own devices; Inter is free and the closest to it,
 * and Vazirmatn stands in for the Arabic one. The size, spacing and weight below were found by laying Inter over
 * pictures of the iPhone's text and comparing pixels.
 */
object Letters {
    const val REGULAR = 400
    const val MEDIUM = 500
    const val SEMIBOLD = 600
    const val BOLD = 700

    /** Points, and the spacing between letters there in em: fitted to the widths of the iPhone's own labels, which agree to about 0.3 points. */
    private val SPACING = mapOf(
        REGULAR to arrayOf(12f to 0.0202f, 15f to -0.002f, 17f to -0.0073f, 20f to -0.0059f),
        MEDIUM to arrayOf(12f to -0.0023f, 17f to -0.0115f),
        SEMIBOLD to arrayOf(14.5f to -0.001f, 15f to -0.0024f, 17f to -0.0082f, 22f to -0.0111f),
        BOLD to arrayOf(24f to 0.0092f, 34f to 0.0082f),
    )

    private var res: Resources? = null
    private val faces = HashMap<Int, Typeface>()

    fun init(r: Resources) {
        res = r
    }

    /** Inter's letters are a little too tall at the same size, but not the medium ones. */
    private fun size(pt: Float, weight: Int) = if (weight in MEDIUM..SEMIBOLD) pt else pt * 0.98f

    private fun spacing(pt: Float, weight: Int): Float {
        val t = SPACING.getValue(weight)
        val i = t.indexOfFirst { it.first >= pt }
        if (i <= 0) return if (i == 0) t[0].second else t.last().second
        val (x0, y0) = t[i - 1]
        val (x1, y1) = t[i]
        return Ui.lerp(y0, y1, (pt - x0) / (x1 - x0))
    }

    private fun face(pt: Float, weight: Int): Typeface {
        // large letters are drawn finer; small regular ones stand a little stronger on the iPhone
        val cut = if (pt <= 13f) 14 else (pt * 1.18f).roundToInt().coerceIn(14, 28)
        val w = if (weight == REGULAR) (if (pt <= 13f) 460 else 415) else if (weight == BOLD) 690 else weight
        return faces.getOrPut(cut * 1000 + w) { build(cut, w) }
    }

    private fun build(cut: Int, weight: Int): Typeface = try {
        val r = res!!
        val latin = Font.Builder(r, R.font.inter).setFontVariationSettings("'opsz' $cut, 'wght' $weight").setWeight(weight).build()
        val arabic = Font.Builder(r, R.font.vazirmatn).build()
        Typeface.CustomFallbackBuilder(FontFamily.Builder(latin).build())
            .addCustomFallback(FontFamily.Builder(arabic).build())
            .setStyle(FontStyle(weight, FontStyle.FONT_SLANT_UPRIGHT))
            .setSystemFallback("sans-serif")
            .build()
    } catch (_: Exception) {
        Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), weight, false)
    }

    /** Text of [pt] iPhone points, [unit] pixels each. */
    fun set(p: Paint, pt: Float, weight: Int = REGULAR, unit: Float = Ui.ptScale) {
        // every letter where it belongs, not on the nearest whole pixel
        p.flags = p.flags or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG
        p.typeface = face(pt, weight)
        p.textSize = size(pt, weight) * unit
        p.letterSpacing = spacing(pt, weight)
    }

    /** Letters that were fitted one by one: how large, the cut for which size, how strong, the space between them, how narrow. */
    fun exact(p: Paint, size: Float, cut: Int, weight: Int, space: Float, squeeze: Float) {
        p.flags = p.flags or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG
        p.typeface = faces.getOrPut(cut * 1000 + weight) { build(cut, weight) }
        p.textSize = size
        p.letterSpacing = space
        p.textScaleX = squeeze
    }

    fun set(v: TextView, pt: Float, weight: Int = REGULAR, unit: Float = Ui.ptScale) {
        v.paintFlags = v.paintFlags or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG
        v.typeface = face(pt, weight)
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size(pt, weight) * unit)
        v.letterSpacing = spacing(pt, weight)
    }
}
