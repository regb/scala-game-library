package sgl

import sgl.assets.DrawableAsset
import sgl.util.Loader

/** Implements the Canvas API with the portable [[OpenGLProvider]] API.
  *
  * The renderer uses top-left pixel coordinates, CPU-side affine transforms,
  * shader-based solid and textured triangles, and scissor rectangles. It can
  * therefore run unchanged on desktop OpenGL, OpenGL ES, WebGL 2, and the
  * surfaceless headless backend.
  */
trait OpenGLCanvasProvider extends BatchedCanvasProvider with Application {
  this: OpenGLProvider with FontProvider with WindowProvider with SystemProvider =>

  object OpenGLCanvasGraphics extends BatchedGraphics {
    /** A bitmap made from a texture, which it then owns. */
    final class OpenGLBitmap(image: OpenGL.TextureImage) extends CanvasBitmap(canvasImage(image))
  }
  override val Graphics: OpenGLCanvasGraphics.type = OpenGLCanvasGraphics

  private[sgl] override type CanvasTexture = OpenGL.Texture

  private def canvasImage(image: OpenGL.TextureImage): CanvasImage =
    new CanvasImage(image.texture, image.width, image.height)

  private var initialized = false
  private var program: OpenGL.Program = _
  private var vertexArray: OpenGL.VertexArray = _
  private var vertexBuffer: OpenGL.Buffer = _

  private[sgl] override def loadCanvasImage(asset: DrawableAsset): Loader[CanvasImage] =
    OpenGL.loadTextureImage2D(asset).map(canvasImage)

  private[sgl] override def releaseCanvasImage(image: CanvasImage): Unit = runOnOpenGLThread {
    flushCanvas()
    OpenGL.deleteTexture(image.texture)
  }

  private[sgl] override def newCanvasGlyphs(): GlyphCache[OpenGL.Texture] = new GlyphCache[OpenGL.Texture](
    size => {
      OpenGL.activeTexture(OpenGL.Texture0)
      val page = OpenGL.createTextureImage2D(size, size, new Array[Byte](size * size * 4)).texture
      OpenGL.texParameteri(OpenGL.Texture2D, OpenGL.TextureMinFilter, OpenGL.Linear)
      OpenGL.texParameteri(OpenGL.Texture2D, OpenGL.TextureMagFilter, OpenGL.Linear)
      OpenGL.unbindTexture(OpenGL.Texture2D)
      page
    },
    (page, x, y, width, height, rgba) => {
      OpenGL.activeTexture(OpenGL.Texture0)
      OpenGL.bindTexture(OpenGL.Texture2D, page)
      OpenGL.texSubImage2D(OpenGL.Texture2D, x, y, width, height, rgba)
      OpenGL.unbindTexture(OpenGL.Texture2D)
    },
    page => OpenGL.deleteTexture(page),
    OpenGL.maxTextureSize
  )

  // Once there is an OpenGL context to ask.
  private[sgl] override lazy val canvasTextureSlots: Int = scala.math.min(VertexBatch.MaxSlots, OpenGL.maxTextureUnits)

  private[sgl] override def beginCanvas(): Unit = {
    initializeRenderer()
    OpenGL.viewport(0, 0, Window.width, Window.height)
    OpenGL.disable(OpenGL.DepthTest)
    OpenGL.disable(OpenGL.CullFace)
    OpenGL.disable(OpenGL.ScissorTest)
    OpenGL.enable(OpenGL.Blend)
    OpenGL.blendSourceOver()
    OpenGL.useProgram(program)
    OpenGL.bindVertexArray(vertexArray)
  }

  private[sgl] override def endCanvas(): Unit = {
    OpenGL.disable(OpenGL.ScissorTest)
    OpenGL.unbindTexture(OpenGL.Texture2D)
    OpenGL.unbindVertexArray()
    OpenGL.useNoProgram()
  }

  private[sgl] override def drawCanvasBatch(batch: VertexBatch[OpenGL.Texture]): Unit = {
    OpenGL.bindVertexArray(vertexArray)
    OpenGL.bindBuffer(OpenGL.ArrayBuffer, vertexBuffer)
    OpenGL.bufferDataFloat(OpenGL.ArrayBuffer, batch.values, batch.length, OpenGL.StaticDraw)
    var unit = batch.foreachRun { (unit, texture) =>
      OpenGL.activeTexture(OpenGL.textureUnit(unit))
      OpenGL.bindTexture(OpenGL.Texture2D, texture)
    } { (first, count) => OpenGL.drawArrays(OpenGL.Triangles, first, count) } - 1
    while(unit >= 0) {
      OpenGL.activeTexture(OpenGL.textureUnit(unit))
      OpenGL.unbindTexture(OpenGL.Texture2D)
      unit -= 1
    }
  }

