package com.therafsh.dlauncher

import android.annotation.TargetApi
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build

/**
 * One kind of iOS 26 glass. The numbers are the inputs of SpringBoard's own "glassBackground" filter
 * and highlight layer; the colours were fitted to screenshots of the closed and the open folder, the
 * dock and the search pill (they agree to 1 or 2 of 255, a little less at the corners).
 */
class GlassLook(
    /** The edge bends the picture behind it like a lens: how deep that reaches and how far it pulls, in points. */
    val depth: Float, val pull: Float,
    /** Which blurred copy of the wallpaper lies behind it. */
    val behind: Behind,
    val light: Face, val dark: Face,
    /** Where the rim is lit from: 0 both sides, 1 top right and bottom left, -1 top left and bottom right. */
    val lit: Float = 0f,
) {
    enum class Behind { THIN, SOFT, MIST, DEEP }

    /** colour = [gain] · c + [luma] · brightness(c) + [add]; the rim is that colour times [rim], plus [rimAdd]. */
    class Face(val gain: Float, val luma: Float, val add: Float, val rim: FloatArray, val rimAdd: Float) {
        /** On the way to [o]. */
        fun to(o: Face, t: Float) = Face(Ui.lerp(gain, o.gain, t), Ui.lerp(luma, o.luma, t), Ui.lerp(add, o.add, t), FloatArray(9) { Ui.lerp(rim[it], o.rim[it], t) }, Ui.lerp(rimAdd, o.rimAdd, t))
    }

    companion object {
        private val CLEAR_LIGHT = Face(1.04f, 0f, 0.075f, floatArrayOf(1.202f, -1.001f, -0.101f, -0.298f, 0.499f, -0.101f, -0.298f, -1.001f, 1.399f), 0.9f)
        private val CLEAR_DARK = Face(1.04f, 0f, 0.075f, floatArrayOf(2.649f, -1.180f, -0.119f, -0.351f, 1.820f, -0.119f, -0.351f, -1.180f, 2.881f), 0.15f)
        private val BAR_RIM_LIGHT = floatArrayOf(1.019f, -0.608f, -0.061f, -0.181f, 0.592f, -0.061f, -0.181f, -0.608f, 1.139f)
        private val BAR_RIM_DARK = floatArrayOf(1.215f, -0.286f, -0.029f, -0.085f, 1.014f, -0.029f, -0.085f, -0.286f, 1.271f)

        /** Folder icons and the panel of an open folder. */
        val FOLDER = GlassLook(20f, 60f, Behind.THIN, CLEAR_LIGHT, CLEAR_DARK)
        val DOCK = GlassLook(20f, 60f, Behind.SOFT, Face(0.919f, -0.193f, 0.179f, BAR_RIM_LIGHT, 0.65f), Face(0.926f, -0.160f, 0.065f, BAR_RIM_DARK, 0.3f))
        val PILL = GlassLook(3.81f, 12.6f, Behind.THIN, Face(0.915f, -0.198f, 0.183f, BAR_RIM_LIGHT, 0.65f), Face(0.935f, -0.141f, 0.063f, BAR_RIM_DARK, 0.3f))
        /** "Edit" and "Done". */
        val BUTTON = GlassLook(3.81f, 12.6f, Behind.THIN, PILL.light, PILL.dark, -1f)
        /** The search field and the pods of the App Library, which lie on its blurred wallpaper. */
        val FIELD = GlassLook(17.28f, 48f, Behind.MIST, CLEAR_LIGHT, CLEAR_DARK)
        val POD = GlassLook(20f, 60f, Behind.MIST, CLEAR_LIGHT, CLEAR_DARK)
        /** The same field over the list of all apps, where the backdrop is darker and blurred more. */
        val LIST_FIELD = GlassLook(17.28f, 48f, Behind.DEEP, CLEAR_LIGHT, CLEAR_DARK)

        /** Spotlight's field: dark, without a lens. */
        val SEARCH = GlassLook(3.81f, 0f, Behind.THIN,
            Face(0.588f, -0.412f, 0.144f, CLEAR_DARK.rim, 0.15f), Face(0.595f, -0.380f, 0.119f, CLEAR_DARK.rim, 0.15f))
        /** ... and the plate under its suggestions: colour times the first plus the second, no rim. */
        val PLATE_LIGHT = floatArrayOf(0.956f, 0.119f)
        val PLATE_DARK = floatArrayOf(0.966f, 0.111f)

        /** The long-press menu and alerts, over the shaded screen; [FAR] is the share of the colour and the brightness all around. */
        val MENU = GlassLook(20f, 60f, Behind.THIN, Face(0.376f, -0.134f, 0.727f, CLEAR_LIGHT.rim, 0.9f), Face(0.363f, -0.2f, 0.058f, CLEAR_DARK.rim, 0.15f))
        val FAR_LIGHT = floatArrayOf(0.397f, 0.019f)
        val FAR_DARK = floatArrayOf(0.378f, 0.22f)
        const val FAR = 160f
        /** Blur of the screen behind it. */
        const val MENU_BLUR = 6f
        /** Its shadow: brightness and saturation of what lies in it, opacity, softness and drop in points. */
        val MENU_SHADOW_LIGHT = floatArrayOf(0.63f, 1.9f, 0.25f, 16f, 8f)
        val MENU_SHADOW_DARK = floatArrayOf(0.47f, 1f, 0.25f, 16f, 8f)

        /** Control Center's tiles over the blurred screen as it is, not over the darkened one around them. */
        val TILE = Face(0.619f, -0.308f, 0.231f, CLEAR_LIGHT.rim, 0.55f)
        /** A notification that comes down over an app, and in Notification Center. */
        val BANNER_LIGHT = Face(0.613f, -0.315f, 0.687f, CLEAR_LIGHT.rim, 0.9f)
        val BANNER_DARK = Face(0.613f, -0.315f, 0.19f, CLEAR_DARK.rim, 0.15f)
        val NOTICE = Face(1.04f, 0f, 0.075f, CLEAR_LIGHT.rim, 0.5f)
        /** The sheet with the notifications on its way: nothing but a lens at its edge. */
        val SHEET = Face(1f, 0f, 0f, CLEAR_LIGHT.rim, 0.5f)

        /** The phone can draw it and [Saver] lets it. Views ask when they are built, so the launcher is built anew after a change. */
        val drawable get() = Build.VERSION.SDK_INT >= 33 && !Saver.noGlass
    }
}

