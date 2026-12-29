package sgl
package notifications

/** Local notifications: reminders the game schedules on the device itself, shown by the system
  * at a given time even when the game is closed. No server and no push service.
  *
  * Games get an implementation from their platform wiring (for example
  * `sgl.android.notifications.AndroidLocalNotifications` on Android, with `local_notifications =
  * True` on sgl_android_app) and fall back to [[NoLocalNotifications]] where the platform has none
  * (desktop, web).
  *
  * A notification is identified by a small integer id chosen by the game: scheduling an id again
  * replaces the earlier one. Scheduled notifications survive the game closing and the device
  * restarting. Tapping one opens the game.
  *
  * Callbacks may run on another thread (the Android UI thread): a game should only store their
  * result and read it from its own update loop.
  */
abstract class AbstractLocalNotifications {

  /** Whether this platform can show local notifications at all. */
  def isAvailable: Boolean

  /** Whether notifications can be shown now: the permission is granted (Android 13 and later ask
    * for it) and the player has not turned the game's notifications off in the system settings. */
  def isAllowed: Boolean

  /** Asks for the permission to show notifications, with the system's own prompt where the
    * platform has one. Calls back with the new [[isAllowed]]. When the system no longer shows its
    * prompt (the player refused it before), it calls back with false right away: offer
    * [[openSettings]] instead. Only call it from a player action or right after explaining why. */
  def requestPermission(onResult: Boolean => Unit): Unit

  /** Opens the system settings for the game's notifications (where a player who refused the
    * permission can still allow them). */
  def openSettings(): Unit

  /** Shows a notification at `atMillis` (wall-clock time, milliseconds since the epoch), replacing
    * any notification already scheduled with this id. The time is approximate (the system may
    * batch it by a few minutes to save battery). A time in the past shows it right away. Nothing
    * shows while the notifications are not allowed. */
  def schedule(id: Int, atMillis: Long, title: String, text: String): Unit

  /** Cancels the notification scheduled with this id, and removes it if it is showing. */
  def cancel(id: Int): Unit

  /** The device's offset from UTC at `atMillis` (its time zone, daylight saving included), in
    * milliseconds, to place notifications at a local hour. None when the platform does not know. */
  def utcOffsetMillis(atMillis: Long): Option[Long]
}

/** No local notifications: nothing is ever shown. */
class NoLocalNotifications extends AbstractLocalNotifications {
  override def isAvailable: Boolean = false
  override def isAllowed: Boolean = false
  override def requestPermission(onResult: Boolean => Unit): Unit = onResult(false)
  override def openSettings(): Unit = ()
  override def schedule(id: Int, atMillis: Long, title: String, text: String): Unit = ()
  override def cancel(id: Int): Unit = ()
  override def utcOffsetMillis(atMillis: Long): Option[Long] = None
}
