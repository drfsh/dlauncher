package com.therafsh.dlauncher

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.math.BigInteger
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The phone has not given what it was asked for; [message] is what it said. */
class Refused(said: String) : IOException(said)

/**
 * The adb of this phone itself, which listens on Wi-Fi while "Wireless debugging" is on. Used by [BarKeeper] in the gesture
 * process and by [SetupService] in the launcher's; both have the same key. What takes time belongs on the thread of [work].
 */
class AdbHere(private val c: Context, private val work: Handler, private val f: SharedPreferences) {
    companion object {
        const val WIRELESS = "adb_wifi_enabled"
        const val PAIRING = "_adb-tls-pairing._tcp"
        const val CONNECT = "_adb-tls-connect._tcp"
    }

    private val nets = c.getSystemService(ConnectivityManager::class.java)
    private val nsd = c.getSystemService(NsdManager::class.java)

    /** Wireless debugging was off before, so it goes off again; written at once, in case this process ends in between. */
    var ours: Boolean
        get() = f.getBoolean("ours", false)
        private set(v) { f.edit().putBoolean("ours", v).commit() }

    var wireless: Boolean
        get() = Settings.Global.getInt(c.contentResolver, WIRELESS, 0) == 1
        private set(v) { Settings.Global.putInt(c.contentResolver, WIRELESS, if (v) 1 else 0) }

    /** Switches it on, if it is not. False: the phone asks first whether it may be on in this network, or the user has to do it. */
    fun on(): Boolean {
        if (wireless) return true
        // also without the permission: it may be there in a moment, and what was off shall be off again
        ours = true
        try {
            wireless = true
        } catch (e: SecurityException) {
            return false
        }
        SystemClock.sleep(600)
        return wireless
    }

    /** Off again, if nobody but us had it on. */
    fun off() {
        if (!ours) return
        ours = false
        try { wireless = false } catch (e: Exception) { Edge.log("wireless debugging stays on: $e") }
    }

    /** From now on it belongs to whoever switches it on. */
    fun leave() { if (!wireless) ours = false }

    fun wifi() = nets.allNetworks.any { nets.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }

    fun pair(port: Int, code: String) = AdbLink.pair(port, code, identity(), "dLauncher")

    /** Runs [command] and gives back what it says. */
    fun run(command: String): String = there(CONNECT, 12_000) { AdbLink.shell(it, command, identity()) }

    /** Everything that a computer would have to give; [bar]: also the command that hides the phone's own signs. */
    fun setUp(bar: Boolean) {
        val said = run((Access.grants(c) + listOfNotNull(Access.BAR_OFF.takeIf { bar })).joinToString("; "))
        if (!Access.given(c, Access.BUTTONS) || !Access.given(c, Access.CLOSING)) throw Refused(said.trim())
        if (said.isNotBlank()) Edge.log("setup: ${said.trim()}")
    }

    /** Is somebody there? A port that is in use cannot be had. To call there would count as a wrong code. */
    fun waits(port: Int) = try {
        ServerSocket().use { it.bind(InetSocketAddress(port)) }
        false
    } catch (e: IOException) {
        true
    }

    @Suppress("DEPRECATION")
    private fun addresses(q: NsdServiceInfo) = if (Build.VERSION.SDK_INT >= 34) q.hostAddresses else listOfNotNull(q.host)

    /** Hears of the services of adb on this phone; [heard] gets the port. */
    inner class Ear(private val type: String, private val heard: (Int) -> Unit) : NsdManager.DiscoveryListener {
        private var open = true

        init { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, this) }

        fun close() {
            if (!open) return
            open = false
            try { nsd.stopServiceDiscovery(this) } catch (e: Exception) { }
        }

        @Suppress("DEPRECATION")
        fun ask(i: NsdServiceInfo) {
            if (!open) return
            nsd.resolveService(i, object : NsdManager.ResolveListener {
                override fun onResolveFailed(q: NsdServiceInfo, code: Int) {
                    // another question is still open
                    if (code == NsdManager.FAILURE_ALREADY_ACTIVE) work.postDelayed({ ask(i) }, 300)
                }

                override fun onServiceResolved(q: NsdServiceInfo) {
                    // other phones in this Wi-Fi may have theirs on
                    if (open && addresses(q).any { NetworkInterface.getByInetAddress(it) != null }) heard(q.port)
                }
            })
        }

