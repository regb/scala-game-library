package sgl
package native

import _root_.sgl.util.Loader

import scalanative.unsafe._
import scalanative.unsigned._
import scalanative.libc.stdlib

@extern
@link("freetype")
private object FreeType {
  def FT_Init_FreeType(library: Ptr[Ptr[Byte]]): CInt = extern
  def FT_New_Memory_Face(library: Ptr[Byte], base: Ptr[Byte], size: CLong, faceIndex: CLong, face: Ptr[Ptr[Byte]]): CInt = extern
  def FT_Set_Pixel_Sizes(face: Ptr[Byte], width: CUnsignedInt, height: CUnsignedInt): CInt = extern
  def FT_Load_Char(face: Ptr[Byte], character: CUnsignedLong, flags: CInt): CInt = extern
  def FT_Done_Face(face: Ptr[Byte]): CInt = extern
}

/** Draws the glyphs of fonts with FreeType, the font renderer of Linux. */
trait NativeFontProvider extends FontProvider {
  this: SystemProvider =>

  private[sgl] override def loadGlyphRasterizer(font: Array[Byte]): Loader[GlyphRasterizer] =
    try Loader.successful(new FreeTypeGlyphRasterizer(font))
    catch { case cause: IllegalArgumentException => Loader.failed(cause) }
}

private object FreeTypeGlyphRasterizer {
  // One library for the program, which lives as long as it does.
  lazy val library: Ptr[Byte] = {
    val result = stackalloc[Ptr[Byte]]()
    if(FreeType.FT_Init_FreeType(result) != 0) throw new IllegalStateException("FreeType could not start")
    !result
  }

  // Glyphs as 8-bit coverage, from their outlines and not fitted to the pixel
  // grid: FT_LOAD_RENDER, FT_LOAD_NO_HINTING and FT_LOAD_NO_BITMAP.
  val LoadFlags: CInt = 4 | 2 | 8

  // Where FreeType keeps what is read here, in its public structures on a
  // 64-bit system: FT_FaceRec.glyph, then in FT_GlyphSlotRec the rows, width,
  // pitch and buffer of bitmap, and bitmap_left and bitmap_top.
  val FaceGlyph = 152
  val GlyphRows = 152
  val GlyphWidth = 156
  val GlyphPitch = 160
  val GlyphBuffer = 168
  val GlyphLeft = 192
  val GlyphTop = 196
}

private final class FreeTypeGlyphRasterizer(font: Array[Byte]) extends GlyphRasterizer {
  import FreeTypeGlyphRasterizer._

  // FreeType reads the file from this memory for as long as the face lives.
  private val memory: Ptr[Byte] = stdlib.malloc(font.length.toCSize)
  private var face: Ptr[Byte] = null
  private var sizedAt = 0

  {
    var index = 0
    while(index < font.length) {
      memory(index) = font(index)
      index += 1
    }
    val result = stackalloc[Ptr[Byte]]()
    val error = FreeType.FT_New_Memory_Face(library, memory, font.length.toCSSize, 0.toCSSize, result)
    if(error != 0) {
      stdlib.free(memory)
      throw new IllegalArgumentException("FreeType cannot read the font: error " + error)
    }
    face = !result
  }

  override def rasterize(codePoint: Int, pixelSize: Int): GlyphBitmap = {
    if(face == null) throw new IllegalStateException("The font has been closed")
    if(sizedAt != pixelSize) {
      if(FreeType.FT_Set_Pixel_Sizes(face, 0.toUInt, pixelSize.toUInt) != 0) return GlyphBitmap.Empty
      sizedAt = pixelSize
    }
    if(FreeType.FT_Load_Char(face, codePoint.toCSize, LoadFlags) != 0) return GlyphBitmap.Empty

    val glyph = !(face + FaceGlyph).asInstanceOf[Ptr[Ptr[Byte]]]
    val rows = (!(glyph + GlyphRows).asInstanceOf[Ptr[CUnsignedInt]]).toInt
    val width = (!(glyph + GlyphWidth).asInstanceOf[Ptr[CUnsignedInt]]).toInt
    val pitch = !(glyph + GlyphPitch).asInstanceOf[Ptr[CInt]]
    val buffer = !(glyph + GlyphBuffer).asInstanceOf[Ptr[Ptr[Byte]]]
    val left = !(glyph + GlyphLeft).asInstanceOf[Ptr[CInt]]
    val top = !(glyph + GlyphTop).asInstanceOf[Ptr[CInt]]
    if(rows <= 0 || width <= 0 || buffer == null) GlyphBitmap.Empty
    else {
      val alpha = new Array[Byte](width * rows)
      var row = 0
      while(row < rows) {
        // Rows go down in memory when the pitch is positive, up otherwise.
        val source = if(pitch >= 0) buffer + row * pitch else buffer + (rows - 1 - row) * -pitch
        var column = 0
        while(column < width) {
          alpha(row * width + column) = source(column)
          column += 1
        }
        row += 1
      }
      // bitmap_top is how far above the baseline the first row is.
      new GlyphBitmap(width, rows, alpha, left.toFloat, -top.toFloat)
    }
  }

  override def close(): Unit = if(face != null) {
    val _ = FreeType.FT_Done_Face(face)
    face = null
    stdlib.free(memory)
  }
}
