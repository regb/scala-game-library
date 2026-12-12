package sgl.examples.gameobject.tabletop

import java.awt.image.BufferedImage

import sgl.html5.testing.{BrowserSuite, Key, Page}

/** The table in WebGL 2, whose shaders are those of OpenGL ES 3.0. */
class LitTabletopBrowserTest extends BrowserSuite {
  private val site = "engines/gameobject/examples/lit-tabletop/html5_site"

  private def brightness(shot: BufferedImage, x: Int, y: Int): Int = {
    val rgb = shot.getRGB(x, y)
    ((rgb >> 16) & 0xff) + ((rgb >> 8) & 0xff) + (rgb & 0xff)
  }

  private def press(page: Page, key: Key): Unit = {
    page.keyboard.down(key)
    page.nextFrame()
    page.nextFrame()
    page.keyboard.up(key)
    page.nextFrame()
    page.nextFrame()
  }

  test("the table is lit and shadowed") {
    withSite(site) { (page, url) =>
      page.resize(1280, 720)
      page.open(url)
      // The front of the table, lighter than the clear color.
      page.waitUntil("the table drawn")(brightness(page.screenshot(), 450, 450) > 150)
      page.nextFrame()
      val shadowed = page.screenshot()
      press(page, Key.letter('S'))
      val unshadowed = page.screenshot()
      val (width, height) = (shadowed.getWidth, shadowed.getHeight)
      val pixels = for(x <- 0 until width by 2; y <- 0 until height by 2) yield
        brightness(unshadowed, x, y) - brightness(shadowed, x, y)
      // The shadows of the pillars and the lamps are gone, and nothing darkened.
      assert(pixels.count(_ > 3 * 20) > 1000, s"${pixels.count(_ > 3 * 20)} pixels lighter without shadows")
      assert(pixels.forall(_ >= -3), s"darkest change ${pixels.min}")
      assert(page.errors.isEmpty, page.errors)
    }
  }
}
