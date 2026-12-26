package sgl

/** Minimal low-level application lifecycle.
  *
  * Games choose their required providers through self-types. The platform runner
  * owns timing, input/event polling, provider initialization, presentation, and
  * shutdown, and calls these hooks.
  */
object Application {
  private[sgl] def framePeriodMillis(fps: Int): Long = {
    require(fps > 0, "Target FPS must be positive")
    scala.math.max(1L, (1000.0 / fps.toDouble).toLong)
  }
}

trait Application {
  def create(): Unit = {}

  /** A turn on the game thread right before each `frame`, for what has to
    * happen there without the game asking: applying what finished loading
    * since the last frame, for example. The platform runner calls it. A trait
    * that needs such a turn overrides it, and calls `super.beforeFrame()` so
    * that the other traits of the app keep theirs.
    */
  def beforeFrame(): Unit = {}

  /** Advances and renders one frame.
    *
    * @param dt elapsed time since the previous frame, in seconds
    */
  def frame(dt: Double): Unit
  def resize(width: Int, height: Int): Unit = {}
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
