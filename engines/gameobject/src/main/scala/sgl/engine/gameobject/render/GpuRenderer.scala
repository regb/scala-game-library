package sgl.engine.gameobject.render

import scala.collection.mutable
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

import sgl.{ClipRect, FontFace, FontProvider, GlyphCache, SystemProvider, VertexBatch, WindowProvider}
import sgl.engine.gameobject.{ClearColor, Color, CompositionError, Scope, World}
import sgl.assets.{AssetChange, AssetChangeListener, AssetReloads, DrawableAsset, FontAsset, RawImageAsset, TextureFilter}
import sgl.engine.gameobject.render2d.{Baked2D, Bloom, Camera2D, Effect2D, Painter2D, Render2D, Texture2D}
import sgl.engine.gameobject.render3d._
import sgl.geometry.{Mat4, Vec2, Vec3}
import sgl.util.{DefaultLoader, Loader, LoggingProvider}

/** What the renderers have in common whichever API they draw with: the assets
  * and who uses them, the order of what is drawn, the shapes that painters are
  * made of, the lights, and what is left out because nothing of it is seen.
  *
  * What is left to a renderer is the first part of this class: to put meshes,
  * textures and shapes on the GPU, and to draw them there. None of it is called
  * by the constructor.
  *
  * @param reloads hot-reloaded images are uploaded again and swapped under
  *   the textures that show them.
  */
