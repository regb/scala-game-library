package sgl
package metal

import _root_.sgl.util.{LoggingProvider, SingleThreadSchedulerProvider}

import scalanative.unsafe._

/** What a game on Metal has whatever shows it: a window on macOS, or a view on
  * iOS. That one makes the frames happen, and calls the methods here.
  */
trait MetalAppBase extends MetalSystemProvider
    with MetalFontProvider
    with MetalCanvasProvider
    with MetalAudioProvider
    with SingleThreadSchedulerProvider
    with FrameCaptureProvider {
  this: Application with WindowProvider with LoggingProvider =>

  /** Has to be called before the game is created. */
  protected def startMetal(): Unit =
    if(MetalBridge.sgl_metal_start() == 0) throw new RuntimeException("Metal could not start: " + MetalText.lastError)

  /** Has to be called after the game is disposed. */
  protected def stopMetal(): Unit = {
    try Audio.dispose()
    finally {
      disposeCanvasGlyphs()
      MetalBridge.sgl_metal_stop()
    }
  }

  /** Has the game draw a frame, and shows it. */
  protected def renderFrame(dt: Double): Unit = {
    Audio.update()
    val captures = beginFrameCapture()
    // It does not when there is nothing to draw to. The game goes on without.
    val started = MetalBridge.sgl_metal_begin_frame(if(captures.requested) 1 else 0) != 0
    try frame(dt)
    catch {
      case error: Throwable =>
        if(started) endFrame()
        failFrameCapture(captures, error)
        throw error
    }
    if(captures.requested) completeFrameCapture(captures, endCapturedFrame(started))
    else if(started) endFrame()
  }

  private def endFrame(): Unit = {
    val _ = MetalBridge.sgl_metal_end_frame(null, 0)
  }

  private def endCapturedFrame(started: Boolean): CapturedFrame = {
    val width = Window.width
    val height = Window.height
    val rgba = new Array[Byte](width * height * CapturedFrame.BytesPerPixel)
    if(!started || MetalBridge.sgl_metal_end_frame(rgba.at(0), rgba.length) == 0)
      throw new RuntimeException("The frame could not be captured: " + MetalText.lastError)
    new CapturedFrame(width, height, rgba)
  }
}
