package sgl
package html5

import org.scalajs.dom

/** Implement Save using the session storage API.
  *
  * This persists values only for the current browser tab/session. It is useful
  * for demos where progress should survive refreshes but reset when the player
  * comes back in a new session.
  */
object SessionStorageSave extends StorageSave {
  protected override def windowStorage: dom.Storage = dom.window.sessionStorage
}

trait SessionStorageSaveComponent extends SaveComponent {
  type Save = SessionStorageSave.type
  override val Save: Save = SessionStorageSave
}
