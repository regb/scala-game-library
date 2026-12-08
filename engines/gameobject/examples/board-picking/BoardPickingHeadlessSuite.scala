package sgl.examples.gameobject.boardpicking

import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider, Input}
import sgl.desktop.DesktopFrameIO
import sgl.geometry.{Vec2, Vec3}
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.NoLoggingProvider

class BoardPickingHeadlessSuite extends AnyFunSuite {
  private class App extends HeadlessOpenGLApp
      with core.AbstractApp
      with DesktopSystemProvider
      with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (1280, 720)
  }

  test("picks the visible tile, renders selection, and follows a moving camera") {
    val app = new App
    val size = Vec2(1280f, 720f)
    val raised = Vec3(0.5f, 1.8f, 0f)
    val flat = Vec3(-2.5f, 0f, 3f)

    app.start()
    try {
      app.step(1.0 / 60.0)
      def project(p: Vec3): Vec2 = app.camera.worldToViewport(p, size).get.position
      def move(to: Vec2): Unit = app.Controller.mouseMoved(to.x.round, to.y.round)

      val raisedPixel = project(raised)
      val ray = app.camera.viewportRay(raisedPixel.x.round.toFloat, raisedPixel.y.round.toFloat, size)
      // The ray also crosses the ground-level tile (5, 2), which is visited
      // before (6, 4). The raised tile must win by distance, not iteration order.
      assert(ray.intersectAabb(Vec3(-0.97f, -0.22f, -2.47f), Vec3(-0.03f, 0f, -1.53f)).nonEmpty)
      move(raisedPixel)
      val hovering = capture(app)
      assert(app.hovered.contains((6, 4)))
      assert(app.selected.isEmpty)
      assertColor(hovering, raisedPixel)(isMint)

      app.Controller.mouseDown(raisedPixel.x.round, raisedPixel.y.round, Input.MouseButtons.Left)
      app.Controller.mouseUp(raisedPixel.x.round, raisedPixel.y.round, Input.MouseButtons.Left)
      val selected = capture(app)
      assert(app.selected.contains((6, 4)))
      assertColor(selected, raisedPixel)(isGold)
      // A bright pixel in the pin above tile B verifies the projected 2D overlay.
      val marker = project(raised + Vec3(0f, 0.8f, 0f))
      assertColor(selected, marker + Vec2(-7f, -7f))((r, g, b) => r > 180 && g > 200 && b > 220)
      save(selected, "board-picked.png")

      val before = project(flat)
      app.Controller.keyDown(Input.Keys.Right)
      (0 until 18).foreach(_ => app.step(1.0 / 60.0))
      app.Controller.keyUp(Input.Keys.Right)
      val after = project(flat)
      assert(after.x < before.x - 20f)

      move(after)
      val panned = capture(app)
      assert(app.hovered.contains((3, 7)))
      assert(app.selected.contains((6, 4)))
      assertColor(panned, after)(isMint)
      assertColor(panned, project(raised))(isGold)
      val movedMarker = project(raised + Vec3(0f, 0.8f, 0f))
      assert(movedMarker.x < marker.x - 20f)
      assertColor(panned, movedMarker + Vec2(-7f, -7f))((r, g, b) => r > 180 && g > 200 && b > 220)
      save(panned, "board-panned.png")

      val dragStart = Vec2(after.x.round.toFloat, after.y.round.toFloat)
      val dragRay = app.camera.viewportRay(dragStart.x, dragStart.y, size)
      val anchor = dragRay.at(dragRay.intersectPlane(Vec3.Zero, Vec3.UnitY).get)
      app.Controller.mouseDown(dragStart.x.toInt, dragStart.y.toInt, Input.MouseButtons.Middle)
      app.step(1.0 / 60.0)
      val dragEnd = dragStart + Vec2(60f, 30f)
      move(dragEnd)
      app.step(1.0 / 60.0)
      app.Controller.mouseUp(dragEnd.x.toInt, dragEnd.y.toInt, Input.MouseButtons.Middle)
      app.step(1.0 / 60.0)
      assert((project(anchor) - dragEnd).norm < 0.01f)
      assert(app.hovered.contains((3, 7)) && app.selected.contains((6, 4)))

      val p = Vec2(832f, 427f)
      val screenRay = app.camera.viewportRay(p.x, p.y, size)
      assert((project(screenRay.at(12f)) - p).norm < 0.01f)
      assert(app.camera.worldToViewport(screenRay.at(-2f), size).isEmpty)
      assert(app.camera.worldToViewport(screenRay.at(150f), size).isEmpty)

      // No tile at the edge of the frame. Clicking here clears the selection.
      move(Vec2(1275f, 5f))
      app.Controller.mouseDown(1275, 5, Input.MouseButtons.Left)
      app.Controller.mouseUp(1275, 5, Input.MouseButtons.Left)
      app.step(1.0 / 60.0)
      assert(app.hovered.isEmpty && app.selected.isEmpty)
    } finally app.stop()
  }

  private def capture(app: App): CapturedFrame = {
    val pending = app.captureNextFrame()
    app.step(1.0 / 60.0)
    val frame = pending.value.get.get
    assert(frame.width == 1280 && frame.height == 720)
    frame
  }

  private def isMint(r: Int, g: Int, b: Int): Boolean = g > r + 40 && g > b + 5 && g > 100
  private def isGold(r: Int, g: Int, b: Int): Boolean = r > g + 10 && g > b + 25 && r > 100

  private def assertColor(frame: CapturedFrame, p: Vec2)(matches: (Int, Int, Int) => Boolean): Unit = {
    val offset = (p.y.round * frame.width + p.x.round) * CapturedFrame.BytesPerPixel
    val rgb = (frame.rgba(offset) & 255, frame.rgba(offset + 1) & 255, frame.rgba(offset + 2) & 255)
    assert(matches(rgb._1, rgb._2, rgb._3), s"unexpected color $rgb at $p")
  }

  private def save(frame: CapturedFrame, name: String): Unit =
    Option(System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { directory =>
      DesktopFrameIO.writePng(frame, Paths.get(directory, name))
    }
}
