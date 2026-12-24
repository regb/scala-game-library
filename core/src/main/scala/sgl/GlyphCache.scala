package sgl

import stainless.lang.{forall, BooleanDecorations, Function1Specs, Function6Specs}
import stainless.lang.StaticChecks._
import scala.collection.mutable

/** Glyphs on the GPU: each is rasterized the first time it is drawn at a size,
  * and packed into a texture of its font, a page, to be drawn from there.
  *
  * Pages are white, with the glyph as alpha, so a glyph takes any color as a
  * tint. Each font has its own pages, which go away when the font is closed.
  * Nothing else is ever taken out, so what was drawn stays valid, in a drawing
  * kept on the GPU as well.
  *
  * `T` is a texture. `createPage` makes a transparent one of that width and
  * height, filtered linearly, and `upload` replaces a rectangle of it with RGBA
  * pixels: x, y, width, height.
  */
private[sgl] final class GlyphCache[T](
    createPage: Int => T,
    upload: (T, Int, Int, Int, Int, Array[Byte]) => Unit,
    deletePage: T => Unit,
    maxPageSize: Int
) {
  require(maxPageSize > 0)
  require(forall((size: Int) => (0 < size && size <= 1024) ==> createPage.pre(size)))
  require(forall((page: T, x: Int, y: Int, width: Int, height: Int, rgba: Array[Byte]) =>
    (x >= 0 && y >= 0 && 0 < width && width <= 1024 && 0 < height && height <= 1024 && rgba.length == width * height * 4) ==>
      upload.pre(page, x, y, width, height, rgba)))
  import GlyphCache._

  /** A glyph in a page. `width`, `height`, `left` and `top` are in pixels of
    * `size`, the size it was rasterized at: it is drawn scaled by the size of
    * the text over that one. Nothing is to be drawn if it has no width.
    */
  final class Glyph private[GlyphCache] (
      val texture: Option[T],
      val u0: Float, val v0: Float, val u1: Float, val v1: Float,
      val width: Int, val height: Int,
      val left: Float, val top: Float,
      val size: Int
  )

  private val nothing = new Glyph(None, 0f, 0f, 0f, 0f, 0, 0, 0f, 0f, 1)

  private final class Page(val texture: T, val size: Int) {
    require(0 < size && size <= 1024)
    val some: Option[T] = Some(texture)
    var x = Padding
    require(0 <= x && x <= 1024)
    var y = Padding
    require(0 <= y && y <= 1024)
    var rowHeight = 0
    require(0 <= rowHeight && rowHeight <= 1024)
  }

  /** The glyphs of a font as it is drawn with, fallbacks included. */
  final class Face private[GlyphCache] (val font: FontFace) {
    private val members: Array[FontPages] = font.members.map(member => pagesOf.getOrElseUpdate(member, new FontPages(member)))

    /** The glyph of a character of a text, to draw it over that many pixels. */
    def glyph(codePoint: Int, pixelSize: Float): Glyph = {
      require(codePoint >= 0)
      val member = font.memberFor(codePoint)
      if(member >= 0) members(member).glyph(codePoint, pixelSize)
      else members(font.fallbackMember).glyph(font.fallback, pixelSize)
    }
  }

  /** The glyphs of one font file, in its pages. */
  private final class FontPages(font: FontFace) {
    private val fixed: Int = font.rasterizer.fixedPixelSize.getOrElse(0)
    private val glyphs = mutable.LongMap.empty[Glyph]
    private val pages = mutable.ArrayBuffer.empty[Page]
    private val current = new Array[Page](2)

    def pageCountOf: Int = pages.size

    def glyph(codePoint: Int, pixelSize: Float): Glyph = {
      require(codePoint >= 0)
      // No text is drawn that large
      assume(pixelSize <= 1e9f)
      val rasterSize = if(fixed > 0) fixed else stepped(pixelSize)
      val key = (rasterSize.toLong << 32) | codePoint.toLong
      val known = glyphs.getOrNull(key)
      if(known != null) known
      else {
        val made = pack(font.rasterizer.rasterize(codePoint, rasterSize), rasterSize)
        glyphs(key) = made
        made
      }
    }

    private def pack(bitmap: GlyphBitmap, rasterSize: Int): Glyph = {
      val width = bitmap.width
      val height = bitmap.height
      // Glyphs are rasterized at 256 pixels at most
      assume(width <= 65536 && height <= 65536)
      if(width == 0 || height == 0) return nothing
      val pageSize = scala.math.min(if(rasterSize > SmallGlyphs) LargePage else SmallPage, maxPageSize)
      if(width + 2 * Padding > pageSize || height + 2 * Padding > pageSize) return nothing

      // Small and large glyphs each fill their own pages.
      val kind = if(rasterSize > SmallGlyphs) 1 else 0
      var page = current(kind)
      if(page != null && page.x + width + Padding > page.size) {
        page.x = Padding
        // The rows are within the page
        assume(page.y + page.rowHeight < page.size)
        page.y += page.rowHeight + Padding
        page.rowHeight = 0
      }
      if(page == null || page.y + height + Padding > page.size) {
        page = new Page(createPage(pageSize), pageSize)
        pages += page
        current(kind) = page
      }

      val rgba = new Array[Byte](width * height * 4)
      var index = 0
      while(index < width * height) {
        rgba(index * 4) = -1
        rgba(index * 4 + 1) = -1
        rgba(index * 4 + 2) = -1
        rgba(index * 4 + 3) = bitmap.alpha(index)
        index += 1
      }
      upload(page.texture, page.x, page.y, width, height, rgba)

      val size = page.size.toFloat
      val glyph = new Glyph(
        page.some,
        page.x / size, page.y / size, (page.x + width) / size, (page.y + height) / size,
        width, height, bitmap.left, bitmap.top, rasterSize
      )
      // Uploading adds nothing to the page
      assume(page.x + width + Padding <= page.size)
      page.x += width + Padding
      page.rowHeight = scala.math.max(page.rowHeight, height)
      glyph
    }

    def release(): Unit = {
      pages.foreach(page => deletePage(page.texture))
      pages.clear()
      glyphs.clear()
      current(0) = null
      current(1) = null
    }
  }

  private val faces = mutable.HashMap.empty[FontFace, Face]
  private val pagesOf = mutable.HashMap.empty[FontFace, FontPages]
  private var closedFacesSeen = FontFace.closedFaces

  /** The glyphs of a font, to ask once for a text. */
  def face(font: FontFace): Face = {
    if(font.isClosed) throw new IllegalStateException("The font has been closed")
    faces.getOrElseUpdate(font, new Face(font))
  }

  /** Frees the pages of the fonts closed since the last time. To call between
    * two frames, as nothing drawn from them may still be waiting.
    */
  def releaseClosed(): Unit = if(closedFacesSeen != FontFace.closedFaces) {
    closedFacesSeen = FontFace.closedFaces
    faces.keysIterator.filter(_.isClosed).toVector.foreach(faces.remove)
    pagesOf.keysIterator.filter(_.isClosed).toVector.foreach(font => pagesOf.remove(font).foreach(_.release()))
  }

  /** How many pages there are, over all fonts. */
  def pageCount: Int = pagesOf.valuesIterator.map(_.pageCountOf).sum

  /** Frees everything, when the OpenGL context goes away. */
  def dispose(): Unit = {
    pagesOf.valuesIterator.foreach(_.release())
    pagesOf.clear()
    faces.clear()
  }
}

private[sgl] object GlyphCache {
  /** Transparent pixels around each glyph, so that none shows in its neighbour when filtered. */
  val Padding = 1
  val SmallPage = 512
  val LargePage = 1024
  /** Glyphs rasterized larger than this go to large pages. */
  val SmallGlyphs = 64
  val LargestGlyphs = 256

  /** Sizes are rounded up to a step, so that a size or a zoom that is animated
    * rasterizes a few sizes and not every one: each pixel up to 24, then every
    * 4 up to 64, every 8 up to 128, and every 16 above. A glyph is so never
    * drawn more than an eighth smaller than it was made. Text larger than the
    * largest is drawn scaled up.
    */
  def stepped(pixelSize: Float): Int = {
    require(pixelSize <= 1e9f)
    val whole = scala.math.ceil(pixelSize.toDouble).toInt
    if(whole <= 1) 1
    else if(whole <= 24) whole
    else if(whole <= 64) (whole + 3) / 4 * 4
    else if(whole <= 128) (whole + 7) / 8 * 8
    else scala.math.min((whole + 15) / 16 * 16, LargestGlyphs)
  }.ensuring(size => size > 0)
}
