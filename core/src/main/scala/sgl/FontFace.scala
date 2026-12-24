package sgl

import stainless.annotation._
import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks
import stainless.lang.StaticChecks.{require => _, assert => _, assume => _, _}

/** A font: what its characters measure, and what draws them.
  *
  * Measures are in the units of the size they are asked at, and are linear in
  * it: a text twice as large is exactly twice as wide. They are read from the
  * font itself, so they are the same on every platform, and need neither a
  * window nor OpenGL.
  *
  * A character that the font does not have is drawn and measured as U+FFFD if
  * the font has it, as `?` otherwise. A font can be given others to take such
  * characters from first, with [[withFallbacks]].
  *
  * Text is laid out one character after the other, by how far each moves the
  * pen: there is no kerning, and no shaping of scripts that need it.
  */
final class FontFace private[sgl] (
    metrics: FontMetrics,
    private[sgl] val rasterizer: GlyphRasterizer,
    shared: Boolean = false,
    chain: Array[FontFace] = null
) {
  /** The fonts characters are taken from, in order: only this one, unless it
    * was given fallbacks. None of them has fallbacks itself.
    */
  private[sgl] val members: Array[FontFace] = if(chain == null) Array(this) else chain
  StaticChecks.require(members.length > 0)

  // What is drawn for a character that none has, and which member draws it.
  private[sgl] val fallback: Int = if(memberFor(0xfffd) >= 0) 0xfffd else '?'.toInt
  StaticChecks.require(fallback >= 0)
  private[sgl] val fallbackMember: Int = scala.math.max(memberFor(fallback), 0)
  StaticChecks.require(0 <= fallbackMember && fallbackMember < members.length)
  private val fallbackAdvance: Float = scala.math.max(members(fallbackMember).ownAdvance(fallback), 0f)

  // Advances of the first code points, where most text is. NaN is not asked yet.
  private val firstAdvances: Array[Float] = Array.fill(FontFace.FirstCodePoints)(Float.NaN)

  @volatile private var closed = false

  /** From the baseline up to the top of the tallest characters. */
  def ascent(size: Float): Float = { StaticChecks.require(size >= 0f); metrics.ascent * size }.ensuring(res => !(size <= Float.MaxValue) || res >= 0f)

  /** From the baseline down to the bottom of the lowest characters. */
  def descent(size: Float): Float = { StaticChecks.require(size >= 0f); metrics.descent * size }.ensuring(res => !(size <= Float.MaxValue) || res >= 0f)

  /** From the top of a line to the top of the next one. */
  def lineHeight(size: Float): Float = {
    StaticChecks.require(size >= 0f)
    metrics.lineHeight * size
  }.ensuring(height => height >= 0f)

  /** Whether the font, or one of its fallbacks, has the character. */
  def has(codePoint: Int): Boolean = { StaticChecks.require(codePoint >= 0); memberFor(codePoint) >= 0 }

  /** How far a character moves the pen. */
  def advance(codePoint: Int, size: Float): Float = {
    StaticChecks.require(codePoint >= 0 && size >= 0f && size <= Float.MaxValue)
    unitAdvance(codePoint) * size
  }.ensuring(advance => advance >= 0f)

  /** The width of a text on one line. */
  def width(text: String, size: Float): Float = {
    StaticChecks.require(size >= 0f && size <= Float.MaxValue)
    unitWidth(text) * size
  }.ensuring(width => width >= 0f)

  /** This font, with others to take the characters it lacks from: each
    * character is drawn and measured with the first font that has it, this one
    * first. A text can so mix alphabets that no single font has.
    *
    * All are written on the same baseline, and the line metrics stay those of
    * this font. The result holds nothing of its own: closing it does nothing,
    * and it cannot be drawn with once one of its fonts is closed.
    */
  def withFallbacks(fallbacks: FontFace*): FontFace = synchronized {
    val all = (members ++ fallbacks.flatMap(_.members)).distinct
    // Those of a font that was closed are of no use, and would keep it in memory.
    chains = chains.filterNot(_.isClosed)
    if(all.length == members.length) this
    else chains.find(_.members.sameElements(all)).getOrElse {
      val made = new FontFace(metrics, rasterizer, shared = true, chain = all)
      chains = made :: chains
      made
    }
  }
  // The same fallbacks give the same font, so that asking again costs nothing.
  private var chains: List[FontFace] = Nil
  private[sgl] def keptFallbacks: Int = chains.size

  /** Releases the font and its glyphs, wherever they are cached. It cannot be
    * drawn with afterwards. The fonts built into SGL are never released.
    */
  def close(): Unit = if(!shared && !closed) {
    closed = true
    FontFace.closedFaces += 1
    rasterizer.close()
  }

  private[sgl] def isClosed: Boolean =
    if(chain == null) closed
    else {
      var index = 0
      while(index < chain.length && !chain(index).closed) index += 1
      index < chain.length
    }

  private def ownAdvance(codePoint: Int): Float = metrics.advance(codePoint)

  /** Which of [[members]] has the character, the first one, or -1 if none does. */
  private[sgl] def memberFor(codePoint: Int): Int = {
    var index = 0
    while(index < members.length) {
      if(members(index).ownAdvance(codePoint) >= 0f) return index
      index += 1
    }
    -1
  }.ensuring(member => -1 <= member && member < members.length)

  /** The advance at size 1. */
  @extern // it is what `metrics` says, or that of the fallback
  private[sgl] def unitAdvance(codePoint: Int): Float = {
    if(codePoint >= 0 && codePoint < FontFace.FirstCodePoints) {
      val known = firstAdvances(codePoint)
      if(known == known) known
      else {
        val found = lookupAdvance(codePoint)
        firstAdvances(codePoint) = found
        found
      }
    } else lookupAdvance(codePoint)
  }.ensuring(advance => 0f <= advance && advance <= 1e6f)

  private def lookupAdvance(codePoint: Int): Float = {
    val member = memberFor(codePoint)
    if(member >= 0) members(member).ownAdvance(codePoint) else fallbackAdvance
  }

  /** The text as it is drawn: a character that no font has is replaced by the
    * one that stands for it. For what hands a whole text to the platform to
    * draw, which would otherwise pick a font of its own for such a character.
    */
  private[sgl] def drawnText(value: String): String = {
    var index = 0
    while(index < value.length) {
      val codePoint = FontFace.codePointAt(value, index)
      if(memberFor(codePoint) < 0) {
        val replaced = new java.lang.StringBuilder(value.length)
        var from = 0
        while(from < value.length) {
          val next = FontFace.codePointAt(value, from)
          replaced.appendCodePoint(if(memberFor(next) < 0) fallback else next)
          from += FontFace.codePointLength(next)
        }
        return replaced.toString
      }
      index += FontFace.codePointLength(codePoint)
    }
    value
  }

  @extern // a sum of advances
  private[sgl] def unitWidth(text: String): Float = {
    var width = 0f
    var index = 0
    while(index < text.length) {
      val codePoint = FontFace.codePointAt(text, index)
      width += unitAdvance(codePoint)
      index += FontFace.codePointLength(codePoint)
    }
    width
  }.ensuring(width => 0f <= width && width <= 1e30f)
}

