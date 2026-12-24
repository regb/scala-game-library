/** What is trusted of LWJGL, GLFW and OpenGL, to verify the desktop-lwjgl and headless-opengl backends. Only Stainless reads
  * this file, as `Awt.scala`.
  *
  * OpenGL reads and writes the memory that it is given without checking its size: a buffer that is too small gives wrong
  * pixels, or stops the JVM. So the contracts are about the capacity of the buffers. The position and the limit are not
  * looked at. Most of the functions have no contract here: nothing is known of what they do.
  * `LwjglModelSuite` tries these contracts.
  */
package sgl.verification.models

import java.nio.{Buffer, ByteBuffer, FloatBuffer}

import org.lwjgl.BufferUtils
import org.lwjgl.glfw.{GLFW, GLFWVidMode}
import org.lwjgl.openal.AL10
import org.lwjgl.opengl.{GL11C, GL20C}

import stainless.annotation.pure
import stainless.annotation.contracts.{changesStable, model, stable}
import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks._

@model trait BufferModel { this: Buffer => }
object BufferModel {
  @pure def capacity(self: Buffer): Int = { AbstractMethodBody[Int]() }.ensuring(res => res >= 0)
}

@model trait ByteBufferModel { this: ByteBuffer => }
object ByteBufferModel {
  // From the start of the buffer, which is where a new one is.
  def put(self: ByteBuffer, source: Array[Byte]): ByteBuffer = {
    require(source.length <= self.capacity())
    AbstractMethodBody[ByteBuffer]()
  }.ensuring(res => res.capacity() == self.capacity())
  def get(self: ByteBuffer, index: Int): Byte = {
    require(0 <= index && index < self.capacity())
    AbstractMethodBody[Byte]()
  }
}

@model trait FloatBufferModel { this: FloatBuffer => }
object FloatBufferModel {
  def put(self: FloatBuffer, source: Array[Float], offset: Int, length: Int): FloatBuffer = {
    require(0 <= offset && 0 <= length && offset <= source.length - length && length <= self.capacity())
    AbstractMethodBody[FloatBuffer]()
  }.ensuring(res => res.capacity() == self.capacity())
}

@model trait BufferUtilsModel { this: BufferUtils => }
object BufferUtilsModel {
  def createByteBuffer(capacity: Int): ByteBuffer = {
    require(capacity >= 0)
    AbstractMethodBody[ByteBuffer]()
  }.ensuring(res => res.capacity() == capacity)
  def createFloatBuffer(capacity: Int): FloatBuffer = {
    require(capacity >= 0)
    AbstractMethodBody[FloatBuffer]()
  }.ensuring(res => res.capacity() == capacity)
}

@model trait GL11CModel extends GL11C
object GL11CModel {
  // OpenGL 3.3 has at least 1024 and 16.
  def glGetInteger(name: Int): Int = {
    AbstractMethodBody[Int]()
  }.ensuring(res => !(name == GL11C.GL_MAX_TEXTURE_SIZE || name == GL20C.GL_MAX_TEXTURE_IMAGE_UNITS) || res > 0)

  def glViewport(x: Int, y: Int, width: Int, height: Int): Unit = { require(width >= 0 && height >= 0); AbstractMethodBody[Unit]() }
  def glScissor(x: Int, y: Int, width: Int, height: Int): Unit = { require(width >= 0 && height >= 0); AbstractMethodBody[Unit]() }
  def glDrawArrays(mode: Int, first: Int, count: Int): Unit = { require(first >= 0 && count >= 0); AbstractMethodBody[Unit]() }
  def glDrawElements(mode: Int, count: Int, dataType: Int, offset: Long): Unit = { require(count >= 0 && offset >= 0L); AbstractMethodBody[Unit]() }

  // It writes four bytes for each pixel, and SGL reads no other format.
  def glReadPixels(x: Int, y: Int, width: Int, height: Int, format: Int, dataType: Int, pixels: ByteBuffer): Unit = {
    require(0 <= width && width <= 32768 && 0 <= height && height <= 32768 && format == GL11C.GL_RGBA && dataType == GL11C.GL_UNSIGNED_BYTE &&
      width.toLong * height.toLong * 4L <= pixels.capacity().toLong)
    AbstractMethodBody[Unit]()
  }
  // They read four bytes for each pixel.
  def glTexImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, border: Int, format: Int, dataType: Int, pixels: ByteBuffer): Unit = {
    require(level >= 0 && border == 0 && 0 <= width && 0 <= height && format == GL11C.GL_RGBA && dataType == GL11C.GL_UNSIGNED_BYTE &&
      width.toLong * height.toLong * 4L <= pixels.capacity().toLong)
    AbstractMethodBody[Unit]()
  }
  def glTexImage2D(target: Int, level: Int, internalFormat: Int, width: Int, height: Int, border: Int, format: Int, dataType: Int, offset: Long): Unit = {
    // Any other offset is the address of the pixels, when no buffer is bound.
    require(level >= 0 && border == 0 && 0 <= width && 0 <= height && offset == 0L)
    AbstractMethodBody[Unit]()
  }
  def glTexSubImage2D(target: Int, level: Int, x: Int, y: Int, width: Int, height: Int, format: Int, dataType: Int, pixels: ByteBuffer): Unit = {
    require(level >= 0 && 0 <= x && 0 <= y && 0 <= width && 0 <= height && format == GL11C.GL_RGBA && dataType == GL11C.GL_UNSIGNED_BYTE &&
      width.toLong * height.toLong * 4L <= pixels.capacity().toLong)
    AbstractMethodBody[Unit]()
  }
}

@model trait GL20CModel extends GL20C
object GL20CModel {
  // It reads as many matrices as there are.
  def glUniformMatrix4fv(location: Int, transpose: Boolean, value: Array[Float]): Unit = {
    require(value.length >= 16 && value.length % 16 == 0)
    AbstractMethodBody[Unit]()
  }
  def glVertexAttribPointer(index: Int, size: Int, dataType: Int, normalized: Boolean, stride: Int, offset: Long): Unit = {
    require(1 <= size && size <= 4 && stride >= 0 && offset >= 0L)
    AbstractMethodBody[Unit]()
  }
}

/** The state of the window and of the monitors changes in `glfwPollEvents`, and in the functions that set it, which may also
  * call the callbacks. */
@model trait GLFWModel extends GLFW
object GLFWModel {
  @changesStable def glfwPollEvents(): Unit = AbstractMethodBody[Unit]()
  @changesStable def glfwSetWindowMonitor(window: Long, monitor: Long, x: Int, y: Int, width: Int, height: Int, refreshRate: Int): Unit = {
    require(width > 0 && height > 0)
    AbstractMethodBody[Unit]()
  }
  @stable def glfwGetWindowMonitor(window: Long): Long = AbstractMethodBody[Long]()
  @stable def glfwGetPrimaryMonitor(): Long = AbstractMethodBody[Long]()
}

@model trait GLFWVidModeModel { this: GLFWVidMode => }
object GLFWVidModeModel {
  def width(self: GLFWVidMode): Int = { AbstractMethodBody[Int]() }.ensuring(res => res > 0)
  def height(self: GLFWVidMode): Int = { AbstractMethodBody[Int]() }.ensuring(res => res > 0)
}

@model trait AL10Model extends AL10
object AL10Model {
  // Any other value is an error, and is ignored.
  def alSourcef(source: Int, parameter: Int, value: Float): Unit = {
    require((parameter != AL10.AL_GAIN || value >= 0f) && (parameter != AL10.AL_PITCH || value > 0f))
    AbstractMethodBody[Unit]()
  }
}
