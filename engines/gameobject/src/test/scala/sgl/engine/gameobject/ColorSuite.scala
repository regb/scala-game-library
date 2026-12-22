package sgl.engine.gameobject

import org.scalatest.funsuite.AnyFunSuite

class ColorSuite extends AnyFunSuite {
  private def close(a: Color, b: Color): Boolean =
    Seq(a.red - b.red, a.green - b.green, a.blue - b.blue, a.alpha - b.alpha).forall(d => scala.math.abs(d) < 1e-6f)

  test("a color from 0xRRGGBB is opaque unless given an alpha") {
    assert(close(Color.hex(0xff8000), Color(1f, 128f / 255f, 0f, 1f)))
    assert(close(Color.hex(0x000000), Color.Black))
    assert(close(Color.hex(0xffffff, 0.5f), Color(1f, 1f, 1f, 0.5f)))
    assert(close(Color.hex(0x7f102030), Color.hex(0x102030)), "what is above the color is ignored")
  }

  test("r, g, b and a are the components") {
    val color = Color(0.1f, 0.2f, 0.3f, 0.4f)
    assert((color.r, color.g, color.b, color.a) === (0.1f, 0.2f, 0.3f, 0.4f))
  }

  test("a color from 0xAARRGGBB takes its alpha from the highest byte") {
    assert(close(Color.argb(0x80ff8000), Color(1f, 128f / 255f, 0f, 128f / 255f)))
    assert(close(Color.argb(0xff000000), Color.Black))
    assert(close(Color.argb(0x00ffffff), Color(1f, 1f, 1f, 0f)))
    assert(close(Color.argb(0xffffffff), Color.White), "a negative Int is a color like any other")
  }
}
