package sgl.examples.hello.fonts

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

import org.scalatest.funsuite.AnyFunSuite
import _root_.sgl.{CapturedFrame, DesktopSystemProvider, FontFace}
import _root_.sgl.headless.opengl.HeadlessOpenGLApp
import _root_.sgl.util.NoLoggingProvider

/** Runs the example without a window, and looks at what it writes. */
class FontsHeadlessSuite extends AnyFunSuite {
  private val width = 800
  private val height = 480

  test("a loaded font is written in its boxes, and stays sharp when large") {
    object app extends HeadlessOpenGLApp
        with core.AbstractApp
        with core.GeneratedAssetsProvider
        with DesktopSystemProvider
        with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (width, height)
    }
    app.start()
    try {
      // The scene shows once its font has loaded.
      var frame = capture(app)
      val deadline = java.lang.System.nanoTime() + 20_000_000_000L
      while(!written(frame) && java.lang.System.nanoTime() < deadline) {
        Thread.sleep(20)
        frame = capture(app)
      }
      save(frame)
      assert(written(frame), "The example wrote nothing")

      // Each line is as wide as its measures say. They are those of the bold
      // font built into SGL, which was made from the same file.
      val font = FontFace.default(bold = true)
      var top = 16f
      for(size <- Vector(12f, 18f, 28f, 44f)) {
        val line = s"${size.toInt} px: Voilà, a font file! 0123"
        val bottom = top + font.lineHeight(size)
        val bright = for(y <- top.toInt until bottom.toInt; x <- 0 until width if brightness(frame, x, y) > 200) yield x
        assert(bright.nonEmpty, s"nothing written at $size pixels")
        assert(bright.min >= 15, s"at $size pixels")
        val end = 16f + font.width(line, size)
        assert(bright.max <= end + 1f && bright.max >= end - size / 4f, s"at $size pixels: ${bright.max} for $end")
        top = bottom + 6f
      }

      // The edges of large glyphs: few pixels are between the background and
      // white when glyphs were made at that size, many when a smaller size was
      // stretched.
      def softness(from: Int, until: Int, peak: Int): Double = {
        val background = 20
        var soft = 0
        var full = 0
        for(y <- 180 until 300; x <- from until until) {
          val value = brightness(frame, x, y)
          if(value > background + (peak - background) * 9 / 10) full += 1
          else if(value > background + (peak - background) / 5) soft += 1
        }
        assert(full > 1000, "Expected a large word there")
        soft.toDouble / full
      }
      val loaded = softness(0, 400, 255)
      // The built-in font is written dimmer.
      val builtIn = softness(405, width, 153)
      assert(loaded < builtIn * 0.75, s"loaded $loaded, built in $builtIn")
    } finally app.stop()
  }

  private def written(frame: CapturedFrame): Boolean =
    (0 until width).exists(x => (180 until 300).exists(y => brightness(frame, x, y) > 230))

  private def brightness(frame: CapturedFrame, x: Int, y: Int): Int = {
    val (red, green, blue) = pixel(frame, x, y)
    math.min(red, math.min(green, blue))
  }

  private def capture(app: HeadlessOpenGLApp): CapturedFrame = {
    val pending = app.captureNextFrame()
    app.step(1.0 / 60.0)
    pending.value.flatMap(_.toOption).getOrElse(throw new IllegalStateException("Headless frame capture did not complete"))
  }

  private def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val offset = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(offset) & 0xff, frame.rgba(offset + 1) & 0xff, frame.rgba(offset + 2) & 0xff)
  }

  // Kept with the test outputs, to look at.
  private def save(frame: CapturedFrame): Unit =
    Option(java.lang.System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { directory =>
      val image = new BufferedImage(frame.width, frame.height, BufferedImage.TYPE_INT_RGB)
      for(y <- 0 until frame.height; x <- 0 until frame.width) {
        val (red, green, blue) = pixel(frame, x, y)
        image.setRGB(x, y, (red << 16) | (green << 8) | blue)
      }
      val _ = ImageIO.write(image, "png", new File(directory, "hello-fonts.png"))
    }
}
