package sgl.engine.gameobject.render2d

import sgl.{FontFace, TextWrapping}
import sgl.engine.gameobject.Color
import sgl.geometry.Vec2

/** Where systems draw in 2D.
  *
  * A system of the Render stage submits drawings; nothing is drawn until the
  * stage has ended, when the frame is composed from everything submitted. So
  * what ends up in front depends on `z` and `order`, never on which system ran
  * first, and a game's own render system mixes with the built-in ones.
  *
  * Reach it from a system with `context.global[Render2D]`.
  */
trait Render2D {
  /** Submits a drawing in world units, seen through the active [[Camera2D]].
    * Among world drawings a lower `z` is drawn first, so a higher one ends up
    * in front; equal values keep the order they were submitted in.
    */
  def world(z: Float)(draw: Painter2D => Unit): Unit

  /** Submits a drawing in screen pixels, with the origin at the top left.
    * Screen drawings go over every world drawing, a lower `order` first.
    */
  def screen(order: Int = 0)(draw: Painter2D => Unit): Unit
}

object Render2D {
  /** Accepts drawings and drops them, for an engine that draws nothing. */
  object Discard extends Render2D {
    override def world(z: Float)(draw: Painter2D => Unit): Unit = ()
    override def screen(order: Int)(draw: Painter2D => Unit): Unit = ()
  }
}

/** What a submitted drawing paints with. Points are in the space the drawing
  * was submitted in: world units for `world`, pixels for `screen`. Colors are
  * (red, green, blue, alpha) between 0 and 1.
  */
trait Painter2D {
  /** Position of the active 2D camera, in world units. */
  def camera: Vec2

  /** Size of what the camera shows, in world units. */
  def viewport: Vec2

  /** Size of the screen, in pixels. */
  def screenSize: Vec2

  def triangle(a: Vec2, b: Vec2, c: Vec2, color: Color): Unit

  /** A filled quad, its corners given in order around it. */
  def quad(a: Vec2, b: Vec2, c: Vec2, d: Vec2, color: Color): Unit

  /** A textured quad. The corners go around the quad starting where the
    * texture coordinate is (`u0`, `v0`): `a` (u0, v0), `b` (u1, v0),
    * `c` (u1, v1), `d` (u0, v1). Coordinates are relative to the image, 0 to 1,
    * whatever atlas page it is stored on. The texture is multiplied by `color`;
    * until it has loaded the quad is filled with `color` alone.
    */
  def image(
      texture: Texture2D,
      a: Vec2, b: Vec2, c: Vec2, d: Vec2,
      u0: Float = 0f, v0: Float = 0f, u1: Float = 1f, v1: Float = 1f,
      color: Color = Color(1f, 1f, 1f, 1f)
  ): Unit

  /** Only shows what `body` draws inside of a rectangle, along the axes of the
    * screen. Clips within clips show what is inside of all of them.
    */
  def clip(position: Vec2, size: Vec2)(body: => Unit): Unit

  /** One line of text in the font built into SGL, `position` being the top
    * left of its line box. `size` is the font size, in the units of the
    * drawing. See [[Text2D]] to measure or wrap text.
    */
  def text(value: String, position: Vec2, size: Float, color: Color = Color.White, bold: Boolean = false): Unit =
    text(value, position, size, color, FontFace.default(bold))

  /** One line of text in a font, such as one loaded with `Renderer.loadFont`.
    * Glyphs are made for the pixels the text covers, so it is sharp at any
    * size. In a drawing that is kept, they are made for a unit being a pixel.
    */
  def text(value: String, position: Vec2, size: Float, color: Color, font: FontFace): Unit

  /** A textured rectangle of that size around a center, turned by `rotation`
    * radians: what most drawings of a game are. Unlike [[image]] it allocates
    * nothing, so it is the one to use for thousands of drawings.
    */
  def sprite(
      texture: Texture2D,
      x: Float, y: Float, width: Float, height: Float,
      rotation: Float = 0f,
      color: Color = Color.White,
      u0: Float = 0f, v0: Float = 0f, u1: Float = 1f, v1: Float = 1f
  ): Unit

