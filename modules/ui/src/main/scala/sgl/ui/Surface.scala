package sgl.ui

/** The typefaces an interface is written with. */
enum Font {
  case Regular, Bold, Title
}

/** Colors are packed as 0xAARRGGBB. */
object Ink {
  val White: Int = 0xffffffff
  val Black: Int = 0xff000000
  val Clear: Int = 0x00000000

  def apply(rgb: Int, alpha: Float = 1f): Int =
    (clamp(alpha * 255f + 0.5f) << 24) | (rgb & 0xffffff)

  def alpha(color: Int): Int = color >>> 24
  def red(color: Int): Int = (color >> 16) & 0xff
  def green(color: Int): Int = (color >> 8) & 0xff
  def blue(color: Int): Int = color & 0xff

  /** The same color, its alpha multiplied. */
  def fade(color: Int, by: Float): Int =
    (clamp(alpha(color) * by + 0.5f) << 24) | (color & 0xffffff)

  /** Between one color and another. */
  def mix(a: Int, b: Int, t: Float): Int = {
    def channel(x: Int, y: Int): Int = clamp(x + (y - x) * t + 0.5f)
    (channel(alpha(a), alpha(b)) << 24) | (channel(red(a), red(b)) << 16) | (channel(green(a), green(b)) << 8) | channel(blue(a), blue(b))
  }

  private def clamp(value: Float): Int = scala.math.max(0, scala.math.min(255, value.toInt))
}

/** What an interface is drawn on. Points are in the units of the interface,
  * from the top left. Images go by name, so that a theme, or a mod of a game,
  * can say which ones to use.
  */
trait Surface {
  def rect(x: Float, y: Float, width: Float, height: Float, color: Int): Unit
  def gradient(x: Float, y: Float, width: Float, height: Float, top: Int, bottom: Int): Unit
  def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Int): Unit
  def image(name: String, x: Float, y: Float, width: Float, height: Float, tint: Int = Ink.White): Unit
  /** An image of which the corners keep their size and the middle is stretched.
    * `border` is the part of the image that is corner, from 0 to 0.5, and
    * `size` how large the corners are drawn.
    */
  def nine(name: String, x: Float, y: Float, width: Float, height: Float, border: Float, size: Float, tint: Int = Ink.White): Unit
  def hasImage(name: String): Boolean
  def text(value: String, x: Float, y: Float, size: Float, color: Int, font: Font): Unit
  def clipped(x: Float, y: Float, width: Float, height: Float)(draw: => Unit): Unit

  def textWidth(value: String, size: Float, font: Font): Float
  def lineHeight(size: Float, font: Font): Float
  def ascent(size: Float, font: Font): Float
}

/** The looks of an interface. */
final case class Theme(
    textSize: Float = 15f,
    text: Int = 0xfff1e6cf,
    dim: Int = 0xffa99f8c,
    good: Int = 0xff8fd67a,
    bad: Int = 0xfff07a62,
    accent: Int = 0xffffc764,
    panel: Skin = Skin(fill = 0xee17202c, edge = 0xff4a5a6a),
    inset: Skin = Skin(fill = 0xaa0a1018, edge = 0xff2a3644),
    button: Skin = Skin(fill = 0xff2b3a4b, edge = 0xff5d7187),
    buttonHover: Skin = Skin(fill = 0xff39506a, edge = 0xffffc764),
    buttonDown: Skin = Skin(fill = 0xff1d2936, edge = 0xffffc764),
    buttonOff: Skin = Skin(fill = 0xff1b222b, edge = 0xff333d48),
    buttonOn: Skin = Skin(fill = 0xff6d5326, edge = 0xffffc764),
    tooltip: Skin = Skin(fill = 0xf50d131b, edge = 0xff8a7748),
    focus: Int = 0xffffe0a0,
    shade: Int = 0xa0000000,
    scrollbar: Int = 0x88ffe6b0,
    tooltipDelay: Float = 0.35f
)

/** How a box is filled: by an image stretched as [[Surface.nine]] does if there
  * is one, or else by colors.
  */
final case class Skin(fill: Int, edge: Int = 0, fillBottom: Int = 0, image: String = "", border: Float = 0.34f, corner: Float = 14f) {
  def draw(s: Surface, x: Float, y: Float, w: Float, h: Float, fade: Float = 1f): Unit =
    if(image.nonEmpty && s.hasImage(image)) {
      val size = scala.math.min(corner, scala.math.min(w, h) / 2f)
      s.nine(image, x, y, w, h, border, size, Ink.fade(Ink.White, fade))
    } else {
      val bottom = if(fillBottom == 0) fill else fillBottom
      if(bottom == fill) s.rect(x, y, w, h, Ink.fade(fill, fade))
      else s.gradient(x, y, w, h, Ink.fade(fill, fade), Ink.fade(bottom, fade))
      if(Ink.alpha(edge) > 0) {
        val c = Ink.fade(edge, fade)
        s.rect(x, y, w, 1f, c)
        s.rect(x, y + h - 1f, w, 1f, c)
        s.rect(x, y + 1f, 1f, h - 2f, c)
        s.rect(x + w - 1f, y + 1f, 1f, h - 2f, c)
      }
    }
}
