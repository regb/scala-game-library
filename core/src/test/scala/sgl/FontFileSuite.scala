package sgl

import org.scalatest.funsuite.AnyFunSuite

import java.nio.file.{Files, Paths}

class FontFileSuite extends AnyFunSuite {
  private def noto(bold: Boolean = false): Array[Byte] =
    Files.readAllBytes(Paths.get(s"third_party/fonts/noto-sans/NotoSans-${if(bold) "Bold" else "Regular"}.ttf"))

  test("the measures read from Noto Sans are those of the font built from it") {
    for(bold <- Vector(false, true)) {
      val read = FontFile.read(noto(bold))
      val builtIn = FontFace.default(bold)
      assert(math.abs(read.ascent - builtIn.ascent(1f)) < 0.001f)
      assert(math.abs(read.descent - builtIn.descent(1f)) < 0.001f)
      assert(math.abs(read.lineHeight - builtIn.lineHeight(1f)) < 0.001f)
      for(character <- "AZaz09 .,!?gjy@Éßø") {
        assert(math.abs(read.advance(character.toInt) - builtIn.advance(character.toInt, 1f)) < 0.001f, s"for $character")
      }
    }
  }

  test("a font says which characters it has") {
    val read = FontFile.read(noto())
    assert(read.advance('A'.toInt) > 0f)
    assert(read.advance(0x4e2d) < 0f, "Noto Sans has no Chinese")
    assert(read.advance(0x1f600) < 0f, "nor emoji")
    assert(read.advance(-1) < 0f)
  }

  test("what is not a font that can be read is refused, saying why") {
    assert(intercept[IllegalArgumentException](FontFile.read("not a font at all".getBytes("UTF-8"))).getMessage.contains("Not a TrueType"))
    assert(intercept[IllegalArgumentException](FontFile.read("wOF2............".getBytes("UTF-8"))).getMessage.contains(".woff"))
    assert(intercept[IllegalArgumentException](FontFile.read("ttcf............".getBytes("UTF-8"))).getMessage.contains(".ttc"))
    assert(intercept[IllegalArgumentException](FontFile.read(noto().take(2000))).getMessage.contains("cut short"))
    intercept[IllegalArgumentException](FontFile.read(Array[Byte](0, 1)))
  }
}
