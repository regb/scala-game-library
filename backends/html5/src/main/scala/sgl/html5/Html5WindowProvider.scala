package sgl
package html5

import org.scalajs.dom

import sgl.util.{DefaultLoader, Loader}

import scala.scalajs.js

trait Html5WindowProvider extends WindowProvider {

  /** The browser <canvas> element backing this HTML5 app.
    *
    * This is the DOM element, not the SGL CanvasProvider rendering API. Both
    * HTML5 Canvas and WebGL apps use the same kind of browser element.
    */
  def htmlCanvas: dom.html.Canvas

  class Html5Window extends AbstractWindow {
    override def width: Int = htmlCanvas.width
    override def height: Int = htmlCanvas.height

    private def document = js.Dynamic.global.document
    override def canFullscreen: Boolean = !js.isUndefined(document.fullscreenEnabled) && document.fullscreenEnabled.asInstanceOf[Boolean]
    override def isFullscreen: Boolean = !js.isUndefined(document.fullscreenElement) && document.fullscreenElement != null
    override def setFullscreen(fullscreen: Boolean): Unit = if(canFullscreen && fullscreen != isFullscreen) {
      // The page rather than the canvas, whose size is up to the theme.
      val request = if(fullscreen) document.documentElement.requestFullscreen() else document.exitFullscreen()
      // Older browsers return nothing.
      if(!js.isUndefined(request)) { val _ = request.applyDynamic("catch")((_: js.Any) => ()) }
    }

    override def setCursor(cursor: MouseCursor): Unit = htmlCanvas.style.cursor = cursor match {
      case MouseCursor.Arrow => "default"
      case MouseCursor.Text => "text"
      case MouseCursor.Hand => "pointer"
      case MouseCursor.Crosshair => "crosshair"
      case MouseCursor.Move => "move"
      case MouseCursor.ResizeHorizontal => "ew-resize"
      case MouseCursor.ResizeVertical => "ns-resize"
    }

    override def setTitle(title: String): Unit = dom.document.title = title

    private def clipboard: Option[js.Dynamic] = {
      val found = js.Dynamic.global.navigator.clipboard
      if(js.isUndefined(found) || found == null) None else Some(found)
    }
    override def copyText(text: String): Unit = clipboard.foreach { c =>
      val _ = c.writeText(text).applyDynamic("catch")((_: js.Any) => ())
    }
    override def pasteText(): Loader[String] = clipboard match {
      case None => super.pasteText()
      case Some(c) =>
        val promise = new DefaultLoader[String]
        val _ = c.readText().applyDynamic("then")(
          ((text: js.Any) => { promise.success(text.toString); () }): js.Function1[js.Any, Unit],
          ((error: js.Any) => { promise.failure(new RuntimeException("Could not read the clipboard: " + error)); () }): js.Function1[js.Any, Unit]
        )
        promise.loader
    }

    /*
     * On the web, pixels units are CSS pixels and are defined to be 1/96 of an
     * inch, when viewed from some angle. Essentially, when you refer to pixels
     * in Css, you are sort of guaranteed to get a consistent size on all screens
     * density (if the screen is twice as dense, your CSS pixel should use more
     * device pixel, and the visual result should be the same). In that sense,
     * this is a similar concept to DIP on Android, but such that you
     * can fit 96 CSS pixel an inch instead of 160 for DIP.
     *
     * The reason for this is the same as on Android, we want a consistent size
     * for UI items on all screen density. The reason to choose 96 is because
     * historically desktop monitor had a density of 96 pixel per inch.
     *
     * The concept of devicePixelRatio was introduced to be a multiplier to go
     * from CSS pixel to device pixels in new high dpi mobile screens. Unfortunately,
     * the browsers will usually not export the exact pixel ratio, instead they will
     * export a convenient estimate like 1.0, 2.0, 3.0. This means we cannot
     * get the exact ppi with these.
     *
     * The estimate is still useful, we know that if the pixel ratio is 1.0, we
     * have a low density screen (like a regular desktop or old mobile), if
     * we have a 2.0, we have a high density (like a retina display or latest
     * mobile screens). 
     *
     * Although we could get to a rough ppi by multiplying the devicePixelRatio
     * by the 96, it turns out that the exact definition is 96 pixels per
     * CSS inch, which is not exactly an inch, but rather an inch depending
     * on the angle of vision. While on Desktop it would roughly be 96, on a
     * mobile, where users are closer, it will be closer to 150. All in all,
     * the value we export for ppi is kind of arbitrary.
     *
     * However, we want to ensure a consistent appearence for games across all
     * platforms, and since some games might make use of these values in order
     * to convert from a theoretical pixel to a physical pixel before drawing
     * graphics, it is important that all these measures are consistent. In
     * particular, we need to ensure that when loading a bitmap image, its
     * dimensions are consistent with the ppi returned here (if we load an mdpi
     * image, and it's not scaled, then the ppi should be 160 and nothing else,
     * if we load an mdpi image, and the ppi is 320 (xhdpi), we must scale the
     * mdpi image x2).
     *
     * Given these constraints, it seems best to match one CSS pixel to the
     * standard DPI from Android, which is 1/160 of an inch. That means that
     * the default ppi will be 160, and it will be mulitplied by the
     * devicePixelRatio.
     */
    override def xppi: Float = (160*dom.window.devicePixelRatio).toFloat
    override def yppi: Float = (160*dom.window.devicePixelRatio).toFloat

    /*
     * The above comment is also relevant ot the logicalPpi, but essentially
     * in this case the devicePixelRatio is exactly the meaning of a logical
     * ppi, because it's not exact, but it's a convenient value to use. We
     * still need to arbitrarily bring it to a 160 base though.
     */
    override def logicalPpi: Float = (160*dom.window.devicePixelRatio).toFloat

  }
  type Window = Html5Window
  override val Window: Window = new Html5Window

}
