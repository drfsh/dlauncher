package com.therafsh.dlauncher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The launcher paints its own wallpaper so every glass surface can show it blurred, the way
 * iOS materials do. Sources: a picture of the phone's own wallpaper ([WallpaperCopy]), a photo the user
 * picked, or a mesh gradient made from the wallpaper's colours. Without that picture "system" mode shows
 * the real wallpaper behind the window, and glass is only a tint.
 */
object Wallpaper {
    const val BLUR_DOWNSCALE = 8

    var sharp: Bitmap? = null
        private set
    /** Material backdrop (folder icons, badges, open folder): recipe blur 30 pt + colour filters. */
    var blurred: Bitmap? = null
        private set
    /** Liquid-glass backdrop before Android 13, which has no shaders of its own: light blur, nearly clear. */
    var clear: Bitmap? = null
        private set
    /** What lies behind liquid glass, with colours untouched: blurred by 2 points (folder icons, search pill), ... */
    var thin: Bitmap? = null
        private set
    /** ... by 5 (dock) ... */
    var soft: Bitmap? = null
        private set
    /** The App Library's backdrop: blurred by 9 points, colours a little stronger, dark mode included. */
    var mist: Bitmap? = null
        private set
    /** ... and what it turns into behind the list of all apps: blurred by 30, a quarter darker. */
    var deep: Bitmap? = null
        private set
    /** The real wallpaper is behind the window; there are no copies of it. */
    var system = false
        private set
    /** How bright the launcher shows its wallpaper: a little darker in dark mode, as on iOS. The phone does that itself for its own. */
    var shade = 1f
        private set
    var darkTop = true
        private set
    var width = 1
        private set
    var height = 1
        private set

    /** Its colour round a label with its middle at [x], [y] on the screen, or 0 when the wallpaper cannot be read. */
    fun at(x: Float, y: Float): Int {
        val b = mist ?: return 0
        val k = b.width / width.toFloat()
        val row = (y * k).toInt().coerceIn(0, b.height - 1)
        var red = 0
        var green = 0
        var blue = 0
        for (i in -2..2) {
            val c = b.getPixel(((x + Ui.pt(11f) * i) * k).toInt().coerceIn(0, b.width - 1), row)
            red += Color.red(c)
            green += Color.green(c)
            blue += Color.blue(c)
        }
        // that copy is a little darker than the wallpaper
        return Color.rgb((red / 5 + 6).coerceAtMost(255), (green / 5 + 6).coerceAtMost(255), (blue / 5 + 6).coerceAtMost(255))
    }

    /** The colour of the minus badge with its middle at [x], [y] on the screen, or 0: the folder material with 42 % of white. */
    fun badge(x: Float, y: Float): Int {
        val b = blurred ?: return 0
        val c = b.getPixel((x * b.width / width).toInt().coerceIn(0, b.width - 1), (y * b.height / height).toInt().coerceIn(0, b.height - 1))
        fun white(v: Int) = (v + (255 - v) * 0.42f + 0.5f).toInt()
        return Color.rgb(white(Color.red(c)), white(Color.green(c)), white(Color.blue(c)))
    }

    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun file(c: Context) = File(c.filesDir, "wallpaper.jpg")

