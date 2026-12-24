package sgl

import stainless.annotation._
import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks
import stainless.lang.StaticChecks.{require => _, assert => _, assume => _, _}

import sgl.assets.{DrawableAsset, RawImageAsset, TextureFilter}
import sgl.util.Loader

/** Provides a small, portable OpenGL ES 3.0 / WebGL 2 style rendering API.
  *
  * This provider intentionally models the common subset shared by Android GLES,
  * WebGL 2, and native OpenGL ES. It is lower-level than [[CanvasProvider]] and
  * meant for games/renderers that want direct GPU control.
  *
  * Most OpenGL/WebGL objects and enum families are represented with abstract
  * types. Backends can map them to their native representation, while portable
  * game code gets compile-time protection against mixing unrelated handles such
  * as programs, shaders, textures, and buffers.
  */
trait OpenGLProvider {
  this: SystemProvider =>

  /** Run a task on the thread/context that owns this OpenGL/WebGL context.
    *
    * Desktop backends with strict context affinity override this and enqueue the
    * task for the render loop. Single-threaded/browser backends can execute it
    * immediately.
    */
  def runOnOpenGLThread(task: => Unit): Unit = task

  trait OpenGL {
    type Shader
    type Program
    type Buffer
    type VertexArray
    type Texture
    type Framebuffer
    type UniformLocation
    type AttributeLocation

    type ShaderType
    type ShaderParameter
    type ProgramParameter
    type Capability
    type Face
    type BlendFactor
    type BufferTarget
    type BufferUsage
    type TextureTarget
    type TextureUnit
    type TextureParameter
    type TextureParameterValue
    type DataType
    type DrawMode
    type ClearMask

    val ShaderHeader: String

    val ColorBufferBit: ClearMask
    val DepthBufferBit: ClearMask

    val FloatType: DataType
    val UnsignedShortType: DataType
    val UnsignedIntType: DataType
    val Triangles: DrawMode

    val DepthTest: Capability
    val CullFace: Capability
    val Back: Face
    val Blend: Capability
    val ScissorTest: Capability
    val One: BlendFactor
    val SrcAlpha: BlendFactor
    val OneMinusSrcAlpha: BlendFactor

    val VertexShader: ShaderType
    val FragmentShader: ShaderType
    val CompileStatus: ShaderParameter
    val LinkStatus: ProgramParameter

    val ArrayBuffer: BufferTarget
    val ElementArrayBuffer: BufferTarget
    val StaticDraw: BufferUsage

    val Texture2D: TextureTarget
    val Texture0: TextureUnit
    val TextureMinFilter: TextureParameter
    val TextureMagFilter: TextureParameter
    val TextureWrapS: TextureParameter
    val TextureWrapT: TextureParameter
    val Linear: TextureParameterValue
    val Nearest: TextureParameterValue
    val ClampToEdge: TextureParameterValue
    val Repeat: TextureParameterValue
    // Minification filters that read the mipmaps of a texture that has them.
    val NearestMipmapLinear: TextureParameterValue
    val LinearMipmapLinear: TextureParameterValue

    def clearMask(mask: ClearMask, masks: ClearMask*): ClearMask

    def viewport(x: Int, y: Int, width: Int, height: Int): Unit = {
      StaticChecks.require(width >= 0 && height >= 0)
      AbstractMethodBody[Unit]()
    }
    def enable(capability: Capability): Unit
    def disable(capability: Capability): Unit
    def cullFace(mode: Face): Unit
    def blendFunc(source: BlendFactor, destination: BlendFactor): Unit

    /** Like blendFunc, with other factors for the alpha channel. */
    def blendFuncSeparate(
        sourceRGB: BlendFactor, destinationRGB: BlendFactor,
        sourceAlpha: BlendFactor, destinationAlpha: BlendFactor
    ): Unit

    /** Blends by the source alpha, and keeps an opaque frame opaque.
      *
      * With blendFunc(SrcAlpha, OneMinusSrcAlpha), translucent drawings lower
      * the alpha of the frame: a web page then shows through the canvas, and
      * captured frames are translucent.
      */
    final def blendSourceOver(): Unit =
      blendFuncSeparate(SrcAlpha, OneMinusSrcAlpha, One, OneMinusSrcAlpha)

