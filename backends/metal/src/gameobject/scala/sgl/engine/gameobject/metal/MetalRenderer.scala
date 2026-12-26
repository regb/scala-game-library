package sgl.engine.gameobject.metal

import scala.collection.mutable
import scala.util.{Failure, Success}
import scalanative.unsafe._

import sgl.{ClipRect, FontProvider, VertexBatch, WindowProvider}
import sgl.assets.{AssetReloads, TextureFilter}
import sgl.engine.gameobject.ClearColor
import sgl.engine.gameobject.render.{EmbeddedPage, GpuRenderer, PageKey, ResourcePage, SceneLights, ShadowPass}
import sgl.engine.gameobject.render2d.Bloom
import sgl.engine.gameobject.render3d.MeshData
import sgl.geometry.Mat4
import sgl.metal.{MetalBridge, MetalSystemProvider, MetalText}
import sgl.util.Loader

/** Draws the GameObject engine with Metal.
  *
  * Everything happens on the main thread, which is where the frames are, and
  * only in a frame that the application has begun.
  */
final class MetalRenderer(
    app: MetalSystemProvider with FontProvider with WindowProvider,
    reloads: AssetReloads
) extends GpuRenderer(app, reloads) {

  // What the Objective-C part made.
  override protected type Texture = Ptr[Byte]
  override protected type MeshBuffers = Ptr[Byte]
  override protected type Shapes = Ptr[Byte]
  // There are none.
  override protected type EffectProgram = Nothing

  if(MetalRenderBridge.sgl_render_start() == 0) throw failure("The Metal renderer could not start")

  override protected def runOnRenderThread(body: => Unit): Unit = body
  override protected val maxTextureSize: Int = MetalBridge.sgl_metal_max_texture_size()
  override protected def textureSlots: Int = VertexBatch.MaxSlots

  // Shapes that are batched may still use what is deleted in a frame, until its end.
  private val deleted = mutable.ArrayBuffer.empty[Ptr[Byte]]
  private def freeDeleted(): Unit = {
    deleted.foreach(MetalBridge.sgl_metal_delete)
    deleted.clear()
  }

  private def failure(what: String): RuntimeException = new RuntimeException(what + ": " + MetalText.lastError)
  private def created(made: Ptr[Byte], what: String): Ptr[Byte] = if(made == null) throw failure("Could not make " + what) else made

  // An empty array has no first element to point to.
  private def pointer(values: Array[Float]): Ptr[CFloat] = if(values.isEmpty) null else values.at(0)

  // The flags of textures in sgl_metal.h.
  private def flags(smooth: Boolean, mipmaps: Boolean, repeat: Boolean): Int =
    (if(smooth) 1 else 0) | (if(mipmaps) 2 else 0) | (if(repeat) 4 else 0)

  override protected def createTexture(width: Int, height: Int, rgba: Array[Byte], smooth: Boolean): Texture =
    created(MetalBridge.sgl_metal_create_texture(width, height, rgba.at(0), flags(smooth, mipmaps = false, repeat = false)), "a texture")

  override protected def updateTexture(texture: Texture, x: Int, y: Int, width: Int, height: Int, rgba: Array[Byte]): Unit =
    MetalBridge.sgl_metal_update_texture(texture, x, y, width, height, rgba.at(0))

  override protected def loadPage(page: PageKey): Loader[Texture] = page match {
    case ResourcePage(resourceName, _, _, _, _) =>
      app.loadFile(resourceName).transformWith {
        case Success(file) => decode(file, page).fold(Loader.failed(app.ResourceFormatUnsupportedException(app.assetPath(resourceName))))(Loader.successful)
        case Failure(cause) => Loader.failed(cause)
      }
    case EmbeddedPage(image, _, _, _) =>
      decode(image, page).fold(Loader.failed(new RuntimeException("Could not decode the image in memory")))(Loader.successful)
  }

  private def decode(file: Array[Byte], page: PageKey): Option[Texture] = if(file.isEmpty) None else {
    val size = stackalloc[CInt](2)
    val smooth = page.filter == TextureFilter.Linear
    Option(MetalBridge.sgl_metal_load_texture(file.at(0), file.length, flags(smooth, page.mipmaps, page.repeat), size))
  }

  override protected def deleteTexture(texture: Texture): Unit = deleted += texture

  override protected def uploadMesh(data: MeshData): MeshBuffers = {
    val (indices, size) =
      if(data.indexCount == 0) (null, 2)
      else if(data.isWide) (data.wideIndices.at(0).asInstanceOf[Ptr[Byte]], 4)
      else (data.indices.at(0).asInstanceOf[Ptr[Byte]], 2)
    created(MetalRenderBridge.sgl_render_create_mesh(pointer(data.vertices), data.vertices.length, indices, data.indexCount, size), "a mesh")
  }
  override protected def deleteMesh(mesh: MeshBuffers): Unit = deleted += mesh

  override protected def uploadShapes(vertices: Array[Float], length: Int): Shapes =
    created(MetalRenderBridge.sgl_render_create_shapes(pointer(vertices), length), "a baked drawing")
  override protected def deleteShapes(shapes: Shapes): Unit = deleted += shapes

  override protected def compileEffect(source: String): EffectProgram =
    throw new UnsupportedOperationException("Effects are written in GLSL, which the Metal backend does not run")
  override protected def deleteEffectProgram(effect: EffectProgram): Unit = ()
  override protected def startEffect(effect: Option[(EffectProgram, Array[Float])]): Unit = ()

  override protected def clearScreen(color: ClearColor): Unit = {
    freeDeleted()
    MetalRenderBridge.sgl_render_clear(color.red, color.green, color.blue, color.alpha)
  }

  private def bind(unit: Int, texture: Texture): Unit = MetalBridge.sgl_metal_texture(unit + 1, texture)

  private def flush(batch: Batch): Unit = if(!batch.isEmpty) {
    if(batch.length > 0) MetalBridge.sgl_metal_vertices(batch.values.at(0), batch.length)
    val _ = batch.foreachRun(bind)(MetalBridge.sgl_metal_draw(_, _))
    batch.clear()
  }

  private lazy val batch2D = new Batch(FloatsPerVertex2D, textureSlots)

  override protected def drawShapes2D(paint: Batch => Unit): Unit = {
    MetalRenderBridge.sgl_render_shapes_2d_begin()
    batch2D.clear()
    try {
      paint(batch2D)
      flush2D()
    } finally clipTo(None)
  }

  override protected def flush2D(): Unit = flush(batch2D)

  override protected def clipTo(clip: Option[ClipRect]): Unit = {
    val area = clip.getOrElse(ClipRect(0f, 0f, app.Window.width.toFloat, app.Window.height.toFloat))
    MetalBridge.sgl_metal_clip(
      scala.math.floor(area.left).toInt,
      scala.math.floor(area.top).toInt,
      scala.math.ceil(area.right).toInt,
      scala.math.ceil(area.bottom).toInt
    )
  }

  override protected def drawBaked(shapes: Shapes, runs: Vector[ShapeRun], placement: Array[Float]): Unit = {
    MetalRenderBridge.sgl_render_placement(placement.at(0))
    MetalRenderBridge.sgl_render_shapes(shapes)
    runs.foreach { run =>
      var unit = 0
      while(unit < run.textures.length) {
        bind(unit, run.textures(unit))
        unit += 1
      }
      MetalBridge.sgl_metal_draw(run.first, run.count)
    }
    MetalRenderBridge.sgl_render_placement(placed.at(0))
    MetalRenderBridge.sgl_render_shapes(null)
  }

  override protected def drawGlowing(bloom: Bloom)(world: => Unit): Unit = {
    if(MetalRenderBridge.sgl_render_glow_begin() == 0) throw failure("Could not make the textures of the glow")
    try world
    finally MetalRenderBridge.sgl_render_glow_end(bloom.threshold, bloom.intensity)
  }

  private var shadowResolution = 0

  override protected def prepareShadowMap(resolution: Int): Unit = if(resolution != shadowResolution) {
    releaseShadowMap()
    if(MetalRenderBridge.sgl_render_create_shadow_map(resolution) == 0) throw failure("Could not make the shadow map")
    shadowResolution = resolution
  }

  override protected def releaseShadowMap(): Unit = if(shadowResolution > 0) {
    MetalRenderBridge.sgl_render_delete_shadow_map()
    shadowResolution = 0
  }

  override protected def drawShadows(pass: ShadowPass)(cast: => Unit): Unit = {
    MetalRenderBridge.sgl_render_shadows_begin(pass.lightViewProjection.values.at(0))
    cast
  }

  override protected def castShadow(mesh: MeshBuffers, model: Mat4): Unit =
    MetalRenderBridge.sgl_render_shadow(mesh, model.values.at(0))

  override protected def castCutoutShadow(mesh: MeshBuffers, texture: Texture, placement: Array[Float], model: Mat4): Unit =
    MetalRenderBridge.sgl_render_cutout_shadow(mesh, texture, placement.at(0), model.values.at(0))

  private val NoFog = new Array[Float](16)

  // The Scene, the Drawing and the View of the shaders, filled again by each use.
  private val scene = new Array[Float](84)
  private val drawing = new Array[Float](52)
  private val view = new Array[Float](32)
  private def put(values: Array[Float], in: Array[Float], offset: Int): Unit =
    java.lang.System.arraycopy(values, 0, in, offset, values.length)

  override protected def drawMeshes(
      lights: Option[SceneLights], shadow: Option[ShadowPass], fog: Option[Array[Float]]
  )(draw: => Unit): Unit = {
    lights.foreach { lights =>
      put(lights.values, scene, 0)
      put(lights.pointPositions, scene, 16)
      put(lights.pointColors, scene, 32)
    }
    shadow.foreach(pass => put(pass.lightViewProjection.values, scene, 48))
    put(fog.getOrElse(NoFog), scene, 64)
    scene(80) = if(lights.isEmpty) 0f else 1f
    MetalRenderBridge.sgl_render_meshes_begin(scene.at(0), if(shadow.isEmpty) 0 else 1)
    draw
  }

  override protected def drawMesh(
      mesh: MeshBuffers, texture: Texture, placement: Array[Float], emissive: Float, model: Mat4, mvp: Mat4
  ): Unit = {
    put(mvp.values, drawing, 0)
    put(model.values, drawing, 16)
    put(placement, drawing, 32)
    drawing(48) = emissive
    MetalRenderBridge.sgl_render_mesh(mesh, texture, drawing.at(0))
  }

  private lazy val batch3D = new Batch(FloatsPerVertex3D, textureSlots)

  override protected def drawShapes3D(viewProjection: Mat4, fog: Option[Array[Float]])(paint: Batch => Unit): Unit = {
    put(viewProjection.values, view, 0)
    put(fog.getOrElse(NoFog), view, 16)
    MetalRenderBridge.sgl_render_shapes_3d_begin(view.at(0))
    batch3D.clear()
    paint(batch3D)
    flush(batch3D)
  }

  /** The application has Metal follow the size of what it draws to. */
  override def resize(width: Int, height: Int): Unit = ()

  override protected def disposeGpu(): Unit = {
    freeDeleted()
    MetalRenderBridge.sgl_render_stop()
  }
}
