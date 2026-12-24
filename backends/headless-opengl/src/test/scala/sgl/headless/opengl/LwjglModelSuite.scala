package sgl.headless.opengl

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

import org.lwjgl.BufferUtils
import org.lwjgl.opengl.{GL11C, GL20C}
import org.lwjgl.stb.STBImage
import org.scalatest.funsuite.AnyFunSuite

import sgl.{Application, DesktopSystemProvider}
import sgl.util.NoLoggingProvider

/** The verification of the LWJGL backend trusts what `verification/models/Lwjgl.scala` says: this tries it on the real one.
  * What it says of GLFW is not here, as GLFW needs a display.
  */
class LwjglModelSuite extends AnyFunSuite {
  private def withOpenGL(test: => Unit): Unit = {
    object app extends HeadlessOpenGLApp with Application with DesktopSystemProvider with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (5, 3)
      override def frame(dt: Double): Unit = ()
    }
    app.start()
    try test
    finally app.stop()
  }

  test("a buffer has the capacity that it is made with, and refuses more") {
    for(size <- Seq(0, 1, 3, 1000)) {
      val bytes = BufferUtils.createByteBuffer(size)
      assert(bytes.capacity == size && bytes.put(new Array[Byte](size)).capacity == size)
      assertThrows[java.nio.BufferOverflowException](BufferUtils.createByteBuffer(size).put(new Array[Byte](size + 1)))
      assertThrows[IndexOutOfBoundsException](bytes.get(size))
      val floats = BufferUtils.createFloatBuffer(size)
      assert(floats.capacity == size && floats.put(new Array[Float](size + 2), 2, size).capacity == size)
    }
    assertThrows[IllegalArgumentException](BufferUtils.createByteBuffer(-1))
  }

  test("OpenGL has textures of at least 1024 pixels, and at least 16 of them in a draw") {
    withOpenGL {
      assert(GL11C.glGetInteger(GL11C.GL_MAX_TEXTURE_SIZE) >= 1024)
      assert(GL11C.glGetInteger(GL20C.GL_MAX_TEXTURE_IMAGE_UNITS) >= 16)
    }
  }

  test("OpenGL reads and writes four bytes for each pixel, and no more") {
    withOpenGL {
      // The rows have an odd number of pixels, which other formats would pad
      GL11C.glClearColor(1f, 1f, 1f, 1f)
      GL11C.glClear(GL11C.GL_COLOR_BUFFER_BIT)
      val pixels = BufferUtils.createByteBuffer(5 * 3 * 4 + 16)
      GL11C.glReadPixels(0, 0, 5, 3, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels)
      assert((0 until 60).forall(i => pixels.get(i) == -1.toByte) && (60 until 76).forall(i => pixels.get(i) == 0))

      GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, GL11C.glGenTextures())
      GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, 5, 3, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels)
      GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 1, 1, 3, 1, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, pixels)
      assert(GL11C.glGetError() == GL11C.GL_NO_ERROR)
      GL11C.glTexImage2D(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_RGBA, -1, 3, 0, GL11C.GL_RGBA, GL11C.GL_UNSIGNED_BYTE, 0L)
      assert(GL11C.glGetError() == GL11C.GL_INVALID_VALUE)
    }
  }

  test("STB decodes an image into four bytes for each pixel") {
    for((width, height, format) <- Seq((1, 1, BufferedImage.TYPE_INT_ARGB), (5, 3, BufferedImage.TYPE_INT_RGB), (7, 2, BufferedImage.TYPE_BYTE_GRAY))) {
      val out = new ByteArrayOutputStream()
      assert(ImageIO.write(new BufferedImage(width, height, format), "png", out))
      val encoded = BufferUtils.createByteBuffer(out.size)
      encoded.put(out.toByteArray).flip()
      val (w, h, channels) = (BufferUtils.createIntBuffer(1), BufferUtils.createIntBuffer(1), BufferUtils.createIntBuffer(1))
      val pixels = STBImage.stbi_load_from_memory(encoded, w, h, channels, 4)
      assert(w.get(0) == width && h.get(0) == height && pixels.capacity == width * height * 4)
      STBImage.stbi_image_free(pixels)
    }
  }
}
