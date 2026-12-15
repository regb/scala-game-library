package sgl.proxy

import sgl._
import sgl.assets.{DrawableAsset, RawImageAsset, TextureFilter}
import sgl.util.Loader

/** Primitive ES handles at the Kotlin boundary. All calls except dispatch and
  * asynchronous loading require the owning context to be current.
  */
trait OpenGLProxy {
  def dispatch(task: Runnable): Unit
  def loadTexture(path: String, sampling: Int, mipmaps: Boolean): Loader[ProxyTexture]
  def loadEncodedTexture(encoded: Array[Byte], sampling: Int, mipmaps: Boolean): Loader[ProxyTexture]
  def createDepthTarget(width: Int, height: Int): ProxyDepthTarget
  def createTexture(width: Int, height: Int, rgba: Array[Byte]): Int
  def maxTextureSize: Int
  def maxTextureUnits: Int
  def loadRasterizer(bytes: Array[Byte]): Loader[GlyphRasterizer]
  def viewport(x: Int, y: Int, width: Int, height: Int): Unit
  def enable(capability: Int): Unit
  def disable(capability: Int): Unit
  def cullFace(mode: Int): Unit
  def blendFunc(source: Int, destination: Int): Unit
  def blendFuncSeparate(sourceRGB: Int, destinationRGB: Int, sourceAlpha: Int, destinationAlpha: Int): Unit
  def depthMask(write: Boolean): Unit
  def scissor(x: Int, y: Int, width: Int, height: Int): Unit
  def clearColor(red: Float, green: Float, blue: Float, alpha: Float): Unit
  def clear(mask: Int): Unit
  def createShader(shaderType: Int): Int
  def shaderSource(shader: Int, source: String): Unit
  def compileShader(shader: Int): Unit
  def getShaderParameter(shader: Int, parameter: Int): Int
  def getShaderInfoLog(shader: Int): String
  def deleteShader(shader: Int): Unit
  def createProgram(): Int
  def attachShader(program: Int, shader: Int): Unit
  def linkProgram(program: Int): Unit
  def getProgramParameter(program: Int, parameter: Int): Int
  def getProgramInfoLog(program: Int): String
  def useProgram(program: Int): Unit
  def deleteProgram(program: Int): Unit
  def genVertexArray(): Int
  def bindVertexArray(vertexArray: Int): Unit
  def deleteVertexArray(vertexArray: Int): Unit
  def genBuffer(): Int
  def bindBuffer(target: Int, buffer: Int): Unit
  def deleteBuffer(buffer: Int): Unit
  def bufferDataFloat(target: Int, data: Array[Float], length: Int, usage: Int): Unit
  def bufferDataShort(target: Int, data: Array[Short], usage: Int): Unit
  def getAttribLocation(program: Int, name: String): Int
  def getUniformLocation(program: Int, name: String): Int
  def uniformMatrix4fv(location: Int, transpose: Boolean, value: Array[Float]): Unit
  def uniform1i(location: Int, value: Int): Unit
  def uniform1f(location: Int, value: Float): Unit
  def enableVertexAttribArray(index: Int): Unit
  def vertexAttribPointer(index: Int, size: Int, dataType: Int, normalized: Boolean, stride: Int, offset: Long): Unit
  def genTexture(): Int
  def activeTexture(texture: Int): Unit
  def bindTexture(target: Int, texture: Int): Unit
  def deleteTexture(texture: Int): Unit
  def texParameteri(target: Int, parameter: Int, value: Int): Unit
  def texSubImage2D(target: Int, x: Int, y: Int, width: Int, height: Int, rgba: Array[Byte]): Unit
  def createRenderTexture(width: Int, height: Int): Int
  def genFramebuffer(texture: Int): Int
  def bindFramebuffer(framebuffer: Int): Unit
  def deleteFramebuffer(framebuffer: Int): Unit
  def drawArrays(mode: Int, first: Int, count: Int): Unit
  def drawElements(mode: Int, count: Int, dataType: Int, offset: Long): Unit
}

final class ProxyDepthTarget(val framebuffer: Int, val texture: Int)
final class ProxyTexture(val id: Int, val width: Int, val height: Int)

trait OpenGLPlatformProxy extends PlatformProxy {
  def openGLProxy: OpenGLProxy
}

