package sgl
package metal

import _root_.sgl.util.Loader

import scalanative.unsafe._

/** Draws the glyphs of fonts with Core Text. */
trait MetalFontProvider extends FontProvider {
  this: SystemProvider =>

  private[sgl] override def loadGlyphRasterizer(font: Array[Byte]): Loader[GlyphRasterizer] = {
    val opened = if(font.isEmpty) null else MetalBridge.sgl_font_open(font.at(0), font.length)
    if(opened == null) Loader.failed(new IllegalArgumentException("Core Text cannot read the font"))
    else Loader.successful(new CoreTextGlyphRasterizer(opened))
  }
}

private final class CoreTextGlyphRasterizer(private var font: Ptr[Byte]) extends GlyphRasterizer {
  override def rasterize(codePoint: Int, pixelSize: Int): GlyphBitmap = {
    if(font == null) throw new IllegalStateException("The font has been closed")
    val box = stackalloc[CInt](4)
    if(MetalBridge.sgl_font_measure(font, codePoint, pixelSize, box) == 0) GlyphBitmap.Empty
    else {
      val width = box(0)
      val height = box(1)
      val alpha = new Array[Byte](width * height)
      MetalBridge.sgl_font_draw(font, codePoint, pixelSize, box, alpha.at(0))
      new GlyphBitmap(width, height, alpha, box(2).toFloat, box(3).toFloat)
    }
  }

  override def close(): Unit = if(font != null) {
    MetalBridge.sgl_font_close(font)
    font = null
  }
}
