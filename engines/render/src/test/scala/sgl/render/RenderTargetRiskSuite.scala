package sgl.render

import org.scalatest.funsuite.AnyFunSuite

import sgl.{Application, CapturedFrame, DesktopSystemProvider}
import sgl.geometry.Vec2
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.render.opengl.OpenGLRenderer
import sgl.util.NoLoggingProvider

/** Render targets in the cases an editor runs into: several targets per
  * application frame, translucency, bloom, resizes, and the state the screen
  * is left in.
  *
  * Ignored tests named "KNOWN BUG" show a defect of the renderer as it is, and
  * pass once it is fixed.
  */
class RenderTargetRiskSuite extends AnyFunSuite {
  private val Red = Color(1f, 0f, 0f)
  private val Green = Color(0f, 1f, 0f)
  private val Blue = Color(0f, 0f, 1f)
  private val Yellow = Color(1f, 1f, 0f)

  /** A 64x48 screen; `frames` draws an application frame, given its index. */
  private final class App(setup: OpenGLRenderer => Unit, frames: (OpenGLRenderer, Int) => Unit)
      extends HeadlessOpenGLApp with Application with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (64, 48)
    var renderer: OpenGLRenderer = null
    private var drawn = 0

    override def create(): Unit = {
      renderer = new OpenGLRenderer(this)
      setup(renderer)
    }
    override def frame(dt: Double): Unit = {
      frames(renderer, drawn)
      drawn += 1
    }
    override def dispose(): Unit = renderer.dispose()

