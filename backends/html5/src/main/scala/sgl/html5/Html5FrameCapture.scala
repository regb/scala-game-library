package sgl.html5

import org.scalajs.dom
import sgl.{CapturedFrame, FrameCaptureProvider}
import stainless.lang.StaticChecks
import stainless.lang.StaticChecks._

import scala.scalajs.js
import scala.scalajs.js.typedarray.Uint8Array

/** Arithmetic for the proofs: nothing of it runs. */
private[html5] object Rows {
  import stainless.lang.decreases

  def next(rows: Int, width: Int): Boolean = {
    StaticChecks.require(0 < rows && rows <= 16384 && 0 <= width && width <= 16384)
    bytes(rows - 1, width) && bytes(rows, width)
  }.ensuring(res => res && 0 <= (rows - 1) * (width * 4) && (rows - 1) * (width * 4) + width * 4 == rows * (width * 4) &&
    rows * (width * 4) <= 1073741824 && rows * (width * 4) == width * rows * 4)

  def bytes(rows: Int, width: Int): Boolean = {
    StaticChecks.require(0 <= rows && rows <= 16384 && 0 <= width && width <= 16384)
    decreases(rows)
    rows == 0 || bytes(rows - 1, width) && width * (rows - 1) + width == width * rows &&
      (rows - 1) * (width * 4) + width * 4 == rows * (width * 4)
  }.ensuring(res => res && 0 <= width * rows && width * rows <= rows * 16384 && rows * (width * 4) == width * rows * 4)
}

private[html5] trait Html5FrameCapture extends FrameCaptureProvider {
  protected final def captureCanvasFrame(canvas: dom.html.Canvas): CapturedFrame = {
    val context = canvas.getContext("2d").asInstanceOf[dom.CanvasRenderingContext2D]
    val width = canvas.width
    val height = canvas.height
    // Trusted: themes make the canvas at least one pixel, and browsers draw no larger one
    StaticChecks.assume(0 < width && width <= 16384 && 0 < height && height <= 16384)
    val image = context.getImageData(0, 0, width, height)
    val pixels = image.data
    val rgba = new Array[Byte](pixels.length)
    var i = 0
    while(i < pixels.length) {
      rgba(i) = pixels(i).toByte
      i += 1
    }
    new CapturedFrame(image.width, image.height, rgba)
  }

  protected final def captureWebGLFrame(webgl: js.Dynamic, width: Int, height: Int): CapturedFrame = {
    // Trusted, as for the other canvas
    StaticChecks.assume(0 < width && width <= 16384 && 0 < height && height <= 16384)
    val rowBytes = width * CapturedFrame.BytesPerPixel
    val pixels = new Uint8Array(height * rowBytes)
    webgl.readPixels(0, 0, width, height, webgl.RGBA, webgl.UNSIGNED_BYTE, pixels)

    // WebGL gives the bottom row first
    val rgba = new Array[Byte](pixels.length)
    var rows = height
    var source = pixels.length
    var destination = 0
    StaticChecks.assert(Rows.next(height, width) && pixels.length == width * height * CapturedFrame.BytesPerPixel)
    (while(rows > 0) {
      StaticChecks.assert(Rows.next(rows, width))
      val row = source - rowBytes
      var x = 0
      (while(x < rowBytes) {
        rgba(destination + x) = pixels(row + x).toByte
        x += 1
      }).invariant(0 <= x && x <= rowBytes)
      rows -= 1
      source = row
      destination += rowBytes
    }).invariant(0 <= rows && rows <= height && source == rows * rowBytes && destination == pixels.length - source &&
      0 <= source && source <= pixels.length)
    new CapturedFrame(width, height, rgba)
  }
}
