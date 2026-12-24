package com.therafsh.dlauncher

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.icu.text.SimpleDateFormat
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import java.util.Date
import java.util.Locale

/**
 * Finds out what the status bar has to say, as far as Android tells it any app: nothing here needs a permission that the
 * user would have to give. [changed] is called when [now] is another one.
 */
@TargetApi(31)
class Signals(private val c: Context, private val changed: () -> Unit) {
    var now = Signs()
        private set
    /** Somebody listens with the microphone, or looks through a camera. */
    var hears = false
        private set
    var sees = false
        private set

    /** The user wants the number in the battery. */
    var number = true
        set(v) {
            field = v
            soon()
        }

    private val main = Handler(Looper.getMainLooper())
    private val nets = c.getSystemService(ConnectivityManager::class.java)
    private val phone: TelephonyManager? = c.getSystemService(TelephonyManager::class.java)
    private val air: WifiManager? = c.applicationContext.getSystemService(WifiManager::class.java)
    private val power = c.getSystemService(PowerManager::class.java)
    private val notes = c.getSystemService(NotificationManager::class.java)
    private val audio = c.getSystemService(AudioManager::class.java)
    private val cameras = c.getSystemService(CameraManager::class.java)

    private var level = 100
    private var plugged = false

    private val news = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent) {
            if (i.action == Intent.ACTION_BATTERY_CHANGED) battery(i)
            // a card can be put in or switched off, and nobody is told
            if (i.action == Intent.ACTION_TIME_TICK || i.action == Intent.ACTION_AIRPLANE_MODE_CHANGED) cards()
            look()
        }
    }

    private fun battery(i: Intent) {
        level = (i.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) * 100f / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) + 0.5f).toInt()
        plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    }

    fun start() {
        val f = IntentFilter(Intent.ACTION_TIME_TICK)
        for (a in listOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_LOCALE_CHANGED, Intent.ACTION_AIRPLANE_MODE_CHANGED,
            PowerManager.ACTION_POWER_SAVE_MODE_CHANGED, NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)) f.addAction(a)
        c.registerReceiver(news, f)
        // the last one is kept by the system and comes at once
        c.registerReceiver(news, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { battery(it) }
        try {
            nets.registerDefaultNetworkCallback(way, main)
            nets.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), waves, main)
        } catch (e: Exception) {
            Edge.log("no news of the network: $e")
        }
        audio.registerAudioRecordingCallback(ears, main)
        listen(audio.activeRecordingConfigurations)
        eyes.since = System.currentTimeMillis()
        cameras.registerAvailabilityCallback(eyes, main)
        cards()
        look()
    }

    fun stop() {
        main.removeCallbacksAndMessages(null)
        c.unregisterReceiver(news)
        for (q in listOf(way, waves)) try { nets.unregisterNetworkCallback(q) } catch (e: Exception) { }
        audio.unregisterAudioRecordingCallback(ears)
        cameras.unregisterAvailabilityCallback(eyes)
        for (q in lines) q.end()
        lines = emptyList()
    }

    private val again = Runnable { look() }

    /** Several things often change together. */
    private fun soon() {
        main.removeCallbacks(again)
        main.postDelayed(again, 60)
    }

    private fun look() {
        val l = Locale.getDefault()
        val plane = Settings.Global.getInt(c.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        val wifi = route?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val cell = route?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val first = SubscriptionManager.getDefaultDataSubscriptionId()
        val own = lines.sortedBy { if (it.id == first) 0 else 1 }
        val filter = notes.currentInterruptionFilter
        val s = Signs(
            time = SimpleDateFormat(if (DateFormat.is24HourFormat(c)) "HH:mm" else "h:mm", l).format(Date()),
            quiet = filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
            plane = plane,
            sims = own.map { Signs.Sim(it.name, it.bars) },
            wifi = if (wifi) loud() else 0,
            net = if (cell && !wifi && !plane) own.firstOrNull()?.kind.orEmpty() else "",
            battery = level.coerceIn(0, 100),
            plugged = plugged,
            saving = power.isPowerSaveMode,
            number = number,
        )
        if (s == now) return
        now = s
        changed()
    }

    // ---- where the internet comes from ----------------------------------------------------------------------

    /** The network in use, also through a VPN: that has the kind of the network under it. */
    private var route: NetworkCapabilities? = null
    private val way = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, q: NetworkCapabilities) {
            route = q
            soon()
        }

        override fun onLost(n: Network) {
            route = null
            soon()
        }
    }

    private var strength = Int.MIN_VALUE
    private val waves = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(n: Network, q: NetworkCapabilities) {
            strength = q.signalStrength
            soon()
        }
    }

    /** One, two or all three parts of the fan. */
    private fun loud(): Int {
        if (strength == NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED) return 3
        val w = air ?: return 3
        val most = w.maxSignalLevel.coerceAtLeast(1)
        return ((w.calculateSignalLevel(strength) * 4 + most - 1) / most).coerceIn(1, 3)
    }

    // ---- the SIM cards -----------------------------------------------------------------------------------------

    private var lines = emptyList<Line>()

    private fun cards() {
        val t = phone ?: return
        val ids = try {
            (0 until t.activeModemCount).filter { t.getSimState(it) == TelephonyManager.SIM_STATE_READY }.map { subscription(it) }.filter { it >= 0 }
        } catch (e: Exception) {
            Edge.log("no SIM cards: $e")
            emptyList()
        }
        if (ids == lines.map { it.id }) {
            for (q in lines) q.ask()
            return
        }
        for (q in lines) q.end()
        lines = ids.map { Line(it) }
    }

    private fun subscription(slot: Int): Int = if (Build.VERSION.SDK_INT >= 34) SubscriptionManager.getSubscriptionId(slot) else {
        @Suppress("DEPRECATION")
        c.getSystemService(SubscriptionManager::class.java)?.getSubscriptionIds(slot)?.firstOrNull() ?: -1
    }

    /** One SIM card. */
    private inner class Line(val id: Int) {
        private val t = phone!!.createForSubscriptionId(id)
        private var strong = 0
        private var there = true
        private var shown: TelephonyDisplayInfo? = null

        val name get() = t.networkOperatorName.orEmpty().ifEmpty { t.simOperatorName.orEmpty() }
        val bars get() = if (there) strong.coerceIn(0, 4) else -1

        private inner class Bars : TelephonyCallback(), TelephonyCallback.SignalStrengthsListener, TelephonyCallback.ServiceStateListener {
            override fun onSignalStrengthsChanged(s: SignalStrength) {
                strong = s.level
                soon()
            }

            override fun onServiceStateChanged(s: ServiceState) {
                there = s.state == ServiceState.STATE_IN_SERVICE
                soon()
            }
        }

        private inner class Kind : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
            override fun onDisplayInfoChanged(i: TelephonyDisplayInfo) {
                shown = i
                soon()
            }
        }

        // a phone may refuse one of them and allow the other
        private val ears = listOf(Bars(), Kind()).filter {
            try {
                t.registerTelephonyCallback(c.mainExecutor, it)
                true
            } catch (e: Exception) {
                Edge.log("the phone does not tell: $e")
                false
            }
        }

        init { ask() }

        /** For what is not told by itself. */
        fun ask() {
            try {
                strong = t.signalStrength?.level ?: strong
                if (ears.none { it is Bars }) there = t.networkOperator.orEmpty().isNotEmpty()
            } catch (e: Exception) {
                Edge.log("no signal strength: $e")
            }
        }

        fun end() {
            for (q in ears) t.unregisterTelephonyCallback(q)
        }

        /** The kind of the network as the iPhone calls it. */
        @get:SuppressLint("MissingPermission")
        val kind: String get() {
            val i = shown
            if (i != null && i.overrideNetworkType in NR) return "5G"
            val n = i?.networkType?.takeIf { it != 0 } ?: try { t.dataNetworkType } catch (e: Exception) { 0 }
            return when (n) {
                TelephonyManager.NETWORK_TYPE_NR -> "5G"
                TelephonyManager.NETWORK_TYPE_LTE, 19 -> "LTE"
                TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_GSM -> "E"
                TelephonyManager.NETWORK_TYPE_UNKNOWN -> ""
                else -> "3G"
            }
        }
    }

    // ---- who listens and looks ----------------------------------------------------------------------------------

    private val ears = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(all: MutableList<AudioRecordingConfiguration>?) = listen(all.orEmpty())
    }

    private fun listen(all: List<AudioRecordingConfiguration>) {
        // the phone itself listens for its name, and plays with the radio
        val on = all.any { it.clientAudioSource < 1990 && !it.isClientSilenced }
        if (on == hears) return
        hears = on
        changed()
    }

    private val eyes = object : CameraManager.AvailabilityCallback() {
        var since = 0L
        private val busy = HashSet<String>()
        /** Some phones have cameras that nobody can ever use. */
        private val never = HashSet<String>()

        override fun onCameraUnavailable(id: String) {
            if (System.currentTimeMillis() - since < 700) never.add(id) else busy.add(id)
            tell()
        }

        override fun onCameraAvailable(id: String) {
            never.remove(id)
            busy.remove(id)
            tell()
        }

        private fun tell() {
            val on = busy.isNotEmpty()
            if (on == sees) return
            sees = on
            changed()
        }
    }

    private companion object {
        val NR = setOf(TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED)
    }
}
