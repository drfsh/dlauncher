package com.therafsh.dlauncher

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.os.UserHandle
import android.service.notification.NotificationListenerService
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification

/** One notification of the phone, as far as [TopBar] shows it. */
class Notice(
    val key: String, val pkg: String, val user: UserHandle, val title: CharSequence, val text: CharSequence, val time: Long,
    /** What a tap does. */
    val open: PendingIntent?,
    /** It may be thrown away, and it goes by itself after a tap. */
    val clearable: Boolean, val leaves: Boolean,
    private val large: android.graphics.drawable.Icon?,
    /** It is a message, and [large] shows who wrote it. */
    val message: Boolean,
    /** A call or an alarm: the page that has to come at once. */
    val page: PendingIntent?,
) {
    /** The app's icon, and the picture that came along: who wrote it, or whatever else. */
    var icon: Bitmap? = null
    var extra: Bitmap? = null

    /** Takes its time: not for the thread that draws. */
    fun load(c: Context) {
        val d = try { large?.loadDrawable(c) } catch (e: Exception) { null } ?: return
        val s = Ui.pt(40f).toInt()
        val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val k = maxOf(s / d.intrinsicWidth.coerceAtLeast(1).toFloat(), s / d.intrinsicHeight.coerceAtLeast(1).toFloat())
        val dw = (d.intrinsicWidth.coerceAtLeast(1) * k).toInt()
        val dh = (d.intrinsicHeight.coerceAtLeast(1) * k).toInt()
        d.setBounds((s - dw) / 2, (s - dh) / 2, (s + dw) / 2, (s + dh) / 2)
        d.draw(android.graphics.Canvas(b))
        extra = b
    }
}

/**
 * The notifications, newest first. Everything here belongs to the main thread of the gesture process.
 * Nothing is read, let alone kept, while nobody shows it: [eye] is null then.
 */
object Notices {
    interface Eye {
        /** The list is another one now. */
        fun changed()
        /** One came that the phone would let pop up; [again]: it had been there before. */
        fun came(n: Notice, again: Boolean)
        /** May the notifications be read? */
        fun allowed(on: Boolean)
    }

    var eye: Eye? = null
        set(v) {
            field = v
            if (v == null) {
                list.clear()
                service?.requestUnbind()
            }
        }
    var service: NoticeService? = null
        private set
    val list = ArrayList<Notice>()

    fun name(c: Context) = ComponentName(c, NoticeService::class.java)

    /** The user has given the access, in the settings of the phone. */
    fun granted(c: Context) = c.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(name(c))

    fun ask(c: Context) {
        if (service == null && granted(c)) NotificationListenerService.requestRebind(name(c))
    }

    fun began(s: NoticeService) {
        if (eye == null) {
            s.requestUnbind()
            return
        }
        service = s
        list.clear()
        val map = s.currentRanking
        try {
            for (q in s.activeNotifications) read(s, q, map)?.let { list.add(it) }
        } catch (e: Exception) {
            Edge.log("no notifications: $e")
        }
        list.sortByDescending { it.time }
        eye?.allowed(true)
        eye?.changed()
    }

    fun ended(s: NoticeService) {
        if (service !== s) return
        service = null
        list.clear()
        eye?.allowed(false)
        eye?.changed()
    }

    fun posted(s: NoticeService, q: StatusBarNotification, map: RankingMap) {
        val e = eye ?: return
        val old = list.indexOfFirst { it.key == q.key }
        val n = read(s, q, map)
        if (old >= 0) list.removeAt(old)
        if (n != null) {
            list.add(n)
            list.sortByDescending { it.time }
        }
        e.changed()
        if (n != null && loud(q, map, old >= 0)) e.came(n, old >= 0)
    }

    fun removed(key: String) {
        if (list.removeAll { it.key == key }) eye?.changed()
    }

    fun clear(n: Notice) {
        list.remove(n)
        try { service?.cancelNotification(n.key) } catch (e: Exception) { Edge.log("cannot clear: $e") }
        eye?.changed()
    }

    private fun read(c: Context, q: StatusBarNotification, map: RankingMap): Notice? {
        val n = q.notification
        val x = n.extras
        val r = Ranking()
        if (!map.getRanking(q.key, r) || r.importance <= NotificationManager.IMPORTANCE_MIN || r.isSuspended) return null
        if (r.suppressedVisualEffects and NotificationManager.Policy.SUPPRESSED_EFFECT_NOTIFICATION_LIST != 0) return null
        // the player shows this one, and the notifications of a group speak for themselves
        if (x.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 && q.isGroup && others(q)) return null
        val app = try {
            c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(q.packageName, 0))
        } catch (e: Exception) {
            q.packageName
        }
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.trim()?.ifEmpty { null } ?: app
        val lines = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()
        val text = (x.getCharSequence(Notification.EXTRA_TEXT) ?: x.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: lines ?: "").trim()
        val message = n.category == Notification.CATEGORY_MESSAGE || x.containsKey(Notification.EXTRA_MESSAGES)
        return Notice(q.key, q.packageName, q.user, title, text, if (n.`when` > 0) n.`when` else q.postTime, n.contentIntent,
            q.isClearable, n.flags and Notification.FLAG_AUTO_CANCEL != 0, n.getLargeIcon(), message,
            n.fullScreenIntent?.takeIf { n.category == Notification.CATEGORY_CALL || n.category == Notification.CATEGORY_ALARM })
    }

    private fun others(q: StatusBarNotification) = try {
        service?.activeNotifications.orEmpty().any { it.key != q.key && it.groupKey == q.groupKey }
    } catch (e: Exception) {
        false
    }

    /** Would the phone let it pop up? */
    private fun loud(q: StatusBarNotification, map: RankingMap, again: Boolean): Boolean {
        val r = Ranking()
        val n = q.notification
        val summary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
        return map.getRanking(q.key, r) && r.importance >= NotificationManager.IMPORTANCE_HIGH && r.matchesInterruptionFilter() &&
            r.suppressedVisualEffects and NotificationManager.Policy.SUPPRESSED_EFFECT_PEEK == 0 &&
            !(again && n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0) &&
            !(summary && n.groupAlertBehavior == Notification.GROUP_ALERT_CHILDREN) &&
            !(!summary && q.isGroup && n.groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY) &&
            System.currentTimeMillis() - q.postTime < 10_000
    }
}

/** What Android talks to; the user has to allow it in the settings of the phone. */
class NoticeService : NotificationListenerService() {
    override fun onListenerConnected() = Notices.began(this)
    override fun onListenerDisconnected() = Notices.ended(this)
    override fun onNotificationPosted(q: StatusBarNotification, map: RankingMap) = Notices.posted(this, q, map)
    override fun onNotificationRemoved(q: StatusBarNotification, map: RankingMap) = Notices.removed(q.key)
}