object FontFace {
  private val FirstCodePoints = 0x250

  // How many faces were closed so far, for caches to notice without looking at each face.
  @volatile private[sgl] var closedFaces: Int = 0

  private lazy val regular: FontFace = PortableFont.fontFace(bold = false)
  private lazy val bold: FontFace = PortableFont.fontFace(bold = true)

  /** The font built into SGL, Noto Sans. It needs no loading, and its glyphs
    * are the same pixels on every platform.
    */
  def default(bold: Boolean = false): FontFace = if(bold) this.bold else regular

  private[sgl] def codePointAt(value: String, index: Int): Int = {
    val first = value.charAt(index).toInt
    if(first >= 0xd800 && first <= 0xdbff && index + 1 < value.length) {
      val second = value.charAt(index + 1).toInt
      if(second >= 0xdc00 && second <= 0xdfff)
        0x10000 + ((first - 0xd800) << 10) + (second - 0xdc00)
      else first
    } else first
  }.ensuring(codePoint => codePoint >= 0)

  private[sgl] def codePointLength(codePoint: Int): Int = if(codePoint >= 0x10000) 2 else 1
}

/** What a font measures at size 1, the same on every platform. */
private[sgl] trait FontMetrics {
  def ascent: Float = { AbstractMethodBody[Float]() }.ensuring(res => 0f <= res && res <= 1e6f)
  def descent: Float = { AbstractMethodBody[Float]() }.ensuring(res => 0f <= res && res <= 1e6f)
  def lineHeight: Float = { AbstractMethodBody[Float]() }.ensuring(height => 0f < height && height <= 1e6f)

  /** How far a code point moves the pen, or a negative number if the font does not have it. */
  def advance(codePoint: Int): Float
}

/** Turns the glyphs of one font into pixels. This is all that a platform
  * implements to draw text with OpenGL: measures are not asked to it.
  */
private[sgl] trait GlyphRasterizer {
  /** The only pixel size it has glyphs at, if it cannot scale them. */
  @pure
  def fixedPixelSize: Option[Int] = { None: Option[Int] }.ensuring(res => res.forall(_ > 0))

  /** The glyph of a code point of the font, for an em square of that many
    * pixels, without hinting. A glyph that draws nothing, such as a space, has
    * no width or no height.
    */
  def rasterize(codePoint: Int, pixelSize: Int): GlyphBitmap = {
    StaticChecks.require(codePoint >= 0 && pixelSize > 0)
    AbstractMethodBody[GlyphBitmap]()
  }

  def close(): Unit = {}
}

/** The pixels of a glyph: how opaque each is, in rows from the top.
  *
  * `left` and `top` go from the pen, on the baseline, to the top left pixel,
  * with y pointing down: `top` is negative for what starts above the baseline.
  */
private[sgl] final class GlyphBitmap(
    val width: Int,
    val height: Int,
    val alpha: Array[Byte],
    val left: Float,
    val top: Float
) {
  require(width >= 0 && height >= 0 && alpha.length >= width * height, "A glyph needs a pixel for each of its points")
}

private[sgl] object GlyphBitmap {
  val Empty: GlyphBitmap = new GlyphBitmap(0, 0, new Array[Byte](0), 0f, 0f)
}
