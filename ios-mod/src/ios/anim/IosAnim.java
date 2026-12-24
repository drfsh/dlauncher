package ios.anim;

import android.animation.ValueAnimator;
import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.WeakHashMap;

/**
 * iOS (SpringBoard) motion for POCO Launcher / MIUI Home.
 *
 * The launcher already drives its transitions with springs described by a damping ratio and a
 * "response" (stiffness = (2 * PI / response)^2, mass = 1). That is exactly how Apple describes
 * its springs (UIKit / SwiftUI / SpringBoard's SBFFluidBehaviorSettings), so iOS values can be
 * dropped in 1:1. This class is called from small hooks patched into the launcher's smali.
 *
 * Every value can be changed live, without rebuilding, through Settings.Global, e.g.:
 *   adb shell settings put global ios_anim_slowmo 5      (5x slow motion)
 *   adb shell settings put global ios_close_response 0.5
 *   adb shell settings delete global ios_close_response (back to the built-in default)
 * See README for the full key list.
 */
public final class IosAnim {
    private static final String TAG = "IosAnim";

    private IosAnim() {
    }

    // ------------------------------------------------------------------------------------------
    // Live configuration (Settings.Global, cached, invalidated by a ContentObserver)
    // ------------------------------------------------------------------------------------------

    private static final HashMap<String, Float> sCache = new HashMap<>();
    private static final HashSet<String> sObserved = new HashSet<>();
    private static volatile ContentResolver sResolver;
    private static ContentObserver sObserver;
    private static Handler sMain;

    private static Handler main() {
        if (sMain == null) {
            sMain = new Handler(Looper.getMainLooper());
        }
        return sMain;
    }

    private static ContentResolver resolver() {
        ContentResolver r = sResolver;
        if (r == null) {
            try {
                Context c = com.miui.home.launcher.Application.getLauncherApplication();
                if (c != null) {
                    r = c.getContentResolver();
                    sResolver = r;
                }
            } catch (Throwable ignored) {
            }
        }
        return r;
    }

