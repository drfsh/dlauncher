package t.probe;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Extras: secure, full (no bars, a swipe shows them for a moment), hard (no bars, old behaviour), land, field (with the keyboard). */
public class Second extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(Color.rgb(240, 240, 236));
        l.setPadding(0, 500, 0, 0);
        TextView t = new TextView(this);
        t.setText("Second");
        t.setTextSize(40);
        l.addView(t);
        setContentView(l);
        if (getIntent().getBooleanExtra("secure", false)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (getIntent().getBooleanExtra("land", false)) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        if (getIntent().getBooleanExtra("field", false)) {
            EditText e = new EditText(this);
            l.addView(e);
            e.requestFocus();
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        if (getIntent().getBooleanExtra("full", false) || getIntent().getBooleanExtra("hard", false)) {
            getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            WindowInsetsController c = l.getWindowInsetsController() != null ? l.getWindowInsetsController() : getWindow().getInsetsController();
            c.setSystemBarsBehavior(getIntent().getBooleanExtra("full", false) ? WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE : WindowInsetsController.BEHAVIOR_DEFAULT);
            c.hide(WindowInsets.Type.systemBars());
        }
        l.setOnTouchListener((v, e) -> { if (e.getActionMasked() == 0) Log.i("PROBE", "touch " + (int) e.getRawX() + " " + (int) e.getRawY()); return true; });
    }
}
