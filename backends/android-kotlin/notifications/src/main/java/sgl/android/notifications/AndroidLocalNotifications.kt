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
import scala.Option
import scala.runtime.BoxedUnit
import sgl.android.BaseMainActivity
import sgl.notifications.AbstractLocalNotifications
import java.util.TimeZone

/**
 * Local notifications on Android behind SGL's [[AbstractLocalNotifications]] API.
 *
 * Each notification is an inexact alarm (AlarmManager, allowed while the device idles, so no
 * exact-alarm permission) that wakes [NotificationReceiver], which posts it on one channel. The
 * scheduled ones are also kept in SharedPreferences, so [BootReceiver] schedules them again after
 * the device restarts or the app is updated (both clear alarms).
 *
 * Enable it with `local_notifications = True` on sgl_android_app, which adds this module, its
 * receivers and the POST_NOTIFICATIONS permission (asked at runtime on Android 13 and later, see
 * [requestPermission]). The status bar icon is the drawable `sgl_notification_icon` (a bell by
 * default; a game overrides it with its own, white on transparent), and the channel name is the
 * string `sgl_notification_channel_name`.
 */
class AndroidLocalNotifications(context: Context) : AbstractLocalNotifications() {
    private val appContext: Context = context.applicationContext
    private val activity: BaseMainActivity? = context as? BaseMainActivity

    override fun isAvailable(): Boolean = true

    override fun isAllowed(): Boolean = allowed(appContext)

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
        store(appContext).edit()
            .putLong("$id.at", atMillis).putString("$id.title", title).putString("$id.text", text)
            .apply()
        setAlarm(appContext, id, atMillis, title, text)
    }

    override fun cancel(id: Int) {
        forget(appContext, id)
        alarmManager(appContext).cancel(alarmIntent(appContext, id, "", ""))
        (appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id)
    }

    override fun utcOffsetMillis(atMillis: Long): Option<Any> =
        Option.apply(TimeZone.getDefault().getOffset(atMillis).toLong())

    internal companion object {
        const val ChannelId = "sgl_reminders"
        const val ExtraId = "sgl_notification_id"
        const val ExtraTitle = "sgl_notification_title"
        const val ExtraText = "sgl_notification_text"

        fun store(context: Context) =
            context.getSharedPreferences("sgl_local_notifications", Context.MODE_PRIVATE)

        fun forget(context: Context, id: Int) {
            store(context).edit().remove("$id.at").remove("$id.title").remove("$id.text").apply()
        }

        fun allowed(context: Context): Boolean {
            val granted = Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            return granted && manager.areNotificationsEnabled()
        }

        fun alarmManager(context: Context) = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        /** The alarm's intent, one per id (the request code): setting it again replaces it. */
        fun alarmIntent(context: Context, id: Int, title: String, text: String): PendingIntent =
            PendingIntent.getBroadcast(context, id,
                Intent(context, NotificationReceiver::class.java)
                    .putExtra(ExtraId, id).putExtra(ExtraTitle, title).putExtra(ExtraText, text),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        fun setAlarm(context: Context, id: Int, atMillis: Long, title: String, text: String) {
            alarmManager(context).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis,
                alarmIntent(context, id, title, text))
        }

        /** Every scheduled notification again (after a restart or an update), the past ones now. */
        fun rescheduleAll(context: Context) {
            val prefs = store(context)
            prefs.all.keys.filter { it.endsWith(".at") }.forEach { key ->
                val id = key.removeSuffix(".at").toIntOrNull() ?: return@forEach
                setAlarm(context, id, prefs.getLong(key, 0L),
                    prefs.getString("$id.title", "") ?: "", prefs.getString("$id.text", "") ?: "")
            }
        }

        fun post(context: Context, id: Int, title: String, text: String) {
            if (!allowed(context)) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val pkg = context.packageName
            // Referenced from R (not looked up by name), so resource shrinking keeps them; a game's
            // resources with the same names replace these.
            manager.createNotificationChannel(NotificationChannel(ChannelId,
                context.getString(R.string.sgl_notification_channel_name), NotificationManager.IMPORTANCE_DEFAULT))
            val icon = R.drawable.sgl_notification_icon
            // Tapping it opens the game (back to its task when it is already running).
            val launch = context.packageManager.getLaunchIntentForPackage(pkg)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            val content = launch?.let {
                PendingIntent.getActivity(context, id, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            val notification = android.app.Notification.Builder(context, ChannelId)
                .setSmallIcon(icon)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .apply { if (content != null) setContentIntent(content) }
                .build()
            manager.notify(id, notification)
        }
    }
}

/** Posts a notification when its alarm goes off. */
class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AndroidLocalNotifications.ExtraId, -1)
        if (id < 0) return
        AndroidLocalNotifications.forget(context, id)
        AndroidLocalNotifications.post(context, id,
            intent.getStringExtra(AndroidLocalNotifications.ExtraTitle) ?: "",
            intent.getStringExtra(AndroidLocalNotifications.ExtraText) ?: "")
    }
}

/** Schedules the notifications again after the device restarts or the app is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                AndroidLocalNotifications.rescheduleAll(context)
        }
    }
}