    /** Whether drawing writes to the depth buffer. */
    def depthMask(write: Boolean): Unit
    def scissor(x: Int, y: Int, width: Int, height: Int): Unit = {
      StaticChecks.require(width >= 0 && height >= 0)
      AbstractMethodBody[Unit]()
    }
    def clearColor(red: Float, green: Float, blue: Float, alpha: Float): Unit
    def clear(mask: ClearMask): Unit

    def createShader(shaderType: ShaderType): Shader
    def shaderSource(shader: Shader, source: String): Unit
    def compileShader(shader: Shader): Unit
    def getShaderParameter(shader: Shader, parameter: ShaderParameter): Int
    def getShaderInfoLog(shader: Shader): String
    def deleteShader(shader: Shader): Unit

    def createProgram(): Program
    def attachShader(program: Program, shader: Shader): Unit
    def linkProgram(program: Program): Unit
    def getProgramParameter(program: Program, parameter: ProgramParameter): Int
    def getProgramInfoLog(program: Program): String
    def useProgram(program: Program): Unit
    def useNoProgram(): Unit
    def deleteProgram(program: Program): Unit

    def genVertexArray(): VertexArray
    def bindVertexArray(vertexArray: VertexArray): Unit
    def unbindVertexArray(): Unit
    def deleteVertexArray(vertexArray: VertexArray): Unit

    def genBuffer(): Buffer
    def bindBuffer(target: BufferTarget, buffer: Buffer): Unit
    def unbindBuffer(target: BufferTarget): Unit
    def deleteBuffer(buffer: Buffer): Unit
    def bufferDataFloat(target: BufferTarget, data: Array[Float], usage: BufferUsage): Unit

    /** Uploads the first `length` elements of `data`, for an array that is
      * larger than what it holds and is used again every frame.
      */
    def bufferDataFloat(target: BufferTarget, data: Array[Float], length: Int, usage: BufferUsage): Unit = {
      StaticChecks.require(0 <= length && length <= data.length)
      bufferDataFloat(target, java.util.Arrays.copyOf(data, length), usage)
    }
    def bufferDataShort(target: BufferTarget, data: Array[Short], usage: BufferUsage): Unit

    /** Uploads 32-bit values, such as the indices of a mesh of more vertices
      * than 16 bits can number. By default they go as pairs of shorts, low
      * half first, which are the same bytes on the little-endian platforms
      * SGL runs on.
      */
    def bufferDataInt(target: BufferTarget, data: Array[Int], usage: BufferUsage): Unit = {
      require(java.nio.ByteOrder.nativeOrder == java.nio.ByteOrder.LITTLE_ENDIAN, "32-bit buffers need a little-endian platform")
      val halves = new Array[Short](data.length * 2)
      var i = 0
      while(i < data.length) {
        halves(i * 2) = data(i).toShort
        halves(i * 2 + 1) = (data(i) >>> 16).toShort
        i += 1
      }
      bufferDataShort(target, halves, usage)
    }

    def getAttribLocation(program: Program, name: String): Option[AttributeLocation]
    def getUniformLocation(program: Program, name: String): Option[UniformLocation]
    def uniformMatrix4fv(location: UniformLocation, transpose: Boolean, value: Array[Float]): Unit = {
      StaticChecks.require(value.length >= 16 && value.length % 16 == 0)
      AbstractMethodBody[Unit]()
    }
    def uniform1i(location: UniformLocation, value: Int): Unit
    def uniform1f(location: UniformLocation, value: Float): Unit
    def enableVertexAttribArray(index: AttributeLocation): Unit
    def vertexAttribPointer(index: AttributeLocation, size: Int, dataType: DataType, normalized: Boolean, stride: Int, offset: Long): Unit = {
      StaticChecks.require(1 <= size && size <= 4 && stride >= 0 && offset >= 0L)
      AbstractMethodBody[Unit]()
    }

    def genTexture(): Texture
    def activeTexture(texture: TextureUnit): Unit

    /** The texture unit of that index, from 0 to `maxTextureUnits - 1`. */
    def textureUnit(index: Int): TextureUnit = {
      StaticChecks.require(index >= 0)
      AbstractMethodBody[TextureUnit]()
    }

    /** How many textures a fragment shader can read in one draw. */
    @pure
    def maxTextureUnits: Int = { AbstractMethodBody[Int]() }.ensuring(res => res > 0)