    def capture(): CapturedFrame = {
      val pending = captureNextFrame()
      step(1.0 / 60.0)
      pending.value.flatMap(_.toOption).get
    }
  }

  private def withApp(setup: OpenGLRenderer => Unit)(frames: (OpenGLRenderer, Int) => Unit)(body: App => Unit): Unit = {
    val app = new App(setup, frames)
    app.start()
    try body(app)
    finally app.stop()
  }

  private def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val at = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(at) & 0xff, frame.rgba(at + 1) & 0xff, frame.rgba(at + 2) & 0xff)
  }

  private def assertNear(frame: CapturedFrame, x: Int, y: Int, expected: (Int, Int, Int), tolerance: Int = 4): Unit = {
    val actual = pixel(frame, x, y)
    val close = math.abs(actual._1 - expected._1) <= tolerance &&
      math.abs(actual._2 - expected._2) <= tolerance &&
      math.abs(actual._3 - expected._3) <= tolerance
    assert(close, s"pixel ($x, $y) is $actual, expected about $expected")
  }

  // Shows a texture 1:1 with its top left at (left, top) of the screen, cleared
  // with `background`.
  private def show(renderer: OpenGLRenderer, texture: Texture2D, left: Float, top: Float, width: Float, height: Float, background: Color = Color.Black): Unit =
    renderer.draw(Frame(clear = Some(background))) {
      renderer.render2D.screen() { painter =>
        painter.sprite(texture, left + width / 2f, top + height / 2f, width, height)
      }
    }

  test("two targets drawn in one application frame are both shown by the screen frame after them") {
    var a: TextureTarget = null
    var b: TextureTarget = null
    withApp { renderer =>
      a = renderer.createRenderTarget(16, 8)
      b = renderer.createRenderTarget(8, 16)
    } { (renderer, _) =>
      renderer.draw(Frame(a, clear = Some(Red))) {
        renderer.render2D.screen()(_.rect(0f, 0f, 4f, 4f, Color.White))
      }
      renderer.draw(Frame(b, clear = Some(Green))) {
        renderer.render2D.screen()(_.rect(0f, 12f, 8f, 4f, Yellow))
      }
      renderer.draw(Frame(clear = Some(Color.Black))) {
        renderer.render2D.screen() { painter =>
          painter.sprite(a.texture, 16f, 12f, 16f, 8f)
          painter.sprite(b.texture, 48f, 24f, 8f, 16f)
        }
      }
    } { app =>
      val frame = app.capture()
      assertNear(frame, 9, 9, (255, 255, 255))
      assertNear(frame, 20, 14, (255, 0, 0))
      assertNear(frame, 47, 20, (0, 255, 0))
      assertNear(frame, 47, 30, (255, 255, 0))
      assertNear(frame, 4, 4, (0, 0, 0))
      assertNear(frame, 60, 44, (0, 0, 0))
    }
  }

  test("a screen frame after a target frame covers the whole screen, and clips in screen pixels") {
    var target: TextureTarget = null
    var screenSizes = Vector.empty[Vec2]
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, _) =>
      renderer.draw(Frame(target, clear = Some(Red))) {
        renderer.render2D.screen()(painter => painter.clip(Vec2(0f, 0f), Vec2(4f, 4f))(painter.rect(0f, 0f, 16f, 8f, Blue)))
      }
      renderer.draw(Frame(clear = Some(Color.Black))) {
        renderer.render2D.screen() { painter =>
          screenSizes :+= painter.screenSize
          painter.rect(56f, 40f, 8f, 8f, Yellow)
          painter.clip(Vec2(0f, 0f), Vec2(32f, 24f))(painter.rect(0f, 0f, 64f, 48f, Color.White))
        }
      }
    } { app =>
      val frame = app.capture()
      assert(screenSizes == Vector(Vec2(64f, 48f)))
      assertNear(frame, 60, 44, (255, 255, 0))
      assertNear(frame, 10, 10, (255, 255, 255))
      assertNear(frame, 31, 23, (255, 255, 255))
      assertNear(frame, 40, 30, (0, 0, 0))
      assertNear(frame, 33, 10, (0, 0, 0))
    }
  }

  test("a resized target keeps its handle and is drawn and shown at its new size") {
    var target: TextureTarget = null
    var targetSizes = Vector.empty[Vec2]
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, _) =>
      renderer.draw(Frame(target, clear = Some(Blue))) {
        renderer.render2D.screen() { painter =>
          targetSizes :+= painter.screenSize
          // The top left quarter, whatever the size.
          painter.rect(0f, 0f, painter.screenSize.x / 2f, painter.screenSize.y / 2f, Red)
        }
      }
      show(renderer, target.texture, 16f, 16f, target.width.toFloat, target.height.toFloat)
    } { app =>
      val before = app.capture()
      assertNear(before, 17, 17, (255, 0, 0))
      assertNear(before, 30, 22, (0, 0, 255))
      val texture = target.texture
      app.renderer.resizeRenderTarget(target, 32, 16)
      assert(target.texture eq texture)
      val after = app.capture()
      assert(targetSizes.last == Vec2(32f, 16f))
      // Red over 16..32 x 16..24, blue over the rest of 16..48 x 16..32.
      assertNear(after, 17, 17, (255, 0, 0))
      assertNear(after, 31, 23, (255, 0, 0))
      assertNear(after, 33, 17, (0, 0, 255))
      assertNear(after, 17, 25, (0, 0, 255))
      assertNear(after, 47, 31, (0, 0, 255))
      assertNear(after, 49, 33, (0, 0, 0))
    }
  }

  test("a translucent clear color of a target shows as that color over what is below it") {
    var target: TextureTarget = null
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, _) =>
      renderer.draw(Frame(target, clear = Some(Color(1f, 0f, 0f, 0.5f)))) {}
      show(renderer, target.texture, 16f, 16f, 16f, 8f, background = Blue)
    } { app =>
      val frame = app.capture()
      assertNear(frame, 20, 20, (128, 0, 128))
      assertNear(frame, 4, 4, (0, 0, 255))
    }
  }

  // Drawn with blending One, OneMinusSrcAlpha, the texture of a target holds
  // colors multiplied by their alpha. The painter multiplies whatever it
  // samples by its alpha again: rgb * a * a.
  //
  // Ignored until core can change: the fix is a "premultiplied texel" slot in
  // the fragment shader of core's VertexBatch (core/src/main/scala/sgl/VertexBatch.scala),
  // used for the textures of targets so that what they sample is not
  // multiplied again, together with premultiplying a translucent clear color
  // of a texture target, which glClear writes as it is. Until then, a target
  // is cleared with an opaque color to show correctly: see TextureTarget, and
  // the test with an opaque clear below.
  ignore("KNOWN BUG: a translucent drawing over a transparent target shows as it was drawn") {
    var target: TextureTarget = null
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, _) =>
      renderer.draw(Frame(target, clear = Some(Color.Transparent))) {
        renderer.render2D.screen()(_.rect(0f, 0f, 8f, 8f, Color(1f, 1f, 1f, 0.5f)))
      }
      show(renderer, target.texture, 16f, 16f, 16f, 8f, background = Blue)
    } { app =>
      val frame = app.capture()
      // Transparent: the background.
      assertNear(frame, 28, 20, (0, 0, 255))
      // Half white over blue. It is (64, 64, 191) while the bug is there.
      assertNear(frame, 20, 20, (128, 128, 255))
    }
  }

  test("bloom into a target stays in the target, keeps its screen drawings sharp, and the screen frame after it is whole") {
    var target: TextureTarget = null
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, _) =>
      renderer.draw(Frame(target, clear = Some(Blue), bloom = Some(Bloom(1f, threshold = 0.95f)))) {
        renderer.render2D.world(0f)(_.rect(-2f, -2f, 4f, 4f, Color.White))
        renderer.render2D.screen()(_.rect(0f, 0f, 2f, 2f, Red))
      }
      renderer.draw(Frame(clear = Some(Color.Black))) {
        renderer.render2D.screen() { painter =>
          painter.sprite(target.texture, 16f, 12f, 16f, 8f)
          painter.rect(56f, 40f, 8f, 8f, Yellow)
        }
      }
    } { app =>
      val frame = app.capture()
      // The red screen drawing at the top left of the target.
      assertNear(frame, 8, 8, (255, 0, 0))
      // The white world drawing in the middle of it, the blue clear at its corner.
      assertNear(frame, 16, 12, (255, 255, 255), tolerance = 8)
      val corner = pixel(frame, 23, 15)
      assert(corner._3 > 200 && corner._1 < 120, s"corner of the target is $corner")
      // Nothing of the glow on the screen, which is drawn over all of it.
      assertNear(frame, 4, 4, (0, 0, 0))
      assertNear(frame, 40, 30, (0, 0, 0))
      assertNear(frame, 60, 44, (255, 255, 0))
    }
  }

  test("a frame that does not clear its target draws over what is there") {
    var target: TextureTarget = null
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, step) =>
      if(step == 0) renderer.draw(Frame(target, clear = Some(Red))) {}
      else renderer.draw(Frame(target, clear = None)) {
        renderer.render2D.world(0f)(_.rect(-2f, -1f, 4f, 2f, Green))
      }
      show(renderer, target.texture, 8f, 8f, 16f, 8f)
    } { app =>
      val _ = app.capture()
      val frame = app.capture()
      assertNear(frame, 16, 12, (0, 255, 0))
      assertNear(frame, 9, 9, (255, 0, 0))
    }
  }

  // The world with its glow is blended over the target, from a texture of the
  // world alone.
  test("a frame with bloom that does not clear its target draws over what is there") {
    var target: TextureTarget = null
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, step) =>
      if(step == 0) renderer.draw(Frame(target, clear = Some(Red))) {}
      else renderer.draw(Frame(target, clear = None, bloom = Some(Bloom(1f, threshold = 0.95f)))) {
        renderer.render2D.world(0f)(_.rect(-2f, -1f, 4f, 2f, Green))
      }
      show(renderer, target.texture, 8f, 8f, 16f, 8f)
    } { app =>
      val _ = app.capture()
      val frame = app.capture()
      assertNear(frame, 16, 12, (0, 255, 0), tolerance = 8)
      // Not black, the clear color of the screen frame before.
      assertNear(frame, 9, 9, (255, 0, 0), tolerance = 8)
    }
  }

  test("bloom keeps a transparent target transparent") {
    var target: TextureTarget = null
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, _) =>
      renderer.draw(Frame(target, clear = Some(Color.Transparent), bloom = Some(Bloom(1f, threshold = 0.95f)))) {
        renderer.render2D.world(0f)(_.rect(-2f, -1f, 4f, 2f, Green))
      }
      show(renderer, target.texture, 8f, 8f, 16f, 8f, background = Blue)
    } { app =>
      val frame = app.capture()
      assertNear(frame, 16, 12, (0, 255, 0), tolerance = 8)
      // Not black: the glow keeps the alpha of the world.
      assertNear(frame, 9, 9, (0, 0, 255), tolerance = 8)
    }
  }

  test("a clear color brighter than the threshold glows, as when it was under the world") {
    withApp(_ => ()) { (renderer, _) =>
      renderer.draw(Frame(clear = Some(Color(0.8f, 0.8f, 0.8f)), bloom = Some(Bloom(1f, threshold = 0.5f)))) {
        renderer.render2D.world(0f)(_.rect(-2f, -2f, 4f, 4f, Color.Black))
      }
    } { app =>
      val frame = app.capture()
      // 0.8, and 0.3 of glow over it.
      assertNear(frame, 4, 4, (255, 255, 255))
    }
  }

  test("a frame with bloom and an opaque clear color covers what the target held") {
    var target: TextureTarget = null
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, step) =>
      if(step == 0) renderer.draw(Frame(target, clear = Some(Red))) {}
      // Nothing bright enough to glow.
      else renderer.draw(Frame(target, clear = Some(Color(0f, 0f, 0.5f)), bloom = Some(Bloom(1f, threshold = 0.95f)))) {
        renderer.render2D.world(0f)(_.rect(-2f, -1f, 4f, 2f, Color(0f, 0.5f, 0f)))
      }
      show(renderer, target.texture, 8f, 8f, 16f, 8f)
    } { app =>
      val _ = app.capture()
      val frame = app.capture()
      assertNear(frame, 16, 12, (0, 128, 0))
      assertNear(frame, 9, 9, (0, 0, 128))
    }
  }

  // Additive drawings write an alpha of 0: over a transparent target they are
  // (rgb * a, 0), which the painter then multiplies by that alpha of 0.
  //
  // Ignored until core can change, as the translucent drawing above, for the
  // same cause and the same fix.
  ignore("KNOWN BUG: an additive drawing over a transparent target shows when the target is shown") {
    var target: TextureTarget = null
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, _) =>
      renderer.draw(Frame(target, clear = Some(Color.Transparent))) {
        renderer.render2D.screen()(painter => painter.additive(painter.rect(0f, 0f, 8f, 8f, Red)))
      }
      show(renderer, target.texture, 16f, 16f, 16f, 8f, background = Blue)
    } { app =>
      val frame = app.capture()
      assertNear(frame, 28, 20, (0, 0, 255))
      // Red added to blue. It is blue alone while the bug is there.
      assertNear(frame, 20, 20, (255, 0, 255))
    }
  }

  // What an editor does: its viewport of the game is cleared opaque.
  test("translucent and additive drawings over a target cleared opaque show as they were drawn") {
    var target: TextureTarget = null
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, _) =>
      renderer.draw(Frame(target, clear = Some(Blue))) {
        renderer.render2D.screen() { painter =>
          painter.rect(0f, 0f, 8f, 8f, Color(1f, 1f, 1f, 0.5f))
          painter.additive(painter.rect(8f, 0f, 8f, 8f, Red))
        }
      }
      show(renderer, target.texture, 16f, 16f, 16f, 8f, background = Green)
    } { app =>
      val frame = app.capture()
      // Half white over blue, and red added to blue, over nothing of the green.
      assertNear(frame, 20, 20, (128, 128, 255))
      assertNear(frame, 28, 20, (255, 0, 255))
      assertNear(frame, 4, 4, (0, 255, 0))
    }
  }

  // An editor panel could draw its viewport from a drawing of the editor's own
  // frame. That frame is refused, and the outer one goes on whole.
  test("a frame drawn from a drawing of another frame is refused, and leaves the outer one whole") {
    var target: TextureTarget = null
    var refused: Option[Throwable] = None
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, _) =>
      renderer.draw(Frame(clear = Some(Color.Black))) {
        renderer.render2D.screen() { painter =>
          painter.rect(0f, 0f, 8f, 8f, Yellow)
          try renderer.draw(Frame(target, clear = Some(Red))) {
            renderer.render2D.screen()(_.rect(0f, 0f, 4f, 4f, Blue))
          }
          catch { case e: IllegalStateException => refused = Some(e) }
          painter.rect(56f, 40f, 8f, 8f, Green)
        }
      }
    } { app =>
      val frame = app.capture()
      assert(refused.exists(_.getMessage.contains("draw the inner frame first")), s"refused with $refused")
      assertNear(frame, 4, 4, (255, 255, 0))
      assertNear(frame, 60, 44, (0, 255, 0))
    }
  }

  test("a frame begun while another is open is refused, and leaves the open one whole") {
    var target: TextureTarget = null
    var refused: Option[Throwable] = None
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, _) =>
      renderer.draw(Frame(clear = Some(Color.Black))) {
        renderer.render2D.screen()(_.rect(0f, 0f, 8f, 8f, Yellow))
        try renderer.beginFrame(Frame(target, clear = Some(Red)))
        catch { case e: IllegalStateException => refused = Some(e) }
        renderer.render2D.screen()(_.rect(56f, 40f, 8f, 8f, Green))
      }
    } { app =>
      val frame = app.capture()
      assert(refused.exists(_.getMessage.contains("draw the inner frame first")), s"refused with $refused")
      assertNear(frame, 4, 4, (255, 255, 0))
      assertNear(frame, 60, 44, (0, 255, 0))
      assertNear(frame, 30, 30, (0, 0, 0))
    }
  }

  test("a target released while its frame is open fails that frame only, and the screen is drawn again") {
    var target: TextureTarget = null
    var failure: Option[Throwable] = None
    withApp(renderer => target = renderer.createRenderTarget(16, 8)) { (renderer, step) =>
      if(step == 0) {
        try renderer.draw(Frame(target, clear = Some(Red))) {
          renderer.render2D.screen()(_.rect(0f, 0f, 4f, 4f, Blue))
          renderer.releaseRenderTarget(target)
        }
        catch { case e: IllegalArgumentException => failure = Some(e) }
      }
      renderer.draw(Frame(clear = Some(Green))) {
        renderer.render2D.screen()(_.rect(56f, 40f, 8f, 8f, Yellow))
      }
    } { app =>
      val frame = app.capture()
      assert(failure.nonEmpty)
      assertNear(frame, 4, 4, (0, 255, 0))
      assertNear(frame, 60, 44, (255, 255, 0))
    }
  }

  test("the glow buffers of sizes no longer drawn, as when a window was resized, are released") {
    var targets = Vector.empty[TextureTarget]
    withApp(renderer => targets = Vector(16, 20, 24, 28).map(w => renderer.createRenderTarget(w, w / 2))) { (renderer, step) =>
      def glowInto(target: TextureTarget): Unit =
        renderer.draw(Frame(target, clear = Some(Blue), bloom = Some(Bloom(1f, threshold = 0.5f)))) {
          renderer.render2D.world(0f)(_.rect(-2f, -1f, 4f, 2f, Color.White))
        }
      if(step == 0) targets.foreach(glowInto)
      else {
        // Many frames in which only the first size glows.
        (0 until 200).foreach(_ => glowInto(targets.head))
      }
      renderer.draw(Frame(clear = Some(Color.Black))) {}
    } { app =>
      val _ = app.capture()
      assert(app.renderer.glowBufferSets == 4)
      val frame = app.capture()
      assert(app.renderer.glowBufferSets == 1)
      assertNear(frame, 4, 4, (0, 0, 0))
    }
  }

  test("a target is shown smoothed by default, or with sharp pixels") {
    var smooth: TextureTarget = null
    var sharp: TextureTarget = null
    withApp { renderer =>
      smooth = renderer.createRenderTarget(2, 2)
      sharp = renderer.createRenderTarget(2, 2, smooth = false)
    } { (renderer, _) =>
      Vector(smooth, sharp).foreach { target =>
        renderer.draw(Frame(target, clear = Some(Blue))) {
          renderer.render2D.screen()(_.rect(0f, 0f, 1f, 2f, Red))
        }
      }
      renderer.draw(Frame(clear = Some(Color.Black))) {
        renderer.render2D.screen() { painter =>
          painter.sprite(smooth.texture, 16f, 8f, 32f, 16f)
          painter.sprite(sharp.texture, 16f, 32f, 32f, 16f)
        }
      }
    } { app =>
      val frame = app.capture()
      assert(smooth.smooth && !sharp.smooth)
      // Just left of the middle: red and blue blended, or red.
      val blended = pixel(frame, 15, 8)
      assert(blended._1 > 60 && blended._3 > 60, s"smooth target shows $blended")
      assertNear(frame, 15, 32, (255, 0, 0))
      assertNear(frame, 16, 32, (0, 0, 255))
    }
  }

  test("a target cannot be made or resized to a size the GPU does not accept, and stays as it was") {
    var target: TextureTarget = null
    var failures = Vector.empty[Throwable]
    withApp { renderer =>
      def failing(create: => Unit): Unit =
        try create
        catch { case e: IllegalArgumentException => failures :+= e }
      val max = renderer.maxTargetSize
      failing(renderer.createRenderTarget(0, 8))
      failing(renderer.createRenderTarget(max + 1, 8))
      target = renderer.createRenderTarget(16, 8)
      failing(renderer.resizeRenderTarget(target, 16, max + 1))
      failing(renderer.resizeRenderTarget(target, -1, 8))
    } { (renderer, _) =>
      renderer.draw(Frame(target, clear = Some(Red))) {}
      show(renderer, target.texture, 16f, 16f, target.width.toFloat, target.height.toFloat)
    } { app =>
      val frame = app.capture()
      assert(failures.size == 4, failures.mkString(", "))
      assert(failures(1).getMessage.contains("larger than the GPU accepts"))
      assert(target.width == 16 && target.height == 8)
      assertNear(frame, 17, 17, (255, 0, 0))
      assertNear(frame, 31, 23, (255, 0, 0))
      assertNear(frame, 33, 17, (0, 0, 0))
    }
  }
}
