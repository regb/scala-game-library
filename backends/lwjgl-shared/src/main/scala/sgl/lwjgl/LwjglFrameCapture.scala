package sgl.lwjgl

import org.lwjgl.BufferUtils
import org.lwjgl.opengl.GL11C
import sgl.{CapturedFrame, FrameCaptureProvider}
import stainless.lang.StaticChecks
import stainless.lang.StaticChecks.{require => _, assert => _, assume => _, _}

trait LwjglFrameCapture extends FrameCaptureProvider {
  this: LwjglWindowProvider =>

  protected final def captureOpenGLFrame(): CapturedFrame = {
    val width = Window.width
    val height = Window.height
    if(width == 0 || height == 0) throw new IllegalStateException("The window has no pixels to capture")
    // Trusted: no screen is larger
    StaticChecks.assume(width <= 16384 && height <= 16384)
    val rowBytes = width * CapturedFrame.BytesPerPixel
    val size = width * height * CapturedFrame.BytesPerPixel
    val source = BufferUtils.createByteBuffer(size)
    GL11C.glReadPixels(0, 0, width, height, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, source)

    // OpenGL gives the bottom row first
    val rgba = new Array[Byte](size)
    var rows = height
    var end = size
    var destination = 0
    (while(rows > 0) {
      val row = end - rowBytes
      var x = 0
      (while(x < rowBytes) {
        rgba(destination + x) = source.get(row + x)
        x += 1
      }).invariant(0 <= x && x <= rowBytes)
      rows -= 1
      end = row
      destination += rowBytes
    }).invariant(0 <= rows && rows <= height && end == rows * rowBytes && destination == size - end && 0 <= end && end <= size)
    new CapturedFrame(width, height, rgba)
  }
}
