import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;
import java.io.BufferedReader;
import java.io.FileReader;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Plays a finger that was recorded on the iPhone on an Android screen, every sample at its own time.
 * Compile it to a dex file, copy it to the device and run it there with app_process:
 * Replay file time-of-lift pixels-per-point [seconds that iOS took to act on the lift]
 */
public class Replay {
    public static void main(String[] a) throws Exception {
        double lift = Double.parseDouble(a[1]);
        float k = Float.parseFloat(a[2]);
        double late = a.length > 3 ? Double.parseDouble(a[3]) : 0;
        List<double[]> s = null, found = null;
        try (BufferedReader r = new BufferedReader(new FileReader(a[0]))) {
            for (String l; (l = r.readLine()) != null; ) {
                String[] f = l.trim().split(" ");
                if (f.length < 6) continue;
                double[] q = {Double.parseDouble(f[1]), Double.parseDouble(f[2].substring(4)), Integer.parseInt(f[3].substring(3)),
                        Double.parseDouble(f[4]), Double.parseDouble(f[5])};
                if (q[2] == 0) s = new ArrayList<>();
                if (s == null) continue;
                s.add(q);
                if (q[2] >= 3) {
                    if (Math.abs(q[1] - lift) < 0.01) found = s;
                    s = null;
                }
            }
        }
        if (found == null) throw new IllegalArgumentException("no finger is lifted at " + lift);
        Class<?> g;
        try {
            g = Class.forName("android.hardware.input.InputManagerGlobal");
        } catch (ClassNotFoundException e) {
            g = Class.forName("android.hardware.input.InputManager");
        }
        Object im = g.getMethod("getInstance").invoke(null);
        Method inject = g.getMethod("injectInputEvent", InputEvent.class, int.class);
        double t0 = found.get(0)[0];
        // base + time of the recording = time of this device
        double base = SystemClock.uptimeMillis() / 1e3 + 0.4 - t0;
        long down = Math.round((base + t0) * 1e3);
        for (double[] q : found) {
            long at = Math.round((base + q[1] + (q[2] >= 3 ? late : 0)) * 1e3);
            while (true) {
                long left = at - SystemClock.uptimeMillis();
                if (left <= 0) break;
                Thread.sleep(left > 3 ? left - 2 : 1);
            }
            int what = q[2] == 0 ? MotionEvent.ACTION_DOWN : q[2] >= 3 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            MotionEvent e = MotionEvent.obtain(down, Math.round((base + q[0]) * 1e3), what, (float) q[3] * k, (float) q[4] * k, 0);
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            inject.invoke(im, e, 0);
        }
        System.out.println("BASE " + base);
    }
}
