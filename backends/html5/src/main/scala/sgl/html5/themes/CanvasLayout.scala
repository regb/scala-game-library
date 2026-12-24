package sgl.html5
package themes

import org.scalajs.dom
import dom.html
import stainless.lang.StaticChecks
import stainless.lang.StaticChecks.ensuring

/** Sizes the canvas backing store after the theme laid it out.
  *
  * To take advantage of high density screens, the backing store is scaled by
  * the device pixel ratio while the canvas keeps its CSS size. The game gets
  * more pixels to work with, and uses the ppi exported by the WindowProvider
  * to keep a similar physical appearance.
  */
private[html5] object CanvasLayout {

  def prepare(canvas: html.Canvas, theme: Theme): Unit = {
    val content = ContentBox.of(canvas)
    val cssWidth = scala.math.max(1, content.width.toInt)
    val cssHeight = scala.math.max(1, content.height.toInt)

    if(!theme.preserveCanvasCssSize) setCssSize(canvas, cssWidth, cssHeight)

    canvas.width = screenPixels(cssWidth)
    canvas.height = screenPixels(cssHeight)
  }

  /** The pixels of the screen that a CSS length covers. */
  private def screenPixels(cssLength: Int): Int = {
    StaticChecks.require(1 <= cssLength && cssLength <= 32768)
    val length = cssLength.toDouble
    StaticChecks.assert(1.0 <= length && length <= 32768.0)
    val pixels = dom.window.devicePixelRatio*length
    StaticChecks.assert(0.0 <= pixels && pixels <= 524288.0)
    scala.math.max(1, pixels.toInt)
  }.ensuring(res => 1 <= res && res <= 1048576)

  /** Sets the CSS size of what is drawn, whatever border or padding the page
    * puts around it.
    */
  def setCssSize(canvas: html.Canvas, width: Int, height: Int): Unit = {
    canvas.style.setProperty("box-sizing", "content-box")
    canvas.style.width = s"${width}px"
    canvas.style.height = s"${height}px"
  }
}

/** The part of a canvas that is drawn into, without its border and padding, in
  * CSS pixels. `left` and `top` are relative to its outer corner. CSS transforms
  * are not applied: they change how the canvas is shown, not its size.
  */
private[html5] final case class ContentBox(left: Double, top: Double, width: Double, height: Double) {
  StaticChecks.require(width <= 32768.0 && height <= 32768.0)
}

private[html5] object ContentBox {
  def of(canvas: html.Canvas): ContentBox = {
    val style = dom.window.getComputedStyle(canvas)
    // A computed padding is always in pixels.
    def pixels(value: String): Double = {
      val size = value.stripSuffix("px").toDoubleOption.getOrElse(0.0)
      // Trusted: it is not negative either
      StaticChecks.assume(0.0 <= size && size <= 1.0e6)
      size
    }.ensuring(res => 0.0 <= res && res <= 1.0e6)
    val (left, right) = (pixels(style.paddingLeft), pixels(style.paddingRight))
    val (top, bottom) = (pixels(style.paddingTop), pixels(style.paddingBottom))
    ContentBox(
      left = canvas.clientLeft + left,
      top = canvas.clientTop + top,
      width = canvas.clientWidth - left - right,
      height = canvas.clientHeight - top - bottom
    )
  }
}
