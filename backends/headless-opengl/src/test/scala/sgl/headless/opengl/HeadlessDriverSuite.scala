package sgl.headless.opengl

import java.nio.file.{Files, Paths}
import javax.imageio.ImageIO

import org.scalatest.funsuite.AnyFunSuite
import sgl.{Application, DesktopSystemProvider, Input, InputProcessor}
import sgl.util.NoLoggingProvider

class HeadlessDriverSuite extends AnyFunSuite {

  /** Writes down each event with the frame it came in. */
  private final class Recorder extends HeadlessOpenGLApp with Application with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (16, 12)
    var frames = 0
    var seconds = 0.0
    var seen = Vector.empty[String]
    @volatile var ready = false
    private def saw(event: String): Boolean = { seen :+= s"$frames $event"; true }

    override def create(): Unit = Input.setInputProcessor(new InputProcessor {
      override def keyDown(key: Input.Keys.Key): Boolean = saw(s"down $key")
      override def keyUp(key: Input.Keys.Key): Boolean = saw(s"up $key")
      override def textInput(text: String): Boolean = saw(s"typed $text")
      override def mouseMoved(x: Int, y: Int): Boolean = saw(s"moved $x,$y")
      override def mouseDown(x: Int, y: Int, button: Input.MouseButtons.MouseButton): Boolean = saw(s"pressed $button $x,$y")
      override def mouseUp(x: Int, y: Int, button: Input.MouseButtons.MouseButton): Boolean = saw(s"released $button $x,$y")
      override def mouseScrolled(amountX: Float, amountY: Float, unit: Input.ScrollUnits.ScrollUnit): Boolean = saw(s"wheel $amountY")
      override def touchDown(x: Int, y: Int, pointer: Int): Boolean = saw(s"touched $x,$y")
      override def touchMoved(x: Int, y: Int, pointer: Int): Boolean = saw(s"slid $x,$y")
      override def touchUp(x: Int, y: Int, pointer: Int): Boolean = saw(s"lifted $x,$y")
      override def touchCancel(x: Int, y: Int, pointer: Int): Boolean = saw(s"cancelled $x,$y $pointer")
    })

    override def frame(dt: Double): Unit = {
      frames += 1
      seconds += dt
      OpenGL.viewport(0, 0, Window.width, Window.height)
      OpenGL.clearColor(0.25f, 0.5f, 0.75f, 1f)
      OpenGL.clear(OpenGL.ColorBufferBit)
    }

    var unsaved = false
    override def closeRequested(): Boolean = { val _ = saw("close"); !unsaved }

    override def dispose(): Unit = Input.clearInputProcessor()
  }

  private def withDriver(test: (HeadlessDriver, Recorder) => Unit): Unit = {
    val app = new Recorder
    val driver = new HeadlessDriver(app)
    app.start()
    try test(driver, app)
    finally app.stop()
  }

  test("each action is seen by the game, with frames after each of its events") {
    withDriver { (driver, app) =>
      driver.press(Input.Keys.A)
      driver.text("é")
      driver.click(4, 5)
      assert(app.seen == Vector(
        "0 down A", "2 up A",
        "4 typed é",
        "6 moved 4,5", "8 pressed Left 4,5", "10 released Left 4,5"
      ))
      assert(app.frames == 12)
    }
  }

  test("keys and buttons are held for as many frames as asked") {
    withDriver { (driver, app) =>
      driver.hold(Input.Keys.Space, 10)
      driver.hold(1, 2, 5, Input.MouseButtons.Right)
      assert(app.seen == Vector(
        "0 down Space", "10 up Space",
        "12 moved 1,2", "14 pressed Right 1,2", "19 released Right 1,2"
      ))
    }
  }

  test("drags and swipes go through the points between") {
    withDriver { (driver, app) =>
      driver.drag(0, 0, 8, 4, moves = 2)
      driver.swipe(8, 4, 0, 0, moves = 2)
      driver.wheel(-1f)
      assert(app.seen.map(_.dropWhile(_ != ' ').trim) == Vector(
        "moved 0,0", "pressed Left 0,0", "moved 4,2", "moved 8,4", "released Left 8,4",
        "touched 8,4", "slid 4,2", "slid 0,0", "lifted 0,0",
        "wheel -1.0"
      ))
    }
  }

  test("a tap touches and lifts at one point") {
    withDriver { (driver, app) =>
      driver.tap(3, 4)
      assert(app.seen == Vector("0 touched 3,4", "2 lifted 3,4"))
    }
  }

  test("frames last the time of the driver, however long they take") {
    val app = new Recorder
    val driver = new HeadlessDriver(app, dt = 0.25, framesPerEvent = 1)
    app.start()
    try {
      driver.step(4)
      driver.step(2, seconds = 1.0)
      assert(app.frames == 6 && app.seconds == 3.0)
      driver.press(Input.Keys.A)
      assert(app.seen == Vector("6 down A", "7 up A"))
    } finally app.stop()
  }

  test("stepping until something holds, in frames or in real time") {
    withDriver { (driver, app) =>
      assert(driver.stepUntil("at frame 30")(app.frames >= 30) == 30)
      val failure = intercept[IllegalStateException](driver.stepUntil("at frame 1000", maxFrames = 10)(app.frames >= 1000))
      assert(failure.getMessage == "Not at frame 1000 after 10 frames")
      assert(app.frames == 40)

      val loader = new Thread(() => { Thread.sleep(100); app.ready = true })
      loader.start()
      driver.waitUntil("loaded", timeoutSeconds = 10.0)(app.ready)
      loader.join()
      intercept[IllegalStateException](driver.waitUntil("never", timeoutSeconds = 0.05)(false))
    }
  }

  test("a touch is cancelled where it was last, and those left when all is released are too") {
    withDriver { (driver, app) =>
      val controller = app.Controller
      controller.touchDown(1, 2, 0)
      controller.touchMoved(3, 4, 0)
      controller.touchCancel(0)
      // It is over: neither of these is seen.
      controller.touchCancel(0)
      controller.touchUp(3, 4, 0)
      controller.touchDown(5, 6, 1)
      controller.touchDown(7, 8, 0)
      controller.releaseAll()
      driver.step()
      assert(app.seen == Vector(
        "0 touched 1,2", "0 slid 3,4", "0 cancelled 3,4 0",
        "0 touched 5,6", "0 touched 7,8", "0 cancelled 7,8 0", "0 cancelled 5,6 1"
      ))
      assert(!Input.isTouched(0) && !Input.isTouched(1))
    }
  }

  test("the game is asked whether it closes, and can refuse") {
    withDriver { (driver, app) =>
      assert(driver.requestClose())
      app.unsaved = true
      assert(!driver.requestClose())
      assert(app.seen == Vector("0 close", "2 close") && app.frames == 4)
    }
  }

  test("a frame is captured, and written as a PNG") {
    withDriver { (driver, _) =>
      val frame = driver.capture()
      assert(frame.width == 16 && frame.height == 12)
      val file = Paths.get(sys.env.getOrElse("TEST_TMPDIR", Files.createTempDirectory("driver").toString), "shots", "frame.png")
      driver.savePng(file)
      val image = ImageIO.read(file.toFile)
      assert(image.getWidth == 16 && image.getHeight == 12)
      val rgb = image.getRGB(8, 6)
      assert(math.abs(((rgb >> 16) & 0xff) - 64) <= 1 && math.abs((rgb & 0xff) - 191) <= 1)
    }
  }
}