/**
 * The glass as a shader. Everything is worked out in the glass's own points, so a folder that is still
 * small (and a little wider than high) on its way open has a small lens and a thin rim, as on iOS.
 */
private const val SHAPE = """
uniform shader back;
uniform float2 org;        // where the picture's upper left corner is on the screen, pixels
uniform float2 mid;        // middle of the glass on the screen, pixels
uniform float2 box;        // half its size, points
uniform float2 px;         // pixels per point
uniform float2 corner;     // reach of the corner in points, exponent of its curve

// how far outside the edge (negative: inside) of a box of half size b with corners c, and which way is out
float3 edge(float2 q, float2 b, float2 c) {
    float2 a = abs(q) - (b - c.x);
    float2 s = float2(q.x < 0.0 ? -1.0 : 1.0, q.y < 0.0 ? -1.0 : 1.0);
    if (a.x > 0.0 && a.y > 0.0) {
        float2 u = a / c.x;
        float2 v = pow(u, float2(c.y - 1.0));
        float n = pow(dot(u, v), 1.0 / c.y);
        float2 g = v / pow(n, c.y - 1.0);
        float l = length(g);
        return float3((n - 1.0) * c.x / l, g / l * s);
    }
    return a.x > a.y ? float3(a.x - c.x, s.x, 0.0) : float3(a.y - c.x, 0.0, s.y);
}

float3 outline(float2 q) { return edge(q, box, corner); }

float covered(float3 o) { return clamp(0.5 - o.x / length(o.yz / px), 0.0, 1.0); }

float bright(float3 c) { return dot(c, float3(0.2126, 0.7152, 0.0722)); }
"""

