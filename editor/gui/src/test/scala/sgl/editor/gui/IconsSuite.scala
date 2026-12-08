package sgl.editor.gui

import java.lang.management.ManagementFactory

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

import sgl.geometry.Vec2
import sgl.render.{Baked2D, Color, Effect2D, Painter2D, Texture2D}

/** A painter that keeps every rectangle, line and triangle painted, each as
  * the polygon that the OpenGL painter fills for it.
  */
final class ShapePainter extends Painter2D {
  final case class Shape(xs: Array[Float], ys: Array[Float], color: Color)

  val shapes = mutable.ArrayBuffer.empty[Shape]

  override def camera: Vec2 = Vec2(0f, 0f)
  override def viewport: Vec2 = Vec2(800f, 600f)
  override def screenSize: Vec2 = Vec2(800f, 600f)
  override def triangle(a: Vec2, b: Vec2, c: Vec2, color: Color): Unit =
    shapes += Shape(Array(a.x, b.x, c.x), Array(a.y, b.y, c.y), color)
  override def quad(a: Vec2, b: Vec2, c: Vec2, d: Vec2, color: Color): Unit =
    shapes += Shape(Array(a.x, b.x, c.x, d.x), Array(a.y, b.y, c.y, d.y), color)
  override def image(t: Texture2D, a: Vec2, b: Vec2, c: Vec2, d: Vec2, u0: Float, v0: Float, u1: Float, v1: Float, color: Color): Unit = ()
  override def clip(position: Vec2, size: Vec2)(body: => Unit): Unit = body
  override def text(value: String, position: Vec2, size: Float, color: Color, bold: Boolean): Unit = ()
  override def sprite(
      t: Texture2D, x: Float, y: Float, width: Float, height: Float, rotation: Float, color: Color,
      u0: Float, v0: Float, u1: Float, v1: Float
  ): Unit = ()
  override def rect(x: Float, y: Float, width: Float, height: Float, color: Color): Unit =
    shapes += Shape(Array(x, x + width, x + width, x), Array(y, y, y + height, y + height), color)
  override def shaded(
      t: Texture2D, x: Float, y: Float, width: Float, height: Float,
      topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color,
      u0: Float, v0: Float, u1: Float, v1: Float
  ): Unit = ()
  // As the OpenGL painter: a quad along the segment, with flat ends.
  override def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Color): Unit = {
    val dx = x1 - x0
    val dy = y1 - y0
    val length = math.sqrt((dx * dx + dy * dy).toDouble).toFloat
    if(length > 0f) {
      val nx = -dy / length * thickness / 2f
      val ny = dx / length * thickness / 2f
      shapes += Shape(Array(x0 + nx, x1 + nx, x1 - nx, x0 - nx), Array(y0 + ny, y1 + ny, y1 - ny, y0 - ny), color)
    }
  }
  override def additive(draw: => Unit): Unit = draw
  override def effect(effect: Effect2D, a: Float, b: Float, c: Float, d: Float)(draw: => Unit): Unit = draw
  override def baked(baked: Baked2D, x: Float, y: Float, scale: Float, tint: Color): Unit = ()
}

class IconsSuite extends AnyFunSuite {

  private val text = Color(0xe0 / 255f, 0xe0 / 255f, 0xe0 / 255f)
  private val panel = Color(0x36 / 255f, 0x3d / 255f, 0x4a / 255f)

  private def painted(icon: Icon, x: Float, y: Float, size: Float, tint: Color = text): ShapePainter = {
    val list = new DrawList
    Icon.draw(list, icon, x, y, size, tint)
    val painter = new ShapePainter
    list.paint(painter)
    painter
  }

  test("every icon draws something, inside its square") {
    for(icon <- Icon.all; size <- Seq(16f, 24f, 32f)) {
      val (x, y) = (10.5f, 20.25f)
      val p = painted(icon, x, y, size)
      assert(p.shapes.nonEmpty, s"$icon at $size")
      for(shape <- p.shapes; k <- shape.xs.indices) {
        val px = shape.xs(k)
        val py = shape.ys(k)
        assert(px >= x - 1e-3f && px <= x + size + 1e-3f && py >= y - 1e-3f && py <= y + size + 1e-3f,
          s"$icon at $size: ($px, $py) is outside of the square")
      }
    }
  }

  test("names are those of the values, and unique") {
    assert(Icon.all.map(_.name).distinct.size == Icon.all.size)
    assert(Icon.Sprite2D.name == "Sprite2D")
    assert(Icon.Close.toString == "Icon(Close)")
  }

  test("glyphs of the interface take the tint; node glyphs keep their color") {
    val red = Color(1f, 0f, 0f)
    assert(Icon.Close.color == null)
    assert(painted(Icon.Close, 0f, 0f, 16f, red).shapes.forall(_.color == red))
    assert(Icon.Node2D.color != null)
    assert(painted(Icon.Node2D, 0f, 0f, 16f, red).shapes.forall(_.color == Icon.Node2D.color))
    // Fixed marks over a tinted shape.
    val box = painted(Icon.CheckboxOn, 0f, 0f, 16f, red).shapes
    assert(box.exists(_.color == red) && box.exists(_.color != red))
  }

  test("lines stay at least a pixel thick") {
    val list = new DrawList
    Icon.draw(list, Icon.Close, 0f, 0f, 4f, text)
    val p = new ShapePainter
    list.paint(p)
    for(shape <- p.shapes) {
      val w = math.hypot((shape.xs(3) - shape.xs(0)).toDouble, (shape.ys(3) - shape.ys(0)).toDouble)
      assert(w >= 0.999)
    }
  }

