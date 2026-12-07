package sgl

import org.scalatest.funsuite.AnyFunSuite

import scala.collection.mutable

class FontFaceSuite extends AnyFunSuite {
  /** A font of the letters a to z, each half as wide as the size, drawn as full squares. */
  private final class Squares(fixed: Option[Int] = None) extends GlyphRasterizer {
    val asked = mutable.ArrayBuffer.empty[(Int, Int)]
    var closed = false
    override def fixedPixelSize: Option[Int] = fixed
    override def rasterize(codePoint: Int, pixelSize: Int): GlyphBitmap = {
      asked += ((codePoint, pixelSize))
      if(codePoint == ' '.toInt) GlyphBitmap.Empty
      else new GlyphBitmap(pixelSize / 2, pixelSize, Array.fill(pixelSize / 2 * pixelSize)(-1: Byte), 0f, -pixelSize.toFloat)
    }
    override def close(): Unit = closed = true
  }
  private val metrics = new FontMetrics {
    override def ascent: Float = 0.75f
    override def descent: Float = 0.25f
    override def lineHeight: Float = 1.25f
    override def advance(codePoint: Int): Float =
      if((codePoint >= 'a'.toInt && codePoint <= 'z'.toInt) || codePoint == ' '.toInt || codePoint == '?'.toInt) 0.5f else -1f
  }

  private final class Pages {
    var next = 0
    val created = mutable.ArrayBuffer.empty[(Int, Int)]
    val uploads = mutable.ArrayBuffer.empty[(Int, Int, Int, Int, Int)]
    val deleted = mutable.ArrayBuffer.empty[Int]
    val cache = new GlyphCache[Int](
      size => { next += 1; created += ((next, size)); next },
      (page, x, y, width, height, rgba) => {
        assert(rgba.length == width * height * 4)
        uploads += ((page, x, y, width, height))
      },
      page => deleted += page,
      4096
    )
  }

  test("measures are linear in the size") {
    val font = new FontFace(metrics, new Squares)
    assert(font.width("abc", 10f) == 15f)
    assert(font.width("abc", 20f) == 30f)
    assert(font.lineHeight(8f) == 10f)
    assert(font.ascent(8f) == 6f)
    assert(font.advance('a'.toInt, 3f) == 1.5f)
  }

  test("a character the font lacks is measured and drawn as its question mark") {
    val rasterizer = new Squares
    val font = new FontFace(metrics, rasterizer)
    assert(!font.has('A'.toInt))
    assert(font.has('a'.toInt))
    assert(font.width("aAa", 10f) == 15f)
    assert(font.width("a😀", 10f) == 10f, "one character outside of the first plane")

    val pages = new Pages
    val glyphs = pages.cache.face(font)
    glyphs.glyph('A'.toInt, 10)
    glyphs.glyph(0x1f600, 10)
    assert(rasterizer.asked.toVector == Vector(('?'.toInt, 10)), "asked once, and never for what the font lacks")
  }

  test("the built-in fonts measure as before, and are never closed") {
    val font = FontFace.default()
    assert(font.width("Hello", 48f) == PortableFont.measure("Hello", PortableFont.face(false), 48))
    assert(font.has('A'.toInt) && !font.has(0x4e2d))
    font.close()
    assert(!font.isClosed)
    assert(FontFace.default() eq font)
    assert(FontFace.default(bold = true) ne font)
  }

  test("a glyph is rasterized once for a size, and packed next to the others") {
    val rasterizer = new Squares
    val font = new FontFace(metrics, rasterizer)
    val pages = new Pages
    val glyphs = pages.cache.face(font)

    val a = glyphs.glyph('a'.toInt, 20)
    val b = glyphs.glyph('b'.toInt, 20)
    assert(glyphs.glyph('a'.toInt, 20) eq a)
    assert(rasterizer.asked.size == 2)
    assert(pages.created.toVector == Vector((1, 512)))
    assert(pages.uploads.toVector == Vector((1, 1, 1, 10, 20), (1, 12, 1, 10, 20)), "a transparent pixel between them")
    assert(a.texture.contains(1) && a.width == 10 && a.height == 20 && a.top == -20f)
    assert(a.u0 == 1f / 512 && a.u1 == 11f / 512 && b.u0 == 12f / 512)

    val space = glyphs.glyph(' '.toInt, 20)
    assert(space.width == 0)
    assert(pages.uploads.size == 2)

    // Another size is other glyphs.
    assert(glyphs.glyph('a'.toInt, 21) ne a)
    assert(rasterizer.asked.last == (('a'.toInt, 21)))
  }

