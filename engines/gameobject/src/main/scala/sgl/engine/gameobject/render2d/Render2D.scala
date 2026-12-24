package sgl.engine.gameobject.render2d

import stainless.annotation._
import stainless.annotation.contracts.immediate
import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks._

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
  @pure
  def camera: Vec2

  /** Size of what the camera shows, in world units. */
  @pure
  def viewport: Vec2 = { AbstractMethodBody[Vec2]() }.ensuring(size => size.x >= 0f && size.y >= 0f)

  /** Size of the screen, in pixels. */
  @pure
  def screenSize: Vec2 = { AbstractMethodBody[Vec2]() }.ensuring(size => size.x >= 0f && size.y >= 0f)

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
  @immediate
  def clip(position: Vec2, size: Vec2)(body: => Unit): Unit

  /** One line of text in the font built into SGL, `position` being the top
    * left of its line box. `size` is the font size, in the units of the
    * drawing. See [[Text2D]] to measure or wrap text.
    */
  def text(value: String, position: Vec2, size: Float, color: Color = Color.White, bold: Boolean = false): Unit = {
    require(size >= 0f)
    text(value, position, size, color, FontFace.default(bold))
  }

  /** One line of text in a font, such as one loaded with `Renderer.loadFont`.
    * Glyphs are made for the pixels the text covers, so it is sharp at any
    * size. In a drawing that is kept, they are made for a unit being a pixel.
    */
  def text(value: String, position: Vec2, size: Float, color: Color, font: FontFace): Unit = {
    require(size >= 0f)
    AbstractMethodBody[Unit]()
  }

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
  def rect(x: Float, y: Float, width: Float, height: Float, color: Color): Unit = {
    require(width >= 0f && height >= 0f)
    AbstractMethodBody[Unit]()
  }

  /** A rectangle from its top left corner, filled with a color for each of its
    * corners, between which they are blended: a gradient. It allocates nothing.
    */
  def gradient(
      x: Float, y: Float, width: Float, height: Float,
      topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color
  ): Unit = {
    require(width >= 0f && height >= 0f)
    AbstractMethodBody[Unit]()
  }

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
  def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Color): Unit = {
    require(thickness >= 0f)
    AbstractMethodBody[Unit]()
  }

  /** Adds what `draw` paints to what is below, instead of covering it: for
    * light, sparks and glows. Additive drawings share draw calls with others.
    */
  @immediate
  def additive(draw: => Unit): Unit

  /** Runs what `draw` paints through an effect, with four numbers for it. */
  @immediate
  def effect(effect: Effect2D, a: Float = 0f, b: Float = 0f, c: Float = 0f, d: Float = 0f)(draw: => Unit): Unit

  /** Draws what was baked, scaled, then moved by an offset, and multiplied by a
    * color.
    */
  def baked(baked: Baked2D, x: Float = 0f, y: Float = 0f, scale: Float = 1f, tint: Color = Color.White): Unit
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
final case class Bloom(intensity: Float, threshold: Float = 0.75f) {
  require(intensity >= 0f)
  require(threshold >= 0f)
}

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
  def width(value: String, size: Float, bold: Boolean = false): Float = {
    require(size >= 0f && size <= Float.MaxValue)
    width(value, size, FontFace.default(bold))
  }.ensuring(width => width >= 0f)
  def width(value: String, size: Float, font: FontFace): Float = {
    require(size >= 0f && size <= Float.MaxValue)
    font.width(value, size)
  }.ensuring(width => width >= 0f)

  /** From the top of a line to the top of the next one. */
  def lineHeight(size: Float, bold: Boolean = false): Float = {
    require(size >= 0f && size <= Float.MaxValue)
    lineHeight(size, FontFace.default(bold))
  }.ensuring(height => height >= 0f)
  def lineHeight(size: Float, font: FontFace): Float = {
    require(size >= 0f && size <= Float.MaxValue)
    font.lineHeight(size)
  }.ensuring(height => height >= 0f)

  /** The lines of a text that has to fit in a width. Breaks between words when
    * it can, and where the text has line breaks.
    */
  def wrap(value: String, maxWidth: Float, size: Float, bold: Boolean = false): Vector[String] = {
    require(maxWidth > 0f && size >= 0f && size <= Float.MaxValue)
    wrap(value, maxWidth, size, FontFace.default(bold))
  }
  def wrap(value: String, maxWidth: Float, size: Float, font: FontFace): Vector[String] = {
    require(maxWidth > 0f && size >= 0f && size <= Float.MaxValue)
    TextWrapping.wrap(value, maxWidth, font.width(_, size)).lines.map(_.replaceAll("\\s+$", ""))
  }
}
