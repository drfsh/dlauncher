package t.probe;
import android.app.*; import android.content.*; import android.net.VpnService; import android.os.*; import android.util.Log; import android.widget.TextView;
public class Main extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Log.i("PROBE", "Main created, pid " + android.os.Process.myPid() + ", old state " + (b != null));
        TextView t = new TextView(this); t.setTextSize(40); t.setText("\n\nMain " + android.os.Process.myPid()); setContentView(t);
        go(getIntent());
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); go(i); }
    private void go(Intent i) {
        String w = i.getStringExtra("do"); if (w == null) return;
        if (w.equals("second")) startActivity(new Intent(this, Second.class));
        if (w.equals("fgs")) { startForegroundService(new Intent(this, Fg.class)); startService(new Intent(this, Other.class)); }
        if (w.equals("vpn")) Log.i("PROBE", "vpn allowed: " + (VpnService.prepare(this) == null) + " " + startService(new Intent(this, Vpn.class)));
        if (w.equals("novpn")) startService(new Intent(this, Vpn.class).putExtra("stop", true));
        if (w.equals("alarm")) {
            PendingIntent p = PendingIntent.getBroadcast(this, 1, new Intent(this, Bell.class), PendingIntent.FLAG_IMMUTABLE);
            getSystemService(AlarmManager.class).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + i.getIntExtra("in", 15) * 1000L, p);
            Log.i("PROBE", "alarm set");
        }
        if (w.equals("note")) note(this, 7, "a message");
    }
    static Notification build(Context c, String s) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("a", "a", NotificationManager.IMPORTANCE_DEFAULT));
        return new Notification.Builder(c, "a").setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(s).build();
    }
    static void note(Context c, int id, String s) { c.getSystemService(NotificationManager.class).notify(id, build(c, s)); }
}