private const val STUFF = """
uniform float2 lens;       // depth and pull of the edge, points
uniform float3 face;
uniform float solid;       // at least this opaque, where nothing lies behind
uniform float3 rimR;
uniform float3 rimG;
uniform float3 rimB;
uniform float3 rim;        // added light, width in points, 0: lit from both sides, 1: from top right and bottom left, -1: from the other corners
uniform float even;        // 1: the rim is as bright all round

half4 behind(float2 p);
float3 tint(float2 p);

half4 glass(float2 p, float3 o) {
    float2 n = o.yz;
    float x = 1.0 - clamp(-o.x / lens.x, 0.0, 1.0);
    half4 c = behind(p - n * px * lens.y * (1.0 - sqrt(max(0.0, 1.0 - x * x))));
    float a = max(solid, min(1.0, float(c.a) + face.z));
    float3 b = float3(c.rgb);
    float3 f = clamp(b * face.x + bright(b) * face.y + face.z + tint(p), 0.0, a);
    float t = max(0.0, -o.x) / rim.y;
    if (t < 1.0) {
        float3 r = clamp(float3(dot(f, rimR), dot(f, rimG), dot(f, rimB)) + rim.x, 0.0, a);
        float slant = cos(acos(min(1.0, abs(n.x - n.y) * 0.70710678)) * 0.5625);
        float lit = rim.z < 0.0 ? min(1.0, abs(n.x + n.y) * 0.85) : mix(abs(n.x), slant, rim.z);
        f = mix(f, r, (1.0 - 0.71 * t) * mix(lit, 0.83, even));
    }
    return half4(half3(f), half(a));
}
"""

/** Glass that takes its colour from what lies right behind it. */
private const val GLASS = SHAPE + STUFF + """
float3 tint(float2 p) { return float3(0.0); }
"""

/** Glass over the wallpaper. */
private const val OVER_WALLPAPER = GLASS + """
uniform float2 shade;      // brightness of the picture behind, opacity

half4 behind(float2 p) { return half4(half3(back.eval(p).rgb * shade.x), 1.0); }

half4 main(float2 p) {
    float3 o = outline((p + org - mid) / px);
    float k = covered(o) * shade.y;
    return k <= 0.0 ? half4(0.0) : glass(p + org, o) * half(k);
}
"""

/** The panel of an open folder over the shaded home screen, and that round it if it is wanted. */
private const val OVER_HOME = GLASS + """
uniform float veil;
uniform float whole;       // 1: with what is round the panel

half4 behind(float2 p) { return back.eval(p) * half(1.0 - veil) + half4(0.157, 0.157, 0.157, 1.0) * half(veil); }

half4 main(float2 p) {
    float3 o = outline((p + org - mid) / px);
    float k = covered(o);
    half4 r = whole > 0.0 && k < 1.0 ? behind(p) : half4(0.0);
    return k <= 0.0 ? r : mix(r, glass(p, o), half(k));
}
"""

/** A CoreMaterial luminance curve and saturation, the first two steps of Spotlight's backdrop. */
private const val TONE = """
uniform shader back;
uniform float4 curve;
uniform float2 how;        // share of the curve's grey, saturation

half4 main(float2 p) {
    half4 b = back.eval(p);
    float3 c = float3(b.rgb);
    float3 w = float3(0.2126, 0.7152, 0.0722);
    float l = dot(c, w);
    float t = 1.0 - l;
    float g = t * t * t * curve.x + 3.0 * t * t * l * curve.y + 3.0 * t * l * l * curve.z + l * l * l * curve.w;
    c = mix(c, float3(g), how.x);
    return half4(half3(clamp(mix(float3(dot(c, w)), c, how.y), 0.0, 1.0)), b.a);
}
"""

/** The home screen behind Spotlight, toned and blurred, with the plate and the search field in it. */
private const val OVER_TONED = GLASS + """
uniform float2 plateMid;   // pixels
uniform float2 plateBox;   // half its size, points
uniform float2 plateEdge;  // reach of its corners, points, and their exponent
uniform float3 plate;      // gain, added light, opacity
uniform float shown;       // opacity of the field

half4 behind(float2 p) {
    half4 b = back.eval(p);
    if (plate.z <= 0.0) return b;
    float k = clamp(0.5 - edge((p + org - plateMid) / px, plateBox, plateEdge).x * px.x, 0.0, 1.0) * plate.z;
    return half4(half3(mix(float3(b.rgb), min(float3(b.rgb) * plate.x + plate.y, 1.0), k)), b.a);
}

half4 main(float2 p) {
    float3 o = outline((p + org - mid) / px);
    float k = covered(o) * shown;
    half4 b = behind(p);
    return k <= 0.0 ? b : mix(b, glass(p, o), half(k));
}
"""

/** What scrolls in the App Library with the search field above it: the field's glass bends it, wallpaper and all. */
private const val OVER_SCROLL = GLASS + """
uniform shader wall;

half4 behind(float2 p) {
    half4 b = back.eval(p);
    return b + half4(wall.eval(p + org).rgb, 1.0) * (1.0 - b.a);
}

half4 main(float2 p) {
    float k = covered(outline((p - mid) / px));
    half4 b = back.eval(p);
    return k <= 0.0 ? b : mix(b, glass(p, outline((p - mid) / px)), half(k));
}
"""

