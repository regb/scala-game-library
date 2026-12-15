package sgl.editor.gui

import scala.collection.mutable.ArrayBuffer

import sgl.render.Color

/** A small vector glyph for buttons, menus and the rows of a tree, made of
  * rectangles, lines and triangles alone, with no image to load.
  *
  * Icons are designed on a grid of 16 by 16 units, as the 16 pixel icons of
  * the Godot editor, and drawn at any size with [[Icon.draw]]. Their shapes,
  * circles and arcs included, are cut into primitives once, when the icon is
  * made; drawing one only scales what is kept.
  */
final class Icon private[gui] (
    /** The name of the icon, that of its value in [[Icon]]. */
    val name: String,
    /** Its own color, as Godot colors node types; null to be drawn in the color it is given (the text color). */
    val color: Color,
    /** The primitives, one after the other: an operation, an index in the
      * palette, then the coordinates (see [[Icon.draw]]).
      */
    private[gui] val geometry: Array[Float],
    /** The colors of the primitives. A null entry is drawn in the tint. */
    private[gui] val palette: Array[Color]) {
  override def toString = s"Icon($name)"
}

/** The built-in icons: glyphs of the interface, drawn in the color of the
  * text, and glyphs of node types, in the colors Godot gives them (blue for 2D
  * nodes, green for controls, grey for the others).
  */
object Icon {

  // Operations of the geometry, and how many numbers each one takes in all.
  private final val OpRect = 0
  private final val OpLine = 1
  private final val OpTriangle = 2

  private def rgb(hex: Int): Color =
    Color(((hex >> 16) & 0xff) / 255f, ((hex >> 8) & 0xff) / 255f, (hex & 0xff) / 255f)

  /** The color of 2D nodes. */
  private val Blue = rgb(0x8da5f3)
  /** The color of controls. */
  private val Green = rgb(0x8eef97)
  /** The color of plain nodes. */
  private val Grey = rgb(0xe0e0e0)
  /** The color of audio nodes. */
  private val Pink = rgb(0xff8484)
  private val Yellow = rgb(0xffdd65)
  private val Red = rgb(0xff5d5d)
  /** Marks over a filled shape, where a hole would be. */
  private val Dark = rgb(0x20242e)
  private val Light = rgb(0xf8f8f8)

  /** Records the primitives of an icon on the 16 unit grid. A transform turns
    * or mirrors what is recorded around the center of the grid, for the four
    * arrows drawn from one.
    */
  private final class Shapes(base: Color) {
    private val out = ArrayBuffer.empty[Float]
    private val colors = ArrayBuffer[Color](base)
    // x' = a x + b y, y' = c x + d y, around (8, 8).
    private var a = 1f
    private var b = 0f
    private var c = 0f
    private var d = 1f

    /** The index of a fixed color in the palette, added if new. */
    def paint(color: Color): Int = {
      val i = colors.indexOf(color)
      if(i >= 0) i else { colors += color; colors.size - 1 }
    }

    /** Records `body` turned by a quarter of a turn clockwise `quarters` times. */
    def turned(quarters: Int)(body: => Unit): Unit = {
      (quarters & 3) match {
        case 1 => a = 0f; b = -1f; c = 1f; d = 0f
        case 2 => a = -1f; b = 0f; c = 0f; d = -1f
        case 3 => a = 0f; b = 1f; c = -1f; d = 0f
        case _ =>
      }
      body
      a = 1f; b = 0f; c = 0f; d = 1f
    }

    /** Records `body` mirrored left to right. */
    def mirrored(body: => Unit): Unit = {
      a = -1f
      body
      a = 1f
    }

    private def tx(x: Float, y: Float): Float = a * (x - 8f) + b * (y - 8f) + 8f
    private def ty(x: Float, y: Float): Float = c * (x - 8f) + d * (y - 8f) + 8f

    def rect(x: Float, y: Float, w: Float, h: Float, color: Int = 0): Unit = {
      val x0 = tx(x, y); val y0 = ty(x, y)
      val x1 = tx(x + w, y + h); val y1 = ty(x + w, y + h)
      out ++= Seq(OpRect.toFloat, color.toFloat, x0.min(x1), y0.min(y1), (x1 - x0).abs, (y1 - y0).abs)
    }

    def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Int = 0): Unit =
      out ++= Seq(OpLine.toFloat, color.toFloat, tx(x0, y0), ty(x0, y0), tx(x1, y1), ty(x1, y1), thickness)

    def tri(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, color: Int = 0): Unit =
      out ++= Seq(OpTriangle.toFloat, color.toFloat, tx(ax, ay), ty(ax, ay), tx(bx, by), ty(bx, by), tx(cx, cy), ty(cx, cy))