  /** A filled rectangle from its top left corner, allocating nothing. */
  def rect(x: Float, y: Float, width: Float, height: Float, color: Color): Unit

  /** A rectangle from its top left corner, filled with a color for each of its
    * corners, between which they are blended: a gradient. It allocates nothing.
    */
  def gradient(
      x: Float, y: Float, width: Float, height: Float,
      topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color
  ): Unit

  /** A textured rectangle from its top left corner, with a color for each of
    * its corners, between which they are blended: shades, gradients, and edges
    * that fade out.
    */
  def shaded(
      texture: Texture2D,
      x: Float, y: Float, width: Float, height: Float,
      topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color,
      u0: Float = 0f, v0: Float = 0f, u1: Float = 1f, v1: Float = 1f
  ): Unit

  /** A line of some thickness. */
  def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Color): Unit

  /** The border of the rectangle that [[rect]] fills, drawn inside of it. A
    * border too thick to leave a hole fills the rectangle.
    */
  def rectOutline(x: Float, y: Float, width: Float, height: Float, thickness: Float, color: Color): Unit = {
    if(thickness * 2f >= scala.math.min(scala.math.abs(width), scala.math.abs(height)))
      rect(x, y, width, height, color)
    else if(thickness > 0f) {
      // The sides share their corners, to the bit, so no pixel is left out or
      // painted twice between them. A negative size goes the other way.
      val dx = if(width < 0f) -thickness else thickness
      val dy = if(height < 0f) -thickness else thickness
      val right = x + width
      val bottom = y + height
      val a = Vec2(x, y)
      val b = Vec2(right, y)
      val c = Vec2(right, bottom)
      val d = Vec2(x, bottom)
      val innerA = Vec2(x + dx, y + dy)
      val innerB = Vec2(right - dx, y + dy)
      val innerC = Vec2(right - dx, bottom - dy)
      val innerD = Vec2(x + dx, bottom - dy)
      quad(a, b, innerB, innerA, color)
      quad(b, c, innerC, innerB, color)
      quad(c, d, innerD, innerC, color)
      quad(d, a, innerA, innerD, color)
    }
  }

  /** A filled circle around a center. It is a polygon of that many `segments`,
    * at least 3: more of them make a large circle rounder.
    */
  def circle(x: Float, y: Float, radius: Float, color: Color, segments: Int = 32): Unit =
    ellipse(x, y, radius, radius, color, segments)

  /** A filled ellipse around a center, made of `segments` like a [[circle]]. */
  def ellipse(x: Float, y: Float, radiusX: Float, radiusY: Float, color: Color, segments: Int = 32): Unit =
    if(radiusX > 0f && radiusY > 0f) {
      val count = scala.math.max(3, segments)
      val center = Vec2(x, y)
      // Each point is made once: the triangles around it share it, to the bit.
      val first = Vec2(x + radiusX, y)
      var from = first
      var i = 1
      while(i <= count) {
        val to = if(i == count) first else Painter2D.around(x, y, radiusX, radiusY, i, count)
        triangle(center, from, to, color)
        from = to
        i += 1
      }
    }

  /** The border of the [[circle]] of that radius, drawn inside of it. A border
    * too thick to leave a hole fills the circle.
    */
  def ring(x: Float, y: Float, radius: Float, thickness: Float, color: Color, segments: Int = 32): Unit =
    if(thickness >= radius) circle(x, y, radius, color, segments)
    else if(thickness > 0f) {
      val count = scala.math.max(3, segments)
      val inner = radius - thickness
      val firstOuter = Vec2(x + radius, y)
      val firstInner = Vec2(x + inner, y)
      var fromOuter = firstOuter
      var fromInner = firstInner
      var i = 1
      while(i <= count) {
        val toOuter = if(i == count) firstOuter else Painter2D.around(x, y, radius, radius, i, count)
        val toInner = if(i == count) firstInner else Painter2D.around(x, y, inner, inner, i, count)
        quad(fromOuter, toOuter, toInner, fromInner, color)
        fromOuter = toOuter
        fromInner = toInner
        i += 1
      }
    }

  /** Adds what `draw` paints to what is below, instead of covering it: for
    * light, sparks and glows. Additive drawings share draw calls with others.
    */
  def additive(draw: => Unit): Unit

  /** Runs what `draw` paints through an effect, with four numbers for it. */
  def effect(effect: Effect2D, a: Float = 0f, b: Float = 0f, c: Float = 0f, d: Float = 0f)(draw: => Unit): Unit

  /** Draws what was baked, scaled, then moved by an offset, and multiplied by a
    * color.
    */
  def baked(baked: Baked2D, x: Float = 0f, y: Float = 0f, scale: Float = 1f, tint: Color = Color.White): Unit
}

