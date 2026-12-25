package sgl
package metal

import _root_.sgl.util.Loader

import scalanative.unsafe._

/** The window of a game on macOS. */
trait MetalWindowProvider extends WindowProvider {

  /** The size that the window opens with, without its title bar. */
  val frameDimension: (Int, Int)

  val ScreenForcePPI: Option[Float] = None

  /** Whether the player can resize the window. The game is told of a new size
    * through `resize`.
    */
  val WindowResizable: Boolean = false

  /** Whether the window has all the pixels of a Retina display.
    *
    * Otherwise it has one for each point, so `frameDimension` is its size in
    * pixels on every Mac, and each is drawn as a square of four on a Retina
    * display. With all of them the size and the density depend on the display,
    * as on a phone, and the window covers the same part of the screen.
    */
  val HighDpi: Boolean = false

  final class MetalWindow extends AbstractWindow {
    // Set when the window opens, and when its size changes.
    private[metal] var currentWidth: Int = 0
    private[metal] var currentHeight: Int = 0

    override def width: Int = currentWidth
    override def height: Int = currentHeight

    override def setTitle(title: String): Unit = MetalText.withCString(title)(MetalBridge.sgl_window_set_title)

    override def setCursor(cursor: MouseCursor): Unit = MetalBridge.sgl_window_set_cursor(cursor match {
      case MouseCursor.Arrow => 0
      case MouseCursor.Text => 1
      case MouseCursor.Hand => 2
      case MouseCursor.Crosshair => 3
      case MouseCursor.Move => 4
      case MouseCursor.ResizeHorizontal => 5
      case MouseCursor.ResizeVertical => 6
    })

    override def copyText(text: String): Unit = MetalText.withCString(text)(MetalBridge.sgl_window_copy_text)
    override def pasteText(): Loader[String] = {
      val text = MetalBridge.sgl_window_paste_text()
      if(text == null) Loader.failed(new NoSuchElementException("There is no text on the clipboard"))
      else Loader.successful(MetalText(text))
    }

    // A point of a Mac is as large as a density-independent pixel is meant to be.
    override def logicalPpi: Float = ScreenForcePPI.getOrElse(160f * MetalBridge.sgl_window_scale())
    override def xppi: Float = logicalPpi
    override def yppi: Float = logicalPpi
  }
  override type Window = MetalWindow
  override val Window: MetalWindow = new MetalWindow
}
