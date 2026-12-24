package sgl.engine.gameobject.opengl

import stainless.lang.StaticChecks
import stainless.lang.StaticChecks.{require => _, assert => _, assume => _, _}
import scala.collection.mutable
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

import sgl.{ClipRect, FontFace, FontProvider, GlyphCache, OpenGLProvider, SystemProvider, VertexBatch, WindowProvider}
import sgl.engine.gameobject.{ClearColor, Color, CompositionError, Scope, World}
import sgl.assets.{AssetChange, AssetChangeListener, AssetReloads, DrawableAsset, FontAsset, RawImageAsset, TextureFilter}
import sgl.engine.gameobject.render2d.{Baked2D, Bloom, Camera2D, Effect2D, Painter2D, Render2D, Texture2D}
import sgl.engine.gameobject.render3d._
import sgl.geometry.{Mat4, Vec2, Vec3}
import sgl.util.{DefaultLoader, Loader, LoggingProvider}

/** @param reloads hot-reloaded images are uploaded again and swapped under
  *   the textures that show them. Disabled by default.
  */
final class OpenGLRenderer(
    private val app: OpenGLProvider with FontProvider with SystemProvider with WindowProvider,
    reloads: AssetReloads = AssetReloads.Disabled
) extends Renderer {
  private val GL = app.OpenGL

  private type GLProgram = GL.Program
  private type GLTexture = GL.Texture
  private type GLVertexArray = GL.VertexArray
  private type GLBuffer = GL.Buffer
  private type GLUniformLocation = GL.UniformLocation

  private sealed trait MeshState
  // The bounds are the least then the greatest corner of the box around the
  // vertices, in the space of the mesh, and null for a mesh without vertices.
  private final case class MeshReady(
      vao: GLVertexArray, vertexBuffer: GLBuffer, indexBuffer: GLBuffer, indexCount: Int, indexType: GL.DataType,
      bounds: Array[Float]
  ) extends MeshState {
    StaticChecks.require(indexCount >= 0)
    StaticChecks.require(bounds == null || bounds.length == 6)
  }
  private final case class MeshFailed(cause: Throwable) extends MeshState
  private case object MeshLoading extends MeshState
  private case object MeshReleased extends MeshState
  // A cutout material has a positive alpha cutoff, also in its placement.
  private final case class GLMaterial(texture: Option[Texture2D], emissive: Float, placement: Array[Float], alphaCutoff: Float) {
    StaticChecks.require(placement.length == 16)
  }

  /** One uploaded image: a standalone asset, a texture-atlas page, or an image held in memory. */
  private sealed trait PageKey {
    def filter: TextureFilter
    /** Whether the image is drawn from its mipmaps when seen small. */
    def mipmaps: Boolean
    /** Whether the image tiles beyond its edges. */
    def repeat: Boolean
  }
  private final case class ResourcePage(
      resourceName: String, filter: TextureFilter, atlasPage: Boolean, mipmaps: Boolean = false, repeat: Boolean = false
  ) extends PageKey
  // Arrays compare by identity: loading the same array again shares its upload.
  private final case class EmbeddedPage(
      image: Array[Byte], filter: TextureFilter = TextureFilter.Nearest, mipmaps: Boolean = false, repeat: Boolean = false
  ) extends PageKey
  private sealed trait PageState
  private final case class PageLoading(loader: Loader[GLTexture]) extends PageState
  private final case class PageReady(texture: GLTexture) extends PageState
  private final case class PageFailed(cause: Throwable) extends PageState

  /** Where an image lives inside its page: `pageU = uOffset + u * uScale`, kept
    * between the minimum and maximum, which are the middles of its edge texels
    * in an atlas.
    *
    * An image that is a page of its own uses the identity. Texture coordinates
    * stay relative to the image, so crops and flips compose unchanged.
    */
  private final case class ImageView(
      page: PageKey,
      uOffset: Float = 0f, vOffset: Float = 0f, uScale: Float = 1f, vScale: Float = 1f,
      uMin: Float = 0f, vMin: Float = 0f, uMax: Float = 1f, vMax: Float = 1f
  ) {
    def u(local: Float): Float = uOffset + local * uScale
    def v(local: Float): Float = vOffset + local * vScale

    def materialPlacement(baseColor: Color): Array[Float] = {
      val placement = meshPlacement(baseColor, uOffset, vOffset, uScale, vScale, uMin, vMin, uMax, vMax)
      if(page.repeat) placement(13) = 1f
      placement
    }
  }
  private final case class ResolvedTexture(texture: GLTexture, view: ImageView)

  /** Where the image is in its texture and how to tint it, for the mesh
    * shader: offset and scale, the bounds coordinates are clamped to, then
    * the linear RGB base color with its alpha, then the alpha below which a
    * cutout material draws nothing, 0 for the others, and 1 for an image that
    * repeats instead of being clamped.
    */
  private def meshPlacement(
      color: Color,
      uOffset: Float = 0f, vOffset: Float = 0f, uScale: Float = 1f, vScale: Float = 1f,
      uMin: Float = 0f, vMin: Float = 0f, uMax: Float = 1f, vMax: Float = 1f
  ): Array[Float] = Array(
    uOffset, vOffset, uScale, vScale,
    uMin, vMin, uMax, vMax,
    color.red, color.green, color.blue, color.alpha,
    0f, 0f, 0f, 0f
  )

  private val program: GLProgram = createProgram()
  // Textures one draw of shapes can mix.
  private val textureSlots: Int = scala.math.min(VertexBatch.MaxSlots, GL.maxTextureUnits)

  // A program painting shapes, whose vertices are a position, a color, texture
  // coordinates, and the slot of their texture: 0 for none, then from 1.
  private final class PaintProgram(val program: GLProgram, val positionSize: Int) {
    StaticChecks.require(1 <= positionSize && positionSize <= 4)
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
  // An effect is another program over the same vertices.
  private final class EffectProgram(val program: GLProgram) {
    val placement: GLUniformLocation = requireUniform(program, "u_placement")
    // Not there when the effect has no use for what is in it.
    val values: Option[GLUniformLocation] = GL.getUniformLocation(program, "u_effect")
  }
  private val effects = mutable.HashSet.empty[Effect2D]
  private val vao2D: GLVertexArray = GL.genVertexArray()
  private val vbo2D: GLBuffer = GL.genBuffer()
  // Buffers of the painted 3D drawings, made by the first frame that has any.
  private var buffers3D: Option[(GLVertexArray, GLBuffer)] = None

  private val meshes = mutable.ArrayBuffer.empty[MeshState]
  // What each texture shows, until it is released.
  private val textures = mutable.ArrayBuffer.empty[Option[ImageView]]
  // Pages own the GPU textures, and go with the last texture that shows them.
  private val pages = mutable.HashMap.empty[PageKey, PageState]
  private val pageUses = mutable.HashMap.empty[PageKey, Int]
  // Only the latest upload of a page is kept; older ones finishing late are deleted.
  private val pageGenerations = mutable.HashMap.empty[PageKey, Long]
  private var nextPageGeneration = 0L
  private val maxTextureSize: Int = GL.maxTextureSize
  private val materials = mutable.ArrayBuffer.empty[Option[GLMaterial]]
  // Sampled by materials without a texture, so that they draw their base color.
  private var whiteTexture: Option[GLTexture] = None
  private def white: GLTexture = whiteTexture.getOrElse {
    val created = GL.createTextureImage2D(1, 1, Array.fill[Byte](4)(-1)).texture
    whiteTexture = Some(created)
    created
  }
  @volatile private var disposed = false

  GL.enable(GL.DepthTest)

  private object imageReloads extends AssetChangeListener {
    override def assetsChanged(change: AssetChange): Unit = reloadImages(change)
  }
  private val stopReloading: () => Unit = reloads.subscribe(imageReloads)

  // What is created in a scope is released with it.
  private def owned[A](scope: Scope)(create: => A)(release: A => Unit): A = {
    ensureActive()
    if(!scope.isActive) throw new CompositionError(s"Cannot create an asset in inactive scope ${scope.name}")
    val asset = create
    scope.onDestroy(() => release(asset))
    asset
  }

  override def createMesh(data: MeshData)(using scope: Scope): Mesh = owned(scope) {
    val id = meshes.size
    meshes += MeshLoading
    app.runOnOpenGLThread {
      if(!disposed && meshes(id) == MeshLoading) {
        try meshes(id) = uploadMesh(data)
        catch { case t: Throwable => if(meshes(id) != MeshReleased) meshes(id) = MeshFailed(t) }
      }
    }
    new Mesh(id)
  }(releaseMesh)

  private def uploadMesh(data: MeshData): MeshReady = {
    GL.useProgram(program)

    val vertexArray = GL.genVertexArray()
    GL.bindVertexArray(vertexArray)

    val vbo = GL.genBuffer()
    GL.bindBuffer(GL.ArrayBuffer, vbo)
    GL.bufferDataFloat(GL.ArrayBuffer, data.vertices, GL.StaticDraw)

    val ibo = GL.genBuffer()
    GL.bindBuffer(GL.ElementArrayBuffer, ibo)
    // As on every platform SGL runs on
    StaticChecks.assume(java.nio.ByteOrder.nativeOrder == java.nio.ByteOrder.LITTLE_ENDIAN)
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
    MeshReady(vertexArray, vbo, ibo, data.indexCount, indexType, boundsOf(data.vertices))
  }

  private def boundsOf(vertices: Array[Float]): Array[Float] = {
    if(vertices.length < 8) return null
    // Such a mesh takes gigabytes
    StaticChecks.assume(vertices.length <= Int.MaxValue - 8)
    val bounds = Array(vertices(0), vertices(1), vertices(2), vertices(0), vertices(1), vertices(2))
    var i = 8
    (while(i + 2 < vertices.length) {
      var axis = 0
      while(axis < 3) {
        val value = vertices(i + axis)
        // A position that is not a number leaves the mesh without bounds.
        if(value.isNaN) return null
        if(value < bounds(axis)) bounds(axis) = value
        if(value > bounds(axis + 3)) bounds(axis + 3) = value
        axis += 1
      }
      i += 8
    }).invariant(0 <= i && i <= Int.MaxValue - 3)
    if(bounds.exists(v => v.isNaN || v.isInfinite)) null else bounds
  }.ensuring(bounds => bounds == null || bounds.length == 6)

  override def loadTexture2D(asset: DrawableAsset)(using Scope): Texture2D = loadView(viewOf(asset))
  override def loadTexture2D(asset: RawImageAsset)(using Scope): Texture2D =
    loadView(ImageView(ResourcePage(asset.resourceName, TextureFilter.Nearest, atlasPage = false)))

  override def loadTexture2D(image: Array[Byte])(using Scope): Texture2D =
    loadView(ImageView(EmbeddedPage(image)))

  private def filterOf(sampling: TextureSampling): TextureFilter =
    if(sampling.smooth) TextureFilter.Linear else TextureFilter.Nearest

  override def loadTexture2D(asset: RawImageAsset, sampling: TextureSampling)(using Scope): Texture2D =
    loadView(ImageView(ResourcePage(asset.resourceName, filterOf(sampling), atlasPage = false, sampling.mipmaps, sampling.repeat)))

  override def loadTexture2D(image: Array[Byte], sampling: TextureSampling)(using Scope): Texture2D =
    loadView(ImageView(EmbeddedPage(image, filterOf(sampling), sampling.mipmaps, sampling.repeat)))

  private def loadView(view: ImageView)(using scope: Scope): Texture2D = owned(scope) {
    val id = textures.size
    textures += Some(view)
    pageUses(view.page) = pageUses.getOrElse(view.page, 0) + 1
    if(!pages.contains(view.page)) { val _ = uploadPage(view.page) }
    new Texture2D(id)
  }(releaseTexture)

  override def whenReady(texture: Texture2D): Loader[Texture2D] = viewOf(texture) match {
    case Some(view) => pageLoader(view.page).map(_ => texture)
    case None => Loader.failed(new IllegalStateException("The texture has been released"))
  }

  private def toLinear(channel: Float): Float =
    if(channel <= 0.04045f) channel / 12.92f else scala.math.pow((channel + 0.055f) / 1.055f, 2.4).toFloat

  private def viewOf(texture: Texture2D): Option[ImageView] =
    if(texture.id >= 0 && texture.id < textures.size) textures(texture.id) else None

  override def createMaterial(texture: Texture2D, emissive: Float)(using Scope): Material =
    createMaterial(Some(texture), emissive, Color.White)

  override def createMaterial(texture: Option[Texture2D], emissive: Float, baseColor: Color)(using Scope): Material =
    createMaterial(texture, emissive, baseColor, alphaCutoff = 0f)

  override def createMaterial(
      texture: Option[Texture2D], emissive: Float, baseColor: Color, alphaCutoff: Float
  )(using scope: Scope): Material = owned(scope) {
    require(alphaCutoff >= 0f && alphaCutoff.isFinite, "The alpha cutoff of a material must be non-negative and finite")
    val id = materials.size
    // The shader multiplies in linear space.
    val linear = Color(toLinear(baseColor.red), toLinear(baseColor.green), toLinear(baseColor.blue), baseColor.alpha)
    val placement = texture.flatMap(viewOf).fold(meshPlacement(linear))(_.materialPlacement(linear))
    placement(12) = alphaCutoff
    materials += Some(GLMaterial(texture, emissive, placement, alphaCutoff))
    new Material(id)
  }(releaseMaterial)

  override def releaseMesh(mesh: Mesh): Unit = {
    if(mesh.id < 0 || mesh.id >= meshes.size) return
    meshes(mesh.id) match {
      case ready: MeshReady =>
        GL.deleteBuffer(ready.indexBuffer)
        GL.deleteBuffer(ready.vertexBuffer)
        GL.deleteVertexArray(ready.vao)
      case _ => ()
    }
    meshes(mesh.id) = MeshReleased
  }

  override def releaseTexture(texture: Texture2D): Unit = viewOf(texture).foreach { view =>
    textures(texture.id) = None
    val uses = pageUses(view.page) - 1
    if(uses > 0) pageUses(view.page) = uses
    else {
      pageUses.remove(view.page)
      pages.remove(view.page).foreach {
        case PageReady(handle) => GL.deleteTexture(handle)
        case _ => ()
      }
      // An upload still under way is no longer the latest, and is deleted.
      // Forgetting the page also frees the key of an in-memory image.
      pageGenerations.remove(view.page)
    }
  }

  override def releaseMaterial(material: Material): Unit = {
    if(material.id >= 0 && material.id < materials.size) materials(material.id) = None
  }

  override def resize(width: Int, height: Int): Unit =
    GL.viewport(0, 0, width, height)

  // World drawings come first, ordered by z; screen drawings follow, ordered
  // by their order. Drawings that compare equal keep their submission order.
  private final case class Queued2D(screen: Boolean, key: Float, draw: Painter2D => Unit)
  private val queue2D = mutable.ArrayBuffer.empty[Queued2D]

  override val render2D: Render2D = new Render2D {
    override def world(z: Float)(draw: Painter2D => Unit): Unit =
      queue2D += Queued2D(screen = false, z, draw)
    override def screen(order: Int)(draw: Painter2D => Unit): Unit =
      queue2D += Queued2D(screen = true, order.toFloat, draw)
  }

  private final case class QueuedMesh(mesh: Mesh, material: Material, transform: Mat4, castsShadow: Boolean)
  private final case class Painted3D(at: Vec3, draw: Painter3D => Unit)
  private val queueMeshes = mutable.ArrayBuffer.empty[QueuedMesh]
  private val queue3D = mutable.ArrayBuffer.empty[Painted3D]

  override val render3D: Render3D = new Render3D {
    override def mesh(mesh: Mesh, material: Material, transform: Mat4, castsShadow: Boolean): Unit =
      queueMeshes += QueuedMesh(mesh, material, transform, castsShadow)
    override def painted(at: Vec3)(draw: Painter3D => Unit): Unit =
      queue3D += Painted3D(at, draw)
  }

  // Counted while a frame is drawn, and given out once it has ended.
  private var shadowDraws = 0
  private var shadowTriangles = 0
  private var meshDraws = 0
  private var meshTriangles = 0
  private var lastStats = RenderStats3D.Empty
  override def stats3D: RenderStats3D = lastStats

  private def clearQueues(): Unit = {
    queue2D.clear()
    queueMeshes.clear()
    queue3D.clear()
  }

  // Glyphs are packed into textures by the first text drawn with them.
  private val glyphCache = new GlyphCache[GLTexture](
    size => {
      GL.activeTexture(GL.Texture0)
      val page = GL.createTextureImage2D(size, size, new Array[Byte](size * size * 4)).texture
      GL.texParameteri(GL.Texture2D, GL.TextureMinFilter, GL.Linear)
      GL.texParameteri(GL.Texture2D, GL.TextureMagFilter, GL.Linear)
      GL.unbindTexture(GL.Texture2D)
      page
    },
    (page, x, y, width, height, rgba) => {
      GL.activeTexture(GL.Texture0)
      GL.bindTexture(GL.Texture2D, page)
      GL.texSubImage2D(GL.Texture2D, x, y, width, height, rgba)
      GL.unbindTexture(GL.Texture2D)
    },
    page => GL.deleteTexture(page),
    GL.maxTextureSize
  )

  override def loadFont(asset: FontAsset)(using scope: Scope): Loader[FontFace] = {
    ensureActive()
    if(!scope.isActive) throw new CompositionError(s"Cannot create an asset in inactive scope ${scope.name}")
    app.loadFontFace(asset).map { font =>
      // The scope may be gone by the time the file is read.
      if(scope.isActive) scope.onDestroy(() => font.close()) else font.close()
      font
    }
  }

  /** A drawing on the GPU: its vertices, and the runs of them that share textures. */
  private final class Compiled(
      val vertexArray: GLVertexArray,
      val buffer: GLBuffer,
      val runs: Vector[CompiledRun],
      // The images it shows, to notice that one has changed.
      val pages: Vector[(PageKey, Option[GLTexture])]
  )
  private final case class CompiledRun(textures: Vector[GLTexture], first: Int, count: Int) {
    StaticChecks.require(first >= 0)
    StaticChecks.require(count >= 0)
  }
  private val bakedDrawings = mutable.HashSet.empty[Baked2D]

  override def bake2D(draw: Painter2D => Unit)(using scope: Scope): Baked2D = owned(scope) {
    val baked = new Baked2D(draw)
    bakedDrawings += baked
    baked
  }(releaseBaked)

  override def releaseBaked(baked: Baked2D): Unit =
    if(bakedDrawings.remove(baked)) deleteCompiled(baked)

  private def deleteCompiled(baked: Baked2D): Unit = baked.compiled match {
    case compiled: Compiled =>
      GL.deleteBuffer(compiled.buffer)
      GL.deleteVertexArray(compiled.vertexArray)
      baked.compiled = null
    case _ => ()
  }

  private def loadedPage(key: PageKey): Option[GLTexture] = pages.get(key) match {
    case Some(PageReady(handle)) => Some(handle)
    case _ => None
  }

  // Filled by one baked drawing at a time, while the batch of the frame is
  // being filled too.
  private lazy val bakeBatch = new Batch(paint2D.floatsPerVertex, textureSlots)

  // Leaves another vertex array and buffer bound than before: the batch of the
  // frame binds its own when it is drawn.
  private def compile(baked: Baked2D): Compiled = {
    deleteCompiled(baked)
    baked.stale = false
    bakeBatch.clear()
    val shown = mutable.LinkedHashSet.empty[PageKey]
    baked.draw(new Painter(
      bakeBatch, left = -1f, top = 1f, space = Vec2(2f, -2f),
      camera = Vec2(0f, 0f), viewport = Vec2(1f, 1f), screenSize = Vec2(1f, 1f), baking = Some(shown)
    ))

    val vertexArray = GL.genVertexArray()
    val buffer = GL.genBuffer()
    GL.bindVertexArray(vertexArray)
    GL.bindBuffer(GL.ArrayBuffer, buffer)
    describeVertices(paint2D)
    if(bakeBatch.length > 0) GL.bufferDataFloat(GL.ArrayBuffer, bakeBatch.values, bakeBatch.length, GL.StaticDraw)
    GL.unbindVertexArray()

    val runs = Vector.newBuilder[CompiledRun]
    var textures = Vector.empty[GLTexture]
    bakeBatch.foreachRun((_, texture) => textures :+= texture) { (first, count) =>
      if(count > 0) runs += CompiledRun(textures, first, count)
      textures = Vector.empty
    }
    bakeBatch.clear()
    val compiled = new Compiled(vertexArray, buffer, runs.result(), shown.iterator.map(key => key -> loadedPage(key)).toVector)
    baked.compiled = compiled
    compiled
  }

  private def compiledFor(baked: Baked2D): Compiled = baked.compiled match {
    case compiled: Compiled if !baked.stale && compiled.pages.forall { case (key, texture) => loadedPage(key) == texture } => compiled
    case _ => compile(baked)
  }

  override def createEffect2D(source: String)(using scope: Scope): Effect2D = owned(scope) {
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
    val effect = new Effect2D
    effect.compiled = new EffectProgram(program)
    effects += effect
    effect
  }(releaseEffect2D)

  override def releaseEffect2D(effect: Effect2D): Unit =
    if(effects.remove(effect)) deleteEffect(effect)

  private def deleteEffect(effect: Effect2D): Unit = effect.compiled match {
    case compiled: EffectProgram =>
      GL.deleteProgram(compiled.program)
      effect.compiled = null
    case _ => ()
  }

  // The effect shapes are being painted with, and its numbers.
  private var painting: Option[(EffectProgram, Array[Float])] = None
  StaticChecks.require(painting.forall(e => e._2.length == 16))
  // The placement of the program in use, while the batch is being drawn.
  private var placementNow: GLUniformLocation = placementLocation

  // Between the draw calls of the 2D batch.
  private def startEffect(effect: Option[(EffectProgram, Array[Float])]): Unit = {
    StaticChecks.require(effect.forall(e => e._2.length == 16))
    effect match {
      case Some((program, values)) =>
        GL.useProgram(program.program)
        program.values.foreach(GL.uniformMatrix4fv(_, transpose = false, values))
        placementNow = program.placement
        GL.uniformMatrix4fv(placementNow, transpose = false, placed)
      case None =>
        GL.useProgram(paint2D.program)
        placementNow = placementLocation
    }
  }

  // What a texture shows does not change while a frame is drawn, so it is only
  // looked up once for it: drawings switch textures all the time. The texture
  // is None as long as it has not loaded.
  private final class Shown(val view: ImageView, val texture: Option[GLTexture])
  private var shownFrame = 0
  private var shownAt = new Array[Int](0)
  StaticChecks.require(shownAt.length == shownTextures.length)
  private var shownTextures = new Array[Shown](0)

  /** What a texture shows in this frame, or null when it was released. */
  private def shown(texture: Texture2D): Shown = {
    val id = texture.id
    if(id < 0 || id >= textures.size) null
    else {
      if(id >= shownAt.length) {
        val size = scala.math.max(textures.size, shownAt.length * 2)
        shownAt = java.util.Arrays.copyOf(shownAt, size)
        shownTextures = java.util.Arrays.copyOf(shownTextures, size)
      }
      if(shownAt(id) != shownFrame) {
        shownAt(id) = shownFrame
        shownTextures(id) = textures(id) match {
          case Some(view) => new Shown(view, resolve(texture).map(_.texture))
          case None => null
        }
      }
      // The arrays only grow
      StaticChecks.assume(id < shownTextures.length)
      shownTextures(id)
    }
  }

  /** Turns points of one space into batched vertices. The top left and the size
    * of the screen are given in that space: its edges end up at -1 and 1.
    *
    * @param baking for a drawing that is kept, where to note the images it shows
    */
  private final class Painter(
      batch: Batch,
      left: Float, top: Float, space: Vec2,
      override val camera: Vec2,
      override val viewport: Vec2,
      override val screenSize: Vec2,
      baking: Option[mutable.Set[PageKey]] = None
  ) extends Painter2D {
    StaticChecks.require(viewport.x >= 0f && viewport.y >= 0f)
    StaticChecks.require(screenSize.x >= 0f && screenSize.y >= 0f)
    private val right = left + space.x
    private val bottom = top + space.y
    private val scaleX = 2f / space.x
    private val scaleY = -2f / space.y
    private val offsetX = -1f - left * scaleX
    private val offsetY = 1f - top * scaleY
    private var addedSlots = 0f
    private var currentClip: Option[ClipRect] = None

    // Maps are often much larger than what is shown of them. Where a drawing
    // that is kept will be is not known.
    private def offScreen(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Boolean = baking.isEmpty && (
      (a.x < left && b.x < left && c.x < left && d.x < left) ||
        (a.x > right && b.x > right && c.x > right && d.x > right) ||
        (a.y < top && b.y < top && c.y < top && d.y < top) ||
        (a.y > bottom && b.y > bottom && c.y > bottom && d.y > bottom)
    )

    // A rectangle by its center and half sides, which may be negative.
    private def offScreen(x: Float, y: Float, halfWidth: Float, halfHeight: Float): Boolean = {
      val w = scala.math.abs(halfWidth)
      val h = scala.math.abs(halfHeight)
      baking.isEmpty && (x + w < left || x - w > right || y + h < top || y - h > bottom)
    }

    private def vertex(x: Float, y: Float, color: Color, u: Float, v: Float): Unit = {
      val out = batch.values
      val offset = batch.next()
      // `begin` has made room for each vertex of the shape
      StaticChecks.assume(offset <= out.length - 9)
      out(offset) = x * scaleX + offsetX
      out(offset + 1) = y * scaleY + offsetY
      out(offset + 2) = color.red
      out(offset + 3) = color.green
      out(offset + 4) = color.blue
      out(offset + 5) = color.alpha
      out(offset + 6) = u
      out(offset + 7) = v
      out(offset + 8) = batch.slot + addedSlots
    }
    private def vertex(p: Vec2, color: Color, u: Float, v: Float): Unit = vertex(p.x, p.y, color, u, v)

    /** What a texture shows, or null as long as there is nothing to show. */
    private def use(texture: Texture2D): Shown = {
      val image = shown(texture)
      if(image == null) null
      else {
        if(baking.nonEmpty) baking.foreach(_ += image.view.page)
        if(image.texture.isEmpty) null else image
      }
    }

    override def triangle(a: Vec2, b: Vec2, c: Vec2, color: Color): Unit = {
      batch.begin(None, 3)
      vertex(a, color, 0f, 0f)
      vertex(b, color, 0f, 0f)
      vertex(c, color, 0f, 0f)
    }

    override def quad(a: Vec2, b: Vec2, c: Vec2, d: Vec2, color: Color): Unit =
      textured(None, a, b, c, d, 0f, 0f, 0f, 0f, color)

    override def image(
        texture: Texture2D,
        a: Vec2, b: Vec2, c: Vec2, d: Vec2,
        u0: Float, v0: Float, u1: Float, v1: Float,
        color: Color
    ): Unit = {
      val image = use(texture)
      if(image == null) textured(None, a, b, c, d, u0, v0, u1, v1, color)
      else {
        val view = image.view
        textured(image.texture, a, b, c, d, view.u(u0), view.v(v0), view.u(u1), view.v(v1), color)
      }
    }

    override def clip(position: Vec2, size: Vec2)(body: => Unit): Unit = {
      if(baking.nonEmpty) throw new CompositionError("A baked drawing cannot be clipped: clip where it is drawn")
      def pixelX(x: Float): Float = (x - left) * (screenSize.x / space.x)
      def pixelY(y: Float): Float = (y - top) * (screenSize.y / space.y)
      val inner = ClipRect(
        pixelX(scala.math.min(position.x, position.x + size.x)),
        pixelY(scala.math.min(position.y, position.y + size.y)),
        pixelX(scala.math.max(position.x, position.x + size.x)),
        pixelY(scala.math.max(position.y, position.y + size.y))
      )
      val outer = currentClip
      setClip(Some(outer.fold(inner)(_.intersect(inner))))
      try body
      finally setClip(outer)
    }

    private def setClip(clip: Option[ClipRect]): Unit = {
      // What was drawn so far was drawn in the other clip.
      flush(batch, vao2D, vbo2D)
      currentClip = clip
      ClipRect.set(GL, clip, app.Window.width, app.Window.height)
    }

    // How many pixels a unit of this drawing covers. Where a drawing that is
    // kept will be shown, and how large, is not known.
    private val pixelsPerUnit: Float = if(baking.nonEmpty) 1f else app.Window.width / space.x

    override def text(value: String, position: Vec2, size: Float, color: Color, font: FontFace): Unit = {
      val glyphs = glyphCache.face(font)
      val pixelSize = size * pixelsPerUnit
      val baseline = position.y + font.ascent(size)
      var advanced = 0f
      var index = 0
      while(index < value.length) {
        val codePoint = FontFace.codePointAt(value, index)
        val glyph = glyphs.glyph(codePoint, pixelSize)
        if(glyph.width > 0) {
          val scale = size / glyph.size
          box(
            glyph.texture,
            position.x + advanced * size + glyph.left * scale, baseline + glyph.top * scale,
            glyph.width * scale, glyph.height * scale,
            glyph.u0, glyph.v0, glyph.u1, glyph.v1,
            color, color, color, color
          )
        }
        advanced += font.unitAdvance(codePoint)
        index += FontFace.codePointLength(codePoint)
      }
    }

    private def textured(
        texture: Option[GLTexture],
        a: Vec2, b: Vec2, c: Vec2, d: Vec2,
        u0: Float, v0: Float, u1: Float, v1: Float,
        color: Color
    ): Unit = if(!offScreen(a, b, c, d)) {
      batch.begin(texture, 6)
      vertex(a, color, u0, v0)
      vertex(b, color, u1, v0)
      vertex(c, color, u1, v1)
      vertex(a, color, u0, v0)
      vertex(c, color, u1, v1)
      vertex(d, color, u0, v1)
    }

    override def sprite(
        texture: Texture2D,
        x: Float, y: Float, width: Float, height: Float,
        rotation: Float,
        color: Color,
        u0: Float, v0: Float, u1: Float, v1: Float
    ): Unit = {
      val image = use(texture)
      val left = if(image == null) 0f else image.view.u(u0)
      val top = if(image == null) 0f else image.view.v(v0)
      val right = if(image == null) 0f else image.view.u(u1)
      val bottom = if(image == null) 0f else image.view.v(v1)
      // The half sides, turned.
      val cos = if(rotation == 0f) 1f else scala.math.cos(rotation.toDouble).toFloat
      val sin = if(rotation == 0f) 0f else scala.math.sin(rotation.toDouble).toFloat
      val ax = width / 2f * cos
      val ay = width / 2f * sin
      val bx = -height / 2f * sin
      val by = height / 2f * cos
      if(offScreen(x, y, scala.math.abs(ax) + scala.math.abs(bx), scala.math.abs(ay) + scala.math.abs(by))) return
      batch.begin(if(image == null) None else image.texture, 6)
      vertex(x - ax - bx, y - ay - by, color, left, top)
      vertex(x + ax - bx, y + ay - by, color, right, top)
      vertex(x + ax + bx, y + ay + by, color, right, bottom)
      vertex(x - ax - bx, y - ay - by, color, left, top)
      vertex(x + ax + bx, y + ay + by, color, right, bottom)
      vertex(x - ax + bx, y - ay + by, color, left, bottom)
    }

    override def rect(x: Float, y: Float, width: Float, height: Float, color: Color): Unit =
      box(None, x, y, width, height, 0f, 0f, 0f, 0f, color, color, color, color)

    override def gradient(
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color
    ): Unit = box(None, x, y, width, height, 0f, 0f, 0f, 0f, topLeft, topRight, bottomRight, bottomLeft)

    override def shaded(
        texture: Texture2D,
        x: Float, y: Float, width: Float, height: Float,
        topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color,
        u0: Float, v0: Float, u1: Float, v1: Float
    ): Unit = {
      val image = use(texture)
      if(image == null) box(None, x, y, width, height, 0f, 0f, 0f, 0f, topLeft, topRight, bottomRight, bottomLeft)
      else {
        val view = image.view
        box(image.texture, x, y, width, height, view.u(u0), view.v(v0), view.u(u1), view.v(v1), topLeft, topRight, bottomRight, bottomLeft)
      }
    }

    private def box(
        texture: Option[GLTexture],
        x: Float, y: Float, width: Float, height: Float,
        u0: Float, v0: Float, u1: Float, v1: Float,
        topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color
    ): Unit = if(!offScreen(x + width / 2f, y + height / 2f, width / 2f, height / 2f)) {
      batch.begin(texture, 6)
      val x1 = x + width
      val y1 = y + height
      vertex(x, y, topLeft, u0, v0)
      vertex(x1, y, topRight, u1, v0)
      vertex(x1, y1, bottomRight, u1, v1)
      vertex(x, y, topLeft, u0, v0)
      vertex(x1, y1, bottomRight, u1, v1)
      vertex(x, y1, bottomLeft, u0, v1)
    }

    override def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Color): Unit = {
      val dx = x1 - x0
      val dy = y1 - y0
      val length = scala.math.sqrt((dx * dx + dy * dy).toDouble).toFloat
      if(length > 0f) {
        val nx = -dy / length * thickness / 2f
        val ny = dx / length * thickness / 2f
        val w = scala.math.abs(dx) + scala.math.abs(nx) * 2f
        val h = scala.math.abs(dy) + scala.math.abs(ny) * 2f
        if(offScreen((x0 + x1) / 2f, (y0 + y1) / 2f, w / 2f, h / 2f)) return
        batch.begin(None, 6)
        vertex(x0 + nx, y0 + ny, color, 0f, 0f)
        vertex(x1 + nx, y1 + ny, color, 0f, 0f)
        vertex(x1 - nx, y1 - ny, color, 0f, 0f)
        vertex(x0 + nx, y0 + ny, color, 0f, 0f)
        vertex(x1 - nx, y1 - ny, color, 0f, 0f)
        vertex(x0 - nx, y0 - ny, color, 0f, 0f)
      }
    }

    override def additive(draw: => Unit): Unit = {
      val before = addedSlots
      addedSlots = VertexBatch.AdditiveSlots
      try draw
      finally addedSlots = before
    }

    override def effect(effect: Effect2D, a: Float, b: Float, c: Float, d: Float)(draw: => Unit): Unit = {
      if(baking.nonEmpty) throw new CompositionError("A baked drawing cannot use effects: draw it within one")
      effect.compiled match {
        case compiled: EffectProgram =>
          val before = painting
          val now = Some((compiled, Array(scaleX, scaleY, offsetX, offsetY, a, b, c, d, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)))
          painting = now
          batch.between(() => startEffect(now))
          try draw
          finally {
            painting = before
            batch.between(() => startEffect(before))
          }
        // It was released.
        case _ => draw
      }
    }

    override def baked(baked: Baked2D, x: Float, y: Float, scale: Float, tint: Color): Unit = {
      if(baking.nonEmpty) throw new CompositionError("A baked drawing cannot draw another one")
      if(bakedDrawings.contains(baked)) {
        val compiled = compiledFor(baked)
        val placement = placementOf(scale * scaleX, scale * scaleY, x * scaleX + offsetX, y * scaleY + offsetY, tint)
        if(compiled.runs.nonEmpty) batch.between(() => drawCompiled(compiled, placement))
      }
    }
  }

  // Batches vertices in world units; the shader projects them.
  private final class WorldPainter(
      batch: Batch,
      override val camera: Vec3,
      override val right: Vec3,
      override val up: Vec3
  ) extends Painter3D {
    private def put(p: Vec3, color: Color, u: Float, v: Float): Unit = {
      val out = batch.values
      val offset = batch.next()
      // `begin` has made room for each vertex of the shape
      StaticChecks.assume(offset <= out.length - 10)
      out(offset) = p.x
      out(offset + 1) = p.y
      out(offset + 2) = p.z
      out(offset + 3) = color.red
      out(offset + 4) = color.green
      out(offset + 5) = color.blue
      out(offset + 6) = color.alpha
      out(offset + 7) = u
      out(offset + 8) = v
      out(offset + 9) = batch.slot
    }

    override def triangle(a: Vec3, b: Vec3, c: Vec3, color: Color): Unit = {
      batch.begin(None, 3)
      put(a, color, 0f, 0f)
      put(b, color, 0f, 0f)
      put(c, color, 0f, 0f)
    }

    override def quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3, color: Color): Unit =
      textured(None, a, b, c, d, 0f, 0f, 0f, 0f, color)

    override def image(
        texture: Texture2D,
        a: Vec3, b: Vec3, c: Vec3, d: Vec3,
        u0: Float, v0: Float, u1: Float, v1: Float,
        color: Color
    ): Unit =
      resolve(texture) match {
        case Some(resolved) =>
          val view = resolved.view
          textured(Some(resolved.texture), a, b, c, d, view.u(u0), view.v(v0), view.u(u1), view.v(v1), color)
        case None =>
          textured(None, a, b, c, d, u0, v0, u1, v1, color)
      }

    private def textured(
        texture: Option[GLTexture],
        a: Vec3, b: Vec3, c: Vec3, d: Vec3,
        u0: Float, v0: Float, u1: Float, v1: Float,
        color: Color
    ): Unit = {
      batch.begin(texture, 6)
      put(a, color, u0, v0)
      put(b, color, u1, v0)
      put(c, color, u1, v1)
      put(a, color, u0, v0)
      put(c, color, u1, v1)
      put(d, color, u0, v1)
    }
  }

  override def beginFrame(world: World): Unit = {
    clearQueues()
    if(disposed) return
    glyphCache.releaseClosed()

    val clear = world.globals.getOption[ClearColor]
      .getOrElse(ClearColor(0f, 0f, 0f, 1f))
    GL.clearColor(clear.red, clear.green, clear.blue, clear.alpha)
    GL.clear(GL.clearMask(GL.ColorBufferBit, GL.DepthBufferBit))
  }

  override def endFrame(world: World): Unit = {
    shownFrame += 1
    shadowMapDrawn = false
    shadowDraws = 0
    shadowTriangles = 0
    meshDraws = 0
    meshTriangles = 0
    try {
      if(!disposed) {
        if((queueMeshes.nonEmpty || queue3D.nonEmpty) && app.Window.width > 0 && app.Window.height > 0) draw3D(world)
        if(queue2D.nonEmpty) draw2D(world)
      }
    } finally {
      lastStats = RenderStats3D(PassStats3D(shadowDraws, shadowTriangles), PassStats3D(meshDraws, meshTriangles))
      clearQueues()
      // A frame without shadows gives the shadow map back.
      if(!shadowMapDrawn) releaseShadowTarget()
    }
  }

  private def draw3D(world: World): Unit = findCamera(world).foreach { camera =>
    // The projection games use to go between the world and the screen.
    val view = camera.view(screenSize)
    val viewProjection = view.viewProjection
    val placed = camera.spatial.globalMatrix.values

    if(queueMeshes.nonEmpty) {
      val lit = gatherLights(world, Vec3(placed(12), placed(13), placed(14)))
      val shadowMap = lit.flatMap(_.shadow).flatMap(drawShadowMap)
      // A negative bias tells the shader that there is no shadow map.
      lightValues(11) = shadowMap.fold(-1f)(_._2.depthBias)
      GL.useProgram(program)
      GL.activeTexture(GL.Texture0)
      GL.uniform1i(textureLocation, 0)
      GL.uniform1i(litLocation, if(lit.isDefined) 1 else 0)
      // Without a shadow map the sampler reads the material's unit, unused.
      GL.uniform1i(shadowMapLocation, if(shadowMap.isDefined) ShadowMapUnit else 0)
      if(lit.isDefined) {
        GL.uniformMatrix4fv(lightsLocation, transpose = false, lightValues)
        GL.uniformMatrix4fv(pointPositionsLocation, transpose = false, pointPositions)
        GL.uniformMatrix4fv(pointColorsLocation, transpose = false, pointColors)
      }
      meshFogSet = setFog(fogLocation, meshFogSet, world.globals.getOption[Fog3D], placed)
      shadowMap.foreach { case (target, pass) =>
        GL.uniformMatrix4fv(lightViewProjectionLocation, transpose = false, pass.lightViewProjection.values)
        bindUnit(ShadowMapUnit, target.texture)
        GL.activeTexture(GL.Texture0)
      }
      try queueMeshes.foreach(drawMesh(viewProjection, _))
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

    if(queue3D.nonEmpty) {
      // The columns of the camera's transform are its axes and its position.
      def column(i: Int) = {
        StaticChecks.require(0 <= i && i < 4)
        Vec3(placed(i * 4), placed(i * 4 + 1), placed(i * 4 + 2))
      }
      val position = column(3)
      // By depth rather than distance: all of a quad facing the screen is at
      // the depth of its middle, and side by side the farther of two such
      // quads can be the nearer one to the camera.
      val farthestFirst = queue3D.toVector.sortBy(drawing => -view.depth(drawing.at))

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
          paintFogSet = setFog(fog3DLocation, paintFogSet, world.globals.getOption[Fog3D], placed)
          val painter = new WorldPainter(batch, position, column(0).normalized, column(1).normalized)
          farthestFirst.foreach(_.draw(painter))
        }
      } finally GL.depthMask(write = true)
    }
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
      StaticChecks.require(1 <= size && size <= 4 && offset >= 0)
      GL.enableVertexAttribArray(location)
      GL.vertexAttribPointer(location, size, GL.FloatType, normalized = false, stride, offset * 4L)
    }
    attribute(paint.position, paint.positionSize, 0)
    attribute(paint.color, 4, paint.positionSize)
    attribute(paint.uv, 2, paint.positionSize + 4)
    attribute(paint.slot, 1, paint.positionSize + 6)
  }

  private def placementOf(scaleX: Float, scaleY: Float, offsetX: Float, offsetY: Float, tint: Color): Array[Float] = Array(
    scaleX, scaleY, offsetX, offsetY,
    tint.red, tint.green, tint.blue, tint.alpha,
    0f, 0f, 0f, 0f,
    0f, 0f, 0f, 0f
  )
  // Shapes are placed on the screen as they are batched; baked ones are not.
  private val placed = placementOf(1f, 1f, 0f, 0f, Color.White)

  override def screenSize: Vec2 = Vec2(app.Window.width.toFloat, app.Window.height.toFloat)

  private def draw2D(world: World): Unit = {
    val camera = active2DCamera(world)
    val cameraPosition = camera.map(_.position).getOrElse(Vec2(0f, 0f))
    val viewport = camera.map(_.viewportSize).getOrElse(Vec2(app.Window.width.toFloat, app.Window.height.toFloat))

    val screenSize = this.screenSize
    val (screenDrawings, worldDrawings) = queue2D.toVector.sortBy(_.key).partition(_.screen)
    def paint(worldDrawings: Iterable[Queued2D], screenDrawings: Iterable[Queued2D]): Unit = paintWith(paint2D, vao2D, vbo2D) { batch =>
      GL.uniformMatrix4fv(placementLocation, transpose = false, placed)
      painting = None
      placementNow = placementLocation
      val worldPainter = new Painter(
        batch,
        cameraPosition.x - viewport.x / 2f, cameraPosition.y - viewport.y / 2f, viewport,
        cameraPosition, viewport, screenSize
      )
      val screenPainter = new Painter(batch, 0f, 0f, screenSize, cameraPosition, viewport, screenSize)
      worldDrawings.foreach(_.draw(worldPainter))
      screenDrawings.foreach(_.draw(screenPainter))
    }
    GL.disable(GL.DepthTest)
    // The world goes through the glow, which needs it in a texture. Meshes have
    // already been drawn on the screen, so a world with any stays there.
    val bloom = world.globals.getOption[Bloom]
      .filter(b => b.intensity > 0f && queueMeshes.isEmpty && queue3D.isEmpty && worldDrawings.nonEmpty)
    bloom match {
      case Some(bloom) =>
        val target = glowTarget(app.Window.width, app.Window.height)
        GL.bindFramebuffer(target.scene)
        try {
          GL.clear(GL.clearMask(GL.ColorBufferBit))
          paint(worldDrawings, Nil)
        } finally GL.unbindFramebuffer()
        glow(target, bloom)
        paint(Nil, screenDrawings)
      case None => paint(worldDrawings, screenDrawings)
    }
    GL.enable(GL.DepthTest)
  }

  private final class GlowTarget(val width: Int, val height: Int) {
    StaticChecks.require(width > 0)
    StaticChecks.require(height > 0)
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

  private def active2DCamera(world: World): Option[Camera2D] =
    world.index[Camera2D].toVector.filter(_.active).sortBy(-_.priority).headOption

  /** Picks the image file behind a drawable.
    *
    * Atlas-backed drawable variants use their page unless the device cannot
    * hold it, in which case the standalone image is loaded instead.
    */
  private def viewOf(asset: DrawableAsset): ImageView = {
    val variant = asset.bestVariantForDpi(app.Window.logicalPpi)
    variant.atlas match {
      case Some(region) if region.pageWidth <= maxTextureSize && region.pageHeight <= maxTextureSize =>
        val width = region.pageWidth.toFloat
        val height = region.pageHeight.toFloat
        ImageView(
          ResourcePage(region.pagePath, region.filter, atlasPage = true),
          uOffset = region.x / width,
          vOffset = region.y / height,
          uScale = region.width / width,
          vScale = region.height / height,
          uMin = (region.x + 0.5f) / width,
          vMin = (region.y + 0.5f) / height,
          uMax = (region.x + region.width - 0.5f) / width,
          vMax = (region.y + region.height - 0.5f) / height
        )
      case _ =>
        ImageView(ResourcePage(variant.resourceName, TextureFilter.Nearest, atlasPage = false))
    }
  }

  /** Loads each page once, however many logical images or concurrent requests use it. */
  private def pageLoader(key: PageKey): Loader[GLTexture] = pages.get(key) match {
    case Some(PageReady(texture)) => Loader.successful(texture)
    case Some(PageFailed(cause)) => Loader.failed(cause)
    case Some(PageLoading(loader)) => loader
    case None => uploadPage(key)
  }

  /** Uploads a page. A page that is already on the GPU keeps its texture until
    * the new one is ready, which then replaces it. The returned loader
    * completes once the page state has been updated.
    */
  private def uploadPage(key: PageKey): Loader[GLTexture] = {
    nextPageGeneration += 1
    val generation = nextPageGeneration
    pageGenerations(key) = generation
    val loader =
      try {
        val image = key match {
          case page: ResourcePage => GL.loadTexture2DResource(page.resourceName, page.filter, generateMipmaps = !page.atlasPage)
          case page: EmbeddedPage => GL.loadTexture2DImage(page.image, page.filter, generateMipmaps = true)
        }
        image.map(_.texture)
      }
      catch { case NonFatal(cause) => Loader.failed[GLTexture](cause) }
    val updated = new DefaultLoader[GLTexture]
    pages.get(key) match {
      case Some(PageReady(_)) => ()
      case _ => pages(key) = PageLoading(updated.loader)
    }
    loader.onLoad { result =>
      try app.runOnOpenGLThread {
        val current = !disposed && pageGenerations.get(key).contains(generation)
        result match {
          case Success(texture) =>
            // An upload can complete after dispose, or after a newer upload of
            // the same page; nothing else owns it then.
            if(!current) GL.deleteTexture(texture)
            else {
              pages.get(key) match {
                case Some(PageReady(previous)) => GL.deleteTexture(previous)
                case _ => ()
              }
              sample(key, texture)
              pages(key) = PageReady(texture)
            }
          case Failure(cause) =>
            // A failed reload keeps the image that was there.
            if(current && !pages.get(key).exists(_.isInstanceOf[PageReady])) pages(key) = PageFailed(cause)
        }
        val _ = updated.complete(result)
      } catch {
        case rejected: IllegalStateException if disposed && result.isFailure =>
          // A late decode can fail after the render queue closes. There is no GPU
          // resource or page state left to update; only finish the loader.
          if(!updated.tryComplete(result)) throw rejected
      }
    }
    updated.loader
  }

  // Backends upload an image clamped and read at its full size alone: what a
  // page asks for beyond that is set here, on the mipmaps they made.
  private def sample(key: PageKey, texture: GLTexture): Unit = if(key.mipmaps || key.repeat) {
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

  // Runs on the game thread, at the start of a frame.
  private def reloadImages(change: AssetChange): Unit = {
    if(disposed) return
    pages.keys.toVector.foreach {
      case key: ResourcePage if change.affectsPath(key.resourceName) =>
        change.track(key.resourceName, uploadPage(key))
      case _ => ()
    }
  }

  private def resolve(texture: Texture2D): Option[ResolvedTexture] =
    viewOf(texture).flatMap { view =>
      pages.get(view.page) match {
        case Some(PageReady(handle)) => Some(ResolvedTexture(handle, view))
        case Some(PageFailed(cause)) => throw cause
        case _ => None
      }
    }

  private type Batch = VertexBatch[GLTexture]

  private def bindUnit(unit: Int, texture: GLTexture): Unit = {
    StaticChecks.require(unit >= 0)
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
  private def drawCompiled(compiled: Compiled, placement: Array[Float]): Unit = {
    StaticChecks.require(placement.length == 16)
    GL.uniformMatrix4fv(placementNow, transpose = false, placement)
    GL.bindVertexArray(compiled.vertexArray)
    compiled.runs.foreach { run =>
      run.textures.indices.foreach(i => bindUnit(i, run.textures(i)))
      bakedUnits = scala.math.max(bakedUnits, run.textures.size)
      GL.drawArrays(GL.Triangles, run.first, run.count)
    }
    GL.bindVertexArray(vao2D)
    GL.uniformMatrix4fv(placementNow, transpose = false, placed)
  }

  private def findCamera(world: World): Option[Camera3D] = {
    var result: Option[Camera3D] = None
    world.index[Camera3D].foreach { camera =>
      if(camera.active && result.forall(existing => camera.priority > existing.priority)) {
        result = Some(camera)
      }
    }
    result
  }

  // The fog of the programs that draw in 3D: its color with, in w, how much of
  // it a unit of distance adds, then the camera's position with, in w, where
  // it starts. A program starts with zeros, which is no fog.
  private val fogValues = new Array[Float](16)
  // Whether the mesh program, and the one of painted drawings, have a fog.
  private var meshFogSet = false
  private var paintFogSet = false

  // Called with the program of `location` in use: gives it the fog, and
  // returns whether it has one. Without fog, nothing is sent again once the
  // program knows.
  private def setFog(location: GLUniformLocation, wasSet: Boolean, fog: Option[Fog3D], camera: Array[Float]): Boolean = {
    StaticChecks.require(camera.length == 16)
    fog match {
      case Some(Fog3D(color, start, end)) =>
        fogValues(0) = color.red
        fogValues(1) = color.green
        fogValues(2) = color.blue
        fogValues(3) = 1f / (end - start)
        fogValues(4) = camera(12)
        fogValues(5) = camera(13)
        fogValues(6) = camera(14)
        fogValues(7) = start
        GL.uniformMatrix4fv(location, transpose = false, fogValues)
        true
      case None =>
        if(wasSet) {
          java.util.Arrays.fill(fogValues, 0f)
          GL.uniformMatrix4fv(location, transpose = false, fogValues)
        }
        false
    }
  }

  // Runs `draw` with the mesh, its material and its texture once they are
  // ready. A texture that is still loading, or was released, draws nothing.
  private def withReadyMesh(drawing: QueuedMesh)(draw: (MeshReady, GLMaterial, GLTexture) => Unit): Unit = {
    val QueuedMesh(mesh, materialHandle, _, _) = drawing
    if(mesh.id < 0 || mesh.id >= meshes.size) return
    if(materialHandle.id < 0 || materialHandle.id >= materials.size) return

    materials(materialHandle.id).foreach { material =>
      meshes(mesh.id) match {
        case ready: MeshReady =>
          material.texture match {
            case Some(texture) => resolve(texture).foreach(resolved => draw(ready, material, resolved.texture))
            case None => draw(ready, material, white)
          }
        case MeshLoading | MeshReleased =>
        case MeshFailed(cause) => throw cause
      }
    }
  }

  private def drawMesh(viewProjection: Mat4, drawing: QueuedMesh): Unit =
    withReadyMesh(drawing) { (ready, material, image) =>
      val model = drawing.transform
      val mvp = viewProjection * model
      // Nothing of a mesh whose box is beyond a side of the view is seen.
      if(!outsideClip(mvp.values, ready.bounds)) drawSeen(ready, material, image, model, mvp)
    }

  private def drawSeen(ready: MeshReady, material: GLMaterial, image: GLTexture, model: Mat4, mvp: Mat4): Unit = {
    GL.uniformMatrix4fv(mvpLocation, transpose = false, mvp.values)
    GL.uniformMatrix4fv(modelLocation, transpose = false, model.values)
    GL.uniformMatrix4fv(regionLocation, transpose = false, material.placement)
    GL.uniform1f(emissiveLocation, material.emissive)
    GL.bindTexture(GL.Texture2D, image)
    GL.bindVertexArray(ready.vao)
    GL.drawElements(GL.Triangles, ready.indexCount, ready.indexType, 0L)
    meshDraws += 1
    meshTriangles += ready.indexCount / 3
  }

  // Uniforms of the lit mesh shader, filled again every frame. The columns of
  // `lightValues` are the ambient color; the direction toward the sun; the
  // sun's color, with in w the depth bias of its shadow map, negative without
  // one. Each column of `pointPositions` is a point light's position with its
  // range in w, 0 for an unused column, and the same column of `pointColors`
  // is its color.
  private val lightValues = new Array[Float](16)
  private val pointPositions = new Array[Float](4 * PointLight3D.MaxActive)
  private val pointColors = new Array[Float](4 * PointLight3D.MaxActive)
  // The point lights closest to the camera, closest first, and the squares of
  // their distances.
  private val closestPoints = new Array[PointLight3D](PointLight3D.MaxActive)
  private val closestDistances = new Array[Float](PointLight3D.MaxActive)
  private val ShadowMapUnit = 1

  // The bias is in the depth of the map, which goes from 0 to 1.
  private final case class ShadowPass(resolution: Int, lightViewProjection: Mat4, depthBias: Float) {
    StaticChecks.require(resolution > 0)
  }
  private final case class SceneLights(shadow: Option[ShadowPass])

  /** Fills the light uniforms for a frame seen from `cameraPosition`. None
    * when no light is on, which leaves meshes to their fixed shading.
    */
  private def gatherLights(world: World, cameraPosition: Vec3): Option[SceneLights] = {
    val ambient = world.globals.getOption[AmbientLight3D]
    var sun: DirectionalLight3D = null
    world.index[DirectionalLight3D].foreach(light => if(sun == null && light.active) sun = light)
    var anyPoint = false
    var count = 0
    StaticChecks.require(0 <= count && count <= closestPoints.length)
    world.index[PointLight3D].foreach { light =>
      anyPoint ||= light.active
      if(light.active && light.range > 0f && light.intensity > 0f) {
        val at = light.globalMatrix.values
        val dx = at(12) - cameraPosition.x
        val dy = at(13) - cameraPosition.y
        val dz = at(14) - cameraPosition.z
        val distance = dx * dx + dy * dy + dz * dz
        // Kept sorted by distance. An equally close light goes after those
        // already there, so the first attached stays.
        if(count < closestPoints.length || distance < closestDistances(count - 1)) {
          var i = scala.math.min(count, closestPoints.length - 1)
          while(i > 0 && closestDistances(i - 1) > distance) {
            closestPoints(i) = closestPoints(i - 1)
            closestDistances(i) = closestDistances(i - 1)
            i -= 1
          }
          closestPoints(i) = light
          closestDistances(i) = distance
          count = scala.math.min(count + 1, closestPoints.length)
        }
      }
    }
    if(ambient.isEmpty && sun == null && !anyPoint) return None

    java.util.Arrays.fill(lightValues, 0f)
    java.util.Arrays.fill(pointPositions, 0f)
    java.util.Arrays.fill(pointColors, 0f)
    def putColor(values: Array[Float], offset: Int, color: Color, intensity: Float): Unit = {
      StaticChecks.require(offset >= 0 && values.length >= 3 && offset <= values.length - 3)
      values(offset) = color.red * intensity
      values(offset + 1) = color.green * intensity
      values(offset + 2) = color.blue * intensity
    }
    ambient.foreach(light => putColor(lightValues, 0, light.color, light.intensity))

    var i = 0
    while(i < count) {
      val light = closestPoints(i)
      val at = light.globalMatrix.values
      pointPositions(i * 4) = at(12)
      pointPositions(i * 4 + 1) = at(13)
      pointPositions(i * 4 + 2) = at(14)
      pointPositions(i * 4 + 3) = light.range
      putColor(pointColors, i * 4, light.color, light.intensity)
      closestPoints(i) = null
      i += 1
    }

    val shadow = Option(sun).flatMap { sun =>
      val placed = sun.globalMatrix.values
      // The light shines along its -Z axis: +Z points toward it.
      val towardLight = Vec3(placed(8), placed(9), placed(10)).normalized
      if(towardLight.length == 0f) None
      else {
        lightValues(4) = towardLight.x
        lightValues(5) = towardLight.y
        lightValues(6) = towardLight.z
        putColor(lightValues, 8, sun.color, sun.intensity)
        sun.shadows.map(settings => shadowPass(settings, towardLight, Vec3(placed(12), placed(13), placed(14))))
      }
    }
    Some(SceneLights(shadow))
  }

  /** How the light sees the cube of `settings.halfExtent` around `center`:
    * from the face toward the light, at depth 0, to the opposite one, at 1.
    */
  private def shadowPass(settings: ShadowMap3D, towardLight: Vec3, center: Vec3): ShadowPass = {
    val resolution = scala.math.min(maxTextureSize, settings.resolution)
    val up = if(scala.math.abs(towardLight.y) > 0.98f) Vec3.UnitZ else Vec3.UnitY
    val rotation = Mat4.lookAt(Vec3.Zero, towardLight * -1f, up)
    // The cube moves across the map by whole texels, so that the edges of the
    // shadows stay where they are while the light's object moves.
    val r = rotation.values
    val texel = 2f * settings.halfExtent / resolution
    def snapped(value: Float): Float = scala.math.floor(value / texel).toFloat * texel
    val x = snapped(r(0) * center.x + r(4) * center.y + r(8) * center.z)
    val y = snapped(r(1) * center.x + r(5) * center.y + r(9) * center.z)
    val z = r(2) * center.x + r(6) * center.y + r(10) * center.z
    val view = Mat4.translation(-x, -y, -z) * rotation
    val scale = 1f / settings.halfExtent
    // The depth of the map spans the cube's 2 * halfExtent.
    ShadowPass(resolution, Mat4.scale(scale, scale, -scale) * view, settings.bias * scale * 0.5f)
  }

  private final class ShadowTarget(val resolution: Int) {
    StaticChecks.require(resolution > 0)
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

  // The product of the light's matrix and a mesh's, to cull by.
  private val lightModel = new Array[Float](16)

  /** Whether the box of a mesh placed by `model` is all on one side of the
    * shadow cube, where nothing of it would be in the map.
    */
  private def outsideShadowCube(light: Array[Float], model: Array[Float], bounds: Array[Float]): Boolean = {
    StaticChecks.require(light.length == 16 && model.length == 16 && (bounds == null || bounds.length == 6))
    var column = 0
    while(column < 4) {
      var row = 0
      while(row < 4) {
        lightModel(column * 4 + row) =
          light(row) * model(column * 4) + light(4 + row) * model(column * 4 + 1) +
          light(8 + row) * model(column * 4 + 2) + light(12 + row) * model(column * 4 + 3)
        row += 1
      }
      column += 1
    }
    outsideClip(lightModel, bounds)
  }

  /** Whether a box is all beyond one side of what `m` shows of its space:
    * the view of a camera, or the cube of a shadow map.
    */
  private def outsideClip(m: Array[Float], bounds: Array[Float]): Boolean = {
    StaticChecks.require(m.length == 16 && (bounds == null || bounds.length == 6))
    if(bounds == null) return false
    // A bit per side a corner is beyond: one shared by all eight corners has
    // the whole box beyond that side.
    var shared = 0x3f
    var corner = 0
    while(corner < 8 && shared != 0) {
      val x = bounds(if((corner & 1) == 0) 0 else 3)
      val y = bounds(if((corner & 2) == 0) 1 else 4)
      val z = bounds(if((corner & 4) == 0) 2 else 5)
      val cx = m(0) * x + m(4) * y + m(8) * z + m(12)
      val cy = m(1) * x + m(5) * y + m(9) * z + m(13)
      val cz = m(2) * x + m(6) * y + m(10) * z + m(14)
      val cw = m(3) * x + m(7) * y + m(11) * z + m(15)
      var beyond = 0
      if(cx < -cw) beyond |= 1
      if(cx > cw) beyond |= 2
      if(cy < -cw) beyond |= 4
      if(cy > cw) beyond |= 8
      if(cz < -cw) beyond |= 16
      if(cz > cw) beyond |= 32
      // A corner that is not a number is beyond nothing: the mesh is drawn.
      shared &= beyond
      corner += 1
    }
    shared != 0
  }
  private var shadowMapDrawn = false
  // A resolution the device could not make a shadow map of, not tried again.
  private var failedShadowResolution = 0

  // The renderer does not ask for a log: it writes to the one of an
  // application that has one.
  private def warn(message: String): Unit = app match {
    case logging: LoggingProvider => logging.logger.warning(message)(using logging.Logger.Tag("gameobject"))
    case _ => ()
  }

  private def releaseShadowTarget(): Unit = {
    shadowTarget.foreach(_.delete())
    shadowTarget = None
  }

  /** Draws the depth of the meshes as the light sees them, into a shadow map
    * made, or made again, for the resolution. None if the device could not
    * make it, which the first time is a warning in the log of the application.
    */
  private def drawShadowMap(pass: ShadowPass): Option[(ShadowTarget, ShadowPass)] = {
    if(pass.resolution == failedShadowResolution) return None
    val target = shadowTarget.filter(_.resolution == pass.resolution) match {
      case Some(made) => made
      case None =>
        releaseShadowTarget()
        try {
          val created = new ShadowTarget(pass.resolution)
          shadowTarget = Some(created)
          created
        } catch {
          case NonFatal(cause) =>
            failedShadowResolution = pass.resolution
            warn(s"Could not make a ${pass.resolution}x${pass.resolution} shadow map, meshes are drawn without shadows: $cause")
            return None
        }
    }
    val shadow = shadowProgram.getOrElse {
      val created = new ShadowProgram(cutout = false)
      shadowProgram = Some(created)
      created
    }
    shadowMapDrawn = true
    val light = pass.lightViewProjection.values
    def draw(program: ShadowProgram, drawing: QueuedMesh, ready: MeshReady): Unit = {
      GL.uniformMatrix4fv(program.model, transpose = false, drawing.transform.values)
      GL.bindVertexArray(ready.vao)
      GL.drawElements(GL.Triangles, ready.indexCount, ready.indexType, 0L)
      shadowDraws += 1
      shadowTriangles += ready.indexCount / 3
    }
    GL.bindFramebuffer(target.framebuffer)
    var cutouts = false
    try {
      GL.viewport(0, 0, pass.resolution, pass.resolution)
      GL.clear(GL.clearMask(GL.DepthBufferBit))
      GL.useProgram(shadow.program)
      GL.uniformMatrix4fv(shadow.lightViewProjection, transpose = false, light)
      queueMeshes.foreach { drawing =>
        if(drawing.castsShadow) withReadyMesh(drawing) { (ready, material, _) =>
          if(material.alphaCutoff > 0f) cutouts = true
          else if(!outsideShadowCube(light, drawing.transform.values, ready.bounds)) draw(shadow, drawing, ready)
        }
      }
      // The cutout materials after the others, with their images.
      if(cutouts) {
        val cutout = cutoutShadowProgram.getOrElse {
          val created = new ShadowProgram(cutout = true)
          cutoutShadowProgram = Some(created)
          created
        }
        GL.useProgram(cutout.program)
        GL.uniformMatrix4fv(cutout.lightViewProjection, transpose = false, light)
        GL.activeTexture(GL.Texture0)
        queueMeshes.foreach { drawing =>
          if(drawing.castsShadow) withReadyMesh(drawing) { (ready, material, image) =>
            if(material.alphaCutoff > 0f && !outsideShadowCube(light, drawing.transform.values, ready.bounds)) {
              cutout.region.foreach(GL.uniformMatrix4fv(_, transpose = false, material.placement))
              GL.bindTexture(GL.Texture2D, image)
              draw(cutout, drawing, ready)
            }
          }
        }
      }
    } finally {
      if(cutouts) GL.unbindTexture(GL.Texture2D)
      GL.unbindVertexArray()
      GL.useNoProgram()
      GL.unbindFramebuffer()
      GL.viewport(0, 0, app.Window.width, app.Window.height)
    }
    Some((target, pass))
  }

  override def dispose(): Unit = {
    if(disposed) return
    disposed = true
    stopReloading()

    GL.useNoProgram()
    GL.unbindVertexArray()
    GL.unbindBuffer(GL.ArrayBuffer)
    GL.unbindBuffer(GL.ElementArrayBuffer)
    GL.unbindTexture(GL.Texture2D)

    meshes.foreach {
      case mesh: MeshReady =>
        GL.deleteBuffer(mesh.indexBuffer)
        GL.deleteBuffer(mesh.vertexBuffer)
        GL.deleteVertexArray(mesh.vao)
      case MeshLoading =>
      case MeshReleased =>
      case MeshFailed(_) =>
    }
    meshes.clear()

    textures.clear()
    materials.clear()
    pages.values.foreach {
      case PageReady(texture) => GL.deleteTexture(texture)
      case _ => ()
    }
    pages.clear()
    pageUses.clear()
    pageGenerations.clear()
    whiteTexture.foreach(GL.deleteTexture)
    whiteTexture = None
    glyphCache.dispose()

    effects.foreach(deleteEffect)
    effects.clear()
    glowTargets.foreach(_.delete())
    glowPrograms.foreach(_.delete())
    releaseShadowTarget()
    shadowProgram.foreach(shadow => GL.deleteProgram(shadow.program))
    cutoutShadowProgram.foreach(shadow => GL.deleteProgram(shadow.program))
    bakedDrawings.foreach(deleteCompiled)
    bakedDrawings.clear()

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

  private def ensureActive(): Unit = {
    if(disposed) throw new IllegalStateException("Renderer has been disposed")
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
