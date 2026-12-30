package sgl
package notifications

/** Provides the LocalNotifications module: reminders the game schedules on the device itself,
  * shown by the system at a given time even when the game is closed. No server and no push
  * service.
  *
  * Shared game code requires the provider in its self-type and calls
  * `LocalNotifications.schedule(...)` the same way on every platform:
  *
  * {{{
  * trait Reminders { this: LocalNotificationsProvider with SystemProvider =>
  *   def remindTomorrow(): Unit =
  *     if(LocalNotifications.isAllowed)
  *       LocalNotifications.schedule(1, System.currentTimeMillis + 24L*3600L*1000L, "My Game", "Come back!")
  * }
  * }}}
  *
  * Each platform's app wiring sets [[LocalNotifications]]: desktop and web mix in
  * [[NoLocalNotificationsProvider]], and Android passes
  * `sgl.android.notifications.AndroidLocalNotifications` (with `local_notifications = True` on
  * sgl_android_app) through its wiring expression. The wired app takes it as a parameter of its
  * class, which is set before the traits of the game are initialized:
  *
  * {{{
  * class AndroidApp(platform: PlatformProxy, override val LocalNotifications: AbstractLocalNotifications)
  *   extends WiredProxyPlatform(platform) with AbstractApp with LocalNotificationsProvider
  * }}}
  *
  * A `val` in the body of an anonymous class is set too late: a trait of the game that reads
  * `LocalNotifications` while it is initialized would find `null`.
  */
trait LocalNotificationsProvider {

  /** The entry point to the LocalNotifications module.
    *
    * Must be defined when wiring together the app. Serves as the single access point to the
    * platform's local notifications.
    */
  val LocalNotifications: AbstractLocalNotifications

}

/** No local notifications (desktop, web): nothing is ever shown. */
trait NoLocalNotificationsProvider extends LocalNotificationsProvider {
  override val LocalNotifications: AbstractLocalNotifications = new NoLocalNotifications
}

/** The local notifications of a platform.
  *
  * A notification is identified by an id chosen by the game, zero or more: scheduling an id again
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
    * [[openSettings]] instead. Only call it from a player action or right after explaining why.
    *
    * The answer is lost if the game's activity is recreated while the prompt is up (Android: a
    * rotation or a configuration change that the game does not handle itself). The game then
    * never gets the callback, so it should read [[isAllowed]] again when it resumes rather than
    * wait for it. */
  def requestPermission(onResult: Boolean => Unit): Unit

  /** Opens the system settings for the game's notifications (where a player who refused the
    * permission can still allow them). */
  def openSettings(): Unit

  /** Shows a notification at `atMillis` (wall-clock time, milliseconds since the epoch, as
    * `System.currentTimeMillis`), replacing any notification already scheduled with this id.
    *
    * The time is approximate: the system may delay it by a few minutes to save battery. A time
    * already past shows it right away. Nothing shows while the notifications are not allowed.
    *
    * A notification that falls due while the device is off is shown when it starts again, if it
    * is less than [[AbstractLocalNotifications.LateLimitMillis]] late; a later one is dropped (yesterday evening's reminder
    * should not show the next morning).
    *
    * @param id zero or more; a negative id throws IllegalArgumentException
    */
  def schedule(id: Int, atMillis: Long, title: String, text: String): Unit

  /** Cancels the notification scheduled with this id, and removes it if it is showing. */
  def cancel(id: Int): Unit
}

object AbstractLocalNotifications {
  /** How late a notification may still show after the device was off when it fell due. */
  val LateLimitMillis: Long = 60L*60L*1000L
}

/** No local notifications: nothing is ever shown. */
class NoLocalNotifications extends AbstractLocalNotifications {
  override def isAvailable: Boolean = false
  override def isAllowed: Boolean = false
  override def requestPermission(onResult: Boolean => Unit): Unit = onResult(false)
  override def openSettings(): Unit = ()
  override def schedule(id: Int, atMillis: Long, title: String, text: String): Unit =
    require(id >= 0, s"Notification ids are zero or more: $id")
  override def cancel(id: Int): Unit = ()
}
