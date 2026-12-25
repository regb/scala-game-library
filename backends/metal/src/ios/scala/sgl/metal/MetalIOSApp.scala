package sgl
package metal

import _root_.sgl.util.LoggingProvider

import scala.collection.mutable
import scalanative.unsafe._

/** A game on the screen of an iPhone or an iPad, drawn with Metal.
  *
  * iOS runs the app, in sgl_ios.m, which calls the functions of
  * `MetalIOSApp`. All of it is on the main thread.
  */
trait MetalIOSApp extends MetalAppBase with MetalWindowProvider {
  this: Application with LoggingProvider =>

  val TargetFps: Option[Int] = Some(60)

  private var last = 0L
  private var active = true
  private var audioInterrupted = false
  // Where the touches on the screen are, by pointer.
  private val touches = mutable.Map.empty[Int, (Int, Int)]

  private def start(): Unit = {
    startMetal()
    Window.currentWidth = MetalBridge.sgl_window_width()
    Window.currentHeight = MetalBridge.sgl_window_height()
    MetalIOSBridge.sgl_ios_attach(TargetFps.getOrElse(0))
    create()
    resize(Window.width, Window.height)
    last = java.lang.System.nanoTime
  }

  private def nextFrame(): Unit = {
    val begin = java.lang.System.nanoTime
    val dt = (begin - last).toDouble / 1000000000.0
    last = begin
    renderFrame(dt)
    val spent = (java.lang.System.nanoTime - begin) / 1000000L
    Scheduler.run(scala.math.max(1L, Application.framePeriodMillis(TargetFps.getOrElse(60)) - spent))
  }

  private def resized(width: Int, height: Int): Unit =
    if(width != Window.width || height != Window.height) {
      Window.currentWidth = width
      Window.currentHeight = height
      resize(width, height)
    }

  private def touch(kind: Int, x: Int, y: Int, pointer: Int): Unit = kind match {
    case MetalIOSApp.TouchDown =>
      touches(pointer) = (x, y)
      Input.inputProcessor.touchDown(x, y, pointer)
    // The game was told that a touch is over when it lost the screen.
    case _ if !touches.contains(pointer) => ()
    case MetalIOSApp.TouchMoved =>
      touches(pointer) = (x, y)
      Input.inputProcessor.touchMoved(x, y, pointer)
    case MetalIOSApp.TouchUp =>
      touches -= pointer
      Input.inputProcessor.touchUp(x, y, pointer)
    case _ =>
      touches -= pointer
      Input.inputProcessor.touchCancel(x, y, pointer)
  }

  private def setActive(isActive: Boolean): Unit = if(isActive != active) {
    active = isActive
    if(active) {
      // Its end is not always told.
      audioInterrupted = false
      suspendAudio()
      last = java.lang.System.nanoTime
      resume()
    } else {
      val cancelled = touches.toVector.sortBy(_._1)
      touches.clear()
      cancelled.foreach { case (pointer, (x, y)) => Input.inputProcessor.touchCancel(x, y, pointer) }
      pause()
      suspendAudio()
    }
  }

  private def setAudioInterrupted(interrupted: Boolean): Unit = {
    audioInterrupted = interrupted
    suspendAudio()
  }

  /** The audio of an app that is not used goes silent, and comes back with it. */
  private def suspendAudio(): Unit = if(active && !audioInterrupted) Audio.restore() else Audio.suspend()

  private def stop(): Unit =
    try dispose()
    finally stopMetal()
}

/** What sgl_ios.m calls. See sgl_metal.h for what each does. */
object MetalIOSApp {
  private val TouchDown = 0
  private val TouchMoved = 1
  private val TouchUp = 2

  private var game: Option[MetalIOSApp] = None

  /** Has the app show that game. The generated main calls it. */
  def run(app: => MetalIOSApp): Unit = orCrash {
    val created = app
    game = Some(created)
    created.start()
  }

  /** The path of a file that belongs to the app, and that it can write. */
  def dataFile(name: String): String =
    java.nio.file.Paths.get(MetalText(MetalIOSBridge.sgl_ios_data_directory()), name).toString

  @exported("sgl_ios_frame")
  def frame(): Unit = withGame(_.nextFrame())

  @exported("sgl_ios_resized")
  def resized(width: CInt, height: CInt): Unit = withGame(_.resized(width, height))

  @exported("sgl_ios_touch")
  def touch(kind: CInt, x: CInt, y: CInt, pointer: CInt): Unit = withGame(_.touch(kind, x, y, pointer))

  @exported("sgl_ios_set_active")
  def setActive(active: CInt): Unit = withGame(_.setActive(active != 0))

  @exported("sgl_ios_set_audio_interrupted")
  def setAudioInterrupted(interrupted: CInt): Unit = withGame(_.setAudioInterrupted(interrupted != 0))

  @exported("sgl_ios_dispose")
  def dispose(): Unit = withGame { app =>
    game = None
    app.stop()
  }

  private def withGame(f: MetalIOSApp => Unit): Unit = orCrash(game.foreach(f))

  /** An exception cannot go through the functions of iOS. As on the other
    * platforms, the game stops with it.
    */
  private def orCrash(body: => Unit): Unit =
    try body
    catch {
      case error: Throwable =>
        val trace = new java.io.StringWriter
        error.printStackTrace(new java.io.PrintWriter(trace, true))
        MetalText.withCString("The game crashed: " + trace)(MetalBridge.sgl_log)
        scalanative.libc.stdlib.abort()
    }
}

@extern
private[metal] object MetalIOSBridge {
  def sgl_ios_attach(fps: CInt): Unit = extern
  def sgl_ios_data_directory(): CString = extern
}