    /** Makes all copies for a [w] × [h] screen; [taken] is a new picture of the phone's own wallpaper. */
    fun load(c: Context, w: Int, h: Int, taken: Bitmap? = null, done: () -> Unit) {
        val app = c.applicationContext
        val dark = Ui.isDark(c)
        val mode = Prefs.wallpaperMode
        exec.execute {
            shownWidth = w
            var s: Bitmap? = null
            var b: Bitmap? = null
            var cl: Bitmap? = null
            var t2: Bitmap? = null
            var t5: Bitmap? = null
            var t9: Bitmap? = null
            var t30: Bitmap? = null
            if (WallpaperCopy.wanted()) s = taken?.let { if (it.width == w && it.height == h) it else centerCrop(it, w, h) }
                ?: if (WallpaperCopy.ready(c)) loadPhoto(WallpaperCopy.file(c), w, h) else null
            val copied = s != null
            if (mode == "photo") s = loadPhoto(file(app), w, h)
            // rather the real wallpaper behind the window than colours, when a new picture of it is about to be taken
            if (s == null && !(mode == "system" || mode == "auto" && WallpaperCopy.file(c).exists())) s = generate(w, h, palette(app))
            val gain = if (dark && !copied) DARK else 1f
            if (s != null) {
                b = material(s, if (dark) IosSpec.FOLDER_DARK else IosSpec.FOLDER_LIGHT, BLUR_DOWNSCALE)
                if (GlassLook.drawable) {
                    t2 = blurred(s, 2f, 3)
                    t5 = blurred(s, 5.2f, 4)
                } else cl = material(s, CLEAR_GLASS, 4)
                t9 = recolour(blurred(s, 9f, 4), 1.1f * gain, -0.1f * gain, -0.022f)
                t30 = recolour(blurred(t9, 28.1f, 2), 0.75f, 0f, -0.025f)
            }
            val white = s?.let { isDarkTop(it) } ?: true
            main.post {
                sharp = s
                blurred = b
                clear = cl
                thin = t2
                soft = t5
                mist = t9
                deep = t30
                system = s == null
                shade = gain
                darkTop = white
                width = w
                height = h
                done()
            }
        }
    }