/** The shade over the screen behind a menu or an alert. */
private const val DIMMED = """
uniform float4 veil;       // its colour times its opacity, and its opacity

half4 dimmed(half4 b) { return b * half(1.0 - veil.w) + half4(veil); }
"""

/** The screen round an open menu: darker, with the menu's shadow. */
private const val ROUND_MENU = SHAPE + DIMMED + """
uniform float shown;       // opacity of the menu
uniform float4 shadow;     // brightness and saturation of what lies in it, opacity, softness in pixels
uniform float drop;        // pixels

half4 main(float2 p) {
    half4 b = dimmed(back.eval(p));
    float d = edge((p + org - mid - float2(0.0, drop)) / px, box, corner).x * px.x;
    float3 c = float3(b.rgb);
    float l = bright(c);
    float3 s = clamp(shadow.x * (l + shadow.y * (c - l)), 0.0, 1.0);
    c = mix(c, s, shown * shadow.z / (1.0 + exp(1.7 * d / shadow.w)));
    return half4(half3(c), b.a);
}
"""

/** ... and that glass alone, over the blurred screen. It is also coloured by all that lies far around it. */
private const val IN_MENU = SHAPE + STUFF + DIMMED + """
uniform shader wide;
uniform float shown;
uniform float2 far;        // how much of that colour, and of its brightness

half4 behind(float2 p) { return dimmed(back.eval(p)); }

float3 tint(float2 p) {
    float3 c = float3(dimmed(wide.eval(p + org)).rgb);
    float l = bright(c);
    return far.x * (c - l) + far.y * l;
}

half4 main(float2 p) {
    float3 o = outline((p + org - mid) / px);
    float k = covered(o) * shown;
    return k <= 0.0 ? half4(0.0) : glass(p, o) * half(k);
}
"""

/** The shadow around a piece of glass, not under it: the glass would show it. */
private const val HALO = SHAPE + """
uniform float3 shadow;     // opacity, softness and drop in pixels

half4 main(float2 p) {
    float d = edge((p + org - mid - float2(0.0, shadow.z)) / px, box, corner).x * px.x;
    return half4(0.0, 0.0, 0.0, shadow.x / (1.0 + exp(1.7 * d / shadow.y)) * (1.0 - covered(outline((p + org - mid) / px))));
}
"""

/** One half of a crossfade from blurred (above) to sharp (below). */
private const val BAND = """
uniform shader back;
uniform float3 band;       // blurred above the first, sharp below the second; 1: the blurred half, 0: the sharp one

half4 main(float2 p) {
    float m = 1.0 - smoothstep(band.x, band.y, p.y);
    return back.eval(p) * half(band.z > 0.5 ? m : 1.0 - m);
}
"""

@TargetApi(33)
private fun RuntimeShader.shape(cx: Float, cy: Float, w: Float, h: Float, sx: Float, sy: Float, radius: Float) {
    val hw = w / 2f
    val hh = h / 2f
    val small = minOf(hw, hh)
    // a full round end is a circle, any smaller corner the "continuous" curve
    val round = radius >= small - 0.01f
    setFloatUniform("mid", cx, cy)
    setFloatUniform("box", hw, hh)
    setFloatUniform("px", sx, sy)
    setFloatUniform("corner", if (round) small else minOf(radius * 1.4f, small), if (round) 2f else 2.9f)
}

@TargetApi(33)
private fun RuntimeShader.look(depth: Float, pull: Float, f: GlassLook.Face, rimWidth: Float, slant: Float, even: Float = 0f, solid: Float = 0f) {
    setFloatUniform("even", even)
    setFloatUniform("solid", solid)
    setFloatUniform("lens", depth, pull)
    setFloatUniform("face", f.gain, f.luma, f.add)
    setFloatUniform("rimR", f.rim[0], f.rim[1], f.rim[2])
    setFloatUniform("rimG", f.rim[3], f.rim[4], f.rim[5])
    setFloatUniform("rimB", f.rim[6], f.rim[7], f.rim[8])
    setFloatUniform("rim", f.rimAdd, rimWidth, slant)
}

