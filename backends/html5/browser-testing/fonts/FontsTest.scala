package sgl.html5.testing.fonts

import java.awt.image.BufferedImage
import java.nio.file.{Files, Paths}

import sgl.{FontFace, FontFile}
import sgl.html5.testing.BrowserSuite

class FontsTest extends BrowserSuite {
  private val site = "backends/html5/browser-testing/fonts/game_site"
  private val canvasSite = "backends/html5/browser-testing/fonts/canvas-game_site"
  private val Line = "Hamburgefonstiv 0123, Éé!"
  private val Kerned = "AVATAR Toy Wave, Éé!"

  private final case class Ink(left: Int, top: Int, right: Int, bottom: Int, amount: Long)

  // What is white from one row to another: text.
  private def ink(shot: BufferedImage, from: Int, until: Int): Option[Ink] = {
    var (left, top, right, bottom, amount) = (640, 240, -1, -1, 0L)
    // The canvas is the 640 by 240 at the top left of the page.
    for(y <- from until until; x <- 0 until 640) {
      val rgb = shot.getRGB(x, y)
      val (r, g) = ((rgb >> 16) & 0xff, (rgb >> 8) & 0xff)
      if(g > 0) amount += g
      if(r > 64 && g > 64) {
        left = math.min(left, x)
        top = math.min(top, y)
        right = math.max(right, x)
        bottom = math.max(bottom, y)
      }
    }
    if(right < 0) None else Some(Ink(left, top, right, bottom, amount))
  }

  test("a font file is drawn by the browser where its measures say, like the font built from it") {
    withSite(site) { (page, url) =>
      page.open(url)
      page.waitUntil("the game writing")(ink(page.screenshot(), 0, 100).nonEmpty)
      val shot = page.screenshot()
      val loaded = ink(shot, 0, 100).get
      val builtIn = ink(shot, 120, 240).get
      assert(math.abs(loaded.left - builtIn.left) <= 1, s"$loaded $builtIn")
      assert(math.abs(loaded.right - builtIn.right) <= 1, s"$loaded $builtIn")
      assert(math.abs(loaded.top - (builtIn.top - 120)) <= 1, s"$loaded $builtIn")
      assert(math.abs(loaded.bottom - (builtIn.bottom - 120)) <= 1, s"$loaded $builtIn")
      assert(math.abs(loaded.amount - builtIn.amount) < builtIn.amount / 10, s"$loaded $builtIn")

      // The browser measures the line as the JVM does: both read the file.
      val width = FontFile.read(Files.readAllBytes(Paths.get("third_party/fonts/noto-sans/NotoSans-Regular.ttf")))
      val expected = 10f + Line.map(c => width.advance(c.toInt)).sum * 40f
      assert(math.abs(expected - (10f + FontFace.default().width(Line, 40f))) < 0.05f)
      val marks = for(x <- 0 until 640 if {
        val rgb = shot.getRGB(x, 105)
        ((rgb >> 16) & 0xff) > 128 && ((rgb >> 8) & 0xff) < 64
      }) yield x
      assert(marks.nonEmpty && math.abs(marks.head - expected) <= 1f, s"$marks $expected")
      assert(page.errors.isEmpty)
    }
  }

  test("the 2D canvas measures a loaded font from its file, and the browser draws it as wide") {
    withSite(canvasSite) { (page, url) =>
      page.open(url)
      // The canvas is white until the game draws, then the mark is the only red.
      def marked(shot: BufferedImage): Boolean = (0 until 640).exists { x =>
        val rgb = shot.getRGB(x, 105)
        ((rgb >> 16) & 0xff) > 128 && ((rgb >> 8) & 0xff) < 64
      }
      page.waitUntil("the game writing")(marked(page.screenshot()))
      val shot = page.screenshot()
      // The line drawn at once, and drawn one character at a time where the measures say.
      val whole = ink(shot, 0, 100).get
      val placed = ink(shot, 120, 240).get
      assert(math.abs(whole.left - placed.left) <= 1, s"$whole $placed")
      assert(math.abs(whole.right - placed.right) <= 1, s"$whole $placed")
      assert(math.abs(whole.top - (placed.top - 120)) <= 1, s"$whole $placed")
      assert(math.abs(whole.bottom - (placed.bottom - 120)) <= 1, s"$whole $placed")

      val file = FontFile.read(Files.readAllBytes(Paths.get("third_party/fonts/noto-sans/NotoSans-Regular.ttf")))
      val expected = 10f + Kerned.map(c => file.advance(c.toInt)).sum * 40f
      val marks = for(x <- 0 until 640 if {
        val rgb = shot.getRGB(x, 105)
        ((rgb >> 16) & 0xff) > 128 && ((rgb >> 8) & 0xff) < 64
      }) yield x
      assert(marks.nonEmpty && math.abs(marks.head - expected) <= 1f, s"$marks $expected")
      assert(whole.right <= expected + 1f && whole.right >= expected - 8f, s"$whole $expected")
      assert(page.errors.isEmpty)
    }
  }
}