    def quad(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, dx: Float, dy: Float, color: Int): Unit = {
      tri(ax, ay, bx, by, cx, cy, color)
      tri(ax, ay, cx, cy, dx, dy, color)
    }

    /** A filled convex polygon, its points given as x, y, x, y... */
    def fan(points: Seq[Float], color: Int = 0): Unit = {
      var i = 2
      while(i + 3 < points.length) {
        tri(points(0), points(1), points(i), points(i + 1), points(i + 2), points(i + 3), color)
        i += 2
      }
    }

    /** A stroke through points, with mitered joints and flat ends. */
    def stroke(points: Seq[Float], thickness: Float, closed: Boolean = false, color: Int = 0): Unit = {
      // Points too close to the one before are dropped.
      val xs = ArrayBuffer.empty[Float]
      val ys = ArrayBuffer.empty[Float]
      var i = 0
      while(i + 1 < points.length) {
        val x = points(i); val y = points(i + 1)
        if(xs.isEmpty || (x - xs.last).abs + (y - ys.last).abs > 1e-3f) { xs += x; ys += y }
        i += 2
      }
      if(closed && xs.length > 2 && (xs.head - xs.last).abs + (ys.head - ys.last).abs <= 1e-3f) {
        xs.remove(xs.length - 1); ys.remove(ys.length - 1)
      }
      val n = xs.length
      val segments = if(closed) n else n - 1
      // The normal of each segment.
      val nx = new Array[Float](segments)
      val ny = new Array[Float](segments)
      i = 0
      while(i < segments) {
        val j = (i + 1) % n
        val dx = xs(j) - xs(i); val dy = ys(j) - ys(i)
        val len = math.sqrt(dx * dx + dy * dy).toFloat
        nx(i) = -dy / len; ny(i) = dx / len
        i += 1
      }
      // The two sides of the stroke at each point.
      val half = thickness / 2f
      val lx = new Array[Float](n); val ly = new Array[Float](n)
      val rx = new Array[Float](n); val ry = new Array[Float](n)
      i = 0
      while(i < n) {
        val in = if(i > 0) i - 1 else if(closed) segments - 1 else 0
        val outSeg = if(i < segments) i else segments - 1
        var mx = nx(in) + nx(outSeg); var my = ny(in) + ny(outSeg)
        val ml = math.sqrt(mx * mx + my * my).toFloat
        if(ml < 1e-4f) { mx = nx(outSeg); my = ny(outSeg) } else { mx /= ml; my /= ml }
        val cos = mx * nx(outSeg) + my * ny(outSeg)
        val len = (half / cos.max(0.25f)).min(thickness * 1.5f)
        lx(i) = xs(i) + mx * len; ly(i) = ys(i) + my * len
        rx(i) = xs(i) - mx * len; ry(i) = ys(i) - my * len
        i += 1
      }
      i = 0
      while(i < segments) {
        val j = (i + 1) % n
        quad(lx(i), ly(i), lx(j), ly(j), rx(j), ry(j), rx(i), ry(i), color)
        i += 1
      }
    }

    /** Points on an arc, from angle `from` to angle `to` in degrees, clockwise
      * on the screen when `to` is larger: 0 is right, 90 is down.
      */
    def arcPoints(cx: Float, cy: Float, r: Float, from: Float, to: Float): Seq[Float] = {
      val steps = (((to - from).abs / 360f) * segments(r)).ceil.toInt.max(2)
      (0 to steps).flatMap { k =>
        val t = math.toRadians(from + (to - from) * k / steps)
        Seq((cx + r * math.cos(t)).toFloat, (cy + r * math.sin(t)).toFloat)
      }
    }

    private def segments(r: Float): Int = (2 * math.Pi * r / 1.1).ceil.toInt.max(12)

    def circle(cx: Float, cy: Float, r: Float, color: Int = 0): Unit =
      fan(arcPoints(cx, cy, r, 0f, 360f).dropRight(2), color)

    /** A circle outline, `r` the middle of its stroke. */
    def ring(cx: Float, cy: Float, r: Float, thickness: Float, color: Int = 0): Unit =
      stroke(arcPoints(cx, cy, r, 0f, 360f).dropRight(2), thickness, closed = true, color = color)

    def arc(cx: Float, cy: Float, r: Float, thickness: Float, from: Float, to: Float, color: Int = 0): Unit =
      stroke(arcPoints(cx, cy, r, from, to), thickness, color = color)

    def roundPoints(x: Float, y: Float, w: Float, h: Float, r: Float): Seq[Float] =
      arcPoints(x + r, y + r, r, 180f, 270f) ++ arcPoints(x + w - r, y + r, r, 270f, 360f) ++
        arcPoints(x + w - r, y + h - r, r, 0f, 90f) ++ arcPoints(x + r, y + h - r, r, 90f, 180f)

