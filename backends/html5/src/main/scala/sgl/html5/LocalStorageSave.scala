package sgl
package html5

import scala.scalajs.js
import org.scalajs.dom
import stainless.annotation._

/** Implement Save using the local storage API. */
object LocalStorageSave extends AbstractSave {

  val localStorageSupported = !js.isUndefined(js.Dynamic.global.localStorage)

  // One idea could be to fallback on cookies for the implementation, although
  // I think we should be able to assume support for local storage, as our other
  // dependencies are probably stronger.

  @extern
  override def putString(name: String, value: String): Unit = {
    if(localStorageSupported) {
      dom.window.localStorage.setItem(name, value)
    }
  }
  @extern
  override def getString(name: String): Option[String] = {
    if(localStorageSupported) {
      val res = dom.window.localStorage.getItem(name)
      if(res == null) None else Some(res)
    } else None
  }

  @extern
  override def putInt(name: String, value: Int): Unit = {
    putString(name, value.toString)
  }

  @extern
  override def getInt(name: String): Option[Int] = {
    getString(name).flatMap(v => try {
      Some(v.toInt)
    } catch {
      case (_: Exception) => None
    })
  }

  @extern
  override def putLong(name: String, value: Long): Unit = {
    putString(name, value.toString)
  }

  @extern
  override def getLong(name: String): Option[Long] = {
    getString(name).flatMap(v => try {
      Some(v.toLong)
    } catch {
      case (_: Exception) => None
    })
  }
    
  @extern
  override def putBoolean(name: String, value: Boolean): Unit = {
    putString(name, value.toString)
  }
  @extern
  override def getBoolean(name: String): Option[Boolean] = {
    getString(name).flatMap(v => try {
      Some(v.toBoolean)
    } catch {
      case (_: Exception) => None
    })
  }

}

trait LocalStorageSaveComponent extends SaveComponent {
  type Save = LocalStorageSave.type
  override val Save: Save = LocalStorageSave
}
