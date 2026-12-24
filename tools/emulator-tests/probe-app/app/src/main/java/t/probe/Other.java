package t.probe;
import android.app.Service; import android.content.Intent; import android.os.IBinder;
public class Other extends Service { @Override public IBinder onBind(Intent i) { return null; } @Override public int onStartCommand(Intent i, int f, int n) { return START_STICKY; } }
