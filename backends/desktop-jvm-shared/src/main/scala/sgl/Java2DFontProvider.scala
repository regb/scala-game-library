package sgl

import sgl.util.Loader

import java.awt.{Color, RenderingHints}
import java.awt.font.FontRenderContext
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import scala.util.control.NonFatal

/** Draws the glyphs of fonts with Java2D, the font renderer of the JVM. */
trait Java2DFontProvider extends FontProvider {
  this: SystemProvider =>

  private[sgl] override def loadGlyphRasterizer(font: Array[Byte]): Loader[GlyphRasterizer] =
    try Loader.successful(new Java2DGlyphRasterizer(java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, new ByteArrayInputStream(font))))
    catch { case NonFatal(cause) => Loader.failed(cause) }
}

private[sgl] final class Java2DGlyphRasterizer(val font: java.awt.Font) extends GlyphRasterizer {
  // Antialiased, and with fractional metrics: glyphs are not fitted to the pixel grid.
  private val context = new FontRenderContext(null, true, true)
  private var sized: java.awt.Font = font
  private var sizedAt = 0

  override def rasterize(codePoint: Int, pixelSize: Int): GlyphBitmap = synchronized {
    if(sizedAt != pixelSize) {
      sized = font.deriveFont(pixelSize.toFloat)
      sizedAt = pixelSize
    }
    val vector = sized.createGlyphVector(context, Character.toChars(codePoint))
    val bounds = vector.getPixelBounds(context, 0f, 0f)
    if(bounds.width <= 0 || bounds.height <= 0) GlyphBitmap.Empty
    else {
      // A pixel more on each side, for what antialiasing adds.
      val left = bounds.x - 1
      val top = bounds.y - 1
      val width = bounds.width + 2
      val height = bounds.height + 2
      val image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
      val graphics = image.createGraphics()
      graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
      graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
      graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
      graphics.setColor(Color.WHITE)
      graphics.drawGlyphVector(vector, -left.toFloat, -top.toFloat)
      graphics.dispose()

      val pixels = image.getRGB(0, 0, width, height, null, 0, width)
      val alpha = new Array[Byte](width * height)
      var index = 0
      while(index < alpha.length) {
        alpha(index) = (pixels(index) >>> 24).toByte
        index += 1
      }
      new GlyphBitmap(width, height, alpha, left.toFloat, top.toFloat)
    }
  }
}
