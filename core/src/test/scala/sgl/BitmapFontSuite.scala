package sgl

import org.scalatest.funsuite.AnyFunSuite

class BitmapFontSuite extends AnyFunSuite {
  private val font = BitmapFont.parse(Seq(
    "20 16 24 64 32",
    "65 1 1 12 14 0 -14 13",
    "63 15 1 9 14 1 -14 10",
    "",
    "128578 25 1 18 18 0 -16 20"
  ))

  test("a description gives the metrics and the glyphs") {
    assert((font.size, font.ascent, font.lineHeight, font.atlasWidth, font.atlasHeight) == (20f, 16f, 24f, 64, 32))
    assert(font.glyph('A') == BitmapFont.Glyph(1, 1, 12, 14, 0f, -14f, 13f))
    assert(font.has(128578) && !font.has('B'))
  }

  test("characters it does not have are question marks") {
    assert(font.glyph('B') == font.glyph('?'))
  }

  test("widths are at the size asked for, characters outside of the basic plane included") {
    assert(font.width("A?", 20f) == 23f)
    assert(font.width("A🙂", 10f) == 16.5f)
  }

  test("what is not a description is refused") {
    assertThrows[IllegalArgumentException](BitmapFont.parse(Seq("not a font")))
  }
}
