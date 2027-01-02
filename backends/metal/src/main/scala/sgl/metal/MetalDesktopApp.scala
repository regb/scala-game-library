package sgl
package metal

import _root_.sgl.util.LoggingProvider

import scalanative.unsafe._

/** A game in a window on macOS, drawn with Metal.
  *
  * It has what a game that draws on the Canvas needs, and `MetalGameObjectApp`
  * draws the ones of the GameObject engine. There is no OpenGL: a game that calls
  * it, or has shaders of its own, needs another backend.
  */
trait MetalDesktopApp extends MetalAppBase with MetalWindowProvider {
  this: Application with LoggingProvider =>

  val TargetFps: Option[Int] = Some(60)
  val windowTitle: String = "SGL Metal App"

  /** The size that the window opens with, without its title bar. */
  val frameDimension: (Int, Int)

  /** Whether the player can resize the window. The game is told of a new size
    * through `resize`.
    */
  val WindowResizable: Boolean = false

  /** Whether the window has all the pixels of a Retina display.
    *
    * Otherwise it has one for each point, so `frameDimension` is its size in
    * pixels on every Mac, and each is drawn as a square of four on a Retina
    * display. With all of them the size and the density depend on the display,
    * as on a phone, and the window covers the same part of the screen.
    */
  val HighDpi: Boolean = false

  private val input = new MetalInput
  private var running = true
  private var focused = true

  def main(args: Array[String]): Unit = {
    startMetal()
    val opened = MetalText.withCString(windowTitle) { title =>
      MetalBridge.sgl_window_open(
        frameDimension._1, frameDimension._2, title, if(WindowResizable) 1 else 0, if(HighDpi) 1 else 0)
    }
    if(opened == 0) throw new RuntimeException("The window could not be opened")

    try {
      // It is smaller than asked for on a screen without the space.
      Window.currentWidth = MetalBridge.sgl_window_width()
      Window.currentHeight = MetalBridge.sgl_window_height()
      create()
      resize(Window.width, Window.height)

      val framePeriod = TargetFps.map(Application.framePeriodMillis)
      var last = java.lang.System.nanoTime
      while(running) {
        val begin = java.lang.System.nanoTime
        val dt = (begin - last).toDouble / 1000000000.0
        last = begin
        def left: Option[Long] = framePeriod.map(_ - (java.lang.System.nanoTime - begin) / 1000000L)

        handleEvents()
        if(running) {
          renderFrame(dt)
          Scheduler.run(left.getOrElse(10L))
          // Frames wait for the screen, but only when the window can be seen.
          Thread.sleep(scala.math.max(0L, left.getOrElse(1L)))
        }
      }
    } finally {
      input.releaseAll()
      try dispose()
      finally {
        try stopMetal()
        finally MetalBridge.sgl_window_close()
      }
    }
  }

  private def handleEvents(): Unit = {
    MetalBridge.sgl_window_poll()
    val values = stackalloc[CInt](4)
    val amounts = stackalloc[CFloat](2)
    while(MetalBridge.sgl_window_next_event(values, amounts) != 0) {
      if(!input.handle(values(0), values(1), values(2), values(3), amounts(0), amounts(1))) values(0) match {
        case MetalInput.Resized =>
          if(values(1) != Window.width || values(2) != Window.height) {
            Window.currentWidth = values(1)
            Window.currentHeight = values(2)
            resize(Window.width, Window.height)
          }
        case MetalInput.Focused =>
          val hasFocus = values(1) != 0
          if(hasFocus != focused) {
            focused = hasFocus
            if(focused) resume()
            else {
              input.releaseAll()
              pause()
            }
          }
        case MetalInput.Close => if(closeRequested()) running = false
        case _ => ()
      }
    }
  }
}
