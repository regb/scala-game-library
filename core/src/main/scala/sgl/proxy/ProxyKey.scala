package sgl.proxy

import sgl.Input
import sgl.Input.Keys

/** Kotlin cannot address the nested Scala Input.Keys singleton classes by
  * their JVM names. Keep the canonical keys and event delivery in Scala.
  */
final class ProxyKey private (key: Keys.Key) {
  def down(): Unit = Input.inputProcessor.keyDown(key)
  def repeat(): Unit = Input.inputProcessor.keyRepeated(key)
  def up(): Unit = Input.inputProcessor.keyUp(key)
  def pressed: Boolean = Input.isKeyPressed(key)
}

object ProxyKey {
  val left = new ProxyKey(Keys.Left)
  val right = new ProxyKey(Keys.Right)
  val arrowUp = new ProxyKey(Keys.Up)
  val arrowDown = new ProxyKey(Keys.Down)
  val enter = new ProxyKey(Keys.Enter)
  val space = new ProxyKey(Keys.Space)
}