  test("sizes are rounded up to steps, and a font of one size always uses it") {
    assert(GlyphCache.stepped(0.2f) == 1)
    assert(GlyphCache.stepped(11.2f) == 12)
    assert(GlyphCache.stepped(24f) == 24)
    assert(GlyphCache.stepped(24.5f) == 28)
    assert(GlyphCache.stepped(64f) == 64)
    assert(GlyphCache.stepped(65f) == 72)
    assert(GlyphCache.stepped(130f) == 144)
    assert(GlyphCache.stepped(1000f) == 256)

    val pages = new Pages
    assert(pages.cache.face(new FontFace(metrics, new Squares)).glyph('a'.toInt, 13.5f).size == 14)
    assert(pages.cache.face(new FontFace(metrics, new Squares(Some(48)))).glyph('a'.toInt, 13.5f).size == 48)
    assert(pages.cache.face(FontFace.default()).glyph('a'.toInt, 200f).size == 48)
  }

  test("a text whose size keeps changing fills a bounded number of pages") {
    val font = new FontFace(metrics, new Squares)
    val pages = new Pages
    val glyphs = pages.cache.face(font)
    // A zoom through every size, with 20 different letters, each a full
    // square: more than the glyphs of a real font cover.
    var size = 1f
    while(size <= 300f) {
      ('a' to 't').foreach(c => glyphs.glyph(c.toInt, size))
      size += 0.37f
    }
    val megabytes = pages.created.map { case (_, side) => side.toLong * side * 4 }.sum / (1024.0 * 1024.0)
    info(f"${pages.created.size} pages, $megabytes%.1f MB")
    assert(megabytes < 32.0)
  }

  /** A font of some characters only, each `wide` wide, that says which it drew. */
  private def only(has: Int => Boolean, wide: Float, up: Float = 0.75f): (FontFace, Squares) = {
    val rasterizer = new Squares
    val font = new FontFace(new FontMetrics {
      override def ascent: Float = up
      override def descent: Float = 0.25f
      override def lineHeight: Float = up + 0.5f
      override def advance(codePoint: Int): Float = if(has(codePoint)) wide else -1f
    }, rasterizer)
    (font, rasterizer)
  }

  test("a character is measured and drawn with the first font that has it") {
    val (latin, latinDrawn) = only(c => c >= 'a'.toInt && c <= 'z'.toInt, 0.5f)
    val (greek, greekDrawn) = only(c => c == 'a'.toInt || c == 0x3b1 || c == '?'.toInt, 1f, up = 1f)
    val (other, otherDrawn) = only(c => c == 0x3b1 || c == 0x4e2d, 2f)
    val font = latin.withFallbacks(greek, other)

    assert(font.has('a'.toInt) && font.has(0x3b1) && font.has(0x4e2d) && !font.has('A'.toInt))
    assert(!latin.has(0x3b1), "the font itself is as it was")
    assert(font.advance('a'.toInt, 10f) == 5f, "its own, before the one of a fallback")
    assert(font.advance(0x3b1, 10f) == 10f)
    assert(font.width("aα中", 10f) == 35f)
    assert(font.width("aAa", 10f) == 20f, "the question mark of the first that has one")
    assert(font.ascent(10f) == 7.5f && font.lineHeight(10f) == 12.5f, "the lines of the first font")

    val pages = new Pages
    val glyphs = pages.cache.face(font)
    "aα中A".foreach(c => glyphs.glyph(c.toInt, 20f))
    assert(latinDrawn.asked.toVector == Vector(('a'.toInt, 20)))
    assert(greekDrawn.asked.toVector == Vector((0x3b1, 20), ('?'.toInt, 20)))
    assert(otherDrawn.asked.toVector == Vector((0x4e2d, 20)))

    // The glyphs of a font are the same ones with and without fallbacks.
    assert(pages.cache.face(latin).glyph('a'.toInt, 20f) eq glyphs.glyph('a'.toInt, 20f))
    assert(latinDrawn.asked.size == 1)
  }

