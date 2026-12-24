package sgl.lwjgl

import org.lwjgl.glfw.GLFW._
import org.lwjgl.system.MemoryStack
import stainless.annotation.contracts.{changesStable, stable}
import stainless.lang.StaticChecks

trait LwjglGlfwWindowProvider extends LwjglWindowProvider {
  private var glfwWindow: Long = 0L

  @changesStable
  protected final def setLwjglWindow(window: Long): Unit = {
    glfwWindow = window
    refreshFramebufferSize()
  }

  @stable
  override protected def windowCanFullscreen: Boolean = glfwWindow != 0L && glfwGetPrimaryMonitor() != 0L
  @stable
  override protected def windowIsFullscreen: Boolean = glfwWindow != 0L && glfwGetWindowMonitor(glfwWindow) != 0L

  // Where the window was, to go back to.
  private var windowed = (0, 0, 800, 600)
  StaticChecks.require(windowed._3 > 0 && windowed._4 > 0)

  // GLFW changes the window at once, and may call the callbacks for its new
  // size, so this waits for the end of the frame that asks for it.
  private var fullscreenAsked: Option[Boolean] = None
  override protected def windowSetFullscreen(fullscreen: Boolean): Unit = fullscreenAsked = Some(fullscreen)

  /** Goes to the full screen or back, if the game has asked for it. Call it between two frames. */
  @changesStable
  protected final def applyFullscreen(): Unit = {
    val asked = fullscreenAsked
    fullscreenAsked = None
    asked.foreach(fullscreen => if(windowCanFullscreen && fullscreen != windowIsFullscreen) changeFullscreen(fullscreen))
  }

  @changesStable
  private def changeFullscreen(fullscreen: Boolean): Unit = {
    if(fullscreen) {
      val stack = MemoryStack.stackPush()
      try {
        val (x, y, width, height) = (stack.mallocInt(1), stack.mallocInt(1), stack.mallocInt(1), stack.mallocInt(1))
        glfwGetWindowPos(glfwWindow, x, y)
        glfwGetWindowSize(glfwWindow, width, height)
        // A minimized window may have no size
        val (w, h) = (width.get(0), height.get(0))
        if(w > 0 && h > 0) windowed = (x.get(0), y.get(0), w, h)
      } finally stack.pop()
      val monitor = glfwGetPrimaryMonitor()
      val mode = glfwGetVideoMode(monitor)
      if(mode != null) glfwSetWindowMonitor(glfwWindow, monitor, 0, 0, mode.width, mode.height, mode.refreshRate)
    } else {
      val (x, y, width, height) = windowed
      glfwSetWindowMonitor(glfwWindow, 0L, x, y, width, height, GLFW_DONT_CARE)
    }
  }

  override protected def windowCopyText(text: String): Unit = if(glfwWindow != 0L) glfwSetClipboardString(glfwWindow, text)
  override protected def windowPasteText(): Option[String] = if(glfwWindow == 0L) None else Option(glfwGetClipboardString(glfwWindow))

  // The size of the window in the coordinates GLFW places the pointer in.
  // They are not pixels on a display that the system scales, such as a Retina
  // screen, where the framebuffer has more.
  private var windowWidth = 0
  private var windowHeight = 0

  @changesStable
  protected final def refreshFramebufferSize(): Unit = {
    if(glfwWindow != 0L) {
      val stack = MemoryStack.stackPush()
      try {
        val width = stack.mallocInt(1)
        val height = stack.mallocInt(1)
        glfwGetFramebufferSize(glfwWindow, width, height)
        val (pixelsX, pixelsY) = (width.get(0), height.get(0))
        // Trusted: GLFW gives the size of a window in pixels, which is 0 for some that are minimized
        StaticChecks.assume(0 <= pixelsX && pixelsX <= 1048576 && 0 <= pixelsY && pixelsY <= 1048576)
        setFramebufferSize(pixelsX, pixelsY)
        glfwGetWindowSize(glfwWindow, width, height)
        windowWidth = width.get(0)
        windowHeight = height.get(0)
      } finally stack.pop()
    }
  }

  /** The pixel of the framebuffer under a position of the pointer as GLFW
    * gives it, so that the pointer is where `Window.width` and `height`
    * measure.
    */
  protected final def pointerPixelX(x: Double): Int = LwjglWindowProvider.pointerPixel(x, windowWidth, Window.width)
  protected final def pointerPixelY(y: Double): Int = LwjglWindowProvider.pointerPixel(y, windowHeight, Window.height)
}
