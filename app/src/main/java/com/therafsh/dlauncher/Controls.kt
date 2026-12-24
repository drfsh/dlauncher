package com.therafsh.dlauncher

import android.app.NotificationManager
import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import kotlin.math.pow
import kotlin.math.roundToInt

/** What an ordinary app may do to the phone, for Control Center. [changed] is called when something looks different. */
class Controls(private val c: Context, private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = c.getSystemService(AudioManager::class.java)
    private val cameras = c.getSystemService(CameraManager::class.java)
    private val notes = c.getSystemService(NotificationManager::class.java)
    private val r = c.contentResolver

    // ---- light ------------------------------------------------------------------------------------

    private var torchId: String? = null
    var torch = false
        private set
    private val torches = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(id: String, on: Boolean) {
            if (id != torchId) return
            torch = on
            changed()
        }
    }

    fun start() {
        torchId = try {
            cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        } catch (e: Exception) {
            null
        }
        cameras.registerTorchCallback(torches, main)
    }

    fun stop() = cameras.unregisterTorchCallback(torches)

    val hasTorch get() = torchId != null

    fun torch(on: Boolean) {
        try {
            cameras.setTorchMode(torchId ?: return, on)
        } catch (e: Exception) {
            Edge.log("no light: $e")
        }
    }

    // ---- the phone's settings, which the user has to allow once --------------------------------------

    val mayWrite get() = Settings.System.canWrite(c)

    /** How far the scale of this phone goes: 255, or some thousands. */
    private val most by lazy {
        val id = Resources.getSystem().getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
        if (id == 0) 255 else Resources.getSystem().getInteger(id).coerceAtLeast(255)
    }

    /** The eye sees the lower half of the scale much larger than it is. */
    var brightness: Float
        get() = (Settings.System.getInt(r, Settings.System.SCREEN_BRIGHTNESS, most / 2) / most.toFloat()).coerceIn(0f, 1f).pow(1 / 2.2f)
        set(v) {
            if (mayWrite) Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS, (v.coerceIn(0f, 1f).pow(2.2f) * most).roundToInt().coerceIn(1, most))
        }

    /** The screen does not turn with the phone. */
    var upright: Boolean
        get() = Settings.System.getInt(r, Settings.System.ACCELEROMETER_ROTATION, 0) == 0
        set(v) {
            if (mayWrite) Settings.System.putInt(r, Settings.System.ACCELEROMETER_ROTATION, if (v) 0 else 1)
        }

    // ---- sound ----------------------------------------------------------------------------------------

    var volume: Float
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat()
        set(v) {
            val n = (v.coerceIn(0f, 1f) * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt()
            if (n != audio.getStreamVolume(AudioManager.STREAM_MUSIC)) audio.setStreamVolume(AudioManager.STREAM_MUSIC, n, 0)
        }

    /** The phone only hums. */
    var silent: Boolean
        get() = audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
        set(v) {
            try {
                audio.ringerMode = if (v) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
            } catch (e: Exception) {
                Edge.log("the bell stays: $e")
            }
        }

    /** Do not disturb; who may read the notifications may also switch that. */
    var quiet: Boolean
        get() = notes.currentInterruptionFilter.let { it != NotificationManager.INTERRUPTION_FILTER_ALL && it != NotificationManager.INTERRUPTION_FILTER_UNKNOWN }
        set(v) {
            Notices.service?.requestInterruptionFilter(if (v) NotificationManager.INTERRUPTION_FILTER_PRIORITY else NotificationManager.INTERRUPTION_FILTER_ALL)
        }

    // ---- only to be seen: these belong to the phone ---------------------------------------------------

    private fun on(name: String) = try { Settings.Global.getInt(r, name, 0) != 0 } catch (e: Exception) { false }
    val plane get() = on(Settings.Global.AIRPLANE_MODE_ON)
    val wifi get() = on(Settings.Global.WIFI_ON)
    val bluetooth get() = on(Settings.Global.BLUETOOTH_ON)
    val data get() = !plane && on("mobile_data")
}

/** What plays right now. */
class Player(private val c: Context, private val changed: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val sessions = c.getSystemService(MediaSessionManager::class.java)
    private val all = MediaSessionManager.OnActiveSessionsChangedListener { choose(it.orEmpty()) }
    private var watched = emptyList<MediaController>()
    var on: MediaController? = null
        private set
    var title = ""
        private set
    var artist = ""
        private set
    var art: Bitmap? = null
        private set
    var length = 0L
        private set
    private var state: PlaybackState? = null
    val playing get() = state?.state.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }

    /** Where it is, in milliseconds. */
    val at: Long get() {
        val s = state ?: return 0
        val more = if (playing) ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong() else 0
        return (s.position + more).coerceIn(0, maxOf(0, length))
    }

    private val ear = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(s: PlaybackState?) = choose(watched)
        override fun onMetadataChanged(m: MediaMetadata?) = choose(watched)
        override fun onSessionDestroyed() = choose(watched.filter { it.playbackState != null })
    }

    fun start() {
        try {
            sessions.addOnActiveSessionsChangedListener(all, Notices.name(c), main)
            choose(sessions.getActiveSessions(Notices.name(c)))
        } catch (e: SecurityException) {
            Edge.log("no player: $e")
        }
    }

    fun stop() {
        sessions.removeOnActiveSessionsChangedListener(all)
        choose(emptyList())
    }

    private fun choose(list: List<MediaController>) {
        if (list !== watched) {
            for (q in watched) q.unregisterCallback(ear)
            for (q in list) q.registerCallback(ear, main)
            watched = list
        }
        fun runs(q: MediaController) = q.playbackState?.state.let { it == PlaybackState.STATE_PLAYING || it == PlaybackState.STATE_BUFFERING }
        // the one that plays, or that has played last
        val q = list.firstOrNull { runs(it) } ?: list.firstOrNull { it.sessionToken == on?.sessionToken } ?: list.firstOrNull { it.metadata != null }
        on = q
        state = q?.playbackState
        val m = q?.metadata
        title = (m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: m?.getString(MediaMetadata.METADATA_KEY_TITLE)).orEmpty()
        artist = (m?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: m?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)).orEmpty()
        art = m?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: m?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        length = m?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0
        changed()
    }

    fun toggle() = on?.transportControls?.let { if (playing) it.pause() else it.play() }
    fun next() = on?.transportControls?.skipToNext()
    fun back() = on?.transportControls?.skipToPrevious()
}