    def bindTexture(target: TextureTarget, texture: Texture): Unit
    def unbindTexture(target: TextureTarget): Unit
    def deleteTexture(texture: Texture): Unit
    def texParameteri(target: TextureTarget, parameter: TextureParameter, value: TextureParameterValue): Unit

    /** A texture together with the dimensions of its decoded source image. */
    final class TextureImage(val texture: Texture, val width: Int, val height: Int) {
      require(width > 0 && height > 0, "Texture image dimensions must be positive")
    }

    def createTextureImage2D(width: Int, height: Int, rgba: Array[Byte]): TextureImage = {
      StaticChecks.require(0 < width && width <= 16384 && 0 < height && height <= 16384 && rgba.length == width * height * 4)
      AbstractMethodBody[TextureImage]()
    }

    /** Replaces a rectangle of the bound texture with tightly packed RGBA8
      * pixels, in rows from the top of the rectangle. The texture must have been
      * created with [[createTextureImage2D]].
      */
    def texSubImage2D(target: TextureTarget, x: Int, y: Int, width: Int, height: Int, rgba: Array[Byte]): Unit = {
      StaticChecks.require(x >= 0 && y >= 0 && 0 <= width && width <= 16384 && 0 <= height && height <= 16384 &&
        rgba.length == width * height * 4)
      AbstractMethodBody[Unit]()
    }

    /** An empty texture that can be drawn into, smoothed and clamped to its edges. */
    def createRenderTexture(width: Int, height: Int): Texture = {
      StaticChecks.require(width > 0 && height > 0)
      AbstractMethodBody[Texture]()
    }

    /** Something to draw into instead of the screen: what is drawn while it is
      * bound ends up in the texture. It has no depth.
      */
    def genFramebuffer(texture: Texture): Framebuffer

    /** Something to draw only depth into, such as a shadow map: a framebuffer
      * and the 24-bit depth texture it draws into, sampled with nearest
      * filtering and clamped to its edges. The red channel of the texture is
      * the depth, from 0 to 1. Leaves drawing directed to the screen. Throws if
      * the device cannot make it. Delete both handles after use.
      */
    def createDepthTarget(width: Int, height: Int): (Framebuffer, Texture) = {
      StaticChecks.require(width > 0 && height > 0)
      AbstractMethodBody[(Framebuffer, Texture)]()
    }
    def bindFramebuffer(framebuffer: Framebuffer): Unit
    /** Drawings go to the screen again. */
    def unbindFramebuffer(): Unit
    def deleteFramebuffer(framebuffer: Framebuffer): Unit

    def loadTextureImage2D(asset: DrawableAsset): Loader[TextureImage]
    def loadTextureImage2D(asset: RawImageAsset): Loader[TextureImage]
    final def loadTexture2D(asset: DrawableAsset): Loader[Texture] = loadTextureImage2D(asset).map(_.texture)
    final def loadTexture2D(asset: RawImageAsset): Loader[Texture] = loadTextureImage2D(asset).map(_.texture)

    /** Loads one physical image resource, such as a texture-atlas page.
      *
      * Unlike [[loadTexture2D]], the caller picks the resource and the sampling
      * policy. Engine renderers use this to share one uploaded atlas page
      * between several drawables. Atlas pages must not generate mipmaps, since
      * whole-page mipmaps blend neighbouring regions.
      */
    private[sgl] def loadTexture2DResource(resourceName: String, filter: TextureFilter, generateMipmaps: Boolean): Loader[TextureImage]

    /** Decodes and uploads an image held in memory, encoded as a file of a
      * format the backend reads, PNG among them. It is as with
      * `loadTexture2DResource`, with the same texture coordinates.
      */
    private[sgl] def loadTexture2DImage(encoded: Array[Byte], filter: TextureFilter, generateMipmaps: Boolean): Loader[TextureImage]

    /** The largest texture width or height the current context accepts. */
    @pure
    private[sgl] def maxTextureSize: Int = { AbstractMethodBody[Int]() }.ensuring(res => res > 0)

    def drawArrays(mode: DrawMode, first: Int, count: Int): Unit = {
      StaticChecks.require(first >= 0 && count >= 0)
      AbstractMethodBody[Unit]()
    }
    def drawElements(mode: DrawMode, count: Int, dataType: DataType, offset: Long): Unit = {
      StaticChecks.require(count >= 0 && offset >= 0L)
      AbstractMethodBody[Unit]()
    }
  }

  val OpenGL: OpenGL
}
