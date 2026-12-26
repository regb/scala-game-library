package sgl.examples.gameobject.tabletop

import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider, Input}
import sgl.desktop.DesktopFrameIO
import sgl.engine.gameobject.OpenGLGameObjectApp
import sgl.geometry.{Mat4, Vec3}
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.NoLoggingProvider

class LitTabletopHeadlessSuite extends AnyFunSuite {
  private class App extends HeadlessOpenGLApp with OpenGLGameObjectApp with core.AbstractApp with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (640, 360)

    def viewProjection: Mat4 = Mat4.perspective(fieldOfView, 640f / 360f, 0.1f, 50f) * cameraPose.matrix.inverse
  }

  test("the pillar shadows the table, the lamps tint it within their range, and the sun lights it") {
    val app = new App
    app.start()
    try {
      val lit = capture(app)
      val noShadows = toggle(app, Input.Keys.S)
      save(lit, "tabletop-lit.png")
      save(noShadows, "tabletop-no-shadows.png")

      def sample(frame: CapturedFrame, position: Vec3): Vector[Int] = patch(frame, app.viewProjection, position)
      val behindPillar = Vec3(0.9f, 0f, 1.82f)
      val open = Vec3(0f, 0f, 3.25f)
      val shadowed = sample(lit, behindPillar)
      assert(sample(noShadows, behindPillar).sum - shadowed.sum > 90, s"pillar's shadow: $shadowed vs ${sample(noShadows, behindPillar)}")
      assert(sample(lit, open) == sample(noShadows, open), "the open table should not darken")
      assert(sample(toggle(app, Input.Keys.S), behindPillar) == shadowed, "shadows on again should shadow the same")

      val noLamps = toggle(app, Input.Keys.L)
      save(noLamps, "tabletop-no-lamps.png")
      def boost(position: Vec3): Vector[Int] =
        sample(lit, position).zip(sample(noLamps, position)).map { case (on, off) => on - off }
      val warm = boost(Vec3(-2.32f, 0f, 1.4f))
      val cool = boost(Vec3(3.2f, 0f, 1.35f))
      assert(warm(0) > 30 && warm(0) > warm(2) + 25, s"torch tint: $warm")
      assert(cool(2) > 30 && cool(2) > cool(0) + 25, s"crystal tint: $cool")
      assert(sample(lit, open) == sample(noLamps, open), "the lamps should not reach the far end of the table")

      // The ambient light alone, and the glowing bulbs.
      val ambient = toggle(app, Input.Keys.D)
      save(ambient, "tabletop-ambient.png")
      assert(sample(ambient, open).sum + 90 < sample(noLamps, open).sum, "the sun should light the table")
      assert(sample(ambient, open).sum > 0, "the ambient light should still light the table")
    } finally app.stop()
  }

  private def capture(app: App): CapturedFrame = {
    val pending = app.captureNextFrame()
    app.step(1.0 / 60.0)
    pending.value.get.get
  }

  // The frame drawn with the key down, which toggles something.
  private def toggle(app: App, key: Input.Keys.Key): CapturedFrame = {
    app.Controller.keyDown(key)
    val frame = capture(app)
    app.Controller.keyUp(key)
    app.step(1.0 / 60.0)
    frame
  }

  private def save(frame: CapturedFrame, name: String): Unit =
    Option(System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { directory =>
      DesktopFrameIO.writePng(frame, Paths.get(directory, name))
    }

  // The average color of the 7x7 pixels where a point of the world is seen.
  private def patch(frame: CapturedFrame, viewProjection: Mat4, p: Vec3): Vector[Int] = {
    val m = viewProjection.values
    def clip(i: Int): Float = m(i) * p.x + m(i + 4) * p.y + m(i + 8) * p.z + m(i + 12)
    val x = ((clip(0) / clip(3) + 1f) * 0.5f * frame.width).toInt
    val y = ((1f - clip(1) / clip(3)) * 0.5f * frame.height).toInt
    Vector.tabulate(3) { channel =>
      val samples = for(dy <- -3 to 3; dx <- -3 to 3) yield {
        val i = ((y + dy) * frame.width + x + dx) * CapturedFrame.BytesPerPixel
        frame.rgba(i + channel) & 255
      }
      samples.sum / samples.size
    }
  }
}
