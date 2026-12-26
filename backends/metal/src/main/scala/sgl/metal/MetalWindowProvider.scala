package sgl
package metal

import _root_.sgl.util.Loader

import scalanative.unsafe._

/** The window of a game on macOS, and the screen of one on iOS. */
trait MetalWindowProvider extends WindowProvider {

  val ScreenForcePPI: Option[Float] = None

  final class MetalWindow extends AbstractWindow {
    // Set when the window opens, and when its size changes.
    private[metal] var currentWidth: Int = 0
    private[metal] var currentHeight: Int = 0

    override def width: Int = currentWidth
    override def height: Int = currentHeight

    override def safeArea: Insets = {
      val insets = stackalloc[CInt](4)
      MetalBridge.sgl_window_safe_area(insets)
      Insets(insets(0), insets(1), insets(2), insets(3))
    }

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

    // A point of Apple is as large as a density-independent pixel is meant to be.
    override def logicalPpi: Float = ScreenForcePPI.getOrElse(160f * MetalBridge.sgl_window_scale())
    override def xppi: Float = logicalPpi
    override def yppi: Float = logicalPpi
  }
  override type Window = MetalWindow
  override val Window: MetalWindow = new MetalWindow
}