    def roundRect(x: Float, y: Float, w: Float, h: Float, r: Float, color: Int = 0): Unit =
      fan(roundPoints(x, y, w, h, r), color)

    /** The outline of a rounded rectangle, inside of it. */
    def roundFrame(x: Float, y: Float, w: Float, h: Float, r: Float, thickness: Float, color: Int = 0): Unit = {
      val t = thickness / 2f
      stroke(roundPoints(x + t, y + t, w - thickness, h - thickness, r - t), thickness, closed = true, color = color)
    }

    /** The outline of a rectangle, inside of it. */
    def frame(x: Float, y: Float, w: Float, h: Float, thickness: Float, color: Int = 0): Unit = {
      rect(x, y, w, thickness, color)
      rect(x, y + h - thickness, w, thickness, color)
      rect(x, y + thickness, thickness, h - 2 * thickness, color)
      rect(x + w - thickness, y + thickness, thickness, h - 2 * thickness, color)
    }

    /** The outline of a stadium (a rectangle with round ends) of round ends
      * `halfLength` from its center, turned by `angle` degrees.
      */
    def stadium(cx: Float, cy: Float, halfLength: Float, r: Float, angle: Float, thickness: Float, color: Int = 0): Unit = {
      val local = arcPoints(halfLength, 0f, r, -90f, 90f) ++ arcPoints(-halfLength, 0f, r, 90f, 270f)
      val t = math.toRadians(angle)
      val cos = math.cos(t).toFloat; val sin = math.sin(t).toFloat
      val turned = local.grouped(2).flatMap(p => Seq(cx + p(0) * cos - p(1) * sin, cy + p(0) * sin + p(1) * cos)).toSeq
      stroke(turned, thickness, closed = true, color = color)
    }

