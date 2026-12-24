package t.probe;
import android.app.Service; import android.content.Intent; import android.os.IBinder; import android.util.Log;
public class Fg extends Service { @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i, int f, int n) { startForeground(5, Main.build(this, "running")); Log.i("PROBE", "service runs, restarted " + (i == null)); return START_STICKY; } }