    private fun loadPhoto(f: File, w: Int, h: Int): Bitmap? {
        if (!f.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2
        val src = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        return centerCrop(src, w, h)
    }

    fun centerCrop(src: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val scale = max(w / src.width.toFloat(), h / src.height.toFloat())
        val m = Matrix()
        m.setScale(scale, scale)
        m.postTranslate((w - src.width * scale) / 2f, (h - src.height * scale) / 2f)
        Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** Three vivid colours from the system wallpaper (works without any permission). */
    private fun palette(c: Context): IntArray {
        val fallback = intArrayOf(0xFF1D4ED8.toInt(), 0xFF9333EA.toInt(), 0xFFFB7185.toInt())
        val wc = try {
            WallpaperManager.getInstance(c).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
        } catch (e: Exception) {
            null
        } ?: return fallback
        val raw = listOfNotNull(wc.primaryColor, wc.secondaryColor, wc.tertiaryColor).map { it.toArgb() }
        val hsv = FloatArray(3)
        val colourful = raw.filter { Color.colorToHSV(it, hsv); hsv[1] > 0.12f }
        if (colourful.isEmpty()) return fallback
        val out = IntArray(3)
        for (i in 0 until 3) {
            val base = colourful[i % colourful.size]
            Color.colorToHSV(base, hsv)
            if (i >= colourful.size) hsv[0] = (hsv[0] + 35f * i) % 360f
            hsv[1] = hsv[1].coerceIn(0.45f, 0.9f)
            hsv[2] = hsv[2].coerceIn(0.5f, 0.85f)
            out[i] = Color.HSVToColor(hsv)
        }
        return out
    }

    private fun generate(w: Int, h: Int, c: IntArray): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), shade(c[0], 0.45f), shade(c[1], 0.3f), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        fun blob(x: Float, y: Float, r: Float, color: Int, a: Float) {
            p.shader = RadialGradient(
                x, y, r,
                intArrayOf(Ui.withAlpha(color, a), Ui.withAlpha(color, a * 0.45f), Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
            )
            cv.drawCircle(x, y, r, p)
        }
        blob(w * 0.1f, h * 0.15f, w * 1.05f, c[0], 0.95f)
        blob(w * 1.0f, h * 0.42f, w * 0.95f, c[1], 0.9f)
        blob(w * 0.2f, h * 0.8f, w * 1.1f, c[2], 0.85f)
        blob(w * 0.85f, h * 1.02f, w * 0.8f, c[0], 0.6f)
        return soften(b)
    }

    private fun shade(c: Int, f: Float) =
        Color.rgb((Color.red(c) * f).toInt(), (Color.green(c) * f).toInt(), (Color.blue(c) * f).toInt())

    /** A copy at 1 / [down] of the size, blurred by [points] of the screen. */
    private fun blurred(src: Bitmap, points: Float, down: Int): Bitmap {
        val w = max(1, src.width / down)
        val small = Bitmap.createScaledBitmap(src, w, max(1, src.height / down), true)
        return blur(small, Ui.pt(points) * w / shownWidth)
    }

    /** Width of the screen the copies are for. */
    private var shownWidth = 1

    /** What lies over the older cards of the app switcher: the wallpaper, strongly blurred, its colours kept but its light evened out. */
    fun frost(src: Bitmap) = recolour(blurred(src, 30f, 8), 0.908f, -0.56f, 0.341f)

    /** Every colour times [colour], plus its own lightness times [luma], plus [add]. */
    private fun recolour(b: Bitmap, colour: Float, luma: Float, add: Float): Bitmap {
        val a = IntArray(b.width * b.height)
        b.getPixels(a, 0, b.width, 0, 0, b.width, b.height)
        for (i in a.indices) {
            val r = (a[i] shr 16) and 255
            val g = (a[i] shr 8) and 255
            val c = a[i] and 255
            val l = (0.2126f * r + 0.7152f * g + 0.0722f * c) * luma + add * 255f + 0.5f
            fun out(v: Int) = (v * colour + l).toInt().coerceIn(0, 255)
            a[i] = (0xFF shl 24) or (out(r) shl 16) or (out(g) shl 8) or out(c)
        }
        val out = if (b.isMutable) b else b.copy(Bitmap.Config.ARGB_8888, true)
        out.setPixels(a, 0, b.width, 0, 0, b.width, b.height)
        return out
    }

    /** Liquid Glass approximation: sigma 6 pt, a little saturation and light. */
    private val CLEAR_GLASS = IosSpec.Material(6f, 1.25f, 0.03f, 0f, null)

    /**
     * A CoreMaterial recipe applied to the wallpaper: luminance curve (cubic Bézier over luminance: the grey
     * that every colour moves towards by its amount), saturation, brightness, then the gaussian blur ("blurAtEnd").
     */
    private fun material(src: Bitmap, m: IosSpec.Material, downscale: Int): Bitmap {
        val small = Bitmap.createScaledBitmap(src, max(1, src.width / downscale), max(1, src.height / downscale), true)
        return blur(tone(small, m), Ui.pt(m.blur) / downscale)
    }

    /** The colour part of a recipe, in place where that is possible: every colour moves towards the grey of the curve. */
    fun tone(src: Bitmap, m: IosSpec.Material): Bitmap {
        val w = src.width
        val h = src.height
        val a = IntArray(w * h)
        src.getPixels(a, 0, w, 0, 0, w, h)
        val lum = m.lum
        for (i in a.indices) {
            val px = a[i]
            var r = ((px shr 16) and 255) / 255f
            var g = ((px shr 8) and 255) / 255f
            var b = (px and 255) / 255f
            if (lum != null && m.lumAmount > 0f) {
                val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val t = 1f - l
                val curve = t * t * t * lum[0] + 3f * t * t * l * lum[1] + 3f * t * l * l * lum[2] + l * l * l * lum[3]
                r += (curve - r) * m.lumAmount
                g += (curve - g) * m.lumAmount
                b += (curve - b) * m.lumAmount
            }
            val l = 0.2126f * r + 0.7152f * g + 0.0722f * b
            r = l + (r - l) * m.saturation + m.brightness
            g = l + (g - l) * m.saturation + m.brightness
            b = l + (b - l) * m.saturation + m.brightness
            a[i] = (px and 0xFF000000.toInt()) or ((r.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 16) or
                ((g.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 8) or (b.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        }
        val out = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true)
        out.setPixels(a, 0, w, 0, 0, w, h)
        return out
    }

    /** Smooths the generated gradient (no colour change). */
    private fun soften(src: Bitmap): Bitmap {
        val w = max(1, src.width / 4)
        val h = max(1, src.height / 4)
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        val a = IntArray(w * h)
        val t = IntArray(w * h)
        small.getPixels(a, 0, w, 0, 0, w, h)
        repeat(2) {
            pass(a, t, w, h, 4)
            pass(t, a, h, w, 4)
        }
        val m = if (small.isMutable) small else small.copy(Bitmap.Config.ARGB_8888, true)
        m.setPixels(a, 0, w, 0, 0, w, h)
        return Bitmap.createScaledBitmap(m, src.width, src.height, true)
    }

    /** Blurs the rows of src (w×h) and writes them transposed into dst (h×w). */
    fun pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w
            var ta = 0
            var tr = 0
            var tg = 0
            var tb = 0
            for (i in -r..r) {
                val px = src[row + i.coerceIn(0, w - 1)]
                ta += px ushr 24; tr += (px shr 16) and 255; tg += (px shr 8) and 255; tb += px and 255
            }
            for (x in 0 until w) {
                dst[x * h + y] = ((ta / div) shl 24) or ((tr / div) shl 16) or ((tg / div) shl 8) or (tb / div)
                val pin = src[row + (x + r + 1).coerceAtMost(w - 1)]
                val pout = src[row + (x - r).coerceAtLeast(0)]
                ta += (pin ushr 24) - (pout ushr 24)
                tr += ((pin shr 16) and 255) - ((pout shr 16) and 255)
                tg += ((pin shr 8) and 255) - ((pout shr 8) and 255)
                tb += (pin and 255) - (pout and 255)
            }
        }
    }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val m = Matrix()

    private const val DARK = 0.85f

    /** The wallpaper over a w × h screen. */
    fun draw(c: Canvas, b: Bitmap, w: Int, h: Int) {
        m.setScale(w / b.width.toFloat(), h / b.height.toFloat())
        c.drawBitmap(b, m, paint)
        if (shade < 1f) c.drawColor(Ui.withAlpha(Color.BLACK, 1f - shade))
    }

    /** A gaussian blur of [src] (sigma in its own pixels) as three box passes, in place. */
    fun blur(src: Bitmap, sigma: Float): Bitmap {
        val w = src.width
        val h = src.height
        val a = IntArray(w * h)
        val t = IntArray(w * h)
        src.getPixels(a, 0, w, 0, 0, w, h)
        val r = ((sqrt(4.0 * sigma * sigma + 1.0) - 1.0) / 2.0).roundToInt().coerceAtLeast(1)
        repeat(3) {
            pass(a, t, w, h, r)
            pass(t, a, h, w, r)
        }
        val out = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true)
        out.setPixels(a, 0, w, 0, 0, w, h)
        return out
    }

