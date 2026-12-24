package sgl

import stainless.annotation._
import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks
import stainless.lang.StaticChecks.{require => _, assert => _, assume => _, _}

/** Minimal low-level application lifecycle.
  *
  * Games choose their required providers through self-types. The platform runner
  * owns timing, input/event polling, provider initialization, presentation, and
  * shutdown, and calls these hooks.
  */
object Application {
  @pure
  private[sgl] def framePeriodMillis(fps: Int): Long = {
    StaticChecks.require(fps > 0)
    require(fps > 0, "Target FPS must be positive")
    scala.math.max(1L, (1000.0 / fps.toDouble).toLong)
  }.ensuring(res => 1L <= res && res <= 1000L)
}

trait Application {
  def create(): Unit = {}

  /** Advances and renders one frame.
    *
    * @param dt elapsed time since the previous frame, in seconds
    */
  def frame(dt: Double): Unit = {
    StaticChecks.require(0.0 <= dt && dt <= 1.0e9)
    AbstractMethodBody[Unit]()
  }
  def resize(width: Int, height: Int): Unit = { StaticChecks.require(0 <= width && width <= 1048576 && 0 <= height && height <= 1048576); () }
  def pause(): Unit = {}
  def resume(): Unit = {}

  /** The player asked to close the window of the game, by its close button or
    * a shortcut of the system. The game closes if this returns true. It can
    * return false to stay open, to ask whether to save first for example, and
    * close by itself later with `System.exit()`.
    *
    * It is called on the thread of the game, between two frames, and only on
    * desktop: a browser closes a page, and a phone an app, without asking.
    */
  def closeRequested(): Boolean = true

  def dispose(): Unit = {}
}
