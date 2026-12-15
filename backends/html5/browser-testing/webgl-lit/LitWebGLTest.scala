package sgl.html5.testing.webgl.lit

import sgl.html5.testing.BrowserSuite

class LitWebGLTest extends BrowserSuite {
  // What the OpenGL ES shaders of meshes draw, which a desktop does not compile.
  test("a lit scene has shadows, cutouts, tiled images and fog, and counts what it draws") {
    withSite("backends/html5/browser-testing/webgl-lit/game_site") { (page, url) =>
      page.open(url)
      page.waitUntil("the game reporting")(page.console.exists(_.startsWith("stats")))
      page.nextFrame()
      val shot = page.screenshot()
      // The average of the 3x3 pixels around a point the game wrote the place of.
      def color(name: String): (Int, Int, Int) = {
        val Array(_, _, x, y) = page.console.find(_.startsWith(s"point $name ")).get.split(' ')
        def channel(shift: Int): Int = {
          val samples = for(dy <- -1 to 1; dx <- -1 to 1) yield (shot.getRGB(x.toInt + dx, y.toInt + dy) >> shift) & 0xff
          samples.sum / samples.size
        }
        (channel(16), channel(8), channel(0))
      }
      def brightness(c: (Int, Int, Int)): Int = c._1 + c._2 + c._3
      def isRed(c: (Int, Int, Int)): Boolean = c._1 > 150 && c._2 < 40 && c._3 < 40
      def isGreen(c: (Int, Int, Int)): Boolean = c._2 > 150 && c._1 < 40 && c._3 < 40

      val lit = color("floor")
      assert(brightness(lit) > 3 * 150, lit)
      // The card is red where its image is, and shows the lit floor where it is cut out.
      assert(color("card-left")._1 > color("card-left")._2 + 100, color("card-left"))
      assert(color("card-right") == lit, color("card-right"))
      // Only the half that is drawn casts a shadow.
      assert(brightness(lit) - brightness(color("under-left")) > 3 * 100, color("under-left"))
      assert(color("under-right") == lit, color("under-right"))
      // The image repeats along the strip instead of ending with its last texel.
      assert(isRed(color("tile-0")) && isRed(color("tile-1-red")) && isGreen(color("tile-1-green")),
        (color("tile-0"), color("tile-1-red"), color("tile-1-green")))
      for(inFog <- Vector("wall", "painted")) {
        val (r, g, b) = color(inFog)
        assert((r - 51).abs <= 2 && (g - 153).abs <= 2 && (b - 255).abs <= 2, (inFog, r, g, b))
      }
      // The card alone in the shadow map, and all but the mesh behind the camera on the screen.
      assert(page.console.contains("stats 1 2 4 8"), page.console)
      assert(page.errors.isEmpty, page.errors)
    }
  }
}
