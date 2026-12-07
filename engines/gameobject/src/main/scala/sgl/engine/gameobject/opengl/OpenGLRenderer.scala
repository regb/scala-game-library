package sgl.engine.gameobject.opengl

import sgl.{OpenGLProvider, SystemProvider, WindowProvider}
import sgl.assets.{AssetReloads, DrawableAsset, RawImageAsset}
import sgl.engine.gameobject.{ClearColor, Color, CompositionError, Scope, World}
import sgl.engine.gameobject.render2d.{Baked2D, Bloom, Camera2D, Effect2D, Painter2D, Render2D, Texture2D}
import sgl.engine.gameobject.render3d._
import sgl.geometry.Vec2
import sgl.render.{Frame, View3D}
import sgl.util.Loader

/** The renderer of the GameObject engine: the shared OpenGL renderer, with
  * what it creates tied to scopes and its frames described by the world.
  *
  * @param reloads hot-reloaded images are uploaded again and swapped under
  *   the textures that show them. Disabled by default.
  */
final class OpenGLRenderer(
    app: OpenGLProvider with SystemProvider with WindowProvider,
    reloads: AssetReloads = AssetReloads.Disabled
) extends Renderer {

  /** The renderer this one draws with, for what the engine does not offer,
    * such as drawing frames into textures. What is created with it directly is
    * not tied to a scope.
    */
  val shared: sgl.render.opengl.OpenGLRenderer =
    new sgl.render.opengl.OpenGLRenderer(app, reloads, misuse = new CompositionError(_))

  // What is created in a scope is released with it.
  private def owned[A](scope: Scope)(create: => A)(release: A => Unit): A = {
    shared.ensureActive()
    if(!scope.isActive) throw new CompositionError(s"Cannot create an asset in inactive scope ${scope.name}")
    val asset = create
    scope.onDestroy(() => release(asset))
    asset
  }

  override def createMesh(data: MeshData)(using scope: Scope): Mesh =
    owned(scope)(shared.createMesh(data))(releaseMesh)
  override def loadTexture2D(asset: DrawableAsset)(using scope: Scope): Texture2D =
    owned(scope)(shared.loadTexture2D(asset))(releaseTexture)
  override def loadTexture2D(asset: RawImageAsset)(using scope: Scope): Texture2D =
    owned(scope)(shared.loadTexture2D(asset))(releaseTexture)
  override def whenReady(texture: Texture2D): Loader[Texture2D] = shared.whenReady(texture)
  override def createMaterial(texture: Texture2D, emissive: Float)(using scope: Scope): Material =
    owned(scope)(shared.createMaterial(texture, emissive))(releaseMaterial)
  override def bake2D(draw: Painter2D => Unit)(using scope: Scope): Baked2D =
    owned(scope)(shared.bake2D(draw))(releaseBaked)
  override def createEffect2D(source: String)(using scope: Scope): Effect2D =
    owned(scope)(shared.createEffect2D(source))(releaseEffect2D)

  override def releaseMesh(mesh: Mesh): Unit = shared.releaseMesh(mesh)
  override def releaseTexture(texture: Texture2D): Unit = shared.releaseTexture(texture)
  override def releaseMaterial(material: Material): Unit = shared.releaseMaterial(material)
  override def releaseBaked(baked: Baked2D): Unit = shared.releaseBaked(baked)
  override def releaseEffect2D(effect: Effect2D): Unit = shared.releaseEffect2D(effect)

  override def resize(width: Int, height: Int): Unit = shared.resize(width, height)

  /** Opens a frame on the screen, as the world describes it: its clear color,
    * its active cameras and its bloom.
    */
  override def beginFrame(world: World): Unit = shared.beginFrame(frameOf(world))

  override def endFrame(world: World): Unit = shared.endFrame()

  override def render2D: Render2D = shared.render2D
  override def render3D: Render3D = shared.render3D

  override def dispose(): Unit = shared.dispose()

  private def frameOf(world: World): Frame = {
    val clear = world.globals.getOption[ClearColor].getOrElse(ClearColor(0f, 0f, 0f, 1f))
    val camera = active2DCamera(world)
    Frame(
      clear = Some(Color(clear.red, clear.green, clear.blue, clear.alpha)),
      camera = camera.map(_.position).getOrElse(Vec2(0f, 0f)),
      viewport = camera.map(_.viewportSize),
      bloom = world.globals.getOption[Bloom],
      view3D = active3DCamera(world).map(camera => View3D(camera.spatial.globalMatrix, camera.fovRadians, camera.near, camera.far))
    )
  }

  private def active2DCamera(world: World): Option[Camera2D] =
    world.index[Camera2D].toVector.filter(_.active).sortBy(-_.priority).headOption

  private def active3DCamera(world: World): Option[Camera3D] = {
    var result: Option[Camera3D] = None
    world.index[Camera3D].foreach { camera =>
      if(camera.active && result.forall(existing => camera.priority > existing.priority)) {
        result = Some(camera)
      }
    }
    result
  }
}
