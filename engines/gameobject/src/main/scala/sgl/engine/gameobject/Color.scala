package sgl.engine.gameobject

/** A color as four components between 0 and 1, alpha not premultiplied. `r`,
  * `g`, `b` and `a` are short names of `red`, `green`, `blue` and `alpha`.
  */
final case class Color(red: Float, green: Float, blue: Float, alpha: Float = 1f) {
  /** Short names of the components. */
  def r: Float = red
  def g: Float = green
  def b: Float = blue
  def a: Float = alpha

  def withAlpha(alpha: Float): Color = copy(alpha = alpha)

  /** Each component multiplied: white times a color is that color. */
  def *(other: Color): Color =
    Color(red * other.red, green * other.green, blue * other.blue, alpha * other.alpha)
}

object Color {
  val White: Color = Color(1f, 1f, 1f)
  val Black: Color = Color(0f, 0f, 0f)
  val Transparent: Color = Color(0f, 0f, 0f, 0f)

  /** A color written as `0xRRGGBB`, as in a paint program or CSS:
    * `Color.hex(0xff8800)` is orange. What is above the lowest 24 bits is
    * ignored.
    */
  def hex(rgb: Int, alpha: Float = 1f): Color =
    Color(channel(rgb, 16), channel(rgb, 8), channel(rgb, 0), alpha)

  /** A color written as `0xAARRGGBB`, alpha first: `0x80ff8800` is orange at
    * half opacity, and `0xff8800`, without alpha, is transparent.
    */
  def argb(argb: Int): Color =
    Color(channel(argb, 16), channel(argb, 8), channel(argb, 0), channel(argb, 24))

  private def channel(packed: Int, shift: Int): Float = ((packed >>> shift) & 0xff) / 255f
}