    public static float get(String key, float def) {
        synchronized (sCache) {
            Float v = sCache.get(key);
            if (v != null) {
                return v;
            }
        }
        ContentResolver r = resolver();
        if (r == null) {
            return def;
        }
        float val = def;
        try {
            String s = Settings.Global.getString(r, key);
            if (s != null) {
                s = s.trim();
                if (s.length() > 0) {
                    float p = Float.parseFloat(s);
                    if (!Float.isNaN(p) && !Float.isInfinite(p)) {
                        val = p;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        observe(r, key);
        synchronized (sCache) {
            sCache.put(key, val);
        }
        return val;
    }

    private static void observe(ContentResolver r, String key) {
        synchronized (sObserved) {
            if (!sObserved.add(key)) {
                return;
            }
            if (sObserver == null) {
                sObserver = new ContentObserver(main()) {
                    @Override
                    public void onChange(boolean selfChange) {
                        clearCache();
                    }

                    @Override
                    public void onChange(boolean selfChange, Uri uri) {
                        clearCache();
                    }
                };
            }
        }
        try {
            r.registerContentObserver(Settings.Global.getUriFor(key), false, sObserver);
        } catch (Throwable ignored) {
        }
    }

    private static void clearCache() {
        synchronized (sCache) {
            sCache.clear();
        }
    }

    /** Master switch: settings put global ios_anim_enabled 0 restores the stock HyperOS motion. */
    public static boolean enabled() {
        return get("ios_anim_enabled", 1f) > 0.5f;
    }

    /** Slow motion factor for studying the motion: 1 = real speed, 4 = four times slower. */
    public static float slowmo() {
        float s = get("ios_anim_slowmo", 1f);
        if (!(s >= 0.1f)) {
            s = 1f;
        }
        return Math.min(s, 20f);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    // ------------------------------------------------------------------------------------------
    // Global speed: hook in TransitionAnimDurationHelper.getAnimDurationRatio()
    // The launcher multiplies every gesture / transition spring response by this ratio
    // (window, home layer, wallpaper, blur, recents cards), so slow motion stays consistent.
    // ------------------------------------------------------------------------------------------

    public static float durationRatio(float orig) {
        return orig * slowmo();
    }

    // ------------------------------------------------------------------------------------------
    // App window springs: hook in RectFSpringAnim.setAnimParam(key, damping, response, impulse)
    // ------------------------------------------------------------------------------------------

    private static String group(Object animType) {
        if (animType == null) {
            return null;
        }
        switch (animType.toString()) {
            case "OPEN_FROM_HOME":
                return "open";            // tap an icon: the icon grows into the app
            case "OPEN_FROM_RECENTS":
                return "open_recents";    // tap a card in the app switcher
            case "CLOSE_TO_HOME":
            case "CLOSE_TO_ELEMENT":
                return "close";           // home gesture: the app flies back into its icon
            case "CLOSE_TO_HOME_CENTER":
            case "CLOSE_FROM_FEED":
                return "close_center";    // no icon on screen: shrink towards the centre
            case "CLOSE_TO_RECENTS":
                return "recents";         // swipe up and hold: the app becomes a card
            case "APP_TO_APP":
            case "START_FIRST_TASK":
                return "switch";          // swipe along the bottom edge
            case "CLOSE_TO_DRAG":
                return "track";           // the card following the finger
            default:
                return null;
        }
    }

    private static String prop(String key) {
        if (key == null) {
            return null;
        }
        switch (key) {
            case "centerX":
            case "centerY":
                return "pos";
            case "Width":
            case "Height":
                return "size";
            case "Ratio":
                return "ratio";
            case "RadiusRatio":
                return "radius";
            case "Alpha":
                return "alpha";
            default:
                return null;          // e.g. SurfaceExtAlpha: keep the launcher's own value
        }
    }

    /** Base response of a group, in seconds (before slow motion). */
    private static float baseResponse(String g) {
        switch (g) {
            case "open":
                return 0.45f;   // iOS 26 launch feel (stock iOS 15 SBFFluidBehaviorSettings ~0.37)
            case "close":
            case "close_center":
                return 0.45f;
            case "open_recents":
                return 0.42f;
            case "recents":
            case "switch":
                return 0.40f;
            case "track":
                return 0.13f;   // finger tracking: critically damped and tight
            default:
                return -1f;
        }
    }

    private static float defaultResponse(String g, String p) {
        float base = baseResponse(g);
        if (base <= 0f) {
            return -1f;
        }
        boolean zoom = "open".equals(g) || "close".equals(g) || "close_center".equals(g);
        if (zoom && "ratio".equals(p)) {
            // Apple: "the icon elastically stretches down to become the app as it opens, and
            // stretches up in the opposite direction as you close it". A slightly slower aspect
            // ratio spring gives that stretch.
            return base * get("ios_stretch", 1.12f);
        }
        if ("alpha".equals(p) && ("open".equals(g) || "open_recents".equals(g))) {
            return get("ios_open_fade", 0.22f);   // the app content crossfades in early
        }
        return base;
    }

    public static float windowDamping(Object animType, String key, float orig) {
        try {
            if (!enabled()) {
                return orig;
            }
            String g = group(animType);
            String p = prop(key);
            if (g == null || p == null) {
                return orig;
            }
            // Apple tunes app zooms with 100% damping (no overshoot).
            float d = get("ios_" + g + "_damping", 1.0f);
            return clamp(get("ios_" + g + "_" + p + "_damping", d), 0.05f, 3f);
        } catch (Throwable t) {
            return orig;
        }
    }

    public static float windowResponse(Object animType, String key, float orig) {
        try {
            if (!enabled()) {
                return orig;
            }
            String g = group(animType);
            String p = prop(key);
            if (g == null || p == null) {
                return orig;
            }
            float r = defaultResponse(g, p);
            if (r <= 0f) {
                return orig;
            }
            float groupOverride = get("ios_" + g + "_response", -1f);
            if (groupOverride > 0f) {
                r = r * (groupOverride / baseResponse(g));
            }
            return clamp(get("ios_" + g + "_" + p + "_response", r), 0.02f, 5f);
        } catch (Throwable t) {
            return orig;
        }
    }

    // ------------------------------------------------------------------------------------------
    // Home screen layer (icons + dock): hooks in ShortcutMenuLayerParams.Companion
    // HyperOS pushes the home screen back (scale 0.85) while an app is open, so icons grow when
    // you return. iOS does the opposite: the home screen zooms past you when an app opens and
    // settles back from a larger scale when you go home.
    // ------------------------------------------------------------------------------------------

    public static float homeAppScale(float orig) {
        return enabled() ? clamp(get("ios_home_zoom", 1.15f), 0.5f, 2f) : orig;
    }

    public static float homeRecentScale(float orig) {
        return enabled() ? clamp(get("ios_home_zoom_recents", 1.06f), 0.5f, 2f) : orig;
    }

    public static float homeResponse(float orig) {
        return enabled() ? clamp(get("ios_home_response", 0.45f), 0.05f, 3f) : orig;
    }

    // ------------------------------------------------------------------------------------------
    // Icon touch: iOS darkens a pressed icon instead of shrinking it. Hooks in ItemIcon.
    // ------------------------------------------------------------------------------------------

    public static double iconDownScale(double orig) {
        return enabled() ? (double) get("ios_icon_press_scale", 1f) : orig;
    }

    public static float iconDownScaleF(float orig) {
        return enabled() ? get("ios_icon_press_scale", 1f) : orig;
    }

    private static final Interpolator LINEAR = new LinearInterpolator();
    private static final Interpolator EASE_OUT = new PathInterpolator(0.25f, 0.1f, 0.25f, 1f);
    private static final WeakHashMap<View, Press> sPress = new WeakHashMap<>();
    private static final HashMap<Class<?>, Method> sIconGetter = new HashMap<>();

    private static View iconView(View item) {
        try {
            Class<?> c = item.getClass();
            Method m;
            synchronized (sIconGetter) {
                m = sIconGetter.get(c);
                if (m == null && !sIconGetter.containsKey(c)) {
                    try {
                        m = c.getMethod("getIconImageView");
                    } catch (NoSuchMethodException e) {
                        m = null;
                    }
                    sIconGetter.put(c, m);
                }
            }
            if (m != null) {
                Object o = m.invoke(item);
                if (o instanceof View) {
                    return (View) o;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static void iconPress(View item, boolean down) {
        try {
            if (item == null) {
                return;
            }
            Press p = sPress.get(item);
            if (!enabled() || get("ios_icon_press_dim", 0.32f) <= 0f) {
                if (p != null) {
                    p.release(true);
                }
                return;
            }
            if (p == null) {
                if (!down) {
                    return;
                }
                View target = iconView(item);
                p = new Press(target != null ? target : item);
                sPress.put(item, p);
            }
            if (down) {
                p.press();
            } else {
                p.release(false);
            }
        } catch (Throwable t) {
            Log.w(TAG, "iconPress", t);
        }
    }

    private static final class Press implements Runnable {
        private final WeakReference<View> mView;
        private final Paint mPaint = new Paint();
        private final ColorMatrix mMatrix = new ColorMatrix();
        private ValueAnimator mAnim;
        private float mAmount;
        private boolean mLayered;
        private int mPrevLayerType;

        Press(View v) {
            mView = new WeakReference<>(v);
        }

        void press() {
            View v = mView.get();
            if (v == null) {
                return;
            }
            v.removeCallbacks(this);
            // Like a UIScrollView, wait a moment so a page swipe doesn't flash every icon.
            long delay = (long) get("ios_icon_press_delay_ms", 70f);
            if (delay > 0) {
                v.postDelayed(this, delay);
            } else {
                run();
            }
        }

        void release(boolean immediately) {
            View v = mView.get();
            if (v == null) {
                return;
            }
            v.removeCallbacks(this);
            if (immediately) {
                if (mAnim != null) {
                    mAnim.cancel();
                }
                apply(v, 0f);
            } else {
                animateTo(0f);
            }
        }

        @Override
        public void run() {
            animateTo(1f);
        }

        private void animateTo(float target) {
            View v = mView.get();
            if (v == null) {
                return;
            }
            if (mAnim != null) {
                mAnim.cancel();
                mAnim = null;
            }
            if (Math.abs(mAmount - target) < 0.001f) {
                apply(v, target);
                return;
            }
            boolean in = target > mAmount;
            ValueAnimator a = ValueAnimator.ofFloat(mAmount, target);
            float ms = in ? get("ios_icon_press_in_ms", 80f) : get("ios_icon_press_out_ms", 320f);
            a.setDuration((long) Math.max(0f, ms * slowmo()));
            a.setInterpolator(in ? LINEAR : EASE_OUT);
            a.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator va) {
                    View vv = mView.get();
                    if (vv != null) {
                        apply(vv, (Float) va.getAnimatedValue());
                    }
                }
            });
            mAnim = a;
            a.start();
        }

        private void apply(View v, float amount) {
            mAmount = amount;
            float dim = clamp(get("ios_icon_press_dim", 0.32f), 0f, 1f) * amount;
            if (dim <= 0.002f) {
                if (mLayered) {
                    v.setLayerType(mPrevLayerType, null);
                    mLayered = false;
                }
                return;
            }
            float s = 1f - dim;
            mMatrix.setScale(s, s, s, 1f);
            mPaint.setColorFilter(new ColorMatrixColorFilter(mMatrix));
            if (!mLayered) {
                mPrevLayerType = v.getLayerType();
                v.setLayerType(View.LAYER_TYPE_HARDWARE, mPaint);
                mLayered = true;
            } else {
                v.setLayerPaint(mPaint);
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Folders: hook at the end of FolderAnimController(.Pre).initAnimRate()
    // HyperOS flies every icon out with a per-row/column delay; an iOS folder zooms open as one
    // piece. Folme springs don't go through the transition ratio, so slow motion is applied here.
    // ------------------------------------------------------------------------------------------

    public static void folder(Object controller) {
        try {
            if (controller == null || !enabled()) {
                return;
            }
            float s = slowmo();
            float response = clamp(get("ios_folder_response", 0.42f), 0.05f, 3f) * s;
            float damping = clamp(get("ios_folder_damping", 0.88f), 0.05f, 3f);
            float stagger = Math.max(0f, get("ios_folder_stagger", 0f)) * s;
            setFloatField(controller, "BASE_RESPONSE", response);
            setFloatField(controller, "RESPONSE_NORMAL", response);
            setFloatField(controller, "ROW_RES_DIFF", stagger);
            setFloatField(controller, "COL_RES_DIFF", stagger);
            setFloatField(controller, "DAMPING", damping);
            setFloatField(controller, "DAMPING_NORMAL", damping);
        } catch (Throwable t) {
            Log.w(TAG, "folder", t);
        }
    }

    private static void setFloatField(Object o, String name, float value) {
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                if (f.getType() == float.class) {
                    f.setAccessible(true);
                    f.setFloat(o, value);
                }
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable t) {
                Log.w(TAG, "field " + name, t);
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Signature: the modded launcher is re-signed, so "same signature as Home" checks (theme
    // lock-screen wallpaper requests, Mi Home manager) would start failing. Accept packages signed
    // by the stock launcher's certificate (Xiaomi "MIUI" key) as well, which keeps stock behaviour.
    // Hook replaces com.miui.home.launcher.common.Utilities.isSameSignatureWhitHome().
    // ------------------------------------------------------------------------------------------

    private static final String STOCK_HOME_CERT_SHA256 =
            "c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025";

    public static boolean sameSignatureAsStockHome(Context context, String pkg) {
        try {
            if (context == null || pkg == null) {
                return false;
            }
            android.content.pm.PackageManager pm = context.getPackageManager();
            if (pm.checkSignatures(context.getPackageName(), pkg) >= 0) {
                return true;
            }
            android.content.pm.PackageInfo pi = pm.getPackageInfo(pkg,
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES);
            if (pi == null || pi.signingInfo == null) {
                return false;
            }
            android.content.pm.Signature[] sigs = pi.signingInfo.hasMultipleSigners()
                    ? pi.signingInfo.getApkContentsSigners()
                    : pi.signingInfo.getSigningCertificateHistory();
            if (sigs == null) {
                return false;
            }
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            for (android.content.pm.Signature s : sigs) {
                byte[] d = md.digest(s.toByteArray());
                StringBuilder sb = new StringBuilder(d.length * 2);
                for (byte b : d) {
                    sb.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
                }
                if (STOCK_HOME_CERT_SHA256.equals(sb.toString())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------
    // Page edges: replaces ScreenView.recalculateOverScroll's cubic friction with UIScrollView's
    // rubber band: b = (1 - 1 / (x * c / d + 1)) * d, c = 0.55, d = page width.
    // ------------------------------------------------------------------------------------------

    public static float rubberBand(float scroll, float left, float right, float page, float slack) {
        float over;
        if (scroll > right) {
            over = scroll - right;
        } else if (scroll < left) {
            over = left - scroll;
        } else {
            return scroll;
        }
        float b;
        if (enabled() && page > 0f) {
            float c = get("ios_rubber_c", 0.55f);
            b = (1f - 1f / ((over * c / page) + 1f)) * page;
            if (slack > 0f) {
                b = Math.min(b, slack);
            }
        } else {
            if (slack <= 0f) {
                return scroll;
            }
            // HyperOS original
            float x = Math.min(over / slack, 1f);
            float f4 = 13f * x;
            float f5 = f4 * x;
            b = (((x * f5) / 75f) - (f5 / 25f) + (f4 / 25f)) * slack;
        }
        return scroll > right ? right + b : left - b;
    }
}
