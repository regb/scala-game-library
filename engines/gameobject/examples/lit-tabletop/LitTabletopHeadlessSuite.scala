package sgl.examples.gameobject.tabletop

import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider, Input}
import sgl.desktop.DesktopFrameIO
import sgl.geometry.{Mat4, Vec3}
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.NoLoggingProvider

class LitTabletopHeadlessSuite extends AnyFunSuite {
  private class App extends HeadlessOpenGLApp
      with core.AbstractApp
      with core.GeneratedAssetsProvider
      with DesktopSystemProvider
      with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (1280, 720)

    def ready: Boolean = tabletopReady
    def viewProjection: Mat4 =
      Mat4.perspective(fieldOfView, 1280f / 720f, 0.1f, 50f) * cameraPose.matrix.inverse
  }

  test("directional shadows darken the floor and the two point lights tint it within range") {
    val app = new App
    app.start()
    try {
      val deadline = System.nanoTime() + 10_000_000_000L
      while(!app.ready && System.nanoTime() < deadline) {
        app.step(1.0 / 60.0)
        Thread.sleep(10)
      }
      assert(app.ready, "tabletop GLB did not load")

      val lit = capture(app)
      val noShadow = toggle(app, Input.Keys.S)
      save(lit, "tabletop-lit.png")
      save(noShadow, "tabletop-no-shadows.png")

      def sample(frame: CapturedFrame, position: Vec3): Vector[Int] = patch(frame, app.viewProjection, position)
      val shadowFloor = Vec3(0.9f, 0f, 1.82f)
      val litFloor = Vec3(0f, 0f, 3.25f)
      val shadowed = sample(lit, shadowFloor)
      val unshadowed = sample(noShadow, shadowFloor)
      assert(unshadowed.sum - shadowed.sum > 90, s"pillar's shadow: $shadowed vs $unshadowed")
      assert(sample(lit, litFloor) == sample(noShadow, litFloor), "an unoccluded patch should not darken")
      assert(sample(toggle(app, Input.Keys.S), shadowFloor) == shadowed, "re-enabling shadows restores the shadow")

      val noPoints = toggle(app, Input.Keys.L)
      val torchFloor = Vec3(-2.32f, 0f, 1.4f)
      val crystalFloor = Vec3(3.2f, 0f, 1.35f)
      val warmBoost = sample(lit, torchFloor).zip(sample(noPoints, torchFloor)).map { case (on, off) => on - off }
      val coolBoost = sample(lit, crystalFloor).zip(sample(noPoints, crystalFloor)).map { case (on, off) => on - off }
      assert(warmBoost(0) > 30 && warmBoost(0) > warmBoost(2) + 25, s"torch tint: $warmBoost")
      assert(coolBoost(2) > 30 && coolBoost(2) > coolBoost(0) + 25, s"crystal tint: $coolBoost")
      assert(sample(lit, litFloor) == sample(noPoints, litFloor), "point lights should not reach the far patch")

      val ambient = toggle(app, Input.Keys.D)
      val torchBulb = sample(ambient, Vec3(-3.1f, 0.78f, 1.4f))
      assert(torchBulb(0) > 200 && torchBulb(0) > torchBulb(1) + 75, s"emissive bulb with only ambient light: $torchBulb")
      assert(sample(ambient, litFloor).sum + 90 < sample(lit, litFloor).sum, "the sun should brighten the floor")

      val warmBox = Vec3(-3.82f, 1f, -2.25f)
      val solidBox = Vec3(-2.7f, 0.825f, -2.25f)
      val coolBox = Vec3(-1.58f, 1f, -2.25f)
      val warm = sample(noPoints, warmBox)
      val purple = sample(noPoints, solidBox)
      val cool = sample(noPoints, coolBox)
      assert(warm(0) > warm(2) + 50, s"GLB external texture: $warm")
      assert(purple(0) > purple(1) + 25 && purple(2) > purple(1) + 50, s"GLB base color: $purple")
      assert(cool(2) > cool(0) + 35 && cool(1) > cool(0) + 35, s"GLB embedded texture: $cool")
      Vector(warmBox, solidBox, coolBox).foreach { p =>
        assert(sample(noPoints, p).sum - sample(ambient, p).sum > 75, s"the sun should brighten the GLB at $p")
      }
    } finally app.stop()
  }

  private def capture(app: App): CapturedFrame = {
    val pending = app.captureNextFrame()
    app.step(1.0 / 60.0)
    pending.value.get.get
  }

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

  // A 7x7 patch around a known world position, in the captured frame's top-left pixel coordinates.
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
