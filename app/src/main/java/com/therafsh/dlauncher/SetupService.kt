package com.therafsh.dlauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import java.util.Locale

/**
 * Sets dLauncher up without a computer, while the gesture service is not there yet: pairs with the phone's own adb, lets that
 * give the permissions, and switches the gesture service on. The phone drops its pairing code when its page is left, and
 * without the service nothing of ours can stand over that page, so a notification takes the code.
 *
 * It is a service only to stay alive behind the phone's settings; Android gives it three minutes.
 */
class SetupService : Service() {
    companion object {
        private const val CODE = "code"
        private const val QUIET = "setup"
        private const val LOUD = "setup_code"

        fun begin(c: Context) {
            c.startForegroundService(Intent(c, SetupService::class.java))
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("setup").also { it.start() }
    private val work = Handler(thread.looper)
    private val notes get() = getSystemService(NotificationManager::class.java)
    private lateinit var adb: AdbHere
    private lateinit var pairing: Pairing
    private var running = false
    private val late = Runnable { end(R.string.setup_failed, R.string.setup_failed_text) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        adb = AdbHere(this, work, getSharedPreferences("setup", Context.MODE_PRIVATE))
        pairing = Pairing(adb, work, { there -> if (there) ask(R.string.setup_code) else notes.notify(1, waiting()) }, ::answer)
        notes.createNotificationChannel(NotificationChannel(QUIET, "Setup", NotificationManager.IMPORTANCE_LOW))
        notes.createNotificationChannel(NotificationChannel(LOUD, "Pairing code", NotificationManager.IMPORTANCE_HIGH))
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val typed = i?.let { RemoteInput.getResultsFromIntent(it) }?.getCharSequence(CODE)
        if (typed != null) {
            if (running) code(typed.toString()) else stopSelf()
            return START_NOT_STICKY
        }
        val n = waiting()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE) else startForeground(1, n)
        notes.cancel(2)
        running = true
        main.removeCallbacks(late)
        main.postDelayed(late, 170_000)
        work.post { adb.on() }
        pairing.start()
        return START_NOT_STICKY
    }

    override fun onTimeout(id: Int) = end(R.string.setup_failed, R.string.setup_failed_text)

    override fun onDestroy() {
        main.removeCallbacks(late)
        pairing.stop()
        work.post { adb.off() }
        thread.quitSafely()
        super.onDestroy()
    }

    private fun code(typed: String) {
        // a Persian keyboard has digits of its own
        val digits = typed.mapNotNull { Character.digit(it, 10).takeIf { d -> d >= 0 } }.joinToString("")
        if (digits.length != 6) return ask(R.string.setup_code_wrong)
        notes.notify(1, note(LOUD, R.string.setup_working, null).setOnlyAlertOnce(true).build())
        pairing.code(digits)
    }

    private fun answer(e: Exception?) {
        // the phone goes on showing its code after a wrong one
        if (e != null) return ask(R.string.setup_code_wrong)
        pairing.stop()
        work.post {
            // before dLauncher is the home app nothing would stand in their place; [BarKeeper] hides them then
            val hide = Access.barPossible && Prefs.top && NavKeeper.isHome(this)
            val wrong = try {
                adb.setUp(hide)
                Prefs.paired = if (hide) 2 else 1
                NavKeeper.service(this, true)
                null
            } catch (e: Exception) {
                Edge.log("setup: $e")
                e
            }
            main.post {
                when (wrong) {
                    null -> end(R.string.setup_done, R.string.setup_done_text)
                    is Refused -> end(R.string.setup_refused, R.string.setup_refused_text)
                    else -> end(R.string.setup_failed, R.string.setup_failed_text)
                }
            }
        }
    }

    private fun end(title: Int, text: Int) {
        if (!running) return
        running = false
        notes.notify(2, note(LOUD, title, text).setAutoCancel(true).build())
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun waiting() = note(QUIET, R.string.setup_wait, R.string.setup_wait_text).setOngoing(true).build()

    /** Now the code can be typed into the notification. It stays the only one: Android would lay two on each other, without the field. */
    private fun ask(title: Int) {
        val reply = PendingIntent.getService(this, 2, Intent(this, SetupService::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        notes.notify(1, note(LOUD, title, R.string.setup_code_text)
            .addAction(Notification.Action.Builder(null, t(R.string.setup_code_enter), reply)
                .addRemoteInput(RemoteInput.Builder(CODE).setLabel("123456").build()).build())
            .setOngoing(true).build())
    }

    private fun note(channel: String, title: Int, text: Int?) = Notification.Builder(this, channel)
        .setSmallIcon(R.drawable.glyph_wifi)
        .setContentTitle(t(title))
        .setContentText(text?.let { t(it) })
        .setStyle(text?.let { Notification.BigTextStyle().bigText(t(it)) })
        .setContentIntent(PendingIntent.getActivity(this, 1, Intent(this, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE))
        .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)

    /** In the language of the setup page. */
    private fun t(id: Int) = createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(Prefs.guide)) }).getString(id)
}
