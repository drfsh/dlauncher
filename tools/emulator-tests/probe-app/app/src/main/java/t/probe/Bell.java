package t.probe;
import android.content.*; import android.os.Process; import android.util.Log;
public class Bell extends BroadcastReceiver { @Override public void onReceive(Context c, Intent i) { Log.i("PROBE", "ALARM RANG in pid " + Process.myPid()); } }
