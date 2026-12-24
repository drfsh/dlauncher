package t.probe;
import android.content.Intent; import android.net.VpnService; import android.os.ParcelFileDescriptor; import android.util.Log;
public class Vpn extends VpnService { private ParcelFileDescriptor tun;
    @Override public int onStartCommand(Intent i, int f, int n) {
        try { if (i != null && i.getBooleanExtra("stop", false)) { if (tun != null) tun.close(); tun = null; stopForeground(true); stopSelf(); Log.i("PROBE", "vpn off"); return START_NOT_STICKY; }
            startForeground(6, Main.build(this, "vpn")); tun = new Builder().setSession("probe").addAddress("10.99.0.2", 32).addRoute("10.99.0.0", 24).establish(); Log.i("PROBE", "vpn on " + (tun != null)); } catch (Exception e) { Log.i("PROBE", "vpn " + e); }
        return START_STICKY; } }