private[gameobject] abstract class GpuRenderer(
    app: FontProvider with SystemProvider with WindowProvider,
    reloads: AssetReloads
) extends Renderer {

  /** A texture on the GPU. */
  protected type Texture
  /** The vertices and the indices of a mesh on the GPU. */
  protected type MeshBuffers
  /** The vertices of a baked drawing on the GPU. */
  protected type Shapes
  /** What draws shapes in place of the usual, for an [[Effect2D]]. */
  protected type EffectProgram

  /** Vertices of shapes. In 2D they are a position from -1 to 1, a color,
    * texture coordinates, and the slot of a texture. In 3D the position is in
    * the world.
    */
  protected final type Batch = VertexBatch[Texture]
  protected final val FloatsPerVertex2D = 9
  protected final val FloatsPerVertex3D = 10

  /** Vertices of a baked drawing for one draw call, with the textures of its slots. */
  protected final case class ShapeRun(textures: Vector[Texture], first: Int, count: Int)

  /** Runs `body` where the GPU can be called from. */
  protected def runOnRenderThread(body: => Unit): Unit
  protected def maxTextureSize: Int
  /** Textures one draw call of shapes can mix. */
  protected def textureSlots: Int

  /** A texture of RGBA pixels. */
  protected def createTexture(width: Int, height: Int, rgba: Array[Byte], smooth: Boolean): Texture
  /** Replaces a rectangle of a texture made by `createTexture`. */
  protected def updateTexture(texture: Texture, x: Int, y: Int, width: Int, height: Int, rgba: Array[Byte]): Unit
  protected def loadPage(page: PageKey): Loader[Texture]
  /** Called with a page that has just loaded, on the render thread. */
  protected def pageLoaded(page: PageKey, texture: Texture): Unit = ()
  /** The frame being drawn may still use it. */
  protected def deleteTexture(texture: Texture): Unit

  protected def uploadMesh(data: MeshData): MeshBuffers
  protected def deleteMesh(mesh: MeshBuffers): Unit

  protected def uploadShapes(vertices: Array[Float], length: Int): Shapes
  /** The frame being drawn may still use them. */
  protected def deleteShapes(shapes: Shapes): Unit

  protected def compileEffect(source: String): EffectProgram
  protected def deleteEffectProgram(effect: EffectProgram): Unit

  protected def clearScreen(color: ClearColor): Unit

  /** Draws the shapes that `paint` adds to a batch, over what is there. */
  protected def drawShapes2D(paint: Batch => Unit): Unit
  /** Draws the shapes added so far, in the middle of `drawShapes2D`. */
  protected def flush2D(): Unit
  /** Where to draw from now on, or everywhere. */
  protected def clipTo(clip: Option[ClipRect]): Unit
  /** Draws with an effect from now on, or without, between two draw calls of
    * `drawShapes2D`. The numbers are the columns of `u_effect`.
    */
  protected def startEffect(effect: Option[(EffectProgram, Array[Float])]): Unit
  /** Draws a baked drawing between two draw calls of `drawShapes2D`. The
    * placement is a scale and an offset, then a color.
    */
  protected def drawBaked(shapes: Shapes, runs: Vector[ShapeRun], placement: Array[Float]): Unit
  /** Draws the world with what is bright in it glowing. */
  protected def drawGlowing(bloom: Bloom)(world: => Unit): Unit

  /** Makes the shadow map, or throws if there cannot be one of that size. */
  protected def prepareShadowMap(resolution: Int): Unit
  protected def releaseShadowMap(): Unit
  /** Draws into the shadow map what `cast` draws, with the two methods below. */
  protected def drawShadows(pass: ShadowPass)(cast: => Unit): Unit
  protected def castShadow(mesh: MeshBuffers, model: Mat4): Unit
  /** Always after the shadows that are not of a cutout material. */
  protected def castCutoutShadow(mesh: MeshBuffers, texture: Texture, placement: Array[Float], model: Mat4): Unit

  /** Draws the meshes that `draw` draws with the method below. Without lights,
    * they have a fixed shading.
    */
  protected def drawMeshes(lights: Option[SceneLights], shadow: Option[ShadowPass], fog: Option[Array[Float]])(draw: => Unit): Unit
  /** The placement is the one of [[ImageView]]. */
  protected def drawMesh(
      mesh: MeshBuffers, texture: Texture, placement: Array[Float], emissive: Float, model: Mat4, mvp: Mat4
  ): Unit
  /** Draws the shapes that `paint` adds to a batch. Meshes hide them, and they
    * hide nothing.
    */
  protected def drawShapes3D(viewProjection: Mat4, fog: Option[Array[Float]])(paint: Batch => Unit): Unit

  /** Frees the rest, once all of the above are deleted. */
  protected def disposeGpu(): Unit

  private sealed trait MeshState
  // The bounds are those of [[Bounds]].
  private final case class MeshReady(buffers: MeshBuffers, indexCount: Int, bounds: Array[Float]) extends MeshState
  private final case class MeshFailed(cause: Throwable) extends MeshState
  private case object MeshLoading extends MeshState
  private case object MeshReleased extends MeshState
  // A cutout material has a positive alpha cutoff, also in its placement.
  private final case class ReadyMaterial(texture: Option[Texture2D], emissive: Float, placement: Array[Float], alphaCutoff: Float)

  private sealed trait PageState
  private final case class PageLoading(loader: Loader[Texture]) extends PageState
  private final case class PageReady(texture: Texture) extends PageState
  private final case class PageFailed(cause: Throwable) extends PageState
  private final case class ResolvedTexture(texture: Texture, view: ImageView)

  private val meshes = mutable.ArrayBuffer.empty[MeshState]
  // What each texture shows, until it is released.
  private val textures = mutable.ArrayBuffer.empty[Option[ImageView]]
  // Pages own the GPU textures, and go with the last texture that shows them.
  private val pages = mutable.HashMap.empty[PageKey, PageState]
  private val pageUses = mutable.HashMap.empty[PageKey, Int]
  // Only the latest upload of a page is kept; older ones finishing late are deleted.
  private val pageGenerations = mutable.HashMap.empty[PageKey, Long]
  private var nextPageGeneration = 0L
  private val materials = mutable.ArrayBuffer.empty[Option[ReadyMaterial]]
  // Sampled by materials without a texture, so that they draw their base color.
  private var whiteTexture: Option[Texture] = None
  private def white: Texture = whiteTexture.getOrElse {
    val created = createTexture(1, 1, Array.fill[Byte](4)(-1), smooth = false)
    whiteTexture = Some(created)
    created
  }
  @volatile private var disposed = false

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
    runOnRenderThread {
      if(!disposed && meshes(id) == MeshLoading) {
        try meshes(id) = MeshReady(uploadMesh(data), data.indexCount, Bounds.of(data.vertices))
        catch { case t: Throwable => if(meshes(id) != MeshReleased) meshes(id) = MeshFailed(t) }
      }
    }
    new Mesh(id)
  }(releaseMesh)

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
    val placement = texture.flatMap(viewOf).fold(ImageView.meshPlacement(linear))(_.materialPlacement(linear))
    placement(12) = alphaCutoff
    materials += Some(ReadyMaterial(texture, emissive, placement, alphaCutoff))
    new Material(id)
  }(releaseMaterial)

  override def releaseMesh(mesh: Mesh): Unit = {
    if(mesh.id < 0 || mesh.id >= meshes.size) return
    meshes(mesh.id) match {
      case ready: MeshReady => deleteMesh(ready.buffers)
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
        case PageReady(handle) => deleteTexture(handle)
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
  private lazy val glyphCache = new GlyphCache[Texture](
    size => createTexture(size, size, new Array[Byte](size * size * 4), smooth = true),
    updateTexture,
    deleteTexture,
    maxTextureSize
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
      val shapes: Shapes,
      val runs: Vector[ShapeRun],
      // The images it shows, to notice that one has changed.
      val pages: Vector[(PageKey, Option[Texture])]
  )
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
      deleteShapes(compiled.shapes)
      baked.compiled = null
    case _ => ()
  }

  private def loadedPage(key: PageKey): Option[Texture] = pages.get(key) match {
    case Some(PageReady(handle)) => Some(handle)
    case _ => None
  }

  // Filled by one baked drawing at a time, while the batch of the frame is
  // being filled too.
  private lazy val bakeBatch = new Batch(FloatsPerVertex2D, textureSlots)

  private def compile(baked: Baked2D): Compiled = {
    deleteCompiled(baked)
    baked.stale = false
    bakeBatch.clear()
    val shown = mutable.LinkedHashSet.empty[PageKey]
    baked.draw(new Painter(
      bakeBatch, left = -1f, top = 1f, space = Vec2(2f, -2f),
      camera = Vec2(0f, 0f), viewport = Vec2(1f, 1f), screenSize = Vec2(1f, 1f), baking = Some(shown)
    ))

    val shapes = uploadShapes(bakeBatch.values, bakeBatch.length)

    val runs = Vector.newBuilder[ShapeRun]
    var textures = Vector.empty[Texture]
    bakeBatch.foreachRun((_, texture) => textures :+= texture) { (first, count) =>
      if(count > 0) runs += ShapeRun(textures, first, count)
      textures = Vector.empty
    }
    bakeBatch.clear()
    val compiled = new Compiled(shapes, runs.result(), shown.iterator.map(key => key -> loadedPage(key)).toVector)
    baked.compiled = compiled
    compiled
  }

  private def compiledFor(baked: Baked2D): Compiled = baked.compiled match {
    case compiled: Compiled if !baked.stale && compiled.pages.forall { case (key, texture) => loadedPage(key) == texture } => compiled
    case _ => compile(baked)
  }

  private final class CompiledEffect(val program: EffectProgram)
  private val effects = mutable.HashSet.empty[Effect2D]

  override def createEffect2D(source: String)(using scope: Scope): Effect2D = owned(scope) {
    val program = compileEffect(source)
    val effect = new Effect2D
    effect.compiled = new CompiledEffect(program)
    effects += effect
    effect
  }(releaseEffect2D)

  override def releaseEffect2D(effect: Effect2D): Unit =
    if(effects.remove(effect)) deleteEffect(effect)

  private def deleteEffect(effect: Effect2D): Unit = effect.compiled match {
    case compiled: CompiledEffect =>
      deleteEffectProgram(compiled.program)
      effect.compiled = null
    case _ => ()
  }

  // The effect shapes are being painted with, and its numbers.
  private var painting: Option[(EffectProgram, Array[Float])] = None

  // What a texture shows does not change while a frame is drawn, so it is only
  // looked up once for it: drawings switch textures all the time. The texture
  // is None as long as it has not loaded.
  private final class Shown(val view: ImageView, val texture: Option[Texture])
  private var shownFrame = 0
  private var shownAt = new Array[Int](0)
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
      flush2D()
      currentClip = clip
      clipTo(clip)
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
        texture: Option[Texture],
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
        texture: Option[Texture],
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
        case compiled: CompiledEffect =>
          val before = painting
          val now = Some((compiled.program, Array(scaleX, scaleY, offsetX, offsetY, a, b, c, d, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)))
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
        if(compiled.runs.nonEmpty) batch.between(() => drawBaked(compiled.shapes, compiled.runs, placement))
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
        texture: Option[Texture],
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

    clearScreen(world.globals.getOption[ClearColor].getOrElse(ClearColor(0f, 0f, 0f, 1f)))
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
      if(!shadowMapDrawn) releaseShadowMap()
    }
  }

  private val lights = new SceneLights

  private def draw3D(world: World): Unit = findCamera(world).foreach { camera =>
    // The projection games use to go between the world and the screen.
    val view = camera.view(screenSize)
    val viewProjection = view.viewProjection
    val placed = camera.spatial.globalMatrix.values
    val fog = world.globals.getOption[Fog3D].map(fogUniform(_, placed))

    if(queueMeshes.nonEmpty) {
      val lit = lights.gather(world, Vec3(placed(12), placed(13), placed(14)), maxTextureSize)
      val shadow = if(lit) lights.shadow.filter(drawShadowMap) else None
      // A negative bias tells the shader that there is no shadow map.
      lights.values(11) = shadow.fold(-1f)(_.depthBias)
      drawMeshes(if(lit) Some(lights) else None, shadow, fog)(queueMeshes.foreach(drawQueued(viewProjection, _)))
    }

    if(queue3D.nonEmpty) {
      // The columns of the camera's transform are its axes and its position.
      def column(i: Int) = Vec3(placed(i * 4), placed(i * 4 + 1), placed(i * 4 + 2))
      val position = column(3)
      // By depth rather than distance: all of a quad facing the screen is at
      // the depth of its middle, and side by side the farther of two such
      // quads can be the nearer one to the camera.
      val farthestFirst = queue3D.toVector.sortBy(drawing => -view.depth(drawing.at))
      drawShapes3D(viewProjection, fog) { batch =>
        val painter = new WorldPainter(batch, position, column(0).normalized, column(1).normalized)
        farthestFirst.foreach(_.draw(painter))
      }
    }
  }

  // Filled again every frame with fog.
  private val fogValues = new Array[Float](16)

  // The color of the fog with, in w, how much of it a unit of distance adds,
  // then the camera's position with, in w, where it starts.
  private def fogUniform(fog: Fog3D, camera: Array[Float]): Array[Float] = {
    fogValues(0) = fog.color.red
    fogValues(1) = fog.color.green
    fogValues(2) = fog.color.blue
    fogValues(3) = 1f / (fog.end - fog.start)
    fogValues(4) = camera(12)
    fogValues(5) = camera(13)
    fogValues(6) = camera(14)
    fogValues(7) = fog.start
    fogValues
  }

  private def placementOf(scaleX: Float, scaleY: Float, offsetX: Float, offsetY: Float, tint: Color): Array[Float] = Array(
    scaleX, scaleY, offsetX, offsetY,
    tint.red, tint.green, tint.blue, tint.alpha,
    0f, 0f, 0f, 0f,
    0f, 0f, 0f, 0f
  )
  /** Shapes are placed on the screen as they are batched; baked ones are not. */
  protected final val placed: Array[Float] = placementOf(1f, 1f, 0f, 0f, Color.White)

  override def screenSize: Vec2 = Vec2(app.Window.width.toFloat, app.Window.height.toFloat)

  private def draw2D(world: World): Unit = {
    val camera = active2DCamera(world)
    val cameraPosition = camera.map(_.position).getOrElse(Vec2(0f, 0f))
    val viewport = camera.map(_.viewportSize).getOrElse(Vec2(app.Window.width.toFloat, app.Window.height.toFloat))

    val screenSize = this.screenSize
    val (screenDrawings, worldDrawings) = queue2D.toVector.sortBy(_.key).partition(_.screen)
    def paint(worldDrawings: Iterable[Queued2D], screenDrawings: Iterable[Queued2D]): Unit = drawShapes2D { batch =>
      painting = None
      val worldPainter = new Painter(
        batch,
        cameraPosition.x - viewport.x / 2f, cameraPosition.y - viewport.y / 2f, viewport,
        cameraPosition, viewport, screenSize
      )
      val screenPainter = new Painter(batch, 0f, 0f, screenSize, cameraPosition, viewport, screenSize)
      worldDrawings.foreach(_.draw(worldPainter))
      screenDrawings.foreach(_.draw(screenPainter))
    }
    // The world goes through the glow, which needs it in a texture. Meshes have
    // already been drawn on the screen, so a world with any stays there.
    val bloom = world.globals.getOption[Bloom]
      .filter(b => b.intensity > 0f && queueMeshes.isEmpty && queue3D.isEmpty && worldDrawings.nonEmpty)
    bloom match {
      case Some(bloom) =>
        drawGlowing(bloom)(paint(worldDrawings, Nil))
        paint(Nil, screenDrawings)
      case None => paint(worldDrawings, screenDrawings)
    }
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
  private def pageLoader(key: PageKey): Loader[Texture] = pages.get(key) match {
    case Some(PageReady(texture)) => Loader.successful(texture)
    case Some(PageFailed(cause)) => Loader.failed(cause)
    case Some(PageLoading(loader)) => loader
    case None => uploadPage(key)
  }

  /** Uploads a page. A page that is already on the GPU keeps its texture until
    * the new one is ready, which then replaces it. The returned loader
    * completes once the page state has been updated.
    */
  private def uploadPage(key: PageKey): Loader[Texture] = {
    nextPageGeneration += 1
    val generation = nextPageGeneration
    pageGenerations(key) = generation
    val loader =
      try loadPage(key)
      catch { case NonFatal(cause) => Loader.failed[Texture](cause) }
    val updated = new DefaultLoader[Texture]
    pages.get(key) match {
      case Some(PageReady(_)) => ()
      case _ => pages(key) = PageLoading(updated.loader)
    }
    loader.onLoad { result =>
      try runOnRenderThread {
        val current = !disposed && pageGenerations.get(key).contains(generation)
        result match {
          case Success(texture) =>
            // An upload can complete after dispose, or after a newer upload of
            // the same page; nothing else owns it then.
            if(!current) deleteTexture(texture)
            else {
              pages.get(key) match {
                case Some(PageReady(previous)) => deleteTexture(previous)
                case _ => ()
              }
              pageLoaded(key, texture)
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

  private def findCamera(world: World): Option[Camera3D] = {
    var result: Option[Camera3D] = None
    world.index[Camera3D].foreach { camera =>
      if(camera.active && result.forall(existing => camera.priority > existing.priority)) {
        result = Some(camera)
      }
    }
    result
  }

  // Runs `draw` with the mesh, its material and its texture once they are
  // ready. A texture that is still loading, or was released, draws nothing.
  private def withReadyMesh(drawing: QueuedMesh)(draw: (MeshReady, ReadyMaterial, Texture) => Unit): Unit = {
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

  private def drawQueued(viewProjection: Mat4, drawing: QueuedMesh): Unit =
    withReadyMesh(drawing) { (ready, material, image) =>
      val mvp = viewProjection * drawing.transform
      // Nothing of a mesh whose box is beyond a side of the view is seen.
      if(!Bounds.outsideClip(mvp.values, ready.bounds)) {
        drawMesh(ready.buffers, image, material.placement, material.emissive, drawing.transform, mvp)
        meshDraws += 1
        meshTriangles += ready.indexCount / 3
      }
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

  // The product of the light's matrix and a mesh's, filled again by each call.
  private val lightModel = new Array[Float](16)

  /** Whether the box of a mesh placed by `model` is all on one side of the
    * shadow cube, where nothing of it would be in the map.
    */
  private def outsideShadowCube(light: Array[Float], model: Array[Float], bounds: Array[Float]): Boolean = {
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
    Bounds.outsideClip(lightModel, bounds)
  }

  /** Draws the depth of the meshes as the light sees them, into a shadow map
    * made, or made again, for the resolution. False if the device could not
    * make it, which the first time is a warning in the log of the application.
    */
  private def drawShadowMap(pass: ShadowPass): Boolean = {
    if(pass.resolution == failedShadowResolution) return false
    try prepareShadowMap(pass.resolution)
    catch {
      case NonFatal(cause) =>
        failedShadowResolution = pass.resolution
        warn(s"Could not make a ${pass.resolution}x${pass.resolution} shadow map, meshes are drawn without shadows: $cause")
        return false
    }
    shadowMapDrawn = true
    val light = pass.lightViewProjection.values
    // The cutout materials go after the others, with their images.
    def casters(cutout: Boolean)(cast: (MeshReady, ReadyMaterial, Texture, Mat4) => Unit): Unit =
      queueMeshes.foreach { drawing =>
        if(drawing.castsShadow) withReadyMesh(drawing) { (ready, material, image) =>
          if((material.alphaCutoff > 0f) == cutout && !outsideShadowCube(light, drawing.transform.values, ready.bounds)) {
            cast(ready, material, image, drawing.transform)
            shadowDraws += 1
            shadowTriangles += ready.indexCount / 3
          }
        }
      }
    drawShadows(pass) {
      casters(cutout = false)((ready, _, _, model) => castShadow(ready.buffers, model))
      casters(cutout = true)((ready, material, image, model) => castCutoutShadow(ready.buffers, image, material.placement, model))
    }
    true
  }

  override def dispose(): Unit = {
    if(disposed) return
    disposed = true
    stopReloading()

    meshes.foreach {
      case ready: MeshReady => deleteMesh(ready.buffers)
      case MeshLoading | MeshReleased | MeshFailed(_) => ()
    }
    meshes.clear()

    textures.clear()
    materials.clear()
    pages.values.foreach {
      case PageReady(texture) => deleteTexture(texture)
      case _ => ()
    }
    pages.clear()
    pageUses.clear()
    pageGenerations.clear()
    whiteTexture.foreach(deleteTexture)
    whiteTexture = None
    glyphCache.dispose()

    effects.foreach(deleteEffect)
    effects.clear()
    bakedDrawings.foreach(deleteCompiled)
    bakedDrawings.clear()
    releaseShadowMap()
    disposeGpu()
  }

  private def ensureActive(): Unit = {
    if(disposed) throw new IllegalStateException("Renderer has been disposed")
  }
}