/** Mix the shared Application or OpenGLGameObjectApp into this base. */
abstract class WiredOpenGLPlatform(platform: OpenGLPlatformProxy)
    extends WiredProxyPlatform(platform) with OpenGLProvider with FontProvider {
  private val gl = platform.openGLProxy

  override def runOnOpenGLThread(task: => Unit): Unit = gl.dispatch(() => task)
  override private[sgl] def loadGlyphRasterizer(bytes: Array[Byte]): Loader[GlyphRasterizer] =
    gl.loadRasterizer(bytes)

  override val OpenGL: OpenGL = new OpenGL {
    type Shader = Int
    type Program = Int
    type Buffer = Int
    type VertexArray = Int
    type Texture = Int
    type Framebuffer = Int
    type UniformLocation = Int
    type AttributeLocation = Int

    type ShaderType = Int
    type ShaderParameter = Int
    type ProgramParameter = Int
    type Capability = Int
    type Face = Int
    type BlendFactor = Int
    type BufferTarget = Int
    type BufferUsage = Int
    type TextureTarget = Int
    type TextureUnit = Int
    type TextureParameter = Int
    type TextureParameterValue = Int
    type DataType = Int
    type DrawMode = Int
    type ClearMask = Int

    override val ShaderHeader: String = "#version 300 es\nprecision mediump float;\n"

    override val ColorBufferBit: Int = 0x00004000
    override val DepthBufferBit: Int = 0x00000100

    override val FloatType: Int = 0x1406
    override val UnsignedShortType: Int = 0x1403
    override val UnsignedIntType: Int = 0x1405
    override val Triangles: Int = 0x0004

    override val DepthTest: Int = 0x0B71
    override val CullFace: Int = 0x0B44
    override val Back: Int = 0x0405
    override val Blend: Int = 0x0BE2
    override val ScissorTest: Int = 0x0C11
    override val SrcAlpha: Int = 0x0302
    override val One: Int = 1
    override val OneMinusSrcAlpha: Int = 0x0303

    override val VertexShader: Int = 0x8B31
    override val FragmentShader: Int = 0x8B30
    override val CompileStatus: Int = 0x8B81
    override val LinkStatus: Int = 0x8B82

    override val ArrayBuffer: Int = 0x8892
    override val ElementArrayBuffer: Int = 0x8893
    override val StaticDraw: Int = 0x88E4

    override val Texture2D: Int = 0x0DE1
    override val Texture0: Int = 0x84C0
    override val TextureMinFilter: Int = 0x2801
    override val TextureMagFilter: Int = 0x2800
    override val TextureWrapS: Int = 0x2802
    override val TextureWrapT: Int = 0x2803
    override val Linear: Int = 0x2601
    override val Nearest: Int = 0x2600
    override val ClampToEdge: Int = 0x812F
    override val Repeat: Int = 0x2901
    override val NearestMipmapLinear: Int = 0x2702
    override val LinearMipmapLinear: Int = 0x2703

    override def clearMask(mask: ClearMask, masks: ClearMask*): ClearMask = masks.foldLeft(mask)(_ | _)

    private def location(id: Int): Option[Int] = Option.when(id >= 0)(id)
    override def useNoProgram(): Unit = useProgram(0)
    override def unbindVertexArray(): Unit = bindVertexArray(0)
    override def unbindBuffer(target: Int): Unit = bindBuffer(target, 0)
    override def unbindTexture(target: Int): Unit = bindTexture(target, 0)
    override def unbindFramebuffer(): Unit = bindFramebuffer(0)
    override def textureUnit(index: Int): Int = Texture0 + index
    override lazy val maxTextureUnits: Int = gl.maxTextureUnits
    override private[sgl] lazy val maxTextureSize: Int = gl.maxTextureSize
    override def bufferDataFloat(target: Int, data: Array[Float], usage: Int): Unit =
      bufferDataFloat(target, data, data.length, usage)
    override def createTextureImage2D(width: Int, height: Int, rgba: Array[Byte]): TextureImage =
      new TextureImage(gl.createTexture(width, height, rgba), width, height)
    override def loadTextureImage2D(asset: DrawableAsset): Loader[TextureImage] =
      loadTexture2DResource(asset.bestVariantForDpi(Window.logicalPpi).resourceName, TextureFilter.Nearest, true)
    override def loadTextureImage2D(asset: RawImageAsset): Loader[TextureImage] =
      loadTexture2DResource(asset.resourceName, TextureFilter.Nearest, true)
    override def createDepthTarget(width: Int, height: Int): (Framebuffer, Texture) = {
      val target = gl.createDepthTarget(width, height)
      (target.framebuffer, target.texture)
    }
    override private[sgl] def loadTexture2DImage(
        encoded: Array[Byte], filter: TextureFilter, generateMipmaps: Boolean
    ): Loader[TextureImage] =
      gl.loadEncodedTexture(encoded, if(filter == TextureFilter.Linear) Linear else Nearest, generateMipmaps)
        .map(image => new TextureImage(image.id, image.width, image.height))
    override private[sgl] def loadTexture2DResource(
        resourceName: String, filter: TextureFilter, generateMipmaps: Boolean
    ): Loader[TextureImage] =
      gl.loadTexture(resourceName, if(filter == TextureFilter.Linear) Linear else Nearest, generateMipmaps)
        .map(image => new TextureImage(image.id, image.width, image.height))

    override def viewport(x: Int, y: Int, width: Int, height: Int): Unit =
      gl.viewport(x, y, width, height)
    override def enable(capability: Int): Unit =
      gl.enable(capability)
    override def disable(capability: Int): Unit =
      gl.disable(capability)
    override def cullFace(mode: Int): Unit =
      gl.cullFace(mode)
    override def blendFunc(source: Int, destination: Int): Unit =
      gl.blendFunc(source, destination)
    override def blendFuncSeparate(sourceRGB: Int, destinationRGB: Int, sourceAlpha: Int, destinationAlpha: Int): Unit =
      gl.blendFuncSeparate(sourceRGB, destinationRGB, sourceAlpha, destinationAlpha)
    override def depthMask(write: Boolean): Unit =
      gl.depthMask(write)
    override def scissor(x: Int, y: Int, width: Int, height: Int): Unit =
      gl.scissor(x, y, width, height)
    override def clearColor(red: Float, green: Float, blue: Float, alpha: Float): Unit =
      gl.clearColor(red, green, blue, alpha)
    override def clear(mask: Int): Unit =
      gl.clear(mask)
    override def createShader(shaderType: Int): Int =
      gl.createShader(shaderType)
    override def shaderSource(shader: Int, source: String): Unit =
      gl.shaderSource(shader, source)
    override def compileShader(shader: Int): Unit =
      gl.compileShader(shader)
    override def getShaderParameter(shader: Int, parameter: Int): Int =
      gl.getShaderParameter(shader, parameter)
    override def getShaderInfoLog(shader: Int): String =
      gl.getShaderInfoLog(shader)
    override def deleteShader(shader: Int): Unit =
      gl.deleteShader(shader)
    override def createProgram(): Int =
      gl.createProgram()
    override def attachShader(program: Int, shader: Int): Unit =
      gl.attachShader(program, shader)
    override def linkProgram(program: Int): Unit =
      gl.linkProgram(program)
    override def getProgramParameter(program: Int, parameter: Int): Int =
      gl.getProgramParameter(program, parameter)
    override def getProgramInfoLog(program: Int): String =
      gl.getProgramInfoLog(program)
    override def useProgram(program: Int): Unit =
      gl.useProgram(program)
    override def deleteProgram(program: Int): Unit =
      gl.deleteProgram(program)
    override def genVertexArray(): Int =
      gl.genVertexArray()
    override def bindVertexArray(vertexArray: Int): Unit =
      gl.bindVertexArray(vertexArray)
    override def deleteVertexArray(vertexArray: Int): Unit =
      gl.deleteVertexArray(vertexArray)
    override def genBuffer(): Int =
      gl.genBuffer()
    override def bindBuffer(target: Int, buffer: Int): Unit =
      gl.bindBuffer(target, buffer)
    override def deleteBuffer(buffer: Int): Unit =
      gl.deleteBuffer(buffer)
    override def bufferDataFloat(target: Int, data: Array[Float], length: Int, usage: Int): Unit =
      gl.bufferDataFloat(target, data, length, usage)
    override def bufferDataShort(target: Int, data: Array[Short], usage: Int): Unit =
      gl.bufferDataShort(target, data, usage)
    override def getAttribLocation(program: Int, name: String): Option[Int] =
      location(gl.getAttribLocation(program, name))
    override def getUniformLocation(program: Int, name: String): Option[Int] =
      location(gl.getUniformLocation(program, name))
    override def uniformMatrix4fv(location: Int, transpose: Boolean, value: Array[Float]): Unit =
      gl.uniformMatrix4fv(location, transpose, value)
    override def uniform1i(location: Int, value: Int): Unit =
      gl.uniform1i(location, value)
    override def uniform1f(location: Int, value: Float): Unit =
      gl.uniform1f(location, value)
    override def enableVertexAttribArray(index: Int): Unit =
      gl.enableVertexAttribArray(index)
    override def vertexAttribPointer(index: Int, size: Int, dataType: Int, normalized: Boolean, stride: Int, offset: Long): Unit =
      gl.vertexAttribPointer(index, size, dataType, normalized, stride, offset)
    override def genTexture(): Int =
      gl.genTexture()
    override def activeTexture(texture: Int): Unit =
      gl.activeTexture(texture)
    override def bindTexture(target: Int, texture: Int): Unit =
      gl.bindTexture(target, texture)
    override def deleteTexture(texture: Int): Unit =
      gl.deleteTexture(texture)
    override def texParameteri(target: Int, parameter: Int, value: Int): Unit =
      gl.texParameteri(target, parameter, value)
    override def texSubImage2D(target: Int, x: Int, y: Int, width: Int, height: Int, rgba: Array[Byte]): Unit =
      gl.texSubImage2D(target, x, y, width, height, rgba)
    override def createRenderTexture(width: Int, height: Int): Int =
      gl.createRenderTexture(width, height)
    override def genFramebuffer(texture: Int): Int =
      gl.genFramebuffer(texture)
    override def bindFramebuffer(framebuffer: Int): Unit =
      gl.bindFramebuffer(framebuffer)
    override def deleteFramebuffer(framebuffer: Int): Unit =
      gl.deleteFramebuffer(framebuffer)
    override def drawArrays(mode: Int, first: Int, count: Int): Unit =
      gl.drawArrays(mode, first, count)
    override def drawElements(mode: Int, count: Int, dataType: Int, offset: Long): Unit =
      gl.drawElements(mode, count, dataType, offset)
  }
}
