package sgl.render

import org.scalatest.funsuite.AnyFunSuite

import sgl.{Application, CapturedFrame, DesktopSystemProvider}
import sgl.geometry.Vec2
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.render.opengl.OpenGLRenderer
import sgl.util.NoLoggingProvider

/** The renderer on its own, as an engine other than GameObject uses it: a
  * frame into a texture, then a frame on the screen that shows it.
  */
class RenderTargetSuite extends AnyFunSuite {
  private val Red = Color(1f, 0f, 0f)
  private val Green = Color(0f, 1f, 0f)
  private val Blue = Color(0f, 0f, 1f)

  /** Draws `frames` with the renderer at each step of a 64x48 screen. */
  private final class App(frames: (OpenGLRenderer, TextureTarget, Int) => Unit)
      extends HeadlessOpenGLApp with Application with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (64, 48)
    var renderer: OpenGLRenderer = null
    var target: TextureTarget = null
    private var drawn = 0

    override def create(): Unit = {
      renderer = new OpenGLRenderer(this)
      target = renderer.createRenderTarget(16, 8)
    }
    override def frame(dt: Double): Unit = {
      frames(renderer, target, drawn)
      drawn += 1
    }
    override def dispose(): Unit = renderer.dispose()

    def capture(): CapturedFrame = {
      val pending = captureNextFrame()
      step(1.0 / 60.0)
      pending.value.flatMap(_.toOption).get
    }
  }

  private def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val at = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(at) & 0xff, frame.rgba(at + 1) & 0xff, frame.rgba(at + 2) & 0xff)
  }

  // In the 16x8 target: red on the top left quarter, green on the bottom right
  // one, white in a clip of 4x2 at the top right, blue elsewhere.
  private def drawTarget(renderer: OpenGLRenderer, target: TextureTarget, sizes: Vector[Vec2] => Unit): Unit = {
    var seen = Vector.empty[Vec2]
    renderer.draw(Frame(target, clear = Some(Blue))) {
      renderer.render2D.screen() { painter =>
        seen :+= painter.screenSize
        painter.rect(0f, 0f, 8f, 4f, Red)
        painter.clip(Vec2(12f, 0f), Vec2(4f, 2f))(painter.rect(0f, 0f, 16f, 8f, Color.White))
      }
      // The camera is in the middle, one unit per pixel of the target.
      renderer.render2D.world(0f) { painter =>
        seen :+= painter.screenSize
        painter.rect(0f, 0f, 8f, 4f, Green)
      }
    }
    sizes(seen)
  }

  // The texture of the target, twice its size, at (8, 8) on the screen.
  private def showTarget(renderer: OpenGLRenderer, target: TextureTarget, sizes: Vector[Vec2] => Unit): Unit = {
    var seen = Vector.empty[Vec2]
    renderer.draw(Frame(clear = Some(Color.Black))) {
      renderer.render2D.screen() { painter =>
        seen :+= painter.screenSize
        painter.sprite(target.texture, 24f, 16f, 32f, 16f)
      }
    }
    sizes(seen)
  }

  private def assertShown(frame: CapturedFrame): Unit = {
    // Around it, the screen.
    assert(pixel(frame, 4, 4) == ((0, 0, 0)))
    assert(pixel(frame, 50, 30) == ((0, 0, 0)))
    // The right way up.
    assert(pixel(frame, 12, 10) == ((255, 0, 0)))
    assert(pixel(frame, 36, 22) == ((0, 255, 0)))
    assert(pixel(frame, 30, 14) == ((0, 0, 255)))
    assert(pixel(frame, 12, 22) == ((0, 0, 255)))
    // Clipped in the pixels of the target, not of the screen.
    assert(pixel(frame, 37, 9) == ((255, 255, 255)))
    assert(pixel(frame, 28, 9) == ((0, 0, 255)))
  }

  test("a frame drawn into a texture is shown by a later frame on the screen, in the same application frame") {
    var targetSizes = Vector.empty[Vec2]
    var screenSizes = Vector.empty[Vec2]
    val app = new App((renderer, target, _) => {
      drawTarget(renderer, target, targetSizes = _)
      showTarget(renderer, target, screenSizes = _)
    })
    app.start()
    try {
      assertShown(app.capture())
      assert(targetSizes == Vector(Vec2(16f, 8f), Vec2(16f, 8f)))
      assert(screenSizes == Vector(Vec2(64f, 48f)))
      // Again, from the textures and buffers made by the first one.
      assertShown(app.capture())
    } finally app.stop()
  }

  test("a texture target keeps what was drawn into it, and is resized and released") {
    val app = new App((renderer, target, step) => {
      if(step == 0) drawTarget(renderer, target, _ => ())
      showTarget(renderer, target, _ => ())
    })
    app.start()
    try {
      assertShown(app.capture())
      assertShown(app.capture())

      val renderer = app.renderer
      val target = app.target
      val texture = target.texture
      renderer.resizeRenderTarget(target, 32, 16)
      assert(target.width == 32 && target.height == 16 && (target.texture eq texture))
      assert(renderer.whenReady(texture).value.exists(_.isSuccess))
      // A texture of a target goes with the target only.
      renderer.releaseTexture(texture)
      assert(renderer.whenReady(texture).value.exists(_.isSuccess))
      renderer.releaseRenderTarget(target)
      assert(renderer.whenReady(texture).value.exists(_.isFailure))
      intercept[IllegalArgumentException](renderer.beginFrame(Frame(target)))
      // The screen is still drawn into, and the released texture shows its color alone.
      val frame = app.capture()
      assert(pixel(frame, 12, 10) == ((255, 255, 255)))
      assert(pixel(frame, 4, 4) == ((0, 0, 0)))
    } finally app.stop()
  }
}