  test("fallbacks are flattened, asked once, and can be the built-in font at its own size") {
    val (latin, _) = only(c => c == 0x3b1, 0.5f)
    val (greek, _) = only(c => c == 0x3b2, 0.5f)
    assert(latin.withFallbacks() eq latin)
    val both = latin.withFallbacks(greek)
    assert(latin.withFallbacks(greek) eq both)
    val all = both.withFallbacks(FontFace.default())
    assert(all.members.toVector == Vector(latin, greek, FontFace.default()))
    assert(scala.math.abs(all.width("αβa", 10f) - (10f + FontFace.default().width("a", 10f))) < 0.001f)

    val pages = new Pages
    val glyphs = pages.cache.face(all)
    assert(glyphs.glyph(0x3b1, 30f).size == 32)
    assert(glyphs.glyph('a'.toInt, 30f).size == 48)
    assert(glyphs.glyph(0x4e2d, 30f).size == 48, "the fallback character of the first that has one")
  }

  test("a font with fallbacks holds nothing, and goes with any of its fonts") {
    val (latin, latinDrawn) = only(c => c == 'a'.toInt, 0.5f)
    val (greek, greekDrawn) = only(c => c == 0x3b1, 0.5f)
    val font = latin.withFallbacks(greek)
    val pages = new Pages
    pages.cache.face(font).glyph('a'.toInt, 20f)
    pages.cache.face(font).glyph(0x3b1, 20f)
    assert(pages.created.size == 2)

    font.close()
    assert(!font.isClosed && !latinDrawn.closed && !greekDrawn.closed)
    greek.close()
    assert(font.isClosed && !latin.isClosed)
    pages.cache.releaseClosed()
    assert(pages.deleted.toVector == Vector(2))
    intercept[IllegalStateException](pages.cache.face(font))
    assert(pages.cache.face(latin).glyph('a'.toInt, 20f).texture.contains(1))
    assert(font.width("aα", 10f) == 10f, "it can still be measured")

    // A font does not keep those made with fonts that were closed since.
    for(_ <- 0 until 5) {
      val (visit, _) = only(c => c == 0x3b1, 0.5f)
      assert(latin.withFallbacks(visit).has(0x3b1))
      visit.close()
    }
    assert(latin.withFallbacks() eq latin)
    assert(latin.keptFallbacks == 0)
  }

  test("rows and pages fill up, large glyphs in larger pages") {
    val font = new FontFace(metrics, new Squares)
    val pages = new Pages
    val glyphs = pages.cache.face(font)
    // 60 by 120 pixels each: 8 in a row of 512, 4 rows in a page.
    val drawn = ('a' to 'z').map(c => glyphs.glyph(c.toInt, 120)) ++ ('a' to 'j').map(c => glyphs.glyph(c.toInt, 121))
    assert(pages.created.forall(_._2 == 1024))
    val small = ('a' to 'z').map(c => glyphs.glyph(c.toInt, 64)) ++ ('a' to 'z').map(c => glyphs.glyph(c.toInt, 60))
    assert(pages.created.exists(_._2 == 512))
    // Nothing overlaps within a page.
    val rectangles = pages.uploads.toVector
    for(i <- rectangles.indices; j <- 0 until i) {
      val (pageA, xa, ya, wa, ha) = rectangles(i)
      val (pageB, xb, yb, wb, hb) = rectangles(j)
      assert(pageA != pageB || xa >= xb + wb + 1 || xb >= xa + wa + 1 || ya >= yb + hb + 1 || yb >= ya + ha + 1)
    }
    assert(rectangles.forall { case (page, x, y, w, h) =>
      val size = pages.created.find(_._1 == page).get._2
      x >= 1 && y >= 1 && x + w + 1 <= size && y + h + 1 <= size
    })
    assert(pages.cache.pageCount == pages.created.size)
    assert(drawn.size + small.size == rectangles.size)
  }

  test("closing a font frees its pages between two frames, and it cannot be drawn anymore") {
    val rasterizer = new Squares
    val font = new FontFace(metrics, rasterizer)
    val other = new FontFace(metrics, new Squares)
    val pages = new Pages
    pages.cache.face(font).glyph('a'.toInt, 20)
    pages.cache.face(other).glyph('a'.toInt, 20)
    assert(pages.created.size == 2, "a font has its own pages")

    pages.cache.releaseClosed()
    assert(pages.deleted.isEmpty)
    font.close()
    assert(rasterizer.closed && font.isClosed)
    assert(pages.deleted.isEmpty, "not while a frame may still draw from them")
    pages.cache.releaseClosed()
    assert(pages.deleted.toVector == Vector(1))
    intercept[IllegalStateException](pages.cache.face(font))
    assert(font.width("abc", 10f) == 15f, "it can still be measured")

    pages.cache.dispose()
    assert(pages.deleted.toVector == Vector(1, 2))
  }
}
