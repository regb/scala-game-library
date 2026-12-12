package sgl.examples.gameobject.standees

import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider, Input}
import sgl.desktop.DesktopFrameIO
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.NoLoggingProvider

final class StandeesHeadlessSuite extends AnyFunSuite {
  private final class App extends HeadlessOpenGLApp with core.AbstractApp
      with core.GeneratedAssetsProvider with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (800, 480)
  }

  test("a click selects the standee drawn under it, the nearer where two overlap") {
    val app = new App
    app.start()
    try {
      awaitReady(app)
      val scout = app.boundsOf("Scout").get
      val pilot = app.boundsOf("Pilot").get
      val tech = app.boundsOf("Tech").get
      assert(scout.intersect(pilot) && !tech.intersect(scout), "the Pilot overlaps the Scout, and the Tech stands apart")

      click(app, (scout.left + 4f).toInt, (scout.top + 4f).toInt)
      assert(app.selectedName.contains("Scout"))
      // Both are under this point, and the Pilot is in front.
      click(app, ((pilot.left + scout.right) / 2f).toInt, ((pilot.top + scout.bottom) / 2f).toInt)
      assert(app.selectedName.contains("Pilot"))
      click(app, tech.centerX.toInt, tech.centerY.toInt)
      assert(app.selectedName.contains("Tech"))
      click(app, 400, 400)
      assert(app.selectedName.isEmpty, "a click on the board selects nothing")
    } finally app.stop()
  }

  test("standees are drawn where they are picked, and the selected one has its name over it") {
    val app = new App
    app.start()
    try {
      awaitReady(app)
      val tech = app.boundsOf("Tech").get
      val unselected = capture(app)
      save(unselected, "standees")
      // The ochre suit of the Tech, #b29a42, in the middle of the image, and the
      // board beside it.
      val middle = pixel(unselected, tech.centerX.toInt, tech.centerY.toInt)
      assert(scala.math.abs(middle._1 - 0xb2) + scala.math.abs(middle._2 - 0x9a) + scala.math.abs(middle._3 - 0x42) < 12,
        s"the Tech is not drawn in its bounds: $middle")
      assert(pixel(unselected, (tech.left - 4f).toInt, tech.centerY.toInt) != middle)

      val tagAt = (tech.centerX.toInt, (tech.top - 20f).toInt)
      assert(!dark(pixel(unselected, tagAt._1, tagAt._2)))
      click(app, tech.centerX.toInt, tech.centerY.toInt)
      val selected = capture(app)
      save(selected, "standees-selected")
      assert(dark(pixel(selected, tagAt._1, tagAt._2)), "the name of the Tech is not over its head")
    } finally app.stop()
  }

  private def awaitReady(app: App): Unit = {
    val deadline = System.nanoTime() + 10_000_000_000L
    while(!app.ready && System.nanoTime() < deadline) {
      app.step(1.0 / 60.0)
      Thread.sleep(10)
    }
    assert(app.ready, "the textures of the standees did not load")
    app.step(1.0 / 60.0)
  }

  private def click(app: App, x: Int, y: Int): Unit = {
    app.Controller.mouseDown(x, y, Input.MouseButtons.Left)
    app.Controller.mouseUp(x, y, Input.MouseButtons.Left)
    app.step(1.0 / 60.0)
  }

  private def capture(app: App): CapturedFrame = {
    val pending = app.captureNextFrame()
    app.step(1.0 / 60.0)
    pending.value.get.get
  }

  private def save(frame: CapturedFrame, name: String): Unit =
    Option(System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { directory =>
      DesktopFrameIO.writePng(frame, Paths.get(directory, s"$name.png"))
    }

  private def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val offset = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(offset) & 255, frame.rgba(offset + 1) & 255, frame.rgba(offset + 2) & 255)
  }

  // The panel of the name, over a board and a sky that are lighter.
  private def dark(rgb: (Int, Int, Int)): Boolean = rgb._1 < 60 && rgb._2 < 60 && rgb._3 < 70
}
