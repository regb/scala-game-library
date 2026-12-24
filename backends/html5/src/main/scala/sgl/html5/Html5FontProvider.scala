package sgl
package html5

import sgl.util.{DefaultLoader, Loader}

import org.scalajs.dom
import stainless.lang.StaticChecks

import scala.scalajs.js
import scala.scalajs.js.typedarray.Uint8Array

/** Draws the glyphs of fonts with the browser: the font is given to it, and
  * each glyph is written on a 2D canvas, which is not the one of the game.
  */
trait Html5FontProvider extends FontProvider {
  this: SystemProvider =>

  private var loadedFonts = 0

  private[sgl] override def loadGlyphRasterizer(font: Array[Byte]): Loader[GlyphRasterizer] = {
    loadedFonts += 1
    val family = s"sgl-font-face-$loadedFonts"
    val bytes = new Uint8Array(font.length)
    var index = 0
    while(index < font.length) {
      bytes(index) = (font(index) & 0xff).toShort
      index += 1
    }
    val loader = new DefaultLoader[GlyphRasterizer]
    try {
      val face = js.Dynamic.newInstance(js.Dynamic.global.FontFace)(family, bytes.buffer)
      val _ = face.load().`then`(
        { (_: js.Any) =>
          js.Dynamic.global.document.fonts.add(face)
          loader.success(new Html5GlyphRasterizer(family, face))
          ()
        }: js.Function1[js.Any, Unit],
        { (reason: js.Any) =>
          loader.failure(new IllegalArgumentException("The browser cannot read the font: " + reason))
          ()
        }: js.Function1[js.Any, Unit]
      )
    } catch {
      case js.JavaScriptException(reason) => loader.failure(new IllegalArgumentException("The browser cannot read the font: " + reason))
    }
    loader
  }
}

private[sgl] final class Html5GlyphRasterizer(val family: String, face: js.Dynamic) extends GlyphRasterizer {
  private val canvas = dom.document.createElement("canvas").asInstanceOf[dom.html.Canvas]
  canvas.width = 64
  canvas.height = 64
  private val context = canvas.asInstanceOf[js.Dynamic]
    .getContext("2d", js.Dynamic.literal(willReadFrequently = true))
    .asInstanceOf[dom.CanvasRenderingContext2D]

  private def font(pixelSize: Int): String = s"normal normal ${pixelSize}px '$family'"

  override def rasterize(codePoint: Int, pixelSize: Int): GlyphBitmap = {
    val text = new String(Character.toChars(codePoint))
    context.font = font(pixelSize)
    val measured = context.measureText(text).asInstanceOf[js.Dynamic]
    val inkLeft = -measured.actualBoundingBoxLeft.asInstanceOf[Double]
    val inkRight = measured.actualBoundingBoxRight.asInstanceOf[Double]
    val inkTop = -measured.actualBoundingBoxAscent.asInstanceOf[Double]
    val inkBottom = measured.actualBoundingBoxDescent.asInstanceOf[Double]
    if(!(inkRight > inkLeft) || !(inkBottom > inkTop)) GlyphBitmap.Empty
    else {
      // Trusted: no glyph is that large
      StaticChecks.assume(-8000.0 <= inkLeft && inkRight <= 8000.0 && -8000.0 <= inkTop && inkBottom <= 8000.0)
      // A pixel more on each side, for what antialiasing adds.
      val left = scala.math.floor(inkLeft).toInt - 1
      val top = scala.math.floor(inkTop).toInt - 1
      val width = scala.math.ceil(inkRight).toInt + 1 - left
      val height = scala.math.ceil(inkBottom).toInt + 1 - top
      if(canvas.width < width || canvas.height < height) {
        canvas.width = scala.math.max(canvas.width, width)
        canvas.height = scala.math.max(canvas.height, height)
      }
      context.clearRect(0, 0, canvas.width.toDouble, canvas.height.toDouble)
      // Resizing a canvas resets what was set on it.
      context.font = font(pixelSize)
      context.textBaseline = "alphabetic"
      context.textAlign = "left"
      context.fillStyle = "#ffffff"
      context.fillText(text, -left.toDouble, -top.toDouble)

      val image = context.getImageData(0, 0, width, height)
      val pixels = image.data
      val alpha = new Array[Byte](image.width * image.height)
      StaticChecks.assert(0 <= alpha.length && alpha.length <= 268435456 && pixels.length == alpha.length * 4)
      var index = 0
      while(index < alpha.length) {
        alpha(index) = pixels(index * 4 + 3).toByte
        index += 1
      }
      new GlyphBitmap(image.width, image.height, alpha, left.toFloat, top.toFloat)
    }
  }

  override def close(): Unit = {
    val _ = js.Dynamic.global.document.fonts.delete(face)
  }
}
