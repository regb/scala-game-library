package sgl.lwjgl

import sgl.WindowProvider
import sgl.util.Loader
import stainless.annotation.contracts.{changesStable, stable}
import stainless.lang.StaticChecks

/** Window dimensions shared by visible and headless LWJGL contexts. */
trait LwjglWindowProvider extends WindowProvider {
  val frameDimension: (Int, Int)
  val ScreenForcePPI: Option[Float] = None
  StaticChecks.require(ScreenForcePPI.forall(ppi => 0f < ppi && ppi <= 100000f))

  private var framebufferWidth: Int = 0
  private var framebufferHeight: Int = 0
  StaticChecks.require(0 <= framebufferWidth && framebufferWidth <= 1048576)
  StaticChecks.require(0 <= framebufferHeight && framebufferHeight <= 1048576)

  /** A window that is minimized may have 0 pixels. */
  @changesStable
  protected final def setFramebufferSize(width: Int, height: Int): Unit = {
    StaticChecks.require(0 <= width && width <= 1048576 && 0 <= height && height <= 1048576)
    framebufferWidth = width
    framebufferHeight = height
  }

  // What a window on a desktop can do, and one that is not shown cannot.
  @stable
  protected def windowCanFullscreen: Boolean = false
  @stable
  protected def windowIsFullscreen: Boolean = false
  protected def windowSetFullscreen(fullscreen: Boolean): Unit = {}
  private var copied: Option[String] = None
  protected def windowCopyText(text: String): Unit = copied = Some(text)
  protected def windowPasteText(): Option[String] = copied

  class LwjglWindow extends AbstractWindow {
    override def canFullscreen: Boolean = windowCanFullscreen
    override def isFullscreen: Boolean = windowIsFullscreen
    override def setFullscreen(fullscreen: Boolean): Unit = windowSetFullscreen(fullscreen)
    override def copyText(text: String): Unit = windowCopyText(text)
    override def pasteText(): Loader[String] = windowPasteText() match {
      case Some(text) => Loader.successful(text)
      case None => Loader.failed(new NoSuchElementException("There is no text on the clipboard"))
    }

    override def width: Int = framebufferWidth
    override def height: Int = framebufferHeight

    override def xppi: Float = ScreenForcePPI.getOrElse(160f)
    override def yppi: Float = ScreenForcePPI.getOrElse(160f)
    override def logicalPpi: Float = ScreenForcePPI.getOrElse(160f)
  }

  type Window = LwjglWindow
  override val Window: Window = new LwjglWindow
}

object LwjglWindowProvider {
  /** The pixel of a framebuffer at a position along a window: the position is
    * in the coordinates of the window, which is `windowSize` of them long,
    * and the framebuffer `framebufferSize` pixels.
    */
  private[lwjgl] def pointerPixel(position: Double, windowSize: Int, framebufferSize: Int): Int =
    if(windowSize <= 0 || framebufferSize == windowSize) scala.math.floor(position).toInt
    else scala.math.floor(position * framebufferSize / windowSize).toInt
}
