package com.therafsh.dlauncher

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** A picture whose left and right edges are the edges of the screen; ready to be sampled by the card. */
class Pic(val bitmap: Bitmap, screenW: Int, screenH: Int = 0) {
    val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        val k = screenW / bitmap.width.toFloat()
        setLocalMatrix(Matrix().apply { setScale(k, if (screenH > 0) screenH / bitmap.height.toFloat() else k) })
        if (Build.VERSION.SDK_INT >= 33) filterMode = BitmapShader.FILTER_MODE_LINEAR
    }
    val height = if (screenH > 0) screenH.toFloat() else bitmap.height * screenW / bitmap.width.toFloat()
}

/** Everything that decides how one card looks, in pixels. */
class CardLook {
    var left = 0f
    var top = 0f
    var width = 0f
    var height = 0f
    /** Height of the picture that is shown, in card pixels (the card is as wide as the screen). */
    var content = 0f
    var corner = 0f
    val bend = Bend()
    var pic: Pic? = null
    var plain = Color.BLACK
    var bar: Pic? = null
    var barAlpha = 0f
    var icon: Pic? = null
    var iconAlpha = 0f
    var black = 0f
    var frost = 0f
    var wall: Pic? = null
    var alpha = 1f

    fun flat() {
        bend.grow = 1.0; bend.p0 = 0.0; bend.p1 = 0.0; bend.p2 = 0.0
        iconAlpha = 0f; black = 0f; frost = 0f; alpha = 1f; barAlpha = 0f
    }
}

/**
 * Draws an app card the way SpringBoard's mesh does: the picture is bent by three rows (see [Bend]),
 * has a continuous corner in its own space, and carries the icon, the status bar and the shades.
 */