/** Draws one piece of glass over the wallpaper. */
@TargetApi(33)
class WallpaperGlass(private val look: GlassLook) {
    private val shader = RuntimeShader(OVER_WALLPAPER)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.shader = shader }
    private var of: Bitmap? = null

    private fun map() = when (look.behind) {
        GlassLook.Behind.THIN -> Wallpaper.thin
        GlassLook.Behind.SOFT -> Wallpaper.soft
        GlassLook.Behind.MIST -> Wallpaper.mist
        GlassLook.Behind.DEEP -> Wallpaper.deep
    }

    val ready get() = map() != null

    /** [x], [y]: where the canvas lies on the screen; [radius] in pixels. */
    fun paint(bounds: RectF, x: Float, y: Float, radius: Float, dark: Boolean, alpha: Float) = paint(x, y, alpha) {
        val k = Ui.ptScale
        it.shape(bounds.centerX() + x, bounds.centerY() + y, bounds.width() / k, bounds.height() / k, k, k, radius / k)
        it.look(look.depth, look.pull, if (dark) look.dark else look.light, 1f, look.lit)
    }

    /** The same with a shape and a look that [form] gives it. */
    fun paint(x: Float, y: Float, alpha: Float, form: (RuntimeShader) -> Unit): Paint? {
        val b = map() ?: return null
        if (of !== b) {
            of = b
            shader.setInputShader("back", BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
                it.filterMode = BitmapShader.FILTER_MODE_LINEAR
                it.setLocalMatrix(Matrix().apply { setScale(Wallpaper.width / b.width.toFloat(), Wallpaper.height / b.height.toFloat()) })
            })
        }
        form(shader)
        shader.setFloatUniform("org", x, y)
        // as bright as the launcher shows the wallpaper there; the App Library's copies already are
        val ready = look.behind == GlassLook.Behind.MIST || look.behind == GlassLook.Behind.DEEP
        shader.setFloatUniform("shade", if (ready) 1f else Wallpaper.shade, alpha)
        paint.shader = shader
        return paint
    }
}

/** One piece of glass over any picture as large as the screen. */
@TargetApi(33)
class PictureGlass {
    private val shader = RuntimeShader(OVER_WALLPAPER)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.shader = shader }

    /**
     * [r] on the screen, with [sx] and [sy] pixels to each of its own points and corners of [radius] of them; [back] lies
     * behind it, [light] times as bright. [y]: how far below the top of the screen the canvas begins.
     */
    fun paint(
        back: Shader, r: RectF, radius: Float, face: GlassLook.Face, alpha: Float = 1f, light: Float = 1f,
        sx: Float = Ui.ptScale, sy: Float = Ui.ptScale, y: Float = 0f,
    ): Paint {
        shader.setInputShader("back", back)
        shader.shape(r.centerX(), r.centerY() + y, r.width() / sx, r.height() / sy, sx, sy, radius)
        shader.look(20f, 60f, face, 1f, 0f)
        shader.setFloatUniform("org", 0f, y)
        shader.setFloatUniform("shade", light, alpha)
        paint.shader = shader
        return paint
    }
}

/** The soft shadow of such a piece. */
@TargetApi(33)
class Halo {
    private val shader = RuntimeShader(HALO)
    private val paint = Paint()

    /** As [PictureGlass.paint]; [soft] and [drop] in points. */
    fun paint(r: RectF, radius: Float, sx: Float, sy: Float, dark: Float, soft: Float, drop: Float): Paint {
        shader.shape(r.centerX(), r.centerY(), r.width() / sx, r.height() / sy, sx, sy, radius)
        shader.setFloatUniform("org", 0f, 0f)
        shader.setFloatUniform("shadow", dark, soft * sy, drop * sy)
        paint.shader = shader
        return paint
    }
}

/** The home screen, blurred by some pixels, with glass over it that bends it. */
interface Pane {
    fun draw(c: Canvas, s: Soft, blur: Float)

    /** What is open on the home screen is [size] times as large, seen from the point [x], [y] of the screen. */
    fun zoom(size: Float, x: Float, y: Float)

    /** The same for a still picture: [home] is the blurred home screen, small, for a [w] pixels wide screen. */
    fun paint(home: Bitmap, w: Int, h: Int): Paint
}

private class Zoom(val size: Float = 1f, private val cx: Float = 0f, private val cy: Float = 0f) {
    fun x(v: Float) = cx + (v - cx) * size
    fun y(v: Float) = cy + (v - cy) * size
    fun of(r: RectF) = RectF(x(r.left), y(r.top), x(r.right), y(r.bottom))
}

