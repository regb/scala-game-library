package sgl.engine.gameobject.render3d

import sgl.FontFace
import sgl.assets.{DrawableAsset, FontAsset, RawImageAsset}
import sgl.engine.gameobject.{Color, ComponentOf, Scope, World}
import sgl.engine.gameobject.render2d.{Baked2D, Effect2D, Painter2D, Render2D, Texture2D}
import sgl.engine.gameobject.spatial3d.{GameObject3D, Spatial3D}
import sgl.geometry.{Mat4, Ray3, Vec2, Vec3}
import sgl.util.Loader

/** A mesh uploaded to the renderer. */
final class Mesh private[gameobject] (private[gameobject] val id: Int) {
  override def toString: String = s"Mesh($id)"
}

/** How a mesh is shaded: a base color, an optional texture, and how much it glows by itself. */
final class Material private[gameobject] (private[gameobject] val id: Int) {
  override def toString: String = s"Material($id)"
}

/** Maps mesh UVs to `offset + uv * scale` before atlas placement and clamping.
  * Coordinates are relative to the image, with (0, 0) at the top left.
  */
final case class TextureUvTransform(scale: Vec2 = Vec2(1f, 1f), offset: Vec2 = Vec2(0f, 0f)) {
  require(scale.x.isFinite && scale.y.isFinite && offset.x.isFinite && offset.y.isFinite,
    "Texture UV scale and offset must be finite")
}

object TextureUvTransform {
  val Identity: TextureUvTransform = TextureUvTransform()
}

/** Interleaved position/normal/UV vertices with unsigned-short triangle indices. */
final case class MeshData(vertices: Array[Float], indices: Array[Short])

/** The nearest pickable box and its hit point, with distance from the near plane. */
final case class BoxHit[+A](value: A, point: Vec3, distance: Float)

/** A perspective camera placed by its object's transform, like anything else
  * in the scene: move, rotate or parent the object to move the camera.
  *
  * The camera looks along its local -Z axis, with +Y up and +X to the right.
  * `Transform3D.lookAt` builds a transform from an eye position and a target.
  * `fovRadians` is the vertical field of view, between 0 and pi. The near
  * and far planes are at positive camera-space distances, with `near < far`.
  * The active camera with the highest priority is the one rendered from.
  */
final class Camera3D(
    obj: GameObject3D,
    var fovRadians: Float,
    var near: Float,
    var far: Float,
    var active: Boolean = true,
    var priority: Int = 0
) extends ComponentOf(obj) with Rendered3D {
  val spatial: Spatial3D = obj.spatial

  /** World-to-camera matrix: the inverse of the camera's global transform.
    * Keep the camera and its ancestors unscaled, as a scale would be undone
    * here and distort the view.
    */
  def viewMatrix: Mat4 = spatial.globalMatrix.inverse

  private def projectionMatrix(viewportSize: Vec2): Mat4 =
    Mat4.perspective(fovRadians, viewportSize.x / viewportSize.y, near, far)

  private[gameobject] def viewProjection(viewportSize: Vec2): Mat4 =
    projectionMatrix(viewportSize) * viewMatrix

  /** Projects a world point into viewport pixels, with (0, 0) at the top
    * left, +X right and +Y down. The renderer uses the whole window as its
    * viewport: pass the current `Vec2(Window.width, Window.height)`.
    *
    * Returns None for an empty viewport or a point outside the view frustum
    * (including points behind the camera and beyond the near/far planes).
    * Does not test whether another object hides the point.
    */
  def worldToViewport(point: Vec3, viewportSize: Vec2): Option[ViewportPoint] =
    if(CameraViewport.validSize(viewportSize)) CameraViewport.project(viewProjection(viewportSize), viewportSize, point)
    else None

  /** A world ray through (x, y) in the same pixels as [[worldToViewport]].
    * The viewport size must be positive and finite. Coordinates can lie
    * outside the viewport. The ray starts on the near plane and has a unit
    * direction. It does not stop at the far plane.
    */
  def viewportRay(x: Float, y: Float, viewportSize: Vec2): Ray3 = {
    import CameraViewport.{transformComponent, transformXYZ}

    require(CameraViewport.validSize(viewportSize), "Viewport size must be positive and finite")
    require(x.isFinite && y.isFinite, "Viewport coordinates must be finite")
    val ndcNear = Vec3(2f * (x / viewportSize.x) - 1f, 1f - 2f * (y / viewportSize.y), -1f)
    val clipToView = projectionMatrix(viewportSize).inverse.values
    val viewNear = transformXYZ(clipToView, ndcNear, 1f) * (1f / transformComponent(clipToView, ndcNear, 1f, 3))
    val viewToWorld = spatial.globalMatrix.values
    // In camera space the eye is at the origin, so viewNear is also the
    // direction. Transform it without translation to get the world direction.
    Ray3(transformXYZ(viewToWorld, viewNear, 1f), transformXYZ(viewToWorld, viewNear, 0f).normalized)
  }

  /** Picks the frontmost candidate's world-space box at a framebuffer pixel.
    * Useful for a board with raised cells or gaps. Empty/offscreen viewports
    * and hits past the far plane give None. Equal hits keep candidate order.
    * This tests only the supplied AABBs, not rendered meshes or the HUD.
    */
  def pickBoxes[A](pixel: Vec2, viewportSize: Vec2, candidates: IterableOnce[A])
      (bounds: A => Bounds3D): Option[BoxHit[A]] = {
    if(!CameraViewport.validSize(viewportSize) ||
        !(pixel.x >= 0f && pixel.x < viewportSize.x && pixel.y >= 0f && pixel.y < viewportSize.y)) return None
    val ray = viewportRay(pixel.x, pixel.y, viewportSize)
    val nearest = candidates.iterator.flatMap { value =>
      val box = bounds(value)
      ray.intersectAabb(box.min, box.max).map(t => (value, t))
    }.minByOption(_._2)
    nearest.flatMap { case (value, t) =>
      val point = ray.at(t)
      CameraViewport.project(viewProjection(viewportSize), viewportSize, point, clipSides = false)
        .map(_ => BoxHit(value, point, t))
    }
  }
}


