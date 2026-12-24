package sgl.ui

import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks._

/** A color of an interface, with how opaque it is.
  *
  * `Ink.rgb(0xff8800)` is an orange as written in a paint program or CSS, and
  * `Ink.argb(0x80ff8800)` the same at half opacity. It is not an `Int`: a
  * number is not taken for a color by mistake, and no color stands for "none".
  */
opaque type Ink = Int

object Ink {
  val White: Ink = 0xffffffff
  val Black: Ink = 0xff000000
  /** Nothing at all: what is drawn in it is not drawn. */
  val Clear: Ink = 0x00000000

  /** A color written as `0xRRGGBB`. What is above the lowest 24 bits is ignored. */
  def rgb(rgb: Int, alpha: Float = 1f): Ink = (clamp(alpha * 255f + 0.5f) << 24) | (rgb & 0xffffff)
  /** A color written as `0xAARRGGBB`, alpha first. */
  def argb(argb: Int): Ink = argb

  extension (ink: Ink) {
    /** The color as `0xAARRGGBB`. */
    def toArgb: Int = ink
    /** From 0 to 255, as the three colors are. */
    def alpha: Int = ink >>> 24
    def red: Int = (ink >> 16) & 0xff
    def green: Int = (ink >> 8) & 0xff
    def blue: Int = ink & 0xff
    def isClear: Boolean = (ink >>> 24) == 0

    /** The same color, its alpha multiplied. */
    def fade(by: Float): Ink = (clamp((ink >>> 24) * by + 0.5f) << 24) | (ink & 0xffffff)

    /** Between this color and another: this one at 0, the other at 1. */
    def mix(other: Ink, t: Float): Ink = {
      def channel(shift: Int): Int = {
        val (a, b) = ((ink >>> shift) & 0xff, (other >>> shift) & 0xff)
        clamp(a + (b - a) * t + 0.5f) << shift
      }
      channel(24) | channel(16) | channel(8) | channel(0)
    }
  }

  private def clamp(value: Float): Int = scala.math.max(0, scala.math.min(255, value.toInt))
}

/** The typefaces an interface is written with. Which font each one is, is for
  * the [[Surface]] to say.
  */
enum Typeface {
  case Regular, Bold, Title
}

/** What an interface is drawn on, and what measures its text. Points are in
  * the units of the interface, from the top left. Images go by name, so that a
  * theme, or a mod of a game, can say which ones to use.
  *
  * An engine, or a game, has one for what it draws with.
  */
trait Surface {
  def rect(x: Float, y: Float, width: Float, height: Float, color: Ink): Unit
  def gradient(x: Float, y: Float, width: Float, height: Float, top: Ink, bottom: Ink): Unit
  def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Ink): Unit = {
    require(thickness >= 0f)
    AbstractMethodBody[Unit]()
  }
  def image(name: String, x: Float, y: Float, width: Float, height: Float, tint: Ink = Ink.White): Unit
  /** An image of which the corners keep their size and the middle is stretched.
    * `border` is the part of the image that is corner, from 0 to 0.5, and
    * `size` how large the corners are drawn.
    */
  def nine(name: String, x: Float, y: Float, width: Float, height: Float, border: Float, size: Float, tint: Ink = Ink.White): Unit
  def hasImage(name: String): Boolean
  /** Writes a line of text, its top left at the point. */
  def text(value: String, x: Float, y: Float, size: Float, color: Ink, typeface: Typeface): Unit = {
    require(0f <= size && size <= Float.MaxValue)
    AbstractMethodBody[Unit]()
  }
  /** Draws only what is within a box. */
  def clipped(x: Float, y: Float, width: Float, height: Float)(draw: => Unit): Unit

  def textWidth(value: String, size: Float, typeface: Typeface): Float = {
    require(0f <= size && size <= Float.MaxValue)
    AbstractMethodBody[Float]()
  }.ensuring(width => width >= 0f)
  def lineHeight(size: Float, typeface: Typeface): Float = {
    require(0f <= size && size <= Float.MaxValue)
    AbstractMethodBody[Float]()
  }.ensuring(height => height >= 0f)
}

/** The looks of an interface, and the few measures of how it is used. The
  * colors it has by default are plain ones: a game gives its own.
  *
  * @param good, bad, accent, dim the colors of [[RichText]], and of what a
  *   control shows as chosen or pointed at
  * @param tooltipDelay seconds the pointer rests on something before its tooltip shows
  * @param tooltipWidth how wide a tooltip of text gets before it wraps
  * @param wheelStep how far a notch of the wheel scrolls
  * @param dragDistance how far a pointer goes, once pressed, before it drags what scrolls rather than press what it is on
  */
final case class Theme(
    textSize: Float = 15f,
    text: Ink = Ink.rgb(0xf2f2f2),
    dim: Ink = Ink.rgb(0x9aa0a6),
    good: Ink = Ink.rgb(0x7fd67a),
    bad: Ink = Ink.rgb(0xf0705f),
    accent: Ink = Ink.rgb(0x6cb4ff),
    panel: Skin = Skin(Ink.argb(0xee1d2026), Ink.rgb(0x4a4f58)),
    inset: Skin = Skin(Ink.argb(0xaa0c0d10), Ink.rgb(0x33373e)),
    button: Skin = Skin(Ink.rgb(0x2e333b), Ink.rgb(0x5b626d)),
    buttonHover: Skin = Skin(Ink.rgb(0x3a424d), Ink.rgb(0x6cb4ff)),
    buttonDown: Skin = Skin(Ink.rgb(0x22262c), Ink.rgb(0x6cb4ff)),
    buttonOff: Skin = Skin(Ink.rgb(0x202328), Ink.rgb(0x363a41)),
    buttonOn: Skin = Skin(Ink.rgb(0x2b4a6b), Ink.rgb(0x6cb4ff)),
    tooltip: Skin = Skin(Ink.argb(0xf5101216), Ink.rgb(0x6a707a)),
    focus: Ink = Ink.rgb(0xcfe6ff),
    shade: Ink = Ink.argb(0xa0000000),
    scrollbar: Ink = Ink.argb(0x88ffffff),
    tooltipDelay: Float = 0.35f,
    tooltipWidth: Float = 340f,
    wheelStep: Float = 52f,
    dragDistance: Float = 10f
)

/** How a box is filled: by an image stretched as [[Surface.nine]] does if it
  * names one that the surface has, or else by colors, from `fill` at the top to
  * `fillBottom` if there is one, within a line of `edge`.
  */
final case class Skin(
    fill: Ink, edge: Ink = Ink.Clear, fillBottom: Option[Ink] = None,
    image: Option[String] = None, border: Float = 0.34f, corner: Float = 14f
) {
  def draw(s: Surface, x: Float, y: Float, w: Float, h: Float): Unit = image.filter(s.hasImage) match {
    case Some(name) =>
      s.nine(name, x, y, w, h, border, scala.math.min(corner, scala.math.min(w, h) / 2f))
    case None =>
      fillBottom match {
        case Some(bottom) if bottom != fill => s.gradient(x, y, w, h, fill, bottom)
        case _ => s.rect(x, y, w, h, fill)
      }
      if(!edge.isClear) {
        s.rect(x, y, w, 1f, edge)
        s.rect(x, y + h - 1f, w, 1f, edge)
        s.rect(x, y + 1f, 1f, h - 2f, edge)
        s.rect(x + w - 1f, y + 1f, 1f, h - 2f, edge)
      }
  }
}