private fun stretched(b: Bitmap, w: Int, h: Int) = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
    it.setLocalMatrix(Matrix().apply { setScale(w / b.width.toFloat(), h / b.height.toFloat()) })
}

/** Spotlight's backdrop with the plate of suggestions and the field, which grows out of the home screen's search pill. */
@TargetApi(33)
class SpotlightPane : Pane {
    private val tone = RuntimeShader(TONE)
    private val shader = RuntimeShader(OVER_TONED)
    private val forStills by lazy { RuntimeShader(OVER_TONED) }
    private var state: ((RuntimeShader, Zoom) -> Unit) = { _, _ -> }
    private var zoom = Zoom()
    private val area = Rect()
    private val at = RectF()
    private val under = RectF()
    private var underAlpha = 0f
    /** The first step for what lies behind, and what it was made for. */
    private var toned: RenderEffect? = null
    private var tonedFor = 0f to false

    override fun zoom(size: Float, x: Float, y: Float) {
        zoom = Zoom(size, x, y)
    }

    /**
     * [field] on the screen, [f] 0: still the pill, 1: the field; [plate] on the screen with [plateAlpha];
     * [veil] how far the backdrop has turned.
     */
    fun set(field: RectF, f: Float, plate: RectF, plateAlpha: Float, veil: Float, dark: Boolean) {
        val k = Ui.ptScale
        val pill = GlassLook.PILL
        val bar = GlassLook.SEARCH
        val t = Ui.clamp01(f)
        val face = (if (dark) pill.dark else pill.light).to(if (dark) bar.dark else bar.light, t)
        at.set(field)
        under.set(plate)
        underAlpha = plateAlpha
        state = { it, z ->
            it.shape(z.x(at.centerX()), z.y(at.centerY()), at.width() / k, at.height() / k, k * z.size, k * z.size, at.height() / 2f / k)
            it.look(pill.depth, pill.pull * (1f - t), face, 1f, 0f, t)
            it.setFloatUniform("shown", 1f)
            it.setFloatUniform("plateMid", z.x(under.centerX()), z.y(under.centerY()))
            it.setFloatUniform("plateBox", under.width() / 2f / k, under.height() / 2f / k)
            it.setFloatUniform("plateEdge", IosSpec.PLATE_CORNER * 1.4f, 2.9f)
            val p = if (dark) GlassLook.PLATE_DARK else GlassLook.PLATE_LIGHT
            it.setFloatUniform("plate", p[0], p[1], if (under.isEmpty) 0f else plateAlpha)
        }
        if (toned != null && tonedFor == veil to dark) return
        tonedFor = veil to dark
        val m = if (dark) IosSpec.SPOTLIGHT_DARK else IosSpec.SPOTLIGHT_LIGHT
        val c = m.lum ?: return
        tone.setFloatUniform("curve", c[0], c[1], c[2], c[3])
        tone.setFloatUniform("how", m.lumAmount * veil, Ui.lerp(1f, m.saturation, veil))
        toned = RenderEffect.createRuntimeShaderEffect(tone, "back")
    }

    override fun draw(c: Canvas, s: Soft, blur: Float) {
        s.blur(blur, toned)
        s.blurred(c)
        state(shader, zoom)
        if (!under.isEmpty && underAlpha > 0f) glass(0, zoom.of(under), c, s)
        glass(1, zoom.of(at), c, s)
    }

    private fun glass(i: Int, r: RectF, c: Canvas, s: Soft) {
        Soft.around(r, 2f, c.width, c.height, area)
        s.piece(i, c, area, true) { x, y ->
            shader.setFloatUniform("org", x, y)
            RenderEffect.createRuntimeShaderEffect(shader, "back")
        }
    }

    override fun paint(home: Bitmap, w: Int, h: Int): Paint {
        val s = forStills
        state(s, Zoom())
        s.setInputShader("back", stretched(home, w, h).also { it.filterMode = BitmapShader.FILTER_MODE_LINEAR })
        return Paint().also { it.shader = s }
    }
}

/** The open folder's panel. */
@TargetApi(33)
class FolderPane : Pane {
    private val shader = RuntimeShader(OVER_HOME)
    private val forStills by lazy { RuntimeShader(OVER_HOME).also { it.setFloatUniform("whole", 1f) } }
    private var state: ((RuntimeShader, Zoom) -> Unit) = { _, _ -> }
    private var zoom = Zoom()
    private val area = Rect()
    private val at = RectF()
    private var shade = 0f
    private val bare = WallpaperGlass(GlassLook.FOLDER)
    private var docked = false