  test("forClass: the glyph of a class, or of the class it looks like") {
    assert(Icon.forClass("Sprite2D") eq Icon.Sprite2D)
    assert(Icon.forClass("HBoxContainer") eq Icon.HBoxContainer)
    assert(Icon.forClass("Label") eq Icon.Label)
    assert(Icon.forClass("Node") eq Icon.Node)
    assert(Icon.forClass("Path2D") eq Icon.Node2D)
    assert(Icon.forClass("ScrollContainer") eq Icon.Container)
    assert(Icon.forClass("Control") eq Icon.Control)
    assert(Icon.forClass("LineEdit") eq Icon.Control)
    assert(Icon.forClass("HTTPRequest") eq Icon.Node)
    assert(Icon.forClass("") eq Icon.Node)
    // Interface glyphs are not node classes.
    assert(Icon.forClass("Close") eq Icon.Node)
  }

  private def allocatedBytes(): Long = ManagementFactory.getThreadMXBean match {
    case b: com.sun.management.ThreadMXBean => b.getThreadAllocatedBytes(Thread.currentThread().getId)
    case _ => -1L
  }

  test("draw allocates nothing") {
    val icons = Icon.all.toArray
    val list = new DrawList
    def round(): Unit = {
      list.clear()
      var j = 0
      while(j < icons.length) {
        Icon.draw(list, icons(j), 4f, 4f, 20f, text)
        j += 1
      }
    }
    var k = 0
    while(k < 2000) { round(); k += 1 }
    val a0 = allocatedBytes()
    assume(a0 >= 0L, "no measure of allocation on this JVM")
    k = 0
    while(k < 1000) { round(); k += 1 }
    val bytes = allocatedBytes() - a0
    info(s"$bytes bytes for ${1000 * icons.length} draws")
    assert(bytes < 64L * icons.length)
  }

  test("a sheet of every icon, at 16 and 32 pixels") {
    val dir = System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")
    assume(dir != null, "no directory for outputs")
    System.setProperty("java.awt.headless", "true")
    val sheet =
      try Some(drawSheet())
      catch { case e: Throwable if !e.isInstanceOf[org.scalatest.exceptions.TestFailedException] => info(s"no java.awt: $e"); None }
    sheet.foreach { image =>
      javax.imageio.ImageIO.write(image, "png", new java.io.File(dir, "icons.png"))
      // Three times larger, pixels kept square, to see the 16 pixel ones.
      val zoom = new java.awt.image.BufferedImage(image.getWidth * 3, image.getHeight * 3, java.awt.image.BufferedImage.TYPE_INT_RGB)
      val g = zoom.createGraphics()
      g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR)
      g.drawImage(image, 0, 0, zoom.getWidth, zoom.getHeight, null)
      g.dispose()
      javax.imageio.ImageIO.write(zoom, "png", new java.io.File(dir, "icons-x3.png"))
      // In tiles of three columns and four rows, small enough to be seen whole.
      val (tileW, tileH) = (3 * 170 * 3, 4 * 44 * 3)
      var t = 0
      for(ty <- 0 until zoom.getHeight by tileH; tx <- 0 until zoom.getWidth by tileW) {
        val tile = zoom.getSubimage(tx, ty, tileW.min(zoom.getWidth - tx), tileH.min(zoom.getHeight - ty))
        javax.imageio.ImageIO.write(tile, "png", new java.io.File(dir, f"icons-x3-$t%02d.png"))
        t += 1
      }
    }
  }

  private def awt(c: Color): java.awt.Color = new java.awt.Color(c.red, c.green, c.blue, c.alpha)

  private def drawSheet(): java.awt.image.BufferedImage = {
    import java.awt.{BasicStroke, RenderingHints}
    import java.awt.geom.Path2D
    val columns = 6
    val cellW = 170
    val cellH = 44
    val rows = (Icon.all.size + columns - 1) / columns
    val image = new java.awt.image.BufferedImage(columns * cellW, rows * cellH, java.awt.image.BufferedImage.TYPE_INT_RGB)
    val g = image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    g.setColor(awt(panel))
    g.fillRect(0, 0, image.getWidth, image.getHeight)
    g.setStroke(new BasicStroke(1f))
    for((icon, i) <- Icon.all.zipWithIndex) {
      val cx = (i % columns) * cellW
      val cy = (i / columns) * cellH
      g.setColor(new java.awt.Color(1f, 1f, 1f, 0.06f))
      g.drawRect(cx, cy, cellW - 1, cellH - 1)
      for((size, ox) <- Seq((16f, 6), (32f, 28))) {
        val p = painted(icon, (cx + ox).toFloat, (cy + 6).toFloat, size)
        // The shapes of a color are filled together, wound the same way,
        // so that the edges they share show no seam.
        var k = 0
        while(k < p.shapes.size) {
          val color = p.shapes(k).color
          val path = new Path2D.Float(Path2D.WIND_NON_ZERO)
          while(k < p.shapes.size && p.shapes(k).color == color) {
            val s = p.shapes(k)
            val n = s.xs.length
            var area = 0f
            var j = 0
            while(j < n) { area += s.xs(j) * s.ys((j + 1) % n) - s.xs((j + 1) % n) * s.ys(j); j += 1 }
            val order = if(area >= 0f) s.xs.indices else s.xs.indices.reverse
            path.moveTo(s.xs(order.head), s.ys(order.head))
            order.tail.foreach(j => path.lineTo(s.xs(j), s.ys(j)))
            path.closePath()
            k += 1
          }
          g.setColor(awt(color))
          g.fill(path)
        }
      }
      try {
        g.setColor(awt(text))
        g.setFont(new java.awt.Font(java.awt.Font.SANS_SERIF, java.awt.Font.PLAIN, 11))
        g.drawString(icon.name, cx + 66, cy + 26)
      } catch { case _: Throwable => () }
    }
    g.dispose()
    image
  }
}
