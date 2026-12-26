package sgl.html5.testing.hotreload

import java.awt.image.BufferedImage
import java.nio.file.{Files, Path, Paths, StandardCopyOption}
import javax.imageio.ImageIO

import scala.jdk.CollectionConverters._

import sgl.html5.testing.{BrowserSuite, Page, StaticSite}

class HotReloadTest extends BrowserSuite {
  private val built = "backends/html5/browser-testing/hot-reload/game_site"
  private val (red, green, blue) = ((255, 0, 0), (0, 255, 0), (0, 0, 255))

  // The middle of the hero, then of the square of the level.
  private def colors(page: Page): Vector[(Int, Int, Int)] = {
    val shot = page.screenshot()
    Vector(40, 200).map { x =>
      val rgb = shot.getRGB(x, 50)
      ((rgb >> 16) & 0xff, (rgb >> 8) & 0xff, rgb & 0xff)
    }
  }

  /** Runs a test with the game open, on a copy of its site that it can change. */
  private def withGame(body: (Page, Path, StaticSite) => Unit): Unit = {
    val copy = Files.createTempDirectory("site")
    copyTree(Paths.get(built), copy)
    val site = new StaticSite(copy)
    try withPage { page =>
      page.open(site.url)
      page.waitUntil("the game drawing")(colors(page) == Vector(red, red))
      body(page, copy, site)
    } finally site.close()
  }

  private def writeImage(file: Path, rgb: Int): Unit = {
    val image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
    for(y <- 0 until 8; x <- 0 until 8) image.setRGB(x, y, 0xff000000 | rgb)
    Files.createDirectories(file.getParent)
    val _ = ImageIO.write(image, "png", file.toFile)
  }

  private def writeText(file: Path, text: String): Unit = {
    Files.createDirectories(file.getParent)
    val _ = Files.writeString(file, text)
  }

  test("a reload is applied before a frame, to a texture and to a live text") {
    withGame { (page, site, _) =>
      writeImage(site.resolve("static/raw-image/hero.png"), 0x0000ff)
      writeText(site.resolve("static/text/level.txt"), "green\n")
      val report = page.evaluate("""game.reloadAssets({paths: ["raw-image/hero.png", "text/level.txt"]})""")
      assert(report("ok").boolean && report("failures").array.isEmpty)
      page.nextFrame()
      assert(colors(page) == Vector(blue, green))
      assert(page.errors.isEmpty)
    }
  }

  test("a server that does not answer fails the reload and the game keeps what it had") {
    withGame { (page, _, server) =>
      server.close()
      val report = page.evaluate("""game.reloadAssets({paths: ["raw-image/hero.png", "text/level.txt"]})""")
      assert(!report("ok").boolean)
      assert(report("failures").array.map(_("name").string).sorted == Vector("raw-image/hero.png", "text/level.txt"))
      assert(report("failures").array.exists(_("message").string.contains("no answer")), report)
      page.nextFrame()
      assert(colors(page) == Vector(red, red), "an answer that never came is not an empty level")
    }
  }

  private def copyTree(from: Path, to: Path): Unit = {
    val files = Files.walk(from.toRealPath())
    try files.iterator.asScala.filter(Files.isRegularFile(_)).foreach { file =>
      val target = to.resolve(from.toRealPath().relativize(file).toString)
      Files.createDirectories(target.getParent)
      Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING)
      val _ = target.toFile.setWritable(true)
    } finally files.close()
  }
}
