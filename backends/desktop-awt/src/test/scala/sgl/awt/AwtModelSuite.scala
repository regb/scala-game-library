package sgl
package awt

import org.scalatest.funsuite.AnyFunSuite

import java.awt.{Canvas, Color, Font}
import java.awt.image.BufferedImage

/** The verification of the backend trusts what `verification/models/Awt.scala` says of AWT: this tries it on the real one.
  * The resolution of the screen is not here, as it needs one.
  */
class AwtModelSuite extends AnyFunSuite {
  private val sizes = (1 to 2000) ++ (2001 to 1048576 by 997) :+ 1048576

  test("a font has the size that it is made with, for all the whole sizes") {
    for(size <- sizes) {
      val font = new Font(Font.SANS_SERIF, Font.PLAIN, size)
      assert(font.getSize == size)
      assert(font.deriveFont(Font.BOLD).getSize == size)
    }
  }

  test("the size of a derived font is rounded") {
    val font = new Font(Font.SANS_SERIF, Font.PLAIN, 14)
    for(size <- sizes.map(_.toFloat) ++ Seq(1.4f, 1.5f, 14.49f, 14.5f, 14.51f, 99999.5f)) {
      assert(font.deriveFont(size).getSize == (size + 0.5).toInt)
      assert(font.deriveFont(Font.BOLD, size).getSize == (size + 0.5).toInt)
    }
  }

  test("fonts have measures that are not negative") {
    val graphics = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB).createGraphics()
    for(family <- Seq(Font.SANS_SERIF, Font.SERIF, Font.MONOSPACED); size <- Seq(1, 14, 200)) {
      val metrics = graphics.getFontMetrics(new Font(family, Font.PLAIN, size))
      for(measure <- Seq(metrics.getHeight, metrics.getAscent, metrics.getDescent)) assert(0 <= measure && measure <= 1048576)
      for(text <- Seq("", "a", "Hello, world", "\n", "\u0301")) assert(metrics.stringWidth(text) >= 0)
    }
    graphics.dispose()
  }

  test("the pixels of an image fill an array of its size") {
    for((width, height) <- Seq((1, 1), (3, 2), (64, 1))) {
      val image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
      assert(image.getWidth == width && image.getHeight == height && image.getWidth(null) == width && image.getHeight(null) == height)
      assert(image.getRGB(0, 0, width, height, null, 0, width).length == width * height)
    }
  }

  test("a color takes components from 0 to 255") {
    assert(new Color(0, 255, 3, 7).getAlpha == 7 && new Color(1, 2, 3).getAlpha == 255)
    assertThrows[IllegalArgumentException](new Color(256, 0, 0))
    assertThrows[IllegalArgumentException](new Color(0, 0, 0, -1))
  }

  test("a canvas has the size that it is given") {
    val canvas = new Canvas()
    assert(canvas.getWidth == 0 && canvas.getHeight == 0)
    canvas.setSize(300, 200)
    assert(canvas.getWidth == 300 && canvas.getHeight == 200)
  }
}
