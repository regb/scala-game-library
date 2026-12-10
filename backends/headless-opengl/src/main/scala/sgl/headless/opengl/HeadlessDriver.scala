package sgl.headless.opengl

import java.nio.file.{Files, Path}

import sgl.{CapturedFrame, Input}
import sgl.desktop.DesktopFrameIO

/** Plays a [[HeadlessOpenGLApp]] the way a person would, for tests, captures,
  * and agents. Each action sends its events and steps the frames that follow
  * them, so the game has seen the whole action when the call returns.
  *
  * Positions are in pixels of the frame, from its top left. Each frame is `dt`
  * seconds of game time, however long it takes to draw. The app is
  * started and stopped as without a driver, with `app.start()` and
  * `app.stop()`. Use [[HeadlessOpenGLApp.Controller]] for events without frames
  * between them.
  *
  * @param framesPerEvent frames stepped after each event of an action, for what
  *   a game notices a frame later: what the pointer is over, a press that
  *   becomes a drag
  */
final class HeadlessDriver(val app: HeadlessOpenGLApp, val dt: Double = 1.0 / 60.0, framesPerEvent: Int = 2) {
  require(dt > 0.0, s"A frame must last some time, not $dt seconds")
  require(framesPerEvent >= 1, s"An event needs a frame to be seen, not $framesPerEvent")

  private def controller = app.Controller
  private def settle(): Unit = step(framesPerEvent)

  /** Steps that many frames, each of `seconds` of game time. */
  def step(frames: Int = 1, seconds: Double = dt): Unit = {
    var i = 0
    while(i < frames) {
      app.step(seconds)
      i += 1
    }
  }

  /** Steps until the condition holds, for at most that many frames of game
    * time, and returns how many it took. Fails if it never holds.
    */
  def stepUntil(what: String, maxFrames: Int = 600, seconds: Double = dt)(condition: => Boolean): Int = {
    var frames = 0
    while(!condition) {
      if(frames >= maxFrames) throw new IllegalStateException(s"Not $what after $maxFrames frames")
      app.step(seconds)
      frames += 1
    }
    frames
  }

  /** Steps until the condition holds, waiting a little between frames: for
    * what is done on other threads, such as loading assets. Fails if it does
    * not hold within that many seconds of real time. How many frames it steps
    * depends on how fast the machine is, so the game time that passes is not
    * the same from one run to the next: use [[stepUntil]] for what happens in
    * the game.
    */
  def waitUntil(what: String, timeoutSeconds: Double = 60.0)(condition: => Boolean): Unit = {
    val deadline = java.lang.System.nanoTime() + (timeoutSeconds * 1e9).toLong
    while(!condition) {
      if(java.lang.System.nanoTime() > deadline) throw new IllegalStateException(s"Not $what after $timeoutSeconds seconds")
      Thread.sleep(10)
      app.step(dt)
    }
  }

  /** Presses a key and lets it go. */
  def press(key: Input.Keys.Key): Unit = hold(key, framesPerEvent)

  /** Holds a key down for that many frames. */
  def hold(key: Input.Keys.Key, frames: Int): Unit = {
    controller.keyDown(key)
    step(frames)
    controller.keyUp(key)
    settle()
  }

  /** Types some text, as a keyboard or an input method sends it. */
  def text(value: String): Unit = {
    controller.textInput(value)
    settle()
  }

  def move(x: Int, y: Int): Unit = {
    controller.mouseMoved(x, y)
    settle()
  }

  /** Asks the game to close, as the close button of a window does, and
    * returns whether it accepts. The application keeps running either way.
    */
  def requestClose(): Boolean = {
    val accepted = app.requestClose()
    settle()
    accepted
  }

  /** Moves the mouse there, then presses a button and lets it go. */
  def click(x: Int, y: Int, button: Input.MouseButtons.MouseButton = Input.MouseButtons.Left): Unit =
    hold(x, y, framesPerEvent, button)

  /** Moves the mouse there, and holds a button down for that many frames. */
  def hold(x: Int, y: Int, frames: Int, button: Input.MouseButtons.MouseButton): Unit = {
    move(x, y)
    controller.mouseDown(x, y, button)
    step(frames)
    controller.mouseUp(x, y, button)
    settle()
  }

  /** Presses a button at one point, moves to another in that many moves, and
    * lets the button go there.
    */
  def drag(x0: Int, y0: Int, x1: Int, y1: Int, button: Input.MouseButtons.MouseButton = Input.MouseButtons.Left,
      moves: Int = 8): Unit = {
    move(x0, y0)
    controller.mouseDown(x0, y0, button)
    settle()
    for(i <- 1 to moves) move(x0 + (x1 - x0) * i / moves, y0 + (y1 - y0) * i / moves)
    controller.mouseUp(x1, y1, button)
    settle()
  }

  /** Turns the mouse wheel by that many notches, positive towards the person. */
  def wheel(notches: Float): Unit = {
    controller.mouseScrolled(0f, notches, Input.ScrollUnits.Notches)
    settle()
  }

  /** Touches a point and lifts the finger. */
  def tap(x: Int, y: Int, pointer: Int = 0): Unit = {
    controller.touchDown(x, y, pointer)
    settle()
    controller.touchUp(x, y, pointer)
    settle()
  }

  /** Touches a point, slides to another in that many moves, and lifts the finger there. */
  def swipe(x0: Int, y0: Int, x1: Int, y1: Int, pointer: Int = 0, moves: Int = 8): Unit = {
    controller.touchDown(x0, y0, pointer)
    settle()
    for(i <- 1 to moves) {
      controller.touchMoved(x0 + (x1 - x0) * i / moves, y0 + (y1 - y0) * i / moves, pointer)
      settle()
    }
    controller.touchUp(x1, y1, pointer)
    settle()
  }

  /** Steps a frame, and returns what it drew. */
  def capture(): CapturedFrame = {
    val pending = app.captureNextFrame()
    step()
    pending.value match {
      case Some(scala.util.Success(frame)) => frame
      case Some(scala.util.Failure(cause)) => throw new IllegalStateException("The frame could not be captured", cause)
      case None => throw new IllegalStateException("The frame was not captured")
    }
  }

  /** Steps a frame, and writes what it drew to a PNG file. */
  def savePng(file: Path): CapturedFrame = {
    val captured = capture()
    Option(file.toAbsolutePath.getParent).foreach(Files.createDirectories(_))
    DesktopFrameIO.writePng(captured, file)
    captured
  }
}
