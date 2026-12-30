package sgl.android.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import scala.Function1
import scala.runtime.BoxedUnit
import sgl.android.BaseMainActivity
import sgl.notifications.AbstractLocalNotifications

/**
 * Local notifications on Android behind SGL's [[AbstractLocalNotifications]] API.
 *
 * Each notification is an inexact alarm (AlarmManager, allowed while the device idles, so no
 * exact-alarm permission) that wakes [NotificationReceiver], which posts it on one channel. The
 * scheduled ones are kept in SharedPreferences: the alarm carries the id alone and the receiver
 * reads the title and text there, and [BootReceiver] sets the alarms again after the device
 * restarts or the app is updated (both clear alarms).
 *
 * Enable it with `local_notifications = True` on sgl_android_app, which adds this module, its
 * receivers and the POST_NOTIFICATIONS permission (asked at runtime on Android 13 and later, see
 * [requestPermission]), then assign it to `LocalNotifications` in the wired app. The status bar
 * icon is the drawable `sgl_notification_icon` (a bell by default; a game overrides it with its
 * own, white on transparent), and the channel name is the string `sgl_notification_channel_name`.
 */
class AndroidLocalNotifications(context: Context) : AbstractLocalNotifications() {
    private val appContext: Context = context.applicationContext
    private val activity: BaseMainActivity? = context as? BaseMainActivity

    override fun isAvailable(): Boolean = true

    override fun isAllowed(): Boolean = allowed(appContext)

    /**
     * The answer comes back through the activity that asked. If that activity is recreated while
     * the prompt is up, the new one does not know the callback and the answer is lost (see the
     * core documentation).
     */
    override fun requestPermission(onResult: Function1<Any, BoxedUnit>) {
        val a = activity
        if (Build.VERSION.SDK_INT < 33 || a == null) {
            onResult.apply(isAllowed())
            return
        }
        a.requestRuntimePermission(Manifest.permission.POST_NOTIFICATIONS) { _ -> onResult.apply(isAllowed()) }
    }

    override fun openSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, appContext.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            appContext.startActivity(intent)
        } catch (e: Exception) {
            // No such settings screen on this device: the app's details page instead.
            appContext.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(android.net.Uri.fromParts("package", appContext.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun schedule(id: Int, atMillis: Long, title: String, text: String) {
        require(id >= 0) { "Notification ids are zero or more: $id" }
        Store(appContext).put(id, atMillis, title, text)
        setAlarm(appContext, id, atMillis)
    }

    override fun cancel(id: Int) {
        Store(appContext).remove(id)
        alarmManager(appContext).cancel(alarmIntent(appContext, id))
        (appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id)
    }

    internal companion object {
        const val ChannelId = "sgl_reminders"
        const val ExtraId = "sgl_notification_id"

        fun allowed(context: Context): Boolean {
            val granted = Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            return granted && manager.areNotificationsEnabled()
        }

        fun alarmManager(context: Context) = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        /** The alarm's intent, one per id (the request code): setting it again replaces it. */
        fun alarmIntent(context: Context, id: Int): PendingIntent =
            PendingIntent.getBroadcast(context, id,
                Intent(context, NotificationReceiver::class.java).putExtra(ExtraId, id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        fun setAlarm(context: Context, id: Int, atMillis: Long) {
            alarmManager(context).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, alarmIntent(context, id))
        }

        /**
         * Every stored notification again (after a restart or an update). The ones that fell due
         * while the device was off show now if they are less than LateLimitMillis late; the others
         * are dropped.
         */
        fun rescheduleAll(context: Context, now: Long = System.currentTimeMillis()) {
            val store = Store(context)
            store.all().forEach { n ->
                if (n.atMillis < now - AbstractLocalNotifications.LateLimitMillis()) store.remove(n.id)
                else setAlarm(context, n.id, n.atMillis)
            }
        }

        /** Posts the stored notification with this id, and forgets it. Nothing when it is not
         * stored (cancelled after its alarm went off). */
        fun fire(context: Context, id: Int) {
            val store = Store(context)
            val n = store.get(id) ?: return
            store.remove(id)
            post(context, n)
        }

        fun post(context: Context, n: Store.Scheduled) {
            if (!allowed(context)) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            // Referenced from R (not looked up by name), so resource shrinking keeps them; a game's
            // resources with the same names replace these.
            manager.createNotificationChannel(NotificationChannel(ChannelId,
                context.getString(R.string.sgl_notification_channel_name), NotificationManager.IMPORTANCE_DEFAULT))
            // Tapping it opens the game (back to its task when it is already running).
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            val content = launch?.let {
                PendingIntent.getActivity(context, n.id, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            val notification = android.app.Notification.Builder(context, ChannelId)
                .setSmallIcon(R.drawable.sgl_notification_icon)
                .setContentTitle(n.title)
                .setContentText(n.text)
                .setAutoCancel(true)
                .apply { if (content != null) setContentIntent(content) }
                .build()
            manager.notify(n.id, notification)
        }
    }
}

/** The scheduled notifications, kept in SharedPreferences (keys `<id>.at`, `<id>.title`,
 * `<id>.text`). */
internal class Store(context: Context) {
    data class Scheduled(val id: Int, val atMillis: Long, val title: String, val text: String)

    private val prefs = context.getSharedPreferences("sgl_local_notifications", Context.MODE_PRIVATE)

    fun put(id: Int, atMillis: Long, title: String, text: String) {
        prefs.edit().putLong("$id.at", atMillis).putString("$id.title", title).putString("$id.text", text).apply()
    }

    fun remove(id: Int) {
        prefs.edit().remove("$id.at").remove("$id.title").remove("$id.text").apply()
    }

    fun get(id: Int): Scheduled? =
        if (!prefs.contains("$id.at")) null
        else Scheduled(id, prefs.getLong("$id.at", 0L),
            prefs.getString("$id.title", "") ?: "", prefs.getString("$id.text", "") ?: "")

    fun all(): List<Scheduled> =
        prefs.all.keys.mapNotNull { key ->
            if (key.endsWith(".at")) key.removeSuffix(".at").toIntOrNull()?.let { get(it) } else null
        }
}

/** Posts a notification when its alarm goes off. */
class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!intent.hasExtra(AndroidLocalNotifications.ExtraId)) return
        AndroidLocalNotifications.fire(context, intent.getIntExtra(AndroidLocalNotifications.ExtraId, 0))
    }
}

/** Sets the alarms again after the device restarts or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                AndroidLocalNotifications.rescheduleAll(context)
        }
    }
}
