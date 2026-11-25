package sgl.ui.gameobject

import sgl.BitmapFont
import sgl.engine.gameobject.Color
import sgl.engine.gameobject.render2d.{Painter2D, Text2D, Texture2D}
import sgl.geometry.Vec2
import sgl.ui.{Font, Surface}

/** Draws an interface with a [[Painter2D]] of the screen.
  *
  * @param images the images of the interface by name
  * @param fonts typefaces to write with, each tried in order for a character.
  *   The font built into SGL comes last.
  * @param blank a texture that is white all over, for gradients
  */
final class PainterSurface(images: String => Option[Texture2D], fonts: Font => Vector[PainterSurface.Typeface], blank: Texture2D) extends Surface {
  private var painter: Painter2D = null

  /** How many pixels a unit of the interface is. */
  var scale: Float = 1f

  /** Paints with the painter itself, in pixels, where the interface has come to:
    * what is drawn after it is over it. See [[PainterCanvas]].
    */
  def direct(draw: Painter2D => Unit): Unit = if(painter != null) draw(painter)

  def paint(p: Painter2D)(draw: => Unit): Unit = {
    painter = p
    try draw
    finally painter = null
  }

  // The same few colors are used over and over.
  private val colors = new java.util.HashMap[Int, Color]
  private def color(packed: Int): Color = {
    val known = colors.get(packed)
    if(known != null) known
    else {
      if(colors.size > 4096) colors.clear()
      val made = Color(((packed >> 16) & 0xff) / 255f, ((packed >> 8) & 0xff) / 255f, (packed & 0xff) / 255f, (packed >>> 24) / 255f)
      val _ = colors.put(packed, made)
      made
    }
  }

  override def rect(x: Float, y: Float, width: Float, height: Float, c: Int): Unit =
    if(width > 0f && height > 0f && (c >>> 24) > 0) painter.rect(x * scale, y * scale, width * scale, height * scale, color(c))

  override def gradient(x: Float, y: Float, width: Float, height: Float, top: Int, bottom: Int): Unit =
    if(width > 0f && height > 0f) {
      val t = color(top)
      val b = color(bottom)
      painter.shaded(blank, x * scale, y * scale, width * scale, height * scale, t, t, b, b)
    }

  override def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, c: Int): Unit =
    painter.line(x0 * scale, y0 * scale, x1 * scale, y1 * scale, thickness * scale, color(c))

  override def hasImage(name: String): Boolean = images(name).nonEmpty

  override def image(name: String, x: Float, y: Float, width: Float, height: Float, tint: Int): Unit =
    images(name).foreach { t =>
      painter.sprite(t, (x + width / 2f) * scale, (y + height / 2f) * scale, width * scale, height * scale, 0f, color(tint))
    }

  override def nine(name: String, x: Float, y: Float, width: Float, height: Float, border: Float, size: Float, tint: Int): Unit =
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
            painter.sprite(t, xs(column) + w / 2f, ys(row) + h / 2f, w, h, 0f, c, us(column), us(row), us(column + 1), us(row + 1))
          column += 1
        }
        row += 1
      }
    }

  override def clipped(x: Float, y: Float, width: Float, height: Float)(draw: => Unit): Unit =
    painter.clip(Vec2(x * scale, y * scale), Vec2(width * scale, height * scale))(draw)

  private def bold(font: Font): Boolean = font != Font.Regular

  override def text(value: String, x: Float, y: Float, size: Float, c: Int, font: Font): Unit = {
    val faces = fonts(font)
    val ink = color(c)
    if(faces.isEmpty) painter.text(value, Vec2(scala.math.round(x * scale).toFloat, scala.math.round(y * scale).toFloat), size * scale, ink, bold(font))
    else {
      val baseline = scala.math.round(y * scale).toFloat + ascent(size, font) * scale
      var left = scala.math.round(x * scale).toFloat
      var i = 0
      while(i < value.length) {
        val codePoint = value.codePointAt(i)
        val face = faceOf(faces, codePoint)
        val f = face.font
        val g = f.glyph(codePoint)
        if(g != null) {
          val k = size * face.size / f.size * scale
          if(g.width > 0 && g.height > 0) {
            val w = g.width * k
            val h = g.height * k
            painter.sprite(
              face.texture, left + g.bearingX * k + w / 2f, baseline + g.bearingY * k + h / 2f, w, h, 0f, ink,
              g.x.toFloat / f.atlasWidth, g.y.toFloat / f.atlasHeight, (g.x + g.width).toFloat / f.atlasWidth, (g.y + g.height).toFloat / f.atlasHeight
            )
          }
          left += g.advance * k
        }
        i += Character.charCount(codePoint)
      }
    }
  }
  private def faceOf(faces: Vector[PainterSurface.Typeface], codePoint: Int): PainterSurface.Typeface = {
    var i = 0
    while(i < faces.size - 1 && !faces(i).font.has(codePoint)) i += 1
    if(faces(i).font.has(codePoint)) faces(i) else faces.head
  }

  override def textWidth(value: String, size: Float, font: Font): Float = {
    val faces = fonts(font)
    if(faces.isEmpty) Text2D.width(value, size, bold(font))
    else {
      var total = 0f
      var i = 0
      while(i < value.length) {
        val codePoint = value.codePointAt(i)
        val face = faceOf(faces, codePoint)
        val g = face.font.glyph(codePoint)
        if(g != null) total += g.advance * size * face.size / face.font.size
        i += Character.charCount(codePoint)
      }
      total
    }
  }
  override def lineHeight(size: Float, font: Font): Float = {
    val faces = fonts(font)
    if(faces.isEmpty) Text2D.lineHeight(size, bold(font)) else faces.head.font.lineHeight * size * faces.head.size / faces.head.font.size
  }
  override def ascent(size: Float, font: Font): Float = {
    val faces = fonts(font)
    if(faces.isEmpty) Text2D.lineHeight(size, bold(font)) * 0.785f else faces.head.font.ascent * size * faces.head.size / faces.head.font.size
  }
}

object PainterSurface {
  /** @param size how much larger than others it is written, for typefaces to look the same size */
  final case class Typeface(font: BitmapFont, texture: Texture2D, size: Float = 1f)
}