    private fun isDarkTop(b: Bitmap): Boolean {
        val strip = Bitmap.createScaledBitmap(Bitmap.createBitmap(b, 0, 0, b.width, max(1, b.height / 12)), 1, 1, true)
        val c = strip.getPixel(0, 0)
        return (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) < 165
    }
}

class WallpaperView(c: Context) : View(c) {
    override fun onDraw(canvas: Canvas) {
        val b = Wallpaper.sharp ?: return
        Wallpaper.draw(canvas, b, width, height)
    }
}

/**
 * A glass surface: liquid glass ([look]) or, without one, frosted material: the processed wallpaper
 * behind [owner], an optional tint and a bright rim. Positions are measured against [scene], the
 * view the wallpaper fills, so the backdrop lines up while pages scroll.
 */
class Glass(private val owner: View, private val look: GlassLook? = null) {
    private val liquid = if (look != null && GlassLook.drawable) WallpaperGlass(look) else null
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val m = Matrix()
    private val pos = FloatArray(2)
    private var shaderOf: Bitmap? = null
    private var rimFor = RectF()
    /** Where it was when it was last drawn for the screen. */
    private var seenX = 0f
    private var seenY = 0f
    private var listed = false

    /** [radius]: the corners of [path], which liquid glass works out by itself; by default round ends. */
    fun draw(
        c: Canvas, path: Path, bounds: RectF, tintColor: Int = NONE, alpha: Float = 1f, rimAlpha: Float = 1f,
        radius: Float = minOf(bounds.width(), bounds.height()) / 2f,
    ) {
        if (liquid != null && liquid.ready) {
            if (alpha <= 0f) return
            Ui.offsetIn(owner, scene, pos)
            seen(c)
            val p = liquid.paint(bounds, pos[0], pos[1], radius, Ui.isDark(owner.context), alpha) ?: return
            c.drawRect(bounds.left - 1f, bounds.top - 1f, bounds.right + 1f, bounds.bottom + 1f, p)
            if (Color.alpha(tintColor) > 0) {
                tint.color = tintColor
                tint.alpha = (Color.alpha(tintColor) * alpha).toInt()
                c.drawPath(path, tint)
            }
            return
        }
        val b = if (look != null) Wallpaper.clear else Wallpaper.blurred
        if (b != null && alpha > 0f) {
            if (shaderOf !== b) {
                fill.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                shaderOf = b
            }
            Ui.offsetIn(owner, scene, pos)
            seen(c)
            m.setScale(Wallpaper.width / b.width.toFloat(), Wallpaper.height / b.height.toFloat())
            m.postTranslate(-pos[0], -pos[1])
            fill.shader.setLocalMatrix(m)
            fill.alpha = (alpha * 255).toInt()
            shape(c, path, bounds, radius, fill)
        }
        val tc = if (b == null) fallbackTint(owner.context) else if (tintColor == NONE) defaultTint() else tintColor
        if (Color.alpha(tc) > 0) {
            tint.color = tc
            tint.alpha = (Color.alpha(tc) * alpha).toInt()
            shape(c, path, bounds, radius, tint)
        }
        if (rimAlpha > 0f) {
            if (rimFor != bounds) {
                rimFor = RectF(bounds)
                rim.shader = LinearGradient(
                    bounds.left, bounds.top, bounds.right, bounds.bottom,
                    intArrayOf(0x99FFFFFF.toInt(), 0x1AFFFFFF, 0x0DFFFFFF, 0x66FFFFFF),
                    floatArrayOf(0f, 0.4f, 0.6f, 1f), Shader.TileMode.CLAMP,
                )
            }
            rim.strokeWidth = Ui.dp(1f)
            rim.alpha = (255 * alpha * rimAlpha).toInt()
            shape(c, path, bounds, radius, rim)
        }
    }

