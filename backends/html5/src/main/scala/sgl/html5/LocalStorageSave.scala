package sgl
package html5

import org.scalajs.dom

/** Implement Save using the local storage API. */
object LocalStorageSave extends StorageSave {
  protected override def windowStorage: dom.Storage = dom.window.localStorage
}

trait LocalStorageSaveComponent extends SaveComponent {
  type Save = LocalStorageSave.type
  override val Save: Save = LocalStorageSave
}
