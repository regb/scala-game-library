package sgl.engine.gameobject.ui

import stainless.lang.StaticChecks._
import sgl.FontFace
import sgl.engine.gameobject.Color
import sgl.engine.gameobject.render2d.{Painter2D, Texture2D}
import sgl.geometry.Vec2
import sgl.ui.{Ink, Surface, Typeface}

/** Draws an interface with a [[Painter2D]] of the screen.
  *
  * It draws while it is given a painter by [[paint]], and measures text at any time.
  *
  * @param images the images of the interface by name
  * @param fonts the font of each typeface, if not the one built into SGL. A
  *   font can have fallbacks (`FontFace.withFallbacks`); the built-in font
  *   comes after all of them, for the characters they lack.
  */
final class PainterSurface(
    images: String => Option[Texture2D] = _ => None,
    fonts: Typeface => Option[FontFace] = _ => None
) extends Surface {
  private var painter: Painter2D = null

  /** How many pixels a unit of the interface is. */
  var scale: Float = 1f
  require(0f < scale && scale <= 10000f)

  /** Paints with the painter itself, in pixels, where the interface has come to:
    * what is drawn after it is over it. See [[PainterDrawing]].
    */
  def direct(draw: Painter2D => Unit): Unit = draw(painting)

  private def painting: Painter2D =
    if(painter == null) throw new IllegalStateException("A PainterSurface draws within paint, which gives it its painter")
    else painter

  /** Draws an interface with this painter: `surface.paint(painter)(ui.draw())`. */
  def paint(p: Painter2D)(draw: => Unit): Unit = {
    painter = p
    try draw
    finally painter = null
  }

  // The same few colors are used over and over.
  private val colors = new java.util.HashMap[Int, Color]
  private def color(ink: Ink): Color = {
    val packed = ink.toArgb
    val known = colors.get(packed)
    if(known != null) known
    else {
      if(colors.size > 4096) colors.clear()
      val made = Color.argb(packed)
      val _ = colors.put(packed, made)
      made
    }
  }

  override def rect(x: Float, y: Float, width: Float, height: Float, c: Ink): Unit =
    if(width > 0f && height > 0f && !c.isClear) painting.rect(x * scale, y * scale, width * scale, height * scale, color(c))

  override def gradient(x: Float, y: Float, width: Float, height: Float, top: Ink, bottom: Ink): Unit =
    if(width > 0f && height > 0f) {
      val t = color(top)
      val b = color(bottom)
      painting.gradient(x * scale, y * scale, width * scale, height * scale, t, t, b, b)
    }

  override def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, c: Ink): Unit =
    painting.line(x0 * scale, y0 * scale, x1 * scale, y1 * scale, thickness * scale, color(c))

  override def hasImage(name: String): Boolean = images(name).nonEmpty

  override def image(name: String, x: Float, y: Float, width: Float, height: Float, tint: Ink): Unit =
    images(name).foreach { t =>
      painting.sprite(t, (x + width / 2f) * scale, (y + height / 2f) * scale, width * scale, height * scale, 0f, color(tint))
    }

  override def nine(name: String, x: Float, y: Float, width: Float, height: Float, border: Float, size: Float, tint: Ink): Unit =
    images(name).foreach { t =>
      val c = color(tint)
      // On whole pixels, so that there is no seam between the parts.
      def at(v: Float): Float = scala.math.round(v * scale).toFloat
      val xs = Array(at(x), at(x + size), at(x + width - size), at(x + width))
      val ys = Array(at(y), at(y + size), at(y + height - size), at(y + height))
      val us = Array(0f, border, 1f - border, 1f)
      var row = 0
      while(row < 3) {
        var column = 0
        while(column < 3) {
          val w = xs(column + 1) - xs(column)
          val h = ys(row + 1) - ys(row)
          if(w > 0f && h > 0f)
            painting.sprite(t, xs(column) + w / 2f, ys(row) + h / 2f, w, h, 0f, c, us(column), us(row), us(column + 1), us(row + 1))
          column += 1
        }
        row += 1
      }
    }

  override def clipped(x: Float, y: Float, width: Float, height: Float)(draw: => Unit): Unit =
    painting.clip(Vec2(x * scale, y * scale), Vec2(width * scale, height * scale))(draw)

  // The font of each face, with the built-in one after it for the characters
  // it lacks, kept for as long as the face is given the same font.
  private val chosen = new Array[FontFace](Typeface.values.length)
  private val chains = new Array[FontFace](Typeface.values.length)
  private def face(font: Typeface): FontFace = {
    val builtIn = FontFace.default(bold = font != Typeface.Regular)
    val wanted = fonts(font).getOrElse(builtIn)
    val i = font.ordinal
    if(chains(i) == null || !(chosen(i) eq wanted)) {
      chosen(i) = wanted
      chains(i) = wanted.withFallbacks(builtIn)
    }
    chains(i)
  }

  override def text(value: String, x: Float, y: Float, size: Float, c: Ink, font: Typeface): Unit =
    painting.text(value, Vec2(scala.math.round(x * scale).toFloat, scala.math.round(y * scale).toFloat), size * scale, color(c), face(font))

  override def textWidth(value: String, size: Float, font: Typeface): Float = face(font).width(value, size)
  override def lineHeight(size: Float, font: Typeface): Float = face(font).lineHeight(size)
}