    override fun zoom(size: Float, x: Float, y: Float) {
        zoom = Zoom(size, x, y)
    }

    /**
     * [panel] on the screen; [w] × [h] points when open; [radius] in those points; [fade] 0: still looks like the
     * closed icon ([small] times the size), 1: open; [veil] how dark it is around the panel. [docked]: its icon is in the dock.
     */
    fun set(panel: RectF, w: Float, h: Float, radius: Float, small: Float, fade: Float, veil: Float, dark: Boolean, docked: Boolean = false) {
        val g = GlassLook.FOLDER
        val x = panel.centerX()
        val y = panel.centerY()
        val sx = panel.width() / w
        val sy = panel.height() / h
        state = { it, z ->
            it.shape(z.x(x), z.y(y), w, h, sx * z.size, sy * z.size, radius)
            it.look(Ui.lerp(g.depth / small, g.depth, fade), Ui.lerp(g.pull / small, g.pull, fade), if (dark) g.dark else g.light, Ui.lerp(1f / small, 1f, fade), fade)
        }
        at.set(panel)
        shade = veil
        this.docked = docked
    }

    override fun draw(c: Canvas, s: Soft, blur: Float) {
        Soft.around(zoom.of(at), 2f, c.width, c.height, area)
        val seen = s.faint(blur)
        if (seen < 1f) low(c, s)
        if (seen <= 0f) return
        s.blurred(c, seen)
        if (shade > 0f) c.drawColor(Color.pack(0.157f, 0.157f, 0.157f, shade * seen))
        glass(0, c, s, true, seen)
    }

    /**
     * Without the blur, at both ends of the way, the panel is where the closed icon's glass is: right on the wallpaper, with
     * the names and the other icons over it. In the dock it lies on that one's glass.
     */
    private fun low(c: Canvas, s: Soft) {
        val p = bare.paint(0f, 0f, 1f) { state(it, zoom) }
        if (p == null) {
            s.sharp(c)
            glass(1, c, s, false, 1f)
            return
        }
        s.ground(c)
        if (docked) s.front(c)
        c.drawRect(area, p)
        if (!docked) s.front(c)
    }

    private fun glass(i: Int, c: Canvas, s: Soft, soft: Boolean, seen: Float) {
        state(shader, zoom)
        shader.setFloatUniform("veil", shade)
        s.piece(i, c, area, soft, seen) { x, y ->
            shader.setFloatUniform("org", x, y)
            RenderEffect.createRuntimeShaderEffect(shader, "back")
        }
    }

    override fun paint(home: Bitmap, w: Int, h: Int): Paint {
        val shader = forStills
        state(shader, Zoom())
        shader.setFloatUniform("veil", shade)
        shader.setInputShader("back", stretched(home, w, h).also { it.filterMode = BitmapShader.FILTER_MODE_LINEAR })
        return Paint().also { it.shader = shader }
    }
}

/**
 * An open menu or an alert in the screen behind it: a [w] × [h] pixels large one, whose colours round about are [wide],
 * a tiny picture, under a [veil].
 */
@TargetApi(33)
class MenuPane(wide: Bitmap, w: Int, h: Int, private val dark: Boolean, private val veil: Int) {
    private val programs = (spare ?: Programs()).also { spare = null }
    private val round = programs.round
    private val inside = programs.inside
    private val ring = Rect()
    private val area = Rect()
    private var shown = 0f
    private var shade = 0f

    init {
        inside.setInputShader("wide", stretched(wide, w, h).also { it.filterMode = BitmapShader.FILTER_MODE_LINEAR })
        val far = if (dark) GlassLook.FAR_DARK else GlassLook.FAR_LIGHT
        inside.setFloatUniform("far", far[0], far[1])
        val s = if (dark) GlassLook.MENU_SHADOW_DARK else GlassLook.MENU_SHADOW_LIGHT
        round.setFloatUniform("shadow", s[0], s[1], s[2], Ui.pt(s[3]))
        round.setFloatUniform("drop", Ui.pt(s[4]))
    }

    /** It will not be drawn any more. */
    fun done() {
        spare = programs
    }

    /** The plate never leaves [r] on its way; the same pixels are worked out all the time. */
    fun room(r: RectF, w: Int, h: Int) {
        Soft.around(r, 2f, w, h, area)
        // the shadow is not to be seen any more that far away; from side to side, so that what is left is two plain bands
        Soft.around(RectF(0f, r.top, w.toFloat(), r.bottom), Ui.pt(56f), w, h, ring)
    }

