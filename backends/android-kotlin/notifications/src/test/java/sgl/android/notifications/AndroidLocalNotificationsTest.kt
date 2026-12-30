package sgl.android.notifications

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import sgl.notifications.AbstractLocalNotifications

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidLocalNotificationsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val alarms get() = shadowOf(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
    private val posted get() = shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).allNotifications
    private val hour = 3600L * 1000L

    @Before fun allow() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test fun scheduleStoresItAndSetsOneAlarmPerId() {
        val n = AndroidLocalNotifications(context)
        n.schedule(3, 1000L, "Title", "Text")
        n.schedule(3, 2000L, "Title 2", "Text 2")
        n.schedule(4, 5000L, "Other", "Other text")
        assertEquals(Store.Scheduled(3, 2000L, "Title 2", "Text 2"), Store(context).get(3))
        assertEquals(listOf(2000L, 5000L), alarms.scheduledAlarms.map { it.triggerAtTime }.sorted())
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeIdsAreRejected() {
        AndroidLocalNotifications(context).schedule(-1, 1000L, "Title", "Text")
    }

    @Test fun cancelForgetsItAndItsAlarm() {
        val n = AndroidLocalNotifications(context)
        n.schedule(3, 1000L, "Title", "Text")
        n.cancel(3)
        assertNull(Store(context).get(3))
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun fireShowsTheStoredNotificationOnce() {
        Store(context).put(7, 1000L, "Rat Trap", "A new puzzle")
        AndroidLocalNotifications.fire(context, 7)
        assertEquals(1, posted.size)
        assertEquals("Rat Trap", shadowOf(posted[0]).contentTitle)
        assertEquals("A new puzzle", shadowOf(posted[0]).contentText)
        assertNull(Store(context).get(7))
        // The alarm of a cancelled notification shows nothing.
        AndroidLocalNotifications.fire(context, 7)
        assertEquals(1, posted.size)
    }

    @Test fun nothingShowsWhenNotAllowed() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Store(context).put(7, 1000L, "Title", "Text")
        AndroidLocalNotifications.fire(context, 7)
        assertTrue(posted.isEmpty())
    }

    @Test fun receiverIgnoresAnIntentWithoutId() {
        Store(context).put(0, 1000L, "Title", "Text")
        NotificationReceiver().onReceive(context, Intent(context, NotificationReceiver::class.java))
        assertTrue(posted.isEmpty())
        NotificationReceiver().onReceive(context,
            Intent(context, NotificationReceiver::class.java).putExtra(AndroidLocalNotifications.ExtraId, 0))
        assertEquals(1, posted.size)
    }

    @Test fun rescheduleAllDropsTheOnesTooLate() {
        val now = 100L * hour
        val store = Store(context)
        store.put(1, now + hour, "Future", "")
        store.put(2, now - AbstractLocalNotifications.LateLimitMillis() / 2, "A little late", "")
        store.put(3, now - AbstractLocalNotifications.LateLimitMillis() - 1, "Too late", "")
        AndroidLocalNotifications.rescheduleAll(context, now)
        assertEquals(listOf(1, 2), store.all().map { it.id }.sorted())
        assertEquals(listOf(now - AbstractLocalNotifications.LateLimitMillis() / 2, now + hour),
            alarms.scheduledAlarms.map { it.triggerAtTime }.sorted())
    }

    @Test fun storeSkipsForeignKeys() {
        context.getSharedPreferences("sgl_local_notifications", Context.MODE_PRIVATE).edit()
            .putLong("x.at", 1L).putString("5.title", "orphan").apply()
        Store(context).put(2, 10L, "T", "X")
        assertEquals(listOf(Store.Scheduled(2, 10L, "T", "X")), Store(context).all())
    }
}