final class MeshRenderer(
    obj: GameObject3D,
    var mesh: Mesh,
    var material: Material
) extends ComponentOf(obj) with Rendered3D {
  val spatial: Spatial3D = obj.spatial
}


/** Uploads what is drawn and draws the frame.
  *
  * Meshes, textures and materials belong to the scope they are created in and
  * are released when it is destroyed: what a scene loads goes away with the
  * scene, with nothing to keep track of. A `release` method frees one earlier.
  */
trait Renderer {
  def createMesh(data: MeshData)(using Scope): Mesh

  /** Loads the image of an asset, for sprites, tiles and materials alike. The
    * texture can be used right away, and shows its image once it has loaded:
    * see [[whenReady]].
    *
    * An image is uploaded once however many textures show it, and a drawable
    * packed in an atlas is drawn from its page. The image or page leaves the
    * GPU with the last texture using it.
    */
  def loadTexture2D(asset: DrawableAsset)(using Scope): Texture2D
  def loadTexture2D(asset: RawImageAsset)(using Scope): Texture2D

  /** Loads an in-memory PNG, such as one embedded in a model file, following
    * the same readiness and ownership rules as an image asset. Loading the
    * same array again shares the upload. Do not modify the bytes while loading.
    */
  def loadTexture2D(png: Array[Byte])(using Scope): Texture2D

  /** Completes with the texture once its image is loaded and usable, or fails
    * with what went wrong. A scene waits on it in `preload` to appear with its
    * images already there, and to hear about the ones that could not load.
    */
  def whenReady(texture: Texture2D): Loader[Texture2D] = Loader.successful(texture)

  /** Loads a font from a TrueType or OpenType file, to draw text with
    * `Painter2D.text` and measure it with `Text2D`. It is released with the
    * scope. A file that is not a font fails the loader.
    */
  def loadFont(asset: FontAsset)(using Scope): Loader[FontFace]

  /** A material from any texture. Coordinates of a mesh outside of 0 to 1 are
    * clamped to the edge of the image, an atlas region included.
    */
  def createMaterial(texture: Texture2D, emissive: Float)(using Scope): Material

  /** An opaque material with a linear RGB base color, such as one read from a
    * model file. A texture's color is multiplied by the base color; without a
    * texture the mesh has the base color alone. Alpha is ignored. `uv` scales
    * and offsets the mesh's texture coordinates, so that meshes can share an
    * upload and sample different parts of an image.
    */
  def createMaterial(texture: Option[Texture2D], emissive: Float, baseColor: Color,
      uv: TextureUvTransform = TextureUvTransform.Identity)(using Scope): Material

  /** Keeps a drawing on the GPU, to be drawn with `Painter2D.baked`. Its points
    * are in the space of the drawing it is drawn in, before the offset. It
    * cannot draw another baked drawing.
    */
  def bake2D(draw: Painter2D => Unit)(using Scope): Baked2D

  /** Compiles an effect, to be used with `Painter2D.effect`. The source defines
    *
    * {{{
    * vec4 effect(vec4 color, vec2 uv, vec2 position, vec4 params)
    * }}}
    *
    * in the language of OpenGL ES 3.0 shaders, without a header. `color` is what
    * would be drawn, with alpha not premultiplied, and the result is drawn
    * instead. `position` is in the units of the drawing, and `params` are the
    * numbers given to `Painter2D.effect`. `uv` is within the texture, which may
    * be an atlas page. A source that does not compile is an error right away.
    */
  def createEffect2D(source: String)(using Scope): Effect2D

  def releaseMesh(mesh: Mesh): Unit
  def releaseTexture(texture: Texture2D): Unit
  def releaseMaterial(material: Material): Unit
  def releaseBaked(baked: Baked2D): Unit
  def releaseEffect2D(effect: Effect2D): Unit

  def resize(width: Int, height: Int): Unit = {}

  /** Opens a frame: clears the screen. The systems of the Render stage then
    * draw, and [[endFrame]] closes the frame.
    */
  def beginFrame(world: World): Unit

  /** Closes a frame: draws what was submitted during the Render stage, 3D first. */
  def endFrame(world: World): Unit = {}

  /** Where 2D drawings are submitted during the Render stage. They are drawn
    * together when the frame ends.
    */
  def render2D: Render2D = Render2D.Discard

  /** Where 3D drawings are submitted during the Render stage. They are drawn
    * together when the frame ends, before the 2D ones.
    */
  def render3D: Render3D = Render3D.Discard

  def dispose(): Unit = {}
}
