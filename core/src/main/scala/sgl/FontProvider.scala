package sgl

import sgl.assets.{AssetFactory, FontAsset}
import sgl.util.Loader

import scala.util.{Failure, Success, Try}

/** Fonts for what draws text with OpenGL.
  *
  * A font is loaded from a TrueType or OpenType file. Its measures are read
  * from the file by SGL, so they are the same on every platform. Its glyphs are
  * drawn by the font renderer of the platform, which is the one thing a backend
  * implements, in [[loadGlyphRasterizer]].
  */
trait FontProvider {
  this: SystemProvider =>

  /** What draws the glyphs of a font file on this platform. */
  private[sgl] def loadGlyphRasterizer(font: Array[Byte]): Loader[GlyphRasterizer]

  /** Loads a font. A file that cannot be read as a font fails the loader:
    * another font is never used in its place.
    */
  def loadFontFace(asset: FontAsset): Loader[FontFace] =
    System.loadBinary(AssetFactory.binary(asset.resourceName)).transformWith {
      case Failure(cause) => Loader.failed(cause)
      case Success(bytes) => Try(FontFile.read(bytes)) match {
        case Failure(cause) => Loader.failed(cause)
        case Success(metrics) => loadGlyphRasterizer(bytes).map(rasterizer => new FontFace(metrics, rasterizer))
      }
    }
}

/** For a platform that has nothing to draw glyphs with: only the fonts built
  * into SGL can be used, and loading another fails.
  */
trait NoFontProvider extends FontProvider {
  this: SystemProvider =>

  private[sgl] override def loadGlyphRasterizer(font: Array[Byte]): Loader[GlyphRasterizer] =
    Loader.failed(new UnsupportedOperationException("This platform cannot draw the glyphs of a font file"))
}