@TargetApi(33)
class CardPaint(private val w: Int) {
    private val bent = RuntimeShader(HEAD + BENT + BODY)
    private val bentPaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.shader = bent }
    /** For cards that keep their shape, which is most of them most of the time: a third of the work. */
    private val plain = RuntimeShader(HEAD + FLAT + BODY)
    private val plainPaint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.shader = plain }
    private val none = Pic(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888), w)

    /** [until]: what lies further to the right is hidden by another card and need not be drawn. */
    fun draw(c: Canvas, k: CardLook, until: Float = Float.MAX_VALUE) {
        if (k.alpha <= 0.003f || k.width < 1f || k.height < 1f) return
        val b = k.bend
        val flat = b.grow == 1.0 && b.p0 == 0.0 && b.p1 == 0.0 && b.p2 == 0.0
        val shader = if (flat) plain else bent
        val paint = if (flat) plainPaint else bentPaint
        shader.setFloatUniform("org", k.left, k.top)
        shader.setFloatUniform("size", k.width, k.height)
        shader.setFloatUniform("full", w.toFloat(), k.content)
        if (!flat) {
            shader.setFloatUniform("shape", b.grow.toFloat(), b.q.toFloat(), b.d.toFloat())
            shader.setFloatUniform("rows", b.p0.toFloat(), b.p1.toFloat(), b.p2.toFloat())
        }
        // Apple's corner reaches 1.5287 radii along the edges; a power curve through its 45 degree point
        val half = min(w.toFloat(), k.content) / 2f
        val r = max(k.corner, 1f)
        val reach = min(1.52866f * r, half)
        val at45 = 1f - min(0.2929f, 0.2915f * r / reach)
        shader.setFloatUniform("corner", reach, ln(0.5f) / ln(at45))
        shader.setFloatUniform("over", k.iconAlpha, if (k.bar == null) 0f else k.barAlpha, k.black, if (k.wall == null) 0f else k.frost)
        shader.setFloatUniform("extra", k.bar?.height ?: 0f, k.alpha, if (k.width < w * 0.72f) 1f else 0f)
        shader.setColorUniform("under", k.plain)
        shader.setInputShader("pic", (k.pic ?: none).shader)
        shader.setInputShader("bar", (k.bar ?: none).shader)
        shader.setInputShader("ico", (k.icon ?: none).shader)
        shader.setInputShader("wall", (k.wall ?: none).shader)
        var x0 = Double.MAX_VALUE
        var x1 = -Double.MAX_VALUE
        for (i in 0..2) {
            x0 = min(x0, b.x(0.0, i / 2.0))
            x1 = max(x1, b.x(1.0, i / 2.0))
        }
        val left = max(-1f, k.left + k.width * x0.toFloat() - 1f)
        val right = min(until, min(c.width + 1f, k.left + k.width * x1.toFloat() + 1f))
        if (right <= left) return
        c.drawRect(
            left, max(-1f, k.top + k.height * b.y(0.0).toFloat() - 1f),
            right, min(c.height + 1f, k.top + k.height * b.y(1.0).toFloat() + 1f),
            paint,
        )
    }

    private companion object {
        const val HEAD = """
uniform shader pic;
uniform shader bar;
uniform shader ico;
uniform shader wall;
uniform float2 org;
uniform float2 size;
uniform float2 full;
uniform float2 corner;  // reach, power
uniform float4 over;    // icon, status bar, black, frost
uniform float3 extra;   // height of the status bar, alpha, four samples or one
layout(color) uniform half4 under;
"""
        const val BENT = """
uniform float3 shape;   // growth, icon left edge, icon offset
uniform float3 rows;    // progress of the top, middle and bottom row

half4 main(float2 xy) {
    // from the screen back into the picture: undo the growth, then the bend of the half we are in
    float2 t = (xy - org) / size;
    float py = 0.5 + (t.y - 0.5) / shape.x;
    float upper = step(py, 0.5);
    float a0 = mix(2.0 * rows.y - rows.z, rows.x, upper);
    float e = 2.0 * mix(rows.z - rows.y, rows.y - rows.x, upper);
    float A = 0.6 * e;
    float B = 1.0 + 0.3 * e - 0.6 * a0;
    float C = py - 0.3 * a0;
    float root = sqrt(max(B * B - 4.0 * A * C, 0.0001));
    float v = 2.0 * C / (B + root);
    float p = a0 + e * v;
    float mid = 0.5 + 0.6 * shape.z * rows.y;
    float px = mid + (t.x + 0.4 * shape.z * (shape.x - 1.0) - mid) / shape.x;
    float s = 1.0 - 0.6 * p;
    float2 l = float2((px - 0.6 * shape.y * p) / s, v) * full;
    // picture pixels per screen pixel
    float2 g = full / (size * shape.x * float2(s, root));
    float2 c2 = full * 0.5;
    float2 k = max((abs(l - c2) - c2) / corner.x + 1.0, 0.0);
    float f = pow(pow(k.x, corner.y) + pow(k.y, corner.y), 1.0 / corner.y);
    float2 n = float2(pow(k.x, corner.y - 1.0), pow(k.y, corner.y - 1.0));
    float cover = clamp(0.5 - (f - 1.0) * corner.x / max(length(n * g), 0.0001), 0.0, 1.0);
"""
        const val FLAT = """
half4 main(float2 xy) {
    float2 l = (xy - org) / size * full;
    float2 g = full / size;
    float2 c2 = full * 0.5;
    float2 out2 = abs(l - c2) - c2;
    float2 k = out2 / corner.x + 1.0;
    float cover;
    if (k.x > 0.0 && k.y > 0.0) {
        float f = pow(pow(k.x, corner.y) + pow(k.y, corner.y), 1.0 / corner.y);
        float2 n = float2(pow(k.x, corner.y - 1.0), pow(k.y, corner.y - 1.0));
        cover = clamp(0.5 - (f - 1.0) * corner.x / max(length(n * g), 0.0001), 0.0, 1.0);
    } else {
        // straight edges need no powers
        float2 d = 0.5 - out2 / g;
        cover = clamp(min(d.x, d.y), 0.0, 1.0);
    }
"""
        const val BODY = """
    if (cover <= 0.0) return half4(0.0);
    half4 col;
    if (extra.z > 0.5) {
        float2 h = g * 0.25;
        col = (pic.eval(l + float2(h.x, 0.5 * h.y)) + pic.eval(l + float2(-0.5 * h.x, h.y)) +
               pic.eval(l + float2(-h.x, -0.5 * h.y)) + pic.eval(l + float2(0.5 * h.x, -h.y))) * 0.25;
    } else {
        col = pic.eval(l);
    }
    col = col + under * (1.0 - col.a);
    if (over.y > 0.0 && l.y < extra.x) {
        half4 b = bar.eval(l) * half(over.y);
        col = b + col * (1.0 - b.a);
    }
    if (over.x > 0.0) col = mix(col, ico.eval(l), half(over.x));
    col.rgb = col.rgb * half(1.0 - over.z);
    if (over.w > 0.0) col = mix(col, wall.eval(xy), half(over.w));
    return col * half(cover * extra.y);
}
"""
    }
}
