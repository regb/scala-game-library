package sgl.engine.gameobject.opengl

import sgl.{ClipRect, FontProvider, OpenGLProvider, SystemProvider, VertexBatch, WindowProvider}
import sgl.engine.gameobject.ClearColor
import sgl.assets.{AssetReloads, TextureFilter}
import sgl.engine.gameobject.render.{EmbeddedPage, GpuRenderer, PageKey, ResourcePage, SceneLights, ShadowPass}
import sgl.engine.gameobject.render2d.Bloom
import sgl.engine.gameobject.render3d.{MeshData, PointLight3D}
import sgl.geometry.Mat4
import sgl.util.Loader

/** @param reloads hot-reloaded images are uploaded again and swapped under
  *   the textures that show them. Disabled by default.
  */
final class OpenGLRenderer(
    private[opengl] val app: OpenGLProvider with FontProvider with SystemProvider with WindowProvider,
    reloads: AssetReloads = AssetReloads.Disabled
) extends GpuRenderer(app, reloads) {
  private[opengl] val GL = app.OpenGL

  private type GLProgram = GL.Program
  private type GLTexture = GL.Texture
  private type GLVertexArray = GL.VertexArray
  private type GLBuffer = GL.Buffer
  private type GLUniformLocation = GL.UniformLocation

  private[opengl] final class GLMesh(
      val vao: GL.VertexArray, val vertexBuffer: GL.Buffer, val indexBuffer: GL.Buffer,
      val indexCount: Int, val indexType: GL.DataType
  )
  private[opengl] final class GLShapes(val vertexArray: GL.VertexArray, val buffer: GL.Buffer)
  // An effect is another program over the same vertices.
  private[opengl] final class GLEffect(val program: GL.Program) {
    val placement: GL.UniformLocation = requireUniform(program, "u_placement")
    // Not there when the effect has no use for what is in it.
    val values: Option[GL.UniformLocation] = GL.getUniformLocation(program, "u_effect")
  }

  override protected type Texture = GL.Texture
  override protected type MeshBuffers = GLMesh
  override protected type Shapes = GLShapes
  override protected type EffectProgram = GLEffect

  override protected val maxTextureSize: Int = GL.maxTextureSize
  override protected val textureSlots: Int = scala.math.min(VertexBatch.MaxSlots, GL.maxTextureUnits)

  private val program: GLProgram = createProgram()

  // A program painting shapes, whose vertices are a position, a color, texture
  // coordinates, and the slot of their texture: 0 for none, then from 1.
  private final class PaintProgram(val program: GLProgram, val positionSize: Int) {
    val floatsPerVertex: Int = positionSize + 7
    val position: GL.AttributeLocation = requireAttribute(program, "a_position")
    val color: GL.AttributeLocation = requireAttribute(program, "a_color")
    val uv: GL.AttributeLocation = requireAttribute(program, "a_uv")
    val slot: GL.AttributeLocation = requireAttribute(program, "a_slot")
    val batch = new VertexBatch[GLTexture](floatsPerVertex, textureSlots)

    GL.useProgram(program)
    (0 until textureSlots).foreach(i => GL.uniform1i(requireUniform(program, s"u_texture$i"), i))
    GL.useNoProgram()
  }
  private val paint2D = new PaintProgram(createPaintProgram(
    "2D", "vec2",
    // A scale and an offset in the first column, and a color in the second.
    "uniform mat4 u_placement;",
    "vec4(a_position * u_placement[0].xy + u_placement[0].zw, 0.0, 1.0)",
    "a_color * u_placement[1]"
  ), positionSize = 2)
  private val paint3D = new PaintProgram(createPaintProgram(
    "3D", "vec3",
    // The fog of the scene is by the distance of each fragment.
    "uniform mat4 u_viewProjection;\n      out highp vec3 v_world;",
    "u_viewProjection * vec4(a_position, 1.0);\n        v_world = a_position",
    "a_color",
    fog = true
  ), positionSize = 3)
  private val mvpLocation: GLUniformLocation = requireUniform(program, "u_mvp")
  private val modelLocation: GLUniformLocation = requireUniform(program, "u_model")
  private val textureLocation: GLUniformLocation = requireUniform(program, "u_texture")
  private val emissiveLocation: GLUniformLocation = requireUniform(program, "u_emissive")
  private val regionLocation: GLUniformLocation = requireUniform(program, "u_region")
  private val litLocation: GLUniformLocation = requireUniform(program, "u_lit")
  private val lightsLocation: GLUniformLocation = requireUniform(program, "u_lights")
  private val pointPositionsLocation: GLUniformLocation = requireUniform(program, "u_pointPositions")
  private val pointColorsLocation: GLUniformLocation = requireUniform(program, "u_pointColors")
  private val lightViewProjectionLocation: GLUniformLocation = requireUniform(program, "u_lightViewProjection")
  private val shadowMapLocation: GLUniformLocation = requireUniform(program, "u_shadowMap")
  private val fogLocation: GLUniformLocation = requireUniform(program, "u_fog")
  private val viewProjection3DLocation: GLUniformLocation = requireUniform(paint3D.program, "u_viewProjection")
  private val fog3DLocation: GLUniformLocation = requireUniform(paint3D.program, "u_fog")
  private val placementLocation: GLUniformLocation = requireUniform(paint2D.program, "u_placement")
  private val vao2D: GLVertexArray = GL.genVertexArray()
  private val vbo2D: GLBuffer = GL.genBuffer()
  // Buffers of the painted 3D drawings, made by the first frame that has any.
  private var buffers3D: Option[(GLVertexArray, GLBuffer)] = None

  GL.enable(GL.DepthTest)

  override protected def runOnRenderThread(body: => Unit): Unit = app.runOnOpenGLThread(body)

  override def resize(width: Int, height: Int): Unit =
    GL.viewport(0, 0, width, height)

  override protected def createTexture(width: Int, height: Int, rgba: Array[Byte], smooth: Boolean): GLTexture = {
    GL.activeTexture(GL.Texture0)
    val texture = GL.createTextureImage2D(width, height, rgba).texture
    if(smooth) {
      GL.texParameteri(GL.Texture2D, GL.TextureMinFilter, GL.Linear)
      GL.texParameteri(GL.Texture2D, GL.TextureMagFilter, GL.Linear)
    }
    GL.unbindTexture(GL.Texture2D)
    texture
  }

  override protected def updateTexture(texture: GLTexture, x: Int, y: Int, width: Int, height: Int, rgba: Array[Byte]): Unit = {
    GL.activeTexture(GL.Texture0)
    GL.bindTexture(GL.Texture2D, texture)
    GL.texSubImage2D(GL.Texture2D, x, y, width, height, rgba)
    GL.unbindTexture(GL.Texture2D)
  }

  override protected def loadPage(page: PageKey): Loader[GLTexture] = {
    val image = page match {
      case page: ResourcePage => GL.loadTexture2DResource(page.resourceName, page.filter, generateMipmaps = !page.atlasPage)
      case page: EmbeddedPage => GL.loadTexture2DImage(page.image, page.filter, generateMipmaps = true)
    }
    image.map(_.texture)
  }

  // Backends upload an image clamped and read at its full size alone: what a
  // page asks for beyond that is set here, on the mipmaps they made.
  override protected def pageLoaded(key: PageKey, texture: GLTexture): Unit = if(key.mipmaps || key.repeat) {
    GL.bindTexture(GL.Texture2D, texture)
    if(key.mipmaps) {
      val smallest = if(key.filter == TextureFilter.Linear) GL.LinearMipmapLinear else GL.NearestMipmapLinear
      GL.texParameteri(GL.Texture2D, GL.TextureMinFilter, smallest)
    }
    if(key.repeat) {
      GL.texParameteri(GL.Texture2D, GL.TextureWrapS, GL.Repeat)
      GL.texParameteri(GL.Texture2D, GL.TextureWrapT, GL.Repeat)
    }
    GL.unbindTexture(GL.Texture2D)
  }

  override protected def deleteTexture(texture: GLTexture): Unit = GL.deleteTexture(texture)

  override protected def uploadMesh(data: MeshData): GLMesh = {
    GL.useProgram(program)

    val vertexArray = GL.genVertexArray()
    GL.bindVertexArray(vertexArray)

    val vbo = GL.genBuffer()
    GL.bindBuffer(GL.ArrayBuffer, vbo)
    GL.bufferDataFloat(GL.ArrayBuffer, data.vertices, GL.StaticDraw)

    val ibo = GL.genBuffer()
    GL.bindBuffer(GL.ElementArrayBuffer, ibo)
    if(data.isWide) GL.bufferDataInt(GL.ElementArrayBuffer, data.wideIndices, GL.StaticDraw)
    else GL.bufferDataShort(GL.ElementArrayBuffer, data.indices, GL.StaticDraw)

    val stride = 8 * 4
    val positionLocation = requireAttribute(program, "a_position")
    GL.enableVertexAttribArray(positionLocation)
    GL.vertexAttribPointer(positionLocation, 3, GL.FloatType, normalized = false, stride, 0L)

    val normalLocation = requireAttribute(program, "a_normal")
    GL.enableVertexAttribArray(normalLocation)
    GL.vertexAttribPointer(normalLocation, 3, GL.FloatType, normalized = false, stride, 3L * 4L)

    val uvLocation = requireAttribute(program, "a_uv")
    GL.enableVertexAttribArray(uvLocation)
    GL.vertexAttribPointer(uvLocation, 2, GL.FloatType, normalized = false, stride, 6L * 4L)

    GL.unbindVertexArray()
    val indexType = if(data.isWide) GL.UnsignedIntType else GL.UnsignedShortType
    new GLMesh(vertexArray, vbo, ibo, data.indexCount, indexType)
  }

  override protected def deleteMesh(mesh: GLMesh): Unit = {
    GL.deleteBuffer(mesh.indexBuffer)
    GL.deleteBuffer(mesh.vertexBuffer)
    GL.deleteVertexArray(mesh.vao)
  }

  // Leaves another vertex array and buffer bound than before: the batch of the
  // frame binds its own when it is drawn.
  override protected def uploadShapes(vertices: Array[Float], length: Int): GLShapes = {
    val vertexArray = GL.genVertexArray()
    val buffer = GL.genBuffer()
    GL.bindVertexArray(vertexArray)
    GL.bindBuffer(GL.ArrayBuffer, buffer)
    describeVertices(paint2D)
    if(length > 0) GL.bufferDataFloat(GL.ArrayBuffer, vertices, length, GL.StaticDraw)
    GL.unbindVertexArray()
    new GLShapes(vertexArray, buffer)
  }

  override protected def deleteShapes(shapes: GLShapes): Unit = {
    GL.deleteBuffer(shapes.buffer)
    GL.deleteVertexArray(shapes.vertexArray)
  }

  override protected def compileEffect(source: String): GLEffect = {
    val program = createPaintProgram(
      "Effect", "vec2",
      "uniform mat4 u_placement;\n      uniform mat4 u_effect;\n      out vec2 v_position;",
      // Where the vertex is in the space of the drawing, baked or not.
      "vec4(a_position * u_placement[0].xy + u_placement[0].zw, 0.0, 1.0);\n        v_position = (gl_Position.xy - u_effect[0].zw) / u_effect[0].xy",
      "a_color * u_placement[1]",
      effect = Some(source)
    )
    GL.useProgram(program)
    (0 until textureSlots).foreach(i => GL.getUniformLocation(program, s"u_texture$i").foreach(GL.uniform1i(_, i)))
    GL.useNoProgram()
    new GLEffect(program)
  }

  override protected def deleteEffectProgram(effect: GLEffect): Unit = GL.deleteProgram(effect.program)

  override protected def clearScreen(color: ClearColor): Unit = {
    GL.clearColor(color.red, color.green, color.blue, color.alpha)
    GL.clear(GL.clearMask(GL.ColorBufferBit, GL.DepthBufferBit))
  }

  // Sets up blending and the vertex layout, shared by 2D and 3D, around `draw`.
  private def paintWith(paint: PaintProgram, vertexArray: GLVertexArray, buffer: GLBuffer)(draw: Batch => Unit): Unit = {
    GL.enable(GL.Blend)
    // Colors come out of the shader multiplied by their alpha.
    GL.blendFunc(GL.One, GL.OneMinusSrcAlpha)
    GL.useProgram(paint.program)
    GL.bindVertexArray(vertexArray)
    GL.bindBuffer(GL.ArrayBuffer, buffer)
    describeVertices(paint)

    paint.batch.clear()
    draw(paint.batch)
    flush(paint.batch, vertexArray, buffer)

    GL.unbindBuffer(GL.ArrayBuffer)
    GL.unbindVertexArray()
    GL.useNoProgram()
    GL.disable(GL.Blend)
  }

  // Describes the vertices of the bound buffer to the bound vertex array.
  private def describeVertices(paint: PaintProgram): Unit = {
    val stride = paint.floatsPerVertex * 4
    def attribute(location: GL.AttributeLocation, size: Int, offset: Int): Unit = {
      GL.enableVertexAttribArray(location)
      GL.vertexAttribPointer(location, size, GL.FloatType, normalized = false, stride, offset * 4L)
    }
    attribute(paint.position, paint.positionSize, 0)
    attribute(paint.color, 4, paint.positionSize)
    attribute(paint.uv, 2, paint.positionSize + 4)
    attribute(paint.slot, 1, paint.positionSize + 6)
  }

  // Meshes are drawn on the screen first, and hide nothing of what is in 2D.
  override protected def drawShapes2D(paint: Batch => Unit): Unit = {
    GL.disable(GL.DepthTest)
    paintWith(paint2D, vao2D, vbo2D) { batch =>
      GL.uniformMatrix4fv(placementLocation, transpose = false, placed)
      placementNow = placementLocation
      paint(batch)
    }
    GL.enable(GL.DepthTest)
  }

  override protected def flush2D(): Unit = flush(paint2D.batch, vao2D, vbo2D)

  override protected def clipTo(clip: Option[ClipRect]): Unit =
    ClipRect.set(GL, clip, app.Window.width, app.Window.height)

  // The placement of the program in use, while the batch is being drawn.
  private var placementNow: GLUniformLocation = placementLocation

  override protected def startEffect(effect: Option[(GLEffect, Array[Float])]): Unit = effect match {
    case Some((program, values)) =>
      GL.useProgram(program.program)
      program.values.foreach(GL.uniformMatrix4fv(_, transpose = false, values))
      placementNow = program.placement
      GL.uniformMatrix4fv(placementNow, transpose = false, placed)
    case None =>
      GL.useProgram(paint2D.program)
      placementNow = placementLocation
  }

  private def bindUnit(unit: Int, texture: GLTexture): Unit = {
    GL.activeTexture(GL.textureUnit(unit))
    GL.bindTexture(GL.Texture2D, texture)
  }

  // Texture units used by the baked drawings of a batch.
  private var bakedUnits = 0

  private def flush(batch: Batch, vertexArray: GLVertexArray, buffer: GLBuffer): Unit = {
    if(!batch.isEmpty) {
      // Making baked drawings has bound others.
      GL.bindVertexArray(vertexArray)
      GL.bindBuffer(GL.ArrayBuffer, buffer)
      if(batch.length > 0) GL.bufferDataFloat(GL.ArrayBuffer, batch.values, batch.length, GL.StaticDraw)
      bakedUnits = 0
      val used = batch.foreachRun(bindUnit) { (first, count) => GL.drawArrays(GL.Triangles, first, count) }
      var unit = scala.math.max(used, bakedUnits) - 1
      // A bound texture could not be deleted or drawn into freely.
      while(unit >= 0) {
        GL.activeTexture(GL.textureUnit(unit))
        GL.unbindTexture(GL.Texture2D)
        unit -= 1
      }
    }
    batch.clear()
  }

  // Between the draw calls of the 2D batch, whose vertex array is bound again.
  override protected def drawBaked(shapes: GLShapes, runs: Vector[ShapeRun], placement: Array[Float]): Unit = {
    GL.uniformMatrix4fv(placementNow, transpose = false, placement)
    GL.bindVertexArray(shapes.vertexArray)
    runs.foreach { run =>
      run.textures.indices.foreach(i => bindUnit(i, run.textures(i)))
      bakedUnits = scala.math.max(bakedUnits, run.textures.size)
      GL.drawArrays(GL.Triangles, run.first, run.count)
    }
    GL.bindVertexArray(vao2D)
    GL.uniformMatrix4fv(placementNow, transpose = false, placed)
  }

  private final class GlowTarget(val width: Int, val height: Int) {
    private val divisor = 4
    val smallWidth: Int = scala.math.max(1, width / divisor)
    val smallHeight: Int = scala.math.max(1, height / divisor)
    val sceneTexture: GLTexture = GL.createRenderTexture(width, height)
    val scene: GL.Framebuffer = GL.genFramebuffer(sceneTexture)
    val firstTexture: GLTexture = GL.createRenderTexture(smallWidth, smallHeight)
    val first: GL.Framebuffer = GL.genFramebuffer(firstTexture)
    val secondTexture: GLTexture = GL.createRenderTexture(smallWidth, smallHeight)
    val second: GL.Framebuffer = GL.genFramebuffer(secondTexture)
    def delete(): Unit = {
      Vector(scene, first, second).foreach(GL.deleteFramebuffer)
      Vector(sceneTexture, firstTexture, secondTexture).foreach(GL.deleteTexture)
    }
  }
  private final class GlowPrograms {
    private val vertex = """
      layout(location = 0) in vec2 a_position;
      out vec2 v_uv;
      void main() {
        gl_Position = vec4(a_position, 0.0, 1.0);
        v_uv = a_position * 0.5 + 0.5;
      }
    """
    // What is brighter than the threshold, averaged over the pixels it stands for.
    val bright: GLProgram = link(vertex, """
      in vec2 v_uv;
      uniform sampler2D u_texture0;
      uniform mat4 u_values;
      out vec4 out_color;
      vec3 excess(vec2 uv) {
        vec3 c = texture(u_texture0, uv).rgb;
        float most = max(c.r, max(c.g, c.b));
        return c * max(0.0, most - u_values[0].z) / max(most, 0.001);
      }
      void main() {
        vec2 o = u_values[0].xy;
        out_color = vec4((excess(v_uv + o) + excess(v_uv - o) + excess(v_uv + vec2(o.x, -o.y)) + excess(v_uv + vec2(-o.x, o.y))) * 0.25, 1.0);
      }
    """)
    val blur: GLProgram = link(vertex, """
      in vec2 v_uv;
      uniform sampler2D u_texture0;
      uniform mat4 u_values;
      out vec4 out_color;
      void main() {
        vec2 o = u_values[0].xy;
        vec3 c = texture(u_texture0, v_uv).rgb * 0.227;
        c += (texture(u_texture0, v_uv + o * 1.385).rgb + texture(u_texture0, v_uv - o * 1.385).rgb) * 0.316;
        c += (texture(u_texture0, v_uv + o * 3.231).rgb + texture(u_texture0, v_uv - o * 3.231).rgb) * 0.0703;
        out_color = vec4(c, 1.0);
      }
    """)
    val join: GLProgram = link(vertex, """
      in vec2 v_uv;
      uniform sampler2D u_texture0;
      uniform sampler2D u_texture1;
      uniform mat4 u_values;
      out vec4 out_color;
      void main() {
        vec4 scene = texture(u_texture0, v_uv);
        out_color = vec4(scene.rgb + texture(u_texture1, v_uv).rgb * u_values[0].x, 1.0);
      }
    """)
    val vertexArray: GLVertexArray = GL.genVertexArray()
    private val buffer: GLBuffer = GL.genBuffer()
    GL.bindVertexArray(vertexArray)
    GL.bindBuffer(GL.ArrayBuffer, buffer)
    GL.bufferDataFloat(GL.ArrayBuffer, Array(-1f, -1f, 3f, -1f, -1f, 3f), GL.StaticDraw)
    GL.getAttribLocation(bright, "a_position").foreach { location =>
      GL.enableVertexAttribArray(location)
      GL.vertexAttribPointer(location, 2, GL.FloatType, normalized = false, 8, 0L)
    }
    GL.unbindVertexArray()
    Vector(bright, blur, join).foreach { program =>
      GL.useProgram(program)
      GL.getUniformLocation(program, "u_texture0").foreach(GL.uniform1i(_, 0))
      GL.getUniformLocation(program, "u_texture1").foreach(GL.uniform1i(_, 1))
    }
    GL.useNoProgram()

    private def link(vertexSource: String, fragmentSource: String): GLProgram = {
      val vertexShader = compileShader(GL.VertexShader, GL.ShaderHeader + vertexSource)
      val fragmentShader = compileShader(GL.FragmentShader, GL.ShaderHeader + fragmentSource)
      val program = GL.createProgram()
      GL.attachShader(program, vertexShader)
      GL.attachShader(program, fragmentShader)
      GL.linkProgram(program)
      if(GL.getProgramParameter(program, GL.LinkStatus) == 0) throw new RuntimeException("Glow program link failed: " + GL.getProgramInfoLog(program))
      GL.deleteShader(vertexShader)
      GL.deleteShader(fragmentShader)
      program
    }
    def pass(program: GLProgram, a: Float, b: Float, c: Float): Unit = {
      GL.useProgram(program)
      GL.getUniformLocation(program, "u_values").foreach(GL.uniformMatrix4fv(_, transpose = false, Array(a, b, c, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)))
      GL.drawArrays(GL.Triangles, 0, 3)
    }
    def delete(): Unit = {
      Vector(bright, blur, join).foreach(GL.deleteProgram)
      GL.deleteBuffer(buffer)
      GL.deleteVertexArray(vertexArray)
    }
  }
  private var glowTargets: Option[GlowTarget] = None
  private var glowPrograms: Option[GlowPrograms] = None

  private def glowTarget(width: Int, height: Int): GlowTarget = glowTargets match {
    case Some(target) if target.width == width && target.height == height => target
    case old =>
      old.foreach(_.delete())
      val target = new GlowTarget(scala.math.max(1, width), scala.math.max(1, height))
      glowTargets = Some(target)
      target
  }

  // From the texture of the world to the screen, with what glows added.
  private def glow(target: GlowTarget, bloom: Bloom): Unit = {
    val programs = glowPrograms.getOrElse {
      val created = new GlowPrograms
      glowPrograms = Some(created)
      created
    }
    val dx = 1f / target.smallWidth
    val dy = 1f / target.smallHeight
    def from(texture: GLTexture): Unit = {
      GL.activeTexture(GL.Texture0)
      GL.bindTexture(GL.Texture2D, texture)
    }
    GL.bindVertexArray(programs.vertexArray)
    GL.viewport(0, 0, target.smallWidth, target.smallHeight)
    GL.bindFramebuffer(target.first)
    from(target.sceneTexture)
    programs.pass(programs.bright, 1f / target.width, 1f / target.height, bloom.threshold)
    var i = 0
    while(i < 2) {
      GL.bindFramebuffer(target.second)
      from(target.firstTexture)
      programs.pass(programs.blur, dx * (1f + i), 0f, 0f)
      GL.bindFramebuffer(target.first)
      from(target.secondTexture)
      programs.pass(programs.blur, 0f, dy * (1f + i), 0f)
      i += 1
    }
    GL.unbindFramebuffer()
    GL.viewport(0, 0, target.width, target.height)
    GL.activeTexture(GL.textureUnit(1))
    GL.bindTexture(GL.Texture2D, target.firstTexture)
    from(target.sceneTexture)
    programs.pass(programs.join, bloom.intensity, 0f, 0f)
    GL.unbindTexture(GL.Texture2D)
    GL.activeTexture(GL.textureUnit(1))
    GL.unbindTexture(GL.Texture2D)
    GL.activeTexture(GL.Texture0)
    GL.unbindVertexArray()
    GL.useNoProgram()
  }

  override protected def drawGlowing(bloom: Bloom)(world: => Unit): Unit = {
    val target = glowTarget(app.Window.width, app.Window.height)
    GL.bindFramebuffer(target.scene)
    try {
      GL.clear(GL.clearMask(GL.ColorBufferBit))
      world
    } finally GL.unbindFramebuffer()
    GL.disable(GL.DepthTest)
    glow(target, bloom)
    GL.enable(GL.DepthTest)
  }

  private final class ShadowTarget(val resolution: Int) {
    val (framebuffer, texture) = GL.createDepthTarget(resolution, resolution)

    def delete(): Unit = {
      GL.deleteFramebuffer(framebuffer)
      GL.deleteTexture(texture)
    }
  }
  // Draws depth alone. With `cutout`, it leaves out what a cutout material
  // does, from the image the mesh program draws it with.
  private final class ShadowProgram(cutout: Boolean) {
    val program: GLProgram = linkProgram(if(cutout) "Cutout shadow" else "Shadow", s"""
      // Where the mesh program has them, in the vertex arrays of meshes.
      layout(location = 0) in vec3 a_position;
      ${if(cutout) "layout(location = 2) in vec2 a_uv;\n      out vec2 v_uv;" else ""}
      uniform mat4 u_model;
      uniform mat4 u_lightViewProjection;
      void main() {
        gl_Position = u_lightViewProjection * (u_model * vec4(a_position, 1.0));
        ${if(cutout) "v_uv = a_uv;" else ""}
      }
    """, if(cutout) s"""
      in vec2 v_uv;
      uniform sampler2D u_texture;
      uniform mat4 u_region;
      void main() {
        $CutoutSource
      }
    """ else """
      void main() {}
    """)
    val model: GLUniformLocation = requireUniform(program, "u_model")
    val lightViewProjection: GLUniformLocation = requireUniform(program, "u_lightViewProjection")
    val region: Option[GLUniformLocation] = if(cutout) Some(requireUniform(program, "u_region")) else None
    if(cutout) {
      GL.useProgram(program)
      GL.uniform1i(requireUniform(program, "u_texture"), 0)
    }
  }
  private var shadowTarget: Option[ShadowTarget] = None
  private var shadowProgram: Option[ShadowProgram] = None
  // Made by the first cutout material that casts a shadow.
  private var cutoutShadowProgram: Option[ShadowProgram] = None

  // The body shared by the programs that sample a material: the place of
  // `v_uv` in its image, and nothing drawn where a cutout material has none.
  private def CutoutSource: String = """
        vec2 uv = u_region[0].xy + v_uv * u_region[0].zw;
        if (u_region[3].y == 0.0) uv = clamp(uv, u_region[1].xy, u_region[1].zw);
        vec4 texel = texture(u_texture, uv);
        if (texel.a * u_region[2].w < u_region[3].x) discard;
  """

  override protected def prepareShadowMap(resolution: Int): Unit =
    if(!shadowTarget.exists(_.resolution == resolution)) {
      releaseShadowMap()
      shadowTarget = Some(new ShadowTarget(resolution))
    }

  override protected def releaseShadowMap(): Unit = {
    shadowTarget.foreach(_.delete())
    shadowTarget = None
  }

  // Whether the program of the cutout materials is the one in use.
  private var castingCutouts = false
  private var lightOfShadows: Array[Float] = null

  override protected def drawShadows(pass: ShadowPass)(cast: => Unit): Unit = {
    val shadow = shadowProgram.getOrElse {
      val created = new ShadowProgram(cutout = false)
      shadowProgram = Some(created)
      created
    }
    lightOfShadows = pass.lightViewProjection.values
    castingCutouts = false
    shadowTarget.foreach(target => GL.bindFramebuffer(target.framebuffer))
    try {
      GL.viewport(0, 0, pass.resolution, pass.resolution)
      GL.clear(GL.clearMask(GL.DepthBufferBit))
      GL.useProgram(shadow.program)
      GL.uniformMatrix4fv(shadow.lightViewProjection, transpose = false, lightOfShadows)
      cast
    } finally {
      if(castingCutouts) GL.unbindTexture(GL.Texture2D)
      GL.unbindVertexArray()
      GL.useNoProgram()
      GL.unbindFramebuffer()
      GL.viewport(0, 0, app.Window.width, app.Window.height)
    }
  }

  override protected def castShadow(mesh: GLMesh, model: Mat4): Unit =
    shadowProgram.foreach(cast(_, mesh, model))

  override protected def castCutoutShadow(mesh: GLMesh, texture: GLTexture, placement: Array[Float], model: Mat4): Unit = {
    val cutout = cutoutShadowProgram.getOrElse {
      val created = new ShadowProgram(cutout = true)
      cutoutShadowProgram = Some(created)
      created
    }
    if(!castingCutouts) {
      castingCutouts = true
      GL.useProgram(cutout.program)
      GL.uniformMatrix4fv(cutout.lightViewProjection, transpose = false, lightOfShadows)
      GL.activeTexture(GL.Texture0)
    }
    cutout.region.foreach(GL.uniformMatrix4fv(_, transpose = false, placement))
    GL.bindTexture(GL.Texture2D, texture)
    cast(cutout, mesh, model)
  }

  private def cast(program: ShadowProgram, mesh: GLMesh, model: Mat4): Unit = {
    GL.uniformMatrix4fv(program.model, transpose = false, model.values)
    GL.bindVertexArray(mesh.vao)
    GL.drawElements(GL.Triangles, mesh.indexCount, mesh.indexType, 0L)
  }

  private val ShadowMapUnit = 1

  override protected def drawMeshes(
      lights: Option[SceneLights], shadow: Option[ShadowPass], fog: Option[Array[Float]]
  )(draw: => Unit): Unit = {
    val shadowMap = shadow.flatMap(pass => shadowTarget.map(target => (target, pass)))
    GL.useProgram(program)
    GL.activeTexture(GL.Texture0)
    GL.uniform1i(textureLocation, 0)
    GL.uniform1i(litLocation, if(lights.isDefined) 1 else 0)
    // Without a shadow map the sampler reads the material's unit, unused.
    GL.uniform1i(shadowMapLocation, if(shadowMap.isDefined) ShadowMapUnit else 0)
    lights.foreach { lights =>
      GL.uniformMatrix4fv(lightsLocation, transpose = false, lights.values)
      GL.uniformMatrix4fv(pointPositionsLocation, transpose = false, lights.pointPositions)
      GL.uniformMatrix4fv(pointColorsLocation, transpose = false, lights.pointColors)
    }
    meshFogSet = setFog(fogLocation, meshFogSet, fog)
    shadowMap.foreach { case (target, pass) =>
      GL.uniformMatrix4fv(lightViewProjectionLocation, transpose = false, pass.lightViewProjection.values)
      bindUnit(ShadowMapUnit, target.texture)
      GL.activeTexture(GL.Texture0)
    }
    try draw
    finally {
      GL.unbindVertexArray()
      GL.unbindTexture(GL.Texture2D)
      if(shadowMap.isDefined) {
        // A bound shadow map could not be drawn into by the next frame.
        GL.activeTexture(GL.textureUnit(ShadowMapUnit))
        GL.unbindTexture(GL.Texture2D)
        GL.activeTexture(GL.Texture0)
      }
      GL.useNoProgram()
    }
  }

  override protected def drawMesh(
      mesh: GLMesh, texture: GLTexture, placement: Array[Float], emissive: Float, model: Mat4, mvp: Mat4
  ): Unit = {
    GL.uniformMatrix4fv(mvpLocation, transpose = false, mvp.values)
    GL.uniformMatrix4fv(modelLocation, transpose = false, model.values)
    GL.uniformMatrix4fv(regionLocation, transpose = false, placement)
    GL.uniform1f(emissiveLocation, emissive)
    GL.bindTexture(GL.Texture2D, texture)
    GL.bindVertexArray(mesh.vao)
    GL.drawElements(GL.Triangles, mesh.indexCount, mesh.indexType, 0L)
  }

  override protected def drawShapes3D(viewProjection: Mat4, fog: Option[Array[Float]])(paint: Batch => Unit): Unit = {
    val (vertexArray, buffer) = buffers3D.getOrElse {
      val created = (GL.genVertexArray(), GL.genBuffer())
      buffers3D = Some(created)
      created
    }
    // Meshes hide what is behind them; the drawings themselves blend.
    GL.depthMask(write = false)
    try {
      paintWith(paint3D, vertexArray, buffer) { batch =>
        GL.uniformMatrix4fv(viewProjection3DLocation, transpose = false, viewProjection.values)
        paintFogSet = setFog(fog3DLocation, paintFogSet, fog)
        paint(batch)
      }
    } finally GL.depthMask(write = true)
  }

  // Whether the mesh program, and the one of painted drawings, have a fog.
  private var meshFogSet = false
  private var paintFogSet = false
  // A program starts with zeros, which is no fog.
  private lazy val noFog = new Array[Float](16)

  // Called with the program of `location` in use: gives it the fog, and
  // returns whether it has one. Without fog, nothing is sent again once the
  // program knows.
  private def setFog(location: GLUniformLocation, wasSet: Boolean, fog: Option[Array[Float]]): Boolean = {
    fog match {
      case Some(values) => GL.uniformMatrix4fv(location, transpose = false, values)
      case None => if(wasSet) GL.uniformMatrix4fv(location, transpose = false, noFog)
    }
    fog.isDefined
  }

  override protected def disposeGpu(): Unit = {
    GL.useNoProgram()
    GL.unbindVertexArray()
    GL.unbindBuffer(GL.ArrayBuffer)
    GL.unbindBuffer(GL.ElementArrayBuffer)
    GL.unbindTexture(GL.Texture2D)

    glowTargets.foreach(_.delete())
    glowPrograms.foreach(_.delete())
    shadowProgram.foreach(shadow => GL.deleteProgram(shadow.program))
    cutoutShadowProgram.foreach(shadow => GL.deleteProgram(shadow.program))

    GL.deleteBuffer(vbo2D)
    GL.deleteVertexArray(vao2D)
    buffers3D.foreach { case (vertexArray, buffer) =>
      GL.deleteBuffer(buffer)
      GL.deleteVertexArray(vertexArray)
    }
    GL.deleteProgram(paint3D.program)
    GL.deleteProgram(paint2D.program)
    GL.deleteProgram(program)
  }

  private def createProgram(): GLProgram = linkProgram("Mesh", """

      // The shadow program finds the position there too.
      layout(location = 0) in vec3 a_position;
      layout(location = 1) in vec3 a_normal;
      layout(location = 2) in vec2 a_uv;

      uniform mat4 u_mvp;
      uniform mat4 u_model;
      uniform mat4 u_lightViewProjection;

      out vec3 v_normal;
      out vec2 v_uv;
      out vec3 v_world;
      out vec3 v_shadow;

      void main() {
        gl_Position = u_mvp * vec4(a_position, 1.0);
        v_normal = normalize(transpose(inverse(mat3(u_model))) * a_normal);
        v_uv = a_uv;
        vec4 world = u_model * vec4(a_position, 1.0);
        v_world = world.xyz;
        v_shadow = (u_lightViewProjection * world).xyz;
      }
    """, s"""

      in vec3 v_normal;
      in vec2 v_uv;
      in highp vec3 v_world;
      in highp vec3 v_shadow;

      uniform sampler2D u_texture;
      uniform float u_emissive;
      // Where the image is in the texture: offset and scale, then the bounds
      // its coordinates are clamped to, then the linear RGB base color with
      // its alpha, then the alpha below which a cutout material draws nothing
      // and 1 for an image that repeats.
      uniform mat4 u_region;

      // Whether the scene's lights shade the mesh, instead of the fixed light.
      uniform bool u_lit;
      // Ambient color; direction toward the sun; sun color, with the shadow
      // depth bias in w, negative without a shadow map.
      uniform highp mat4 u_lights;
      // A point light per column: position and range, 0 when unused, and color.
      uniform highp mat4 u_pointPositions;
      uniform mat4 u_pointColors;
      uniform highp sampler2D u_shadowMap;
      // The fog's color with, in w, how much of it a unit of distance adds,
      // 0 without fog; the camera's position with, in w, where the fog starts.
      uniform highp mat4 u_fog;

      // The slope of a surface to the sun beyond which its depth bias stops
      // growing, about 84 degrees, where the sun lights it at a tenth.
      const highp float MaxShadowSlope = 10.0;

      out vec4 out_color;

      vec3 toLinear(vec3 color) {
        return mix(color / 12.92, pow((color + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), color));
      }

      vec3 toSrgb(vec3 color) {
        return mix(12.92 * color, 1.055 * pow(color, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), color));
      }

      // How much of the sun reaches the fragment, for a surface whose normal
      // makes `facing` with the direction toward the sun.
      float sunVisibility(float facing) {
        highp float bias = u_lights[2].w;
        if (bias < 0.0) return 1.0;
        highp vec3 uvz = v_shadow * 0.5 + 0.5;
        // Outside of the shadow cube, nothing is shadowed.
        if (any(lessThan(uvz, vec3(0.0))) || any(greaterThan(uvz, vec3(1.0)))) return 1.0;
        highp vec2 texel = 1.0 / vec2(textureSize(u_shadowMap, 0));
        // Across a texel of the map, a surface at an angle to the sun goes
        // deeper by the tangent of the angle, in texels of depth, since the
        // map is a cube. The samples below reach a texel and a half away.
        highp float slope = min(sqrt(max(0.0, 1.0 - facing * facing)) / facing, MaxShadowSlope);
        highp float depth = uvz.z - bias - 1.5 * slope * texel.x;
        // Averages the comparisons of 3x3 texels around, not their depths.
        float visible = 0.0;
        for (int y = -1; y <= 1; ++y) {
          for (int x = -1; x <= 1; ++x) {
            visible += step(depth, texture(u_shadowMap, uvz.xy + texel * vec2(x, y)).r);
          }
        }
        return visible / 9.0;
      }

      // Linear light reaching the fragment.
      vec3 sceneLight(vec3 normal) {
        vec3 light = u_lights[0].rgb;
        float facing = dot(normal, u_lights[1].xyz);
        if (facing > 0.0) light += u_lights[2].rgb * facing * sunVisibility(facing);
        for (int i = 0; i < ${PointLight3D.MaxActive}; ++i) {
          highp float range = u_pointPositions[i].w;
          if (range <= 0.0) break;
          highp vec3 toLight = u_pointPositions[i].xyz - v_world;
          highp float away = length(toLight);
          if (away >= range) continue;
          float fade = 1.0 - away / range;
          float lambert = max(dot(normal, toLight / max(away, 0.00001)), 0.0);
          light += u_pointColors[i].rgb * (lambert * fade * fade);
        }
        return light;
      }

      void main() {
        vec3 normal = normalize(v_normal);
        $CutoutSource
        vec3 color = texel.rgb;
        vec3 tint = u_region[2].rgb;
        if (u_lit) {
          vec3 light = max(vec3(u_emissive), sceneLight(normal));
          color = toSrgb(toLinear(color) * tint * light);
        } else {
          vec3 light_dir = normalize(vec3(-0.5, 0.4, 1.0));
          float diffuse = max(dot(normal, light_dir), 0.0);
          float light = max(u_emissive, 0.18 + diffuse * 0.9);
          // Images are sRGB and the base color was made linear. A white base
          // color leaves the image as it is.
          if (any(notEqual(tint, vec3(1.0)))) color = toSrgb(toLinear(color) * tint);
          color *= light;
        }
        // Over the color as it is shown, so that all of the fog is its color.
        highp float fog = clamp((distance(v_world, u_fog[1].xyz) - u_fog[1].w) * u_fog[0].w, 0.0, 1.0);
        out_color = vec4(mix(color, u_fog[0].rgb, fog), 1.0);
      }
    """)

  private def linkProgram(name: String, vertexSource: String, fragmentSource: String): GLProgram = {
    val vertexShader = compileShader(GL.VertexShader, GL.ShaderHeader + vertexSource)
    val fragmentShader = compileShader(GL.FragmentShader, GL.ShaderHeader + fragmentSource)
    val shaderProgram = GL.createProgram()
    GL.attachShader(shaderProgram, vertexShader)
    GL.attachShader(shaderProgram, fragmentShader)
    GL.linkProgram(shaderProgram)
    if(GL.getProgramParameter(shaderProgram, GL.LinkStatus) == 0) {
      throw new RuntimeException(name + " program link failed: " + GL.getProgramInfoLog(shaderProgram))
    }
    GL.deleteShader(vertexShader)
    GL.deleteShader(fragmentShader)
    shaderProgram
  }

  // Colored or textured shapes, in 2D or 3D depending on their positions.
  private def createPaintProgram(
      name: String, positionType: String, uniforms: String, projected: String, color: String,
      effect: Option[String] = None, fog: Boolean = false
  ): GLProgram = {
    val vertexShaderSource = GL.ShaderHeader + s"""

      // In fixed places, since effects share the vertex arrays.
      layout(location = 0) in $positionType a_position;
      layout(location = 1) in vec4 a_color;
      layout(location = 2) in vec2 a_uv;
      layout(location = 3) in float a_slot;
      $uniforms
      out vec4 v_color;
      out vec2 v_uv;
      flat out float v_slot;

      void main() {
        gl_Position = $projected;
        v_color = $color;
        v_uv = a_uv;
        v_slot = a_slot;
      }
    """

    val fragmentShaderSource = VertexBatch.fragmentShader(GL.ShaderHeader, textureSlots, additive = true, effect, fog)

    val vertexShader = compileShader(GL.VertexShader, vertexShaderSource)
    val fragmentShader = compileShader(GL.FragmentShader, fragmentShaderSource)
    val shaderProgram = GL.createProgram()
    GL.attachShader(shaderProgram, vertexShader)
    GL.attachShader(shaderProgram, fragmentShader)
    GL.linkProgram(shaderProgram)
    if(GL.getProgramParameter(shaderProgram, GL.LinkStatus) == 0) {
      throw new RuntimeException(name + " program link failed: " + GL.getProgramInfoLog(shaderProgram))
    }
    GL.deleteShader(vertexShader)
    GL.deleteShader(fragmentShader)
    shaderProgram
  }

  private def compileShader(shaderType: GL.ShaderType, source: String): GL.Shader = {
    val shader = GL.createShader(shaderType)
    GL.shaderSource(shader, source)
    GL.compileShader(shader)
    if(GL.getShaderParameter(shader, GL.CompileStatus) == 0) {
      throw new RuntimeException("Shader compilation failed: " + GL.getShaderInfoLog(shader))
    }
    shader
  }

  private def requireAttribute(program: GLProgram, name: String): GL.AttributeLocation =
    GL.getAttribLocation(program, name).getOrElse(throw new RuntimeException("Missing attribute: " + name))

  private def requireUniform(program: GLProgram, name: String): GLUniformLocation =
    GL.getUniformLocation(program, name).getOrElse(throw new RuntimeException("Missing uniform: " + name))
}
