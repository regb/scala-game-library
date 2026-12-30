package sgl
package notifications

import org.scalatest.funsuite.AnyFunSuite

class LocalNotificationsProviderSuite extends AnyFunSuite {

  // Shared game code that reads the provider while it is initialized.
  trait Reminders {
    this: LocalNotificationsProvider =>

    val available: Boolean = LocalNotifications.isAvailable
  }

  private class Recording extends NoLocalNotifications {
    override def isAvailable: Boolean = true
  }

  test("a platform without notifications mixes in the provider that has none") {
    val game = new NoLocalNotificationsProvider with Reminders
    assert(!game.available && !game.LocalNotifications.isAllowed)
  }

  test("an app takes the notifications its platform made as a parameter") {
    class WiredGame(override val LocalNotifications: AbstractLocalNotifications)
      extends LocalNotificationsProvider with Reminders
    assert(new WiredGame(new Recording).available, "the parameter is set before the traits of the game read it")
  }
}
