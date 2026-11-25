package sgl

import scala.collection.mutable

/** A font as a picture of its glyphs and where each of them is.
  *
  * The picture and the description are made from a font file by
  * `tools/font-atlas-generator/GenerateBitmapFont.java`, for the characters a
  * game needs. That is how text gets another look than the font built into SGL,
  * or scripts that it does not have.
  *
  * @param size the size of the glyphs in the picture, in pixels
  */
final class BitmapFont(
    val size: Float,
    val ascent: Float,
    val lineHeight: Float,
    val atlasWidth: Int,
    val atlasHeight: Int,
    glyphs: Map[Int, BitmapFont.Glyph]
) {
  private val ascii: Array[BitmapFont.Glyph] = Array.tabulate(128)(c => glyphs.getOrElse(c, null))
  private val fallback: Option[BitmapFont.Glyph] = glyphs.get('?'.toInt)

  def has(codePoint: Int): Boolean = find(codePoint) != null

  /** The glyph of a character, that of a question mark if it has none, or null. */
  def glyph(codePoint: Int): BitmapFont.Glyph = {
    val found = find(codePoint)
    if(found != null) found else fallback.orNull
  }
  private def find(codePoint: Int): BitmapFont.Glyph =
    if(codePoint >= 0 && codePoint < 128) ascii(codePoint) else glyphs.getOrElse(codePoint, null)

  /** How wide a text is at some size. */
  def width(text: String, at: Float): Float = {
    var total = 0f
    var i = 0
    while(i < text.length) {
      val codePoint = text.codePointAt(i)
      val g = glyph(codePoint)
      if(g != null) total += g.advance
      i += Character.charCount(codePoint)
    }
    total * at / size
  }
}

object BitmapFont {
  final case class Glyph(x: Int, y: Int, width: Int, height: Int, bearingX: Float, bearingY: Float, advance: Float)

  /** Reads a description: a line "size ascent lineHeight atlasWidth atlasHeight",
    * then a line for each glyph, "codePoint x y width height bearingX bearingY advance".
    */
  def parse(lines: Iterable[String]): BitmapFont = {
    val rows = lines.iterator.map(_.trim).filter(_.nonEmpty).map(_.split(' ')).toVector
    require(rows.nonEmpty && rows.head.length == 5, "Not the description of a bitmap font")
    val head = rows.head
    val glyphs = mutable.HashMap.empty[Int, Glyph]
    rows.tail.foreach { r =>
      glyphs(r(0).toInt) = Glyph(r(1).toInt, r(2).toInt, r(3).toInt, r(4).toInt, r(5).toFloat, r(6).toFloat, r(7).toFloat)
    }
    new BitmapFont(head(0).toFloat, head(1).toFloat, head(2).toFloat, head(3).toInt, head(4).toInt, glyphs.toMap)
  }
}
