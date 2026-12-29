package sgl
package html5

import scala.collection.mutable
import scala.scalajs.js
import org.scalajs.dom
import stainless.annotation._

/** Implement Save using a storage of the browser.
  *
  * What the storage does not take is kept in memory, until the page is closed:
  * a browser may have no storage, block it, or have no space left.
  */
abstract class StorageSave private[html5] extends AbstractSave {

  /** The storage of the window, which may be missing, or throw when it is blocked. */
  protected def windowStorage: dom.Storage

  private lazy val storage: Option[dom.Storage] =
    try Option(windowStorage).filter(s => !js.isUndefined(s))
    catch { case (_: js.JavaScriptException) => None }

  // What the storage did not take. It is more recent than what the storage has.
  private val memory = new mutable.HashMap[String, String]

  private def store(name: String, value: String): Boolean = storage.exists(s =>
    try {
      s.setItem(name, value)
      true
    } catch { case (_: js.JavaScriptException) => false }
  )

  @extern
  override def putString(name: String, value: String): Unit = {
    if(store(name, value)) memory -= name
    else memory(name) = value
  }

  @extern
  override def getString(name: String): Option[String] =
    memory.get(name).orElse(storage.flatMap(s => Option(s.getItem(name))))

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