    /** A path costs the phone far more than a round rectangle, whose corners are only a little less smooth. */
    private fun shape(c: Canvas, path: Path, bounds: RectF, radius: Float, p: Paint) =
        if (Saver.noGlass) c.drawRoundRect(bounds, radius, radius, p) else c.drawPath(path, p)

    private fun seen(c: Canvas) {
        if (!c.isHardwareAccelerated) return
        seenX = pos[0]
        seenY = pos[1]
        if (!listed) {
            listed = true
            shown.add(this)
        }
    }

    /** What shows through glass changes as it moves: draws it again if it has. */
    private fun follow() {
        Ui.offsetIn(owner, scene, pos)
        val s = scene ?: return
        // off the screen it can wait until it comes in
        if (pos[0] >= s.width || pos[1] >= s.height || pos[0] + owner.width <= 0f || pos[1] + owner.height <= 0f) return
        val far = if (liquid != null) 0.2f else 1f
        if (abs(pos[0] - seenX) > far || abs(pos[1] - seenY) > far) owner.invalidate()
    }

    private fun defaultTint(): Int = when {
        look == null -> 0
        Ui.isDark(owner.context) -> 0x1F000000
        else -> 0x14FFFFFF
    }

    companion object {
        /** No tint asked for. */
        private const val NONE = 0
        /** All glass that has been drawn and is still in the window. */
        private val shown = ArrayList<Glass>()
        private val follower = ViewTreeObserver.OnPreDrawListener {
            for (i in shown.indices.reversed()) {
                val g = shown[i]
                if (g.owner.isAttachedToWindow) g.follow()
                else {
                    g.listed = false
                    shown.removeAt(i)
                }
            }
            true
        }
        var scene: View? = null
            set(v) {
                field?.viewTreeObserver?.removeOnPreDrawListener(follower)
                field = v
                for (g in shown) g.listed = false
                shown.clear()
                v?.viewTreeObserver?.addOnPreDrawListener(follower)
            }

        /** Without wallpaper pixels (system wallpaper mode) glass can only be a tint. */
        fun fallbackTint(c: Context): Int = if (Ui.isDark(c)) 0x8C2C2C2E.toInt() else 0x66FFFFFF
    }
}