    def result(name: String, color: Color): Icon = new Icon(name, color, out.toArray, colors.toArray)
  }

  private def make(name: String, color: Color = null)(build: Shapes => Unit): Icon = {
    val shapes = new Shapes(color)
    build(shapes)
    shapes.result(name, color)
  }

  // ---- Interface glyphs ----

  private def arrow(s: Shapes): Unit = {
    s.rect(1.5f, 6.25f, 7f, 3.5f)
    s.tri(7.5f, 1.5f, 14.5f, 8f, 7.5f, 14.5f)
  }

  /** A filled arrow pointing right. */
  val ArrowRight: Icon = make("ArrowRight")(arrow)
  val ArrowDown: Icon = make("ArrowDown")(s => s.turned(1)(arrow(s)))
  val ArrowLeft: Icon = make("ArrowLeft")(s => s.turned(2)(arrow(s)))
  val ArrowUp: Icon = make("ArrowUp")(s => s.turned(3)(arrow(s)))

  private def chevron(s: Shapes): Unit = s.stroke(Seq(5.5f, 2.5f, 10.75f, 8f, 5.5f, 13.5f), 2f)

  /** A thin angle pointing right, as on a submenu. */
  val ChevronRight: Icon = make("ChevronRight")(chevron)
  val ChevronDown: Icon = make("ChevronDown")(s => s.turned(1)(chevron(s)))
  val ChevronLeft: Icon = make("ChevronLeft")(s => s.turned(2)(chevron(s)))
  val ChevronUp: Icon = make("ChevronUp")(s => s.turned(3)(chevron(s)))

  /** A cross. */
  val Close: Icon = make("Close") { s =>
    s.line(3.5f, 3.5f, 12.5f, 12.5f, 2.25f)
    s.line(3.5f, 12.5f, 12.5f, 3.5f, 2.25f)
  }

  private def eyeOutline(s: Shapes): Unit = {
    val top = (0 to 16).flatMap { k =>
      val x = 1.5f + 13f * k / 16f
      Seq(x, 8f - 5f * math.sin(math.Pi * k / 16).toFloat)
    }
    val bottom = (15 to 1 by -1).flatMap { k =>
      val x = 1.5f + 13f * k / 16f
      Seq(x, 8f + 5f * math.sin(math.Pi * k / 16).toFloat)
    }
    s.stroke(top ++ bottom, 1.5f, closed = true)
  }

  /** An open eye. */
  val Visible: Icon = make("Visible") { s =>
    eyeOutline(s)
    s.circle(8f, 8f, 2.5f)
  }

  /** A closed eye, with its lashes. */
  val Hidden: Icon = make("Hidden") { s =>
    val lid = (0 to 16).flatMap { k =>
      Seq(1.25f + 13.5f * k / 16f, 6f + 4f * math.sin(math.Pi * k / 16).toFloat)
    }
    s.stroke(lid, 1.75f)
    s.line(8f, 10.5f, 8f, 14f, 1.5f)
    s.line(4.25f, 9.25f, 2.75f, 12.25f, 1.5f)
    s.line(11.75f, 9.25f, 13.25f, 12.25f, 1.5f)
  }

  private def lockBody(s: Shapes): Unit = {
    s.roundRect(2.5f, 7f, 11f, 8f, 1.5f)
    val hole = s.paint(Dark)
    s.circle(8f, 10.25f, 1.25f, hole)
    s.rect(7.4f, 10.5f, 1.2f, 2.5f, hole)
  }

  /** A closed padlock. */
  val Lock: Icon = make("Lock") { s =>
    s.stroke(Seq(4.75f, 7.5f) ++ s.arcPoints(8f, 5f, 3.25f, 180f, 360f) ++ Seq(11.25f, 7.5f), 2f)
    lockBody(s)
  }

  /** An open padlock, its shackle lifted. */
  val Unlock: Icon = make("Unlock") { s =>
    s.stroke(Seq(11.25f, 7.5f) ++ s.arcPoints(8f, 4.5f, 3.25f, 360f, 180f) ++ Seq(4.75f, 5.25f), 2f)
    lockBody(s)
  }

  /** A plus. */
  val Add: Icon = make("Add") { s =>
    s.rect(7f, 2f, 2f, 12f)
    s.rect(2f, 7f, 5f, 2f)
    s.rect(9f, 7f, 5f, 2f)
  }

  /** A trash can. */
  val Remove: Icon = make("Remove") { s =>
    s.rect(1.75f, 3.25f, 12.5f, 1.75f)
    s.stroke(Seq(6f, 3.5f, 6f, 1.75f, 10f, 1.75f, 10f, 3.5f), 1.5f)
    s.stroke(Seq(3.75f, 6.25f, 4.5f, 14.25f, 11.5f, 14.25f, 12.25f, 6.25f), 1.5f)
    s.line(6.5f, 8f, 6.5f, 12.25f, 1.5f)
    s.line(9.5f, 8f, 9.5f, 12.25f, 1.5f)
  }

  /** A folder, with its tab. */
  val Folder: Icon = make("Folder") { s =>
    s.fan(Seq(1.5f, 2f, 6f, 2f, 8f, 5.5f, 1.5f, 5.5f))
    s.roundRect(1.5f, 5f, 13f, 9.5f, 1f)
  }

  /** A page with a folded corner. */
  val File: Icon = make("File") { s =>
    s.stroke(Seq(3f, 1.75f, 9.25f, 1.75f, 13f, 5.5f, 13f, 14.25f, 3f, 14.25f), 1.5f, closed = true)
    s.stroke(Seq(9.25f, 1.75f, 9.25f, 5.5f, 13f, 5.5f), 1.5f)
  }

  /** A clapperboard, as Godot's packed scene. */
  val Scene: Icon = make("Scene") { s =>
    s.roundRect(1.5f, 6.75f, 13f, 7.75f, 1f)
    for(bx <- Seq(1.5f, 5.75f, 10f))
      s.quad(bx, 5.5f, bx + 2.75f, 5.5f, bx + 4.25f, 2f, bx + 1.5f, 2f, 0)
  }

  /** A magnifier. */
  val Search: Icon = make("Search") { s =>
    s.ring(6.5f, 6.5f, 4.25f, 2f)
    s.line(9.6f, 9.6f, 13.75f, 13.75f, 2.5f)
  }

  val Play: Icon = make("Play")(_.tri(3.5f, 2f, 13.5f, 8f, 3.5f, 14f))

  val Pause: Icon = make("Pause") { s =>
    s.rect(3.5f, 2.5f, 3f, 11f)
    s.rect(9.5f, 2.5f, 3f, 11f)
  }

  val Stop: Icon = make("Stop")(_.rect(3f, 3f, 10f, 10f))

  /** Play then a bar: one frame forward. */
  val Step: Icon = make("Step") { s =>
    s.tri(2.5f, 2.5f, 10.5f, 8f, 2.5f, 13.5f)
    s.rect(11f, 2.5f, 2.5f, 11f)
  }

  private def undo(s: Shapes): Unit = {
    s.tri(1.25f, 6f, 6.25f, 1.75f, 6.25f, 10.25f)
    s.stroke(Seq(5.5f, 6f) ++ s.arcPoints(9.75f, 9.5f, 3.5f, -90f, 90f) ++ Seq(4.5f, 13f), 2f)
  }

  /** An arrow that turns back to the left. */
  val Undo: Icon = make("Undo")(undo)
  val Redo: Icon = make("Redo")(s => s.mirrored(undo(s)))

  /** A gear. */
  val Settings: Icon = make("Settings") { s =>
    s.ring(8f, 8f, 3.75f, 2.5f)
    for(k <- 0 until 8) {
      val t = math.toRadians(k * 45.0)
      val ux = math.cos(t).toFloat; val uy = math.sin(t).toFloat
      def at(r: Float, w: Float, side: Float) = (8f + ux * r - uy * w * side, 8f + uy * r + ux * w * side)
      val (ax, ay) = at(4.5f, 1.6f, 1f); val (bx, by) = at(6.9f, 1.15f, 1f)
      val (cx, cy) = at(6.9f, 1.15f, -1f); val (dx, dy) = at(4.5f, 1.6f, -1f)
      s.quad(ax, ay, bx, by, cx, cy, dx, dy, 0)
    }
  }

  /** An arrow out of a bar, as Godot's signals. */
  val Signal: Icon = make("Signal") { s =>
    s.rect(1.5f, 2.5f, 2f, 11f)
    s.line(5.5f, 8f, 10f, 8f, 2.5f)
    s.tri(9.5f, 3.5f, 14.5f, 8f, 9.5f, 12.5f)
  }

  /** Two links of a chain. */
  val Link: Icon = make("Link") { s =>
    s.stadium(5.75f, 10.25f, 1.75f, 2.5f, -45f, 1.75f)
    s.stadium(10.25f, 5.75f, 1.75f, 2.5f, -45f, 1.75f)
  }

  /** A yellow triangle with an exclamation mark. */
  val Warning: Icon = make("Warning", Yellow) { s =>
    s.tri(8f, 1.25f, 15f, 14.5f, 1f, 14.5f)
    val mark = s.paint(Dark)
    s.rect(7.1f, 5.5f, 1.8f, 5.25f, mark)
    s.rect(7.1f, 11.5f, 1.8f, 1.75f, mark)
  }

  /** A red disc with a cross. */
  val Error: Icon = make("Error", Red) { s =>
    s.circle(8f, 8f, 7f)
    val mark = s.paint(Light)
    s.line(5.25f, 5.25f, 10.75f, 10.75f, 2f, mark)
    s.line(5.25f, 10.75f, 10.75f, 5.25f, 2f, mark)
  }

  /** A check mark. */
  val Check: Icon = make("Check")(_.stroke(Seq(2.5f, 8.5f, 6.25f, 12.25f, 13.5f, 4.25f), 2.25f))

  val RadioOn: Icon = make("RadioOn") { s =>
    s.ring(8f, 8f, 5.75f, 1.5f)
    s.circle(8f, 8f, 3f)
  }

  val RadioOff: Icon = make("RadioOff")(_.ring(8f, 8f, 5.75f, 1.5f))

  val CheckboxOn: Icon = make("CheckboxOn") { s =>
    s.roundRect(1.5f, 1.5f, 13f, 13f, 2.5f)
    s.stroke(Seq(4.25f, 8.25f, 6.75f, 10.75f, 11.75f, 5.25f), 2f, color = s.paint(Dark))
  }

  val CheckboxOff: Icon = make("CheckboxOff")(_.roundFrame(1.5f, 1.5f, 13f, 13f, 2.5f, 1.5f))

  /** Lines of a grid. */
  val Grid: Icon = make("Grid") { s =>
    for(p <- Seq(1.5f, 5.5f, 9.5f, 13.5f)) {
      s.rect(p, 1.5f, 1.5f, 13.5f)
      s.rect(1.5f, p, 13.5f, 1.5f)
    }
  }

  /** A magnet. */
  val Snap: Icon = make("Snap") { s =>
    s.stroke(Seq(3.5f, 4.75f) ++ s.arcPoints(8f, 8.5f, 4.5f, 180f, 0f) ++ Seq(12.5f, 4.75f), 3f)
    s.rect(2f, 1.5f, 3f, 2.25f)
    s.rect(11f, 1.5f, 3f, 2.25f)
  }

  /** A mouse pointer. */
  val ToolSelect: Icon = make("ToolSelect") { s =>
    s.tri(3.5f, 1.25f, 3.5f, 12.75f, 11.75f, 9.75f)
    s.line(6.75f, 10f, 9.25f, 14.75f, 2.5f)
  }

  /** Four arrows out of a center. */
  val ToolMove: Icon = make("ToolMove") { s =>
    s.line(8f, 3.5f, 8f, 12.5f, 1.75f)
    s.line(3.5f, 8f, 12.5f, 8f, 1.75f)
    s.tri(8f, 0.75f, 10.75f, 4f, 5.25f, 4f)
    s.tri(8f, 15.25f, 5.25f, 12f, 10.75f, 12f)
    s.tri(0.75f, 8f, 4f, 5.25f, 4f, 10.75f)
    s.tri(15.25f, 8f, 12f, 10.75f, 12f, 5.25f)
  }

  /** A circular arrow. */
  val ToolRotate: Icon = make("ToolRotate") { s =>
    s.arc(8f, 8.5f, 5f, 2f, 0f, 262f)
    s.tri(8.25f, 0.75f, 12f, 3.5f, 8.25f, 6.25f)
  }

  /** A box and an arrow out of its corner. */
  val ToolScale: Icon = make("ToolScale") { s =>
    s.frame(1.5f, 7.5f, 7f, 7f, 1.5f)
    s.line(6f, 10f, 12.25f, 3.75f, 2f)
    s.tri(14.5f, 1.5f, 14.5f, 7.75f, 8.25f, 1.5f)
  }

  /** Three lines. */
  val Menu: Icon = make("Menu") { s =>
    s.rect(2f, 3f, 12f, 2f)
    s.rect(2f, 7f, 12f, 2f)
    s.rect(2f, 11f, 12f, 2f)
  }

  /** Three dots, one over the other. */
  val More: Icon = make("More") { s =>
    s.circle(8f, 3.25f, 1.75f)
    s.circle(8f, 8f, 1.75f)
    s.circle(8f, 12.75f, 1.75f)
  }

  /** A page of code. */
  val Script: Icon = make("Script") { s =>
    s.roundFrame(2.5f, 1f, 11f, 14f, 1.5f, 1.5f)
    s.rect(5f, 4.25f, 6f, 1.5f)
    s.rect(7f, 7.25f, 4f, 1.5f)
    s.rect(5f, 10.25f, 5f, 1.5f)
  }

  /** A hammer, Godot's Build button of C# projects. */
  val Build: Icon = make("Build") { s =>
    s.line(2.5f, 13.5f, 10.5f, 5.5f, 2.25f)
    s.quad(6.43f, 3.91f, 8.91f, 1.43f, 14.57f, 7.09f, 12.09f, 9.57f, 0)
  }

  /** A funnel. */
  val Filter: Icon = make("Filter") { s =>
    s.fan(Seq(1.5f, 2.5f, 14.5f, 2.5f, 9.5f, 8.5f, 6.5f, 8.5f))
    s.fan(Seq(6.5f, 8f, 9.5f, 8f, 9.5f, 12.5f, 6.5f, 14.5f))
  }

  // ---- Node types ----

  private def nodeRing(s: Shapes): Unit = s.ring(8f, 8f, 5.5f, 2.5f)

  val Node: Icon = make("Node", Grey)(nodeRing)
  val Node2D: Icon = make("Node2D", Blue)(nodeRing)

  /** A face in a rounded frame. */
  val Sprite2D: Icon = make("Sprite2D", Blue) { s =>
    s.roundFrame(1.5f, 1.5f, 13f, 13f, 3.5f, 2f)
    s.rect(5f, 4.75f, 2f, 3f)
    s.rect(9f, 4.75f, 2f, 3f)
    s.arc(8f, 6.75f, 4f, 1.5f, 35f, 145f)
  }

  /** A film strip. */
  val AnimatedSprite2D: Icon = make("AnimatedSprite2D", Blue) { s =>
    for(y <- Seq(1.5f, 5.25f, 9f, 12.75f)) {
      s.rect(1.5f, y, 2f, 1.75f)
      s.rect(12.5f, y, 2f, 1.75f)
    }
    s.frame(5f, 1.5f, 6f, 13f, 1.5f)
    s.rect(5f, 7.25f, 6f, 1.5f)
  }

  /** A movie camera. */
  val Camera2D: Icon = make("Camera2D", Blue) { s =>
    s.roundRect(1.5f, 6.5f, 9.5f, 7.5f, 1.25f)
    s.tri(10f, 10.25f, 14.5f, 7f, 14.5f, 13.5f)
    s.circle(4f, 3.75f, 2.25f)
    s.circle(8.75f, 3.75f, 2.25f)
  }

  /** A dashed square. */
  val Area2D: Icon = make("Area2D", Blue) { s =>
    s.stroke(Seq(2f, 6f, 2f, 2f, 6f, 2f), 2f)
    s.stroke(Seq(10f, 2f, 14f, 2f, 14f, 6f), 2f)
    s.stroke(Seq(14f, 10f, 14f, 14f, 10f, 14f), 2f)
    s.stroke(Seq(6f, 14f, 2f, 14f, 2f, 10f), 2f)
    s.rect(7f, 1f, 2f, 2f)
    s.rect(7f, 13f, 2f, 2f)
    s.rect(1f, 7f, 2f, 2f)
    s.rect(13f, 7f, 2f, 2f)
  }

  /** A square crossed by a diagonal. */
  val CollisionShape2D: Icon = make("CollisionShape2D", Blue) { s =>
    s.frame(1.5f, 1.5f, 13f, 13f, 2f)
    s.line(2.5f, 13.5f, 13.5f, 2.5f, 2f)
  }

  /** A person: a head over shoulders. */
  val CharacterBody2D: Icon = make("CharacterBody2D", Blue) { s =>
    s.circle(8f, 4.5f, 3f)
    s.fan(s.arcPoints(8f, 14.5f, 6f, 180f, 360f))
  }

  /** A block with bolts. */
  val StaticBody2D: Icon = make("StaticBody2D", Blue) { s =>
    s.roundRect(1.5f, 1.5f, 13f, 13f, 2f)
    val bolt = s.paint(Dark)
    s.circle(4.75f, 4.75f, 1.25f, bolt)
    s.circle(11.25f, 4.75f, 1.25f, bolt)
    s.circle(4.75f, 11.25f, 1.25f, bolt)
    s.circle(11.25f, 11.25f, 1.25f, bolt)
  }

  /** A ball, with a shine. */
  val RigidBody2D: Icon = make("RigidBody2D", Blue) { s =>
    s.circle(8f, 8f, 6.5f)
    s.arc(8f, 8f, 4.25f, 1.5f, 190f, 260f, s.paint(Light))
  }

  /** A stopwatch. */
  val Timer: Icon = make("Timer", Grey) { s =>
    s.ring(8f, 9.25f, 5f, 2f)
    s.rect(6.25f, 0.75f, 3.5f, 1.75f)
    s.rect(7.25f, 2.25f, 1.5f, 1.25f)
    s.line(8f, 9.25f, 10.5f, 6.75f, 1.75f)
  }

  /** Stacked layers. */
  val CanvasLayer: Icon = make("CanvasLayer", Grey) { s =>
    s.fan(Seq(8f, 1.5f, 14.5f, 5f, 8f, 8.5f, 1.5f, 5f))
    s.stroke(Seq(1.75f, 8f, 8f, 11.25f, 14.25f, 8f), 1.75f)
    s.stroke(Seq(1.75f, 11f, 8f, 14.25f, 14.25f, 11f), 1.75f)
  }

  private def speaker(s: Shapes): Unit = {
    s.rect(1.5f, 5.5f, 3f, 5f)
    s.fan(Seq(4f, 5.5f, 8.5f, 2f, 8.5f, 14f, 4f, 10.5f))
    s.arc(8.5f, 8f, 3f, 1.5f, -45f, 45f)
    s.arc(8.5f, 8f, 5.5f, 1.5f, -50f, 50f)
  }

  /** A speaker. */
  val AudioStreamPlayer: Icon = make("AudioStreamPlayer", Pink)(speaker)
  val AudioStreamPlayer2D: Icon = make("AudioStreamPlayer2D", Blue)(speaker)

  val Control: Icon = make("Control", Green)(nodeRing)

  /** A letter A. */
  val Label: Icon = make("Label", Green) { s =>
    s.stroke(Seq(2.5f, 14.5f, 8f, 3.5f, 13.5f, 14.5f), 2f)
    s.line(4.75f, 10f, 11.25f, 10f, 1.75f)
  }

  /** A rounded box with a dot. */
  val Button: Icon = make("Button", Green) { s =>
    s.roundFrame(1f, 3f, 14f, 10f, 3f, 1.5f)
    s.circle(8f, 8f, 2f)
  }

  /** A filled rounded box. */
  val Panel: Icon = make("Panel", Green)(_.roundRect(1.5f, 1.5f, 13f, 13f, 2.5f))

  /** A box in a box. */
  val Container: Icon = make("Container", Green) { s =>
    s.frame(1.5f, 1.5f, 13f, 13f, 1.5f)
    s.rect(4.5f, 4.5f, 7f, 7f)
  }

  /** A box split in two side by side. */
  val HBoxContainer: Icon = make("HBoxContainer", Green) { s =>
    s.frame(1.5f, 1.5f, 13f, 13f, 1.5f)
    s.rect(4.25f, 4.25f, 3f, 7.5f)
    s.rect(8.75f, 4.25f, 3f, 7.5f)
  }

  /** A box split in two, one over the other. */
  val VBoxContainer: Icon = make("VBoxContainer", Green) { s =>
    s.frame(1.5f, 1.5f, 13f, 13f, 1.5f)
    s.rect(4.25f, 4.25f, 7.5f, 3f)
    s.rect(4.25f, 8.75f, 7.5f, 3f)
  }

  /** A box in a box, with marks of the margins between them. */
  val MarginContainer: Icon = make("MarginContainer", Green) { s =>
    s.frame(1.5f, 1.5f, 13f, 13f, 1.5f)
    s.rect(6f, 6f, 4f, 4f)
    s.rect(7.25f, 3f, 1.5f, 2f)
    s.rect(7.25f, 11f, 1.5f, 2f)
    s.rect(3f, 7.25f, 2f, 1.5f)
    s.rect(11f, 7.25f, 2f, 1.5f)
  }

  /** A picture: mountains and a sun in a frame. */
  val TextureRect: Icon = make("TextureRect", Green) { s =>
    s.frame(1.5f, 1.5f, 13f, 13f, 1.5f)
    s.tri(3.5f, 12.5f, 7f, 7f, 10.5f, 12.5f)
    s.tri(8f, 12.5f, 10.5f, 9f, 12.5f, 12.5f)
    s.circle(10.25f, 5.75f, 1.5f)
  }

  /** A square of two shades. */
  val ColorRect: Icon = make("ColorRect", Green) { s =>
    s.tri(1.5f, 1.5f, 14.5f, 1.5f, 1.5f, 14.5f)
    s.tri(14.5f, 1.5f, 14.5f, 14.5f, 1.5f, 14.5f, s.paint(Green.withAlpha(0.5f)))
  }

  private val nodeIcons: Vector[Icon] = Vector(
    Node, Node2D, Sprite2D, AnimatedSprite2D, Camera2D, Area2D, CollisionShape2D, CharacterBody2D, StaticBody2D, RigidBody2D,
    Timer, CanvasLayer, AudioStreamPlayer, AudioStreamPlayer2D,
    Control, Label, Button, Panel, Container, HBoxContainer, VBoxContainer, MarginContainer, TextureRect, ColorRect
  )

  /** Every icon, for a gallery. */
  val all: Vector[Icon] = Vector(
    ArrowLeft, ArrowRight, ArrowUp, ArrowDown, ChevronLeft, ChevronRight, ChevronUp, ChevronDown,
    Close, Visible, Hidden, Lock, Unlock, Add, Remove, Folder, File, Scene, Search,
    Play, Pause, Stop, Step, Undo, Redo, Settings, Signal, Link,
    Warning, Error, Check, RadioOn, RadioOff, CheckboxOn, CheckboxOff,
    Grid, Snap, ToolSelect, ToolMove, ToolRotate, ToolScale, Menu, More, Script, Filter, Build
  ) ++ nodeIcons

  private val byClass: Map[String, Icon] = nodeIcons.map(icon => icon.name -> icon).toMap

  /** Classes of controls that have no glyph of their own. */
  private val controlClasses: Set[String] = Set(
    "LineEdit", "TextEdit", "CodeEdit", "RichTextLabel", "CheckBox", "CheckButton", "OptionButton", "MenuButton",
    "LinkButton", "TextureButton", "ColorPickerButton", "SpinBox", "ProgressBar", "TextureProgressBar", "HSlider",
    "VSlider", "Slider", "HScrollBar", "VScrollBar", "ScrollBar", "HSeparator", "VSeparator", "Separator", "ItemList",
    "Tree", "TabBar", "MenuBar", "NinePatchRect", "ReferenceRect", "VideoStreamPlayer", "GraphEdit", "GraphNode",
    "ColorPicker", "BaseButton", "Range"
  )

  /** The glyph of a node class by name ("Sprite2D"), falling back on the name: ends with "2D" → Node2D, contains "Container" → Container, a known Control name or "Control" → Control, otherwise Node. */
  def forClass(className: String): Icon = byClass.get(className) match {
    case Some(icon) => icon
    case None =>
      if(className.endsWith("2D")) Node2D
      else if(className.contains("Container")) Container
      else if(className.endsWith("Control") || controlClasses.contains(className)) Control
      else Node
  }

  /** Records `icon` in `list`, filling the square (x, y, size, size). `tint` replaces every palette entry that is null (and is what an icon with color == null is drawn in). Allocates nothing.
    *
    * The geometry is a sequence of an operation, an index in the palette,
    * then its numbers on the 16 unit grid: 0 for a rectangle (x, y, width,
    * height), 1 for a line (x0, y0, x1, y1, thickness), 2 for a triangle (ax,
    * ay, bx, by, cx, cy). Lines are kept at least a pixel thick.
    */
  private[gui] def draw(list: DrawList, icon: Icon, x: Float, y: Float, size: Float, tint: Color): Unit = {
    val g = icon.geometry
    val palette = icon.palette
    val s = size / 16f
    var i = 0
    while(i < g.length) {
      val op = g(i).toInt
      val p = palette(g(i + 1).toInt)
      val color = if(p == null) tint else p
      if(op == OpRect) {
        val _ = list.rect(x + g(i + 2) * s, y + g(i + 3) * s, g(i + 4) * s, g(i + 5) * s, color)
        i += 6
      } else if(op == OpLine) {
        list.line(x + g(i + 2) * s, y + g(i + 3) * s, x + g(i + 4) * s, y + g(i + 5) * s, (g(i + 6) * s).max(1f), color)
        i += 7
      } else {
        list.triangle(x + g(i + 2) * s, y + g(i + 3) * s, x + g(i + 4) * s, y + g(i + 5) * s,
          x + g(i + 6) * s, y + g(i + 7) * s, color)
        i += 8
      }
    }
  }
}