private object Painter2D {
  /** The point `i` of the `count` ones around an ellipse. */
  def around(x: Float, y: Float, radiusX: Float, radiusY: Float, i: Int, count: Int): Vec2 = {
    val angle = 2.0 * scala.math.Pi * i / count
    Vec2(x + radiusX * scala.math.cos(angle).toFloat, y + radiusY * scala.math.sin(angle).toFloat)
  }
}

/** A change to the colors of drawings, worked out on the GPU for each pixel: for
  * water, heat, shields and the like. Made by `Renderer.createEffect2D`.
  */
final class Effect2D private[gameobject] () {
  // What the renderer has made of it.
  private[gameobject] var compiled: AnyRef = null

  override def toString: String = "Effect2D(<opaque>)"
}

/** Set among the globals, makes the bright parts of the 2D world glow: what is
  * brighter than `threshold` is blurred and added by `intensity`. Drawings on
  * the screen, such as an interface, stay sharp. A world with 3D drawings does
  * not glow.
  */
final case class Bloom(intensity: Float, threshold: Float = 0.75f)

/** A drawing that stays on the GPU: painted once, then drawn as it is for
  * little more than the cost of one draw call, however much there is to it.
  * This is for what seldom changes, such as a chunk of a large map.
  *
  * Made by `Renderer.bake2D`. It is painted when it is first drawn, and again
  * after [[invalidate]] or when an image it shows has been loaded or reloaded.
  * It cannot clip, nor draw what was baked, but it can be drawn in a clip.
  */
final class Baked2D private[gameobject] (private[gameobject] val draw: Painter2D => Unit) {
  private[gameobject] var stale = true
  // What the renderer has made of it.
  private[gameobject] var compiled: AnyRef = null

  /** Has it painted again the next time it is drawn. */
  def invalidate(): Unit = stale = true

  override def toString: String = "Baked2D(<opaque>)"
}

/** Measures of the text that [[Painter2D.text]] draws, in the same units as the
  * font size. They are the same on every platform, for any font. Without a
  * font, they are those of the font built into SGL.
  */
object Text2D {
  def width(value: String, size: Float, bold: Boolean = false): Float = width(value, size, FontFace.default(bold))
  def width(value: String, size: Float, font: FontFace): Float = font.width(value, size)

  /** From the top of a line to the top of the next one. */
  def lineHeight(size: Float, bold: Boolean = false): Float = lineHeight(size, FontFace.default(bold))
  def lineHeight(size: Float, font: FontFace): Float = font.lineHeight(size)

  /** The lines of a text that has to fit in a width. Breaks between words when
    * it can, and where the text has line breaks.
    */
  def wrap(value: String, maxWidth: Float, size: Float, bold: Boolean = false): Vector[String] =
    wrap(value, maxWidth, size, FontFace.default(bold))
  def wrap(value: String, maxWidth: Float, size: Float, font: FontFace): Vector[String] =
    TextWrapping.wrap(value, maxWidth, font.width(_, size)).lines.map(_.replaceAll("\\s+$", ""))
}
