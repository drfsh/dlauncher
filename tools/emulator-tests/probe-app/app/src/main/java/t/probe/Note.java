package t.probe;
import android.app.*; import android.content.*; import android.graphics.*; import android.graphics.drawable.Icon; import android.media.*; import android.media.session.*; import android.os.*; import android.util.Log;
/** Test notifications and a test player, from the computer: am broadcast -n t.probe/.Note --es do post|clear|play|pause|stop */
public class Note extends BroadcastReceiver {
    static MediaSession s;
    @Override public void onReceive(Context c, Intent i) {
        String w = i.getStringExtra("do");
        NotificationManager m = c.getSystemService(NotificationManager.class);
        if ("post".equals(w)) {
            boolean high = i.getBooleanExtra("high", true);
            m.createNotificationChannel(new NotificationChannel(high ? "h" : "a", high ? "loud" : "a", high ? NotificationManager.IMPORTANCE_HIGH : NotificationManager.IMPORTANCE_DEFAULT));
            Notification.Builder b = new Notification.Builder(c, high ? "h" : "a").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(i.getStringExtra("title")).setContentText(i.getStringExtra("text")).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 5, new Intent(c, Second.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE));
            if (i.getStringExtra("group") != null) b.setGroup(i.getStringExtra("group")).setGroupSummary(i.getBooleanExtra("summary", false));
            if (i.getBooleanExtra("face", false)) b.setCategory(Notification.CATEGORY_MESSAGE).setLargeIcon(Icon.createWithBitmap(art(Color.rgb(200, 90, 60))));
            m.notify(i.getIntExtra("id", 1), b.build());
        } else if ("clear".equals(w)) m.cancelAll();
        else if ("play".equals(w) || "pause".equals(w)) {
            if (s == null) {
                s = new MediaSession(c.getApplicationContext(), "probe");
                s.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "A Test Song With a Long Name").putString(MediaMetadata.METADATA_KEY_ARTIST, "Probe")
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, 200000).putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art(Color.rgb(230, 60, 120))).build());
                s.setCallback(new MediaSession.Callback() {
                    @Override public void onPlay() { state(true); Log.i("PROBE", "play"); }
                    @Override public void onPause() { state(false); Log.i("PROBE", "pause"); }
                    @Override public void onSkipToNext() { Log.i("PROBE", "next"); }
                });
                s.setSessionActivity(PendingIntent.getActivity(c, 6, new Intent(c, Main.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE));
                s.setActive(true);
            }
            state("play".equals(w));
        } else if ("stop".equals(w) && s != null) { s.release(); s = null; }
        Log.i("PROBE", "note " + w);
    }
    static void state(boolean on) {
        s.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT)
            .setState(on ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, 30000, 1f).build());
    }
    static Bitmap art(int color) {
        Bitmap b = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888);
        Canvas q = new Canvas(b); q.drawColor(color); Paint p = new Paint(1); p.setColor(Color.WHITE); q.drawCircle(100, 100, 50, p);
        return b;
    }
}
