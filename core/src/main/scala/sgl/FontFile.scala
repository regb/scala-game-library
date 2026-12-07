package sgl

/** Reads what a TrueType or OpenType font file says of its measures: which
  * characters it has, how far each moves the pen, and its line metrics.
  *
  * Only the tables for this are read: `head`, `hhea`, `maxp`, `hmtx` and
  * `cmap`. Glyph outlines are left to the platform, which draws them.
  */
private[sgl] object FontFile {

  /** The measures of a font file, at size 1. Fails with an
    * `IllegalArgumentException` for what is not a font this can read.
    */
  def read(bytes: Array[Byte]): FontMetrics =
    try new Reader(bytes).metrics()
    catch {
      case _: IndexOutOfBoundsException => throw new IllegalArgumentException("The font file is cut short or damaged")
    }

  private final class Reader(bytes: Array[Byte]) {
    private def u8(offset: Int): Int = bytes(offset) & 0xff
    private def u16(offset: Int): Int = (u8(offset) << 8) | u8(offset + 1)
    private def s16(offset: Int): Int = u16(offset).toShort.toInt
    // Offsets and code points all fit in 31 bits in a file that an array can hold.
    private def u32(offset: Int): Int = {
      val value = (u16(offset).toLong << 16) | u16(offset + 2).toLong
      if(value > Int.MaxValue) throw new IllegalArgumentException("The font file has an offset out of range")
      value.toInt
    }
    private def tag(offset: Int): String = new String(Array(u8(offset).toChar, u8(offset + 1).toChar, u8(offset + 2).toChar, u8(offset + 3).toChar))

    private def table(name: String, required: Boolean = true): Int = {
      val count = u16(4)
      var index = 0
      while(index < count) {
        val record = 12 + 16 * index
        if(tag(record) == name) return u32(record + 8)
        index += 1
      }
      if(required) throw new IllegalArgumentException(s"The font file has no $name table")
      -1
    }

    def metrics(): FontMetrics = {
      if(bytes.length < 12) throw new IllegalArgumentException("The font file is cut short or damaged")
      tag(0) match {
        case "ttcf" => throw new IllegalArgumentException("Font collections (.ttc) are not supported: use a file with one font")
        case "wOFF" | "wOF2" => throw new IllegalArgumentException("Compressed web fonts (.woff, .woff2) are not supported: use the .ttf or .otf file")
        case "OTTO" | "true" | "\u0000\u0001\u0000\u0000" => ()
        case _ => throw new IllegalArgumentException("Not a TrueType or OpenType font file")
      }

      val unitsPerEm = u16(table("head") + 18)
      if(unitsPerEm == 0) throw new IllegalArgumentException("The font file has no units per em")
      val units = unitsPerEm.toFloat

      val hhea = table("hhea")
      var ascender = s16(hhea + 4)
      var descender = s16(hhea + 6)
      var lineGap = s16(hhea + 8)
      if(ascender == 0 && descender == 0) {
        // Some fonts only say it there.
        val os2 = table("OS/2", required = false)
        if(os2 >= 0) {
          ascender = s16(os2 + 68)
          descender = s16(os2 + 70)
          lineGap = s16(os2 + 72)
        }
      }
      val advanceCount = u16(hhea + 34)
      val glyphCount = u16(table("maxp") + 4)
      val hmtx = table("hmtx")
      if(advanceCount == 0) throw new IllegalArgumentException("The font file has no advances")

      val characters = characterMap(table("cmap"))

      val fontAscent = ascender / units
      val fontDescent = -descender / units
      val fontLineHeight = (ascender - descender + lineGap) / units
      new FontMetrics {
        override val ascent: Float = fontAscent
        override val descent: Float = fontDescent
        override val lineHeight: Float = fontLineHeight
        override def advance(codePoint: Int): Float = {
          val glyph = if(codePoint < 0) 0 else characters(codePoint)
          if(glyph <= 0 || glyph >= glyphCount) -1f
          else u16(hmtx + 4 * scala.math.min(glyph, advanceCount - 1)) / units
        }
      }
    }

    /** From a code point to its glyph, 0 being none. */
    private def characterMap(cmap: Int): Int => Int = {
      val count = u16(cmap + 2)
      // The best subtable: all of Unicode before its first 65536 characters,
      // and Unicode before a font's own symbols.
      var best = -1
      var bestRank = 0
      var index = 0
      while(index < count) {
        val record = cmap + 4 + 8 * index
        val platform = u16(record)
        val encoding = u16(record + 2)
        val subtable = cmap + u32(record + 4)
        val format = u16(subtable)
        val unicode = platform == 0 || (platform == 3 && (encoding == 1 || encoding == 10))
        val rank =
          if(format == 12 && unicode) 4
          else if(format == 4 && unicode) 3
          else if(format == 4 && platform == 3 && encoding == 0) 1
          else 0
        if(rank > bestRank) {
          best = subtable
          bestRank = rank
        }
        index += 1
      }
      if(best < 0) throw new IllegalArgumentException("The font file has no Unicode character map")
      if(u16(best) == 12) groups(best) else segments(best)
    }

    // Format 4: segments of the first 65536 code points.
    private def segments(subtable: Int): Int => Int = {
      val count = u16(subtable + 6) / 2
      val ends = subtable + 14
      val starts = ends + 2 * count + 2
      val deltas = starts + 2 * count
      val rangeOffsets = deltas + 2 * count
      codePoint => {
        if(codePoint > 0xffff) 0
        else {
          // The first segment that ends at or after the code point.
          var low = 0
          var high = count - 1
          while(low < high) {
            val middle = (low + high) >>> 1
            if(u16(ends + 2 * middle) < codePoint) low = middle + 1 else high = middle
          }
          if(count == 0 || u16(ends + 2 * low) < codePoint || u16(starts + 2 * low) > codePoint) 0
          else {
            val delta = u16(deltas + 2 * low)
            val rangeOffset = u16(rangeOffsets + 2 * low)
            if(rangeOffset == 0) (codePoint + delta) & 0xffff
            else {
              val glyph = u16(rangeOffsets + 2 * low + rangeOffset + 2 * (codePoint - u16(starts + 2 * low)))
              if(glyph == 0) 0 else (glyph + delta) & 0xffff
            }
          }
        }
      }
    }

    // Format 12: groups of consecutive code points, over all of Unicode.
    private def groups(subtable: Int): Int => Int = {
      val count = u32(subtable + 12)
      val first = subtable + 16
      codePoint => {
        var low = 0
        var high = count - 1
        var glyph = 0
        while(low <= high) {
          val middle = (low + high) >>> 1
          val group = first + 12 * middle
          if(u32(group + 4) < codePoint) low = middle + 1
          else if(u32(group) > codePoint) high = middle - 1
          else {
            glyph = u32(group + 8) + (codePoint - u32(group))
            low = high + 1
          }
        }
        glyph
      }
    }
  }
}