    /** The plate, [w] × [h] points and [scale] times that, with its middle at [x], [y]; [shown] its opacity, [dim] that of the veil. */
    fun set(x: Float, y: Float, w: Float, h: Float, scale: Float, radius: Float, shown: Float, dim: Float) {
        val k = Ui.ptScale * scale
        val g = GlassLook.MENU
        val a = Color.alpha(veil) / 255f * dim
        this.shown = shown
        shade = a
        for (s in arrayOf(round, inside)) {
            s.shape(x, y, w, h, k, k, radius)
            s.setFloatUniform("shown", shown)
            s.setFloatUniform("veil", Color.red(veil) / 255f * a, Color.green(veil) / 255f * a, Color.blue(veil) / 255f * a, a)
        }
        inside.look(g.depth, g.pull, if (dark) g.dark else g.light, 1f, 1f, solid = 0.9f)
    }

    fun draw(c: Canvas, s: Soft) {
        if (shown <= 0f) {
            dimmed(c, s, 0, c.height)
            return
        }
        dimmed(c, s, 0, ring.top)
        dimmed(c, s, ring.bottom, c.height)
        s.piece(0, c, ring, false) { x, y ->
            round.setFloatUniform("org", x, y)
            RenderEffect.createRuntimeShaderEffect(round, "back")
        }
        s.blur(Ui.pt(GlassLook.MENU_BLUR))
        s.piece(1, c, area, true) { x, y ->
            inside.setFloatUniform("org", x, y)
            RenderEffect.createRuntimeShaderEffect(inside, "back")
        }
    }

    /** The screen between two heights, only darker. */
    private fun dimmed(c: Canvas, s: Soft, top: Int, bottom: Int) {
        if (bottom <= top) return
        c.save()
        c.clipRect(0, top, c.width, bottom)
        s.sharp(c)
        if (shade > 0f) c.drawColor(Color.pack(Color.red(veil) / 255f, Color.green(veil) / 255f, Color.blue(veil) / 255f, shade))
        c.restore()
    }

    private class Programs {
        val round = RuntimeShader(ROUND_MENU)
        val inside = RuntimeShader(IN_MENU)
    }

    companion object {
        /** Reading them takes a phone some milliseconds, and just when the menu shall open there are none to spare. */
        private var spare: Programs? = null
    }
}

/**
 * The top edge of something that scrolls: it blurs there the way it does under a bar on iOS 26, and with a [look]
 * it also shows through the glass of a field in that bar. The effect belongs on the scrolling view.
 */
@TargetApi(33)
class ScrollEdge(private val look: GlassLook?) {
    private val glass = if (look != null) RuntimeShader(OVER_SCROLL) else null
    private val soft = RuntimeShader(BAND)
    private val sharp = RuntimeShader(BAND)
    private var of: Bitmap? = null

    /** Blurred above [full], sharp below [none]; [field] in pixels of the view, which lies at [x] on the screen. */
    fun effect(field: RectF?, full: Float, none: Float, x: Float, dark: Boolean): RenderEffect {
        val r = (Ui.pt(BLUR) - 0.5f) / 0.57735f
        soft.setFloatUniform("band", full, none, 1f)
        sharp.setFloatUniform("band", full, none, 0f)
        val both = RenderEffect.createBlendModeEffect(
            RenderEffect.createRuntimeShaderEffect(sharp, "back"),
            RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(soft, "back"), RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL)),
            BlendMode.PLUS,
        )
        val wall = Wallpaper.mist
        if (glass == null || look == null || field == null || wall == null) return both
        if (of !== wall) {
            of = wall
            glass.setInputShader("wall", BitmapShader(wall, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
                it.filterMode = BitmapShader.FILTER_MODE_LINEAR
                it.setLocalMatrix(Matrix().apply { setScale(Wallpaper.width / wall.width.toFloat(), Wallpaper.height / wall.height.toFloat()) })
            })
        }
        val k = Ui.ptScale
        glass.shape(field.centerX(), field.centerY(), field.width() / k, field.height() / k, k, k, field.height() / 2f / k)
        glass.look(look.depth, look.pull, if (dark) look.dark else look.light, 1f, 0f)
        glass.setFloatUniform("org", x, 0f)
        return RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(glass, "back"), both)
    }

    private companion object {
        /** Points. */
        const val BLUR = 2.5f
    }
}