  private[sgl] override def setCanvasClip(clip: Option[ClipRect]): Unit =
    ClipRect.set(OpenGL, clip, Window.width, Window.height)

  abstract override def dispose(): Unit = {
    try super.dispose()
    finally disposeOpenGLCanvas()
  }

  /** Releases shader and buffer resources owned by this Canvas renderer. */
  final def disposeOpenGLCanvas(): Unit = if(initialized) {
    OpenGL.deleteBuffer(vertexBuffer)
    OpenGL.deleteVertexArray(vertexArray)
    disposeCanvasGlyphs()
    OpenGL.deleteProgram(program)
    initialized = false
  }

  private def initializeRenderer(): Unit = if(!initialized) {
    val vertexShader = compileShader(OpenGL.VertexShader, OpenGL.ShaderHeader + """
      in vec2 a_position;
      in vec2 a_texcoord;
      in vec4 a_color;
      in float a_slot;
      out vec2 v_uv;
      out vec4 v_color;
      flat out float v_slot;
      void main() {
        gl_Position = vec4(a_position, 0.0, 1.0);
        v_uv = a_texcoord;
        v_color = a_color;
        v_slot = a_slot;
      }
    """)
    val fragmentShader = compileShader(OpenGL.FragmentShader, VertexBatch.fragmentShader(OpenGL.ShaderHeader, canvasTextureSlots))

    program = OpenGL.createProgram()
    OpenGL.attachShader(program, vertexShader)
    OpenGL.attachShader(program, fragmentShader)
    OpenGL.linkProgram(program)
    if(OpenGL.getProgramParameter(program, OpenGL.LinkStatus) == 0)
      throw new RuntimeException("OpenGL Canvas program link failed: " + OpenGL.getProgramInfoLog(program))
    OpenGL.deleteShader(vertexShader)
    OpenGL.deleteShader(fragmentShader)

    vertexArray = OpenGL.genVertexArray()
    vertexBuffer = OpenGL.genBuffer()
    OpenGL.bindVertexArray(vertexArray)
    OpenGL.bindBuffer(OpenGL.ArrayBuffer, vertexBuffer)
    val stride = BatchedCanvasProvider.VertexFloats * 4
    configureAttribute("a_position", 2, stride, 0L)
    configureAttribute("a_texcoord", 2, stride, 2L * 4L)
    configureAttribute("a_color", 4, stride, 4L * 4L)
    configureAttribute("a_slot", 1, stride, 8L * 4L)
    OpenGL.useProgram(program)
    (0 until canvasTextureSlots).foreach { i =>
      OpenGL.getUniformLocation(program, s"u_texture$i").foreach(OpenGL.uniform1i(_, i))
    }
    OpenGL.useNoProgram()
    OpenGL.unbindBuffer(OpenGL.ArrayBuffer)
    OpenGL.unbindVertexArray()
    initialized = true
  }

  private def compileShader(shaderType: OpenGL.ShaderType, source: String): OpenGL.Shader = {
    val shader = OpenGL.createShader(shaderType)
    OpenGL.shaderSource(shader, source)
    OpenGL.compileShader(shader)
    if(OpenGL.getShaderParameter(shader, OpenGL.CompileStatus) == 0) {
      val log = OpenGL.getShaderInfoLog(shader)
      OpenGL.deleteShader(shader)
      throw new RuntimeException("OpenGL Canvas shader compilation failed: " + log)
    }
    shader
  }

  private def configureAttribute(name: String, size: Int, stride: Int, offset: Long): Unit = {
    val location = OpenGL.getAttribLocation(program, name).getOrElse(
      throw new IllegalStateException("OpenGL Canvas attribute is missing: " + name)
    )
    OpenGL.enableVertexAttribArray(location)
    OpenGL.vertexAttribPointer(location, size, OpenGL.FloatType, normalized = false, stride, offset)
  }
}