        override fun onServiceFound(i: NsdServiceInfo) = ask(i)
        override fun onServiceLost(i: NsdServiceInfo) {}
        override fun onDiscoveryStarted(t: String) {}
        override fun onDiscoveryStopped(t: String) {}
        override fun onStartDiscoveryFailed(t: String, code: Int) { Edge.log("no search for $t: $code") }
        override fun onStopDiscoveryFailed(t: String, code: Int) {}
    }

    /** Does [what] with the port of [type] on this phone. An old port may still be known for a moment: nobody answers there. */
    private fun <T> there(type: String, ms: Long, what: (Int) -> T): T {
        val end = SystemClock.elapsedRealtime() + ms
        while (true) {
            val ports = LinkedBlockingQueue<Int>()
            val ear = Ear(type) { ports.add(it) }
            try {
                val left = end - SystemClock.elapsedRealtime()
                val port = (if (left > 0) ports.poll(minOf(left, 5000), TimeUnit.MILLISECONDS) else null)
                if (port != null) try {
                    return what(port)
                } catch (e: ConnectException) {
                    Edge.log("nobody on port $port")
                    SystemClock.sleep(500)
                }
                if (SystemClock.elapsedRealtime() > end) throw IOException("$type not found")
            } finally {
                ear.close()
            }
        }
    }

    /** The key is made in the phone's own key store and cannot leave it, not in a backup either. */
    private fun identity(): AdbIdentity {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias("adb")) KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").run {
            initialize(KeyGenParameterSpec.Builder("adb", KeyProperties.PURPOSE_SIGN).setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256).setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PSS).build())
            generateKeyPair()
        }
        val certificate = store.getCertificate("adb")
        val key = store.getKey("adb", null) as PrivateKey
        val open = certificate.publicKey as RSAPublicKey
        return AdbIdentity(certificate.encoded, open.modulus, open.publicExponent ?: BigInteger.valueOf(65537)) { data ->
            Signature.getInstance("SHA256withRSA/PSS").run {
                initSign(key)
                update(data)
                sign()
            }
        }
    }
}

/**
 * Waits until the phone shows a pairing code. [shown] hears when there is one to be typed and when it is gone, [answer] how it
 * went with the code that was typed: null when dLauncher is paired. All of it on the main thread.
 */
class Pairing(private val adb: AdbHere, private val work: Handler, private val shown: (Boolean) -> Unit, private val answer: (Exception?) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var ear: AdbHere.Ear? = null
    private var port: Int? = null
    private var busy = false
    @Volatile var on = false
        private set

    fun start() {
        stop()
        on = true
        listen()
        main.postDelayed(watch, 1500)
    }

    fun stop() {
        on = false
        busy = false
        port = null
        main.removeCallbacks(watch)
        ear?.close()
        ear = null
    }

    fun code(code: String) {
        val p = port
        if (busy || p == null) return
        busy = true
        work.post {
            val e = try {
                adb.pair(p, code)
                null
            } catch (e: Exception) {
                Edge.log("pairing: $e")
                e
            }
            main.post {
                busy = false
                if (on) answer(e)
            }
        }
    }

    private fun listen() {
        ear?.close()
        ear = adb.Ear(AdbHere.PAIRING) { p -> if (adb.waits(p)) main.post { if (on) { port = p; shown(true) } } }
    }

    /**
     * The news of the network is slow: it may still know a code that the phone has taken back, or not yet the next one. So
     * this looks itself, and without a code the search begins anew every few seconds.
     */
    private val watch = object : Runnable {
        private var turn = 0
        override fun run() {
            if (!on) return
            val p = port
            if (p != null) {
                if (!busy && !adb.waits(p)) {
                    port = null
                    shown(false)
                    listen()
                }
            } else if (++turn % 3 == 0) listen()
            main.postDelayed(this, 1000)
        }
    }
}
