package sgl.engine.gameobject.render3d

import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks
import stainless.lang.StaticChecks.{require => _, assert => _, assume => _, _}

import sgl.FontFace
import sgl.assets.{DrawableAsset, FontAsset, RawImageAsset}
import sgl.engine.gameobject.{Color, ComponentOf, Scope, World}
import sgl.engine.gameobject.render2d.{Baked2D, Effect2D, Painter2D, Render2D, Texture2D}
import sgl.engine.gameobject.spatial3d.{GameObject3D, Spatial3D}
import sgl.geometry.{Mat4, Vec2}
import sgl.util.Loader

/** A mesh uploaded to the renderer. */
final class Mesh private[gameobject] (private[gameobject] val id: Int) {
  override def toString: String = s"Mesh($id)"
}

/** How a mesh is shaded: a base color, an optional texture, and how much it glows by itself. */
final class Material private[gameobject] (private[gameobject] val id: Int) {
  override def toString: String = s"Material($id)"
}

/** What a pass of a frame drew: its draw calls and their triangles. */
final case class PassStats3D(draws: Int, triangles: Int)

/** The meshes drawn by a frame: into the shadow map of the sun, then on the
  * screen. A mesh that casts no shadow, or that is outside of the shadow
  * volume, is not in `shadows`, and one that is out of the camera's view is
  * not in `meshes`. Painted and 2D drawings are not counted.
  */
final case class RenderStats3D(shadows: PassStats3D, meshes: PassStats3D)

object RenderStats3D {
  val Empty: RenderStats3D = RenderStats3D(PassStats3D(0, 0), PassStats3D(0, 0))
}

/** Interleaved position/normal/UV vertices with triangle indices. The indices
  * are unsigned shorts, for a mesh of up to 65,535 vertices. A larger one has
  * them as ints in `wideIndices` instead, and is made with [[MeshData.wide]].
  */
final case class MeshData(vertices: Array[Float], indices: Array[Short], wideIndices: Array[Int] = MeshData.NoWideIndices) {
  require(indices.isEmpty || wideIndices.isEmpty, "A mesh has its indices either as shorts or as ints")

  /** Whether the indices are the ints of `wideIndices`. */
  def isWide: Boolean = wideIndices.nonEmpty

  def indexCount: Int = if(isWide) wideIndices.length else indices.length

  /** The vertex of the i-th index, whichever way the indices are held. */
  def index(i: Int): Int = {
    StaticChecks.require(0 <= i && i < indexCount)
    if(isWide) wideIndices(i) else indices(i) & 0xffff
  }
}

object MeshData {
  private val NoWideIndices = Array.empty[Int]
  StaticChecks.require(NoWideIndices.length == 0)

  /** A mesh with 32-bit indices, for more vertices than 16 bits can number. */
  def wide(vertices: Array[Float], indices: Array[Int]): MeshData = MeshData(vertices, Array.empty, indices)
}

/** How the image of a texture is read where it is drawn larger, smaller or
  * beyond its edges, for the images that are not packed in an atlas.
  *
  * `smooth` blends neighbouring texels instead of showing each as a square.
  * `mipmaps` draws an image seen small or at a slant, such as the ground far
  * away, from smaller copies of it, which keeps it from shimmering as the
  * camera moves. `repeat` tiles the image for the texture coordinates of a
  * mesh outside of 0 to 1, instead of stretching its edge.
  */
final case class TextureSampling(smooth: Boolean = false, mipmaps: Boolean = false, repeat: Boolean = false)

object TextureSampling {
  /** Each texel a square, as textures are without a sampling. */
  val Default: TextureSampling = TextureSampling()
}

/** A perspective camera placed by its object's transform, like anything else
  * in the scene: move, rotate or parent the object to move the camera.
  *
  * The camera looks along its local -Z axis, with +Y up and +X to the right.
  * `Transform3D.lookAt` builds a transform from an eye position and a target.
  * `fovRadians` is the vertical field of view, between 0 and pi, and `near`
  * and `far` are the distances in front of the camera it shows things
  * between, with `0 < near < far`. The active camera with the highest
  * priority is the one rendered from.
  */
final class Camera3D(
    obj: GameObject3D,
    var fovRadians: Float,
    var near: Float,
    var far: Float,
    var active: Boolean = true,
    var priority: Int = 0
) extends ComponentOf(obj) with Rendered3D {
  StaticChecks.require(0f < fovRadians && fovRadians < 3.1415927f)
  StaticChecks.require(near > 0f)
  StaticChecks.require(far > 0f)
  val spatial: Spatial3D = obj.spatial

  /** World-to-camera matrix: the inverse of the camera's global transform.
    * Keep the camera and its ancestors unscaled, as a scale would be undone
    * here and distort the view.
    */
  def viewMatrix: Mat4 = spatial.globalMatrix.inverse

  /** What the camera shows now on a screen of that size, in pixels, to go
    * between points of the world and of the screen. The renderer draws the
    * whole screen: pass `context.global[ScreenSize].size`. A screen without
    * area, as a minimized window has, shows nothing: no point of the world is
    * on it.
    */
  def view(screenSize: Vec2): CameraView3D = new CameraView3D(this, screenSize)
}


/** Draws a mesh where its object is. With `castsShadow` off it is left out of
  * the shadow map of the sun: it casts no shadow and still receives those of
  * the others. Turn it off for what is too far or too flat to shadow anything
  * seen, such as a backdrop or the ground.
  */
final class MeshRenderer(
    obj: GameObject3D,
    var mesh: Mesh,
    var material: Material,
    var castsShadow: Boolean = true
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
  /** Size of what it draws on, in pixels. The engine gives it to the game as
    * the [[sgl.engine.gameobject.ScreenSize]] global, once a frame.
    */
  def screenSize: Vec2 = { AbstractMethodBody[Vec2]() }.ensuring(size => size.x >= 0f && size.y >= 0f)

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

  /** Loads an image held in memory as the bytes of a PNG file, such as one
    * embedded in a model file. It is drawn as a raw image asset is, and is
    * ready and released under the same rules. Loading the same array again
    * shares the upload. Do not modify the bytes while it loads.
    */
  def loadTexture2D(image: Array[Byte])(using Scope): Texture2D

  /** Loads the image of a raw image asset, or one held in memory, to be read
    * as `sampling` says. The same image with another sampling is another
    * upload. A renderer without samplings loads it as the others.
    */
  def loadTexture2D(asset: RawImageAsset, @scala.annotation.unused sampling: TextureSampling)(using Scope): Texture2D =
    loadTexture2D(asset)
  def loadTexture2D(image: Array[Byte], @scala.annotation.unused sampling: TextureSampling)(using Scope): Texture2D =
    loadTexture2D(image)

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
    * clamped to the edge of the image, an atlas region included, unless the
    * texture was loaded with a [[TextureSampling]] that repeats.
    */
  def createMaterial(texture: Texture2D, emissive: Float)(using Scope): Material

  /** An opaque material with a base color. Without a texture the mesh has the
    * base color alone. With one, the colors of the image are multiplied by it,
    * as light would be, in linear space: a white base color leaves the image
    * as it is. Alpha is ignored.
    */
  def createMaterial(texture: Option[Texture2D], emissive: Float, baseColor: Color)(using Scope): Material

  /** A cutout material, for foliage, fences and the like: where the alpha of
    * the image times the alpha of the base color is below `alphaCutoff`,
    * nothing is drawn, and nothing is there for the shadows of the sun
    * either. The rest is opaque, as with the other materials. A cutoff of 0
    * cuts nothing out, and 0.5 is the usual one. Edges are as sharp as the
    * texels of the image. A renderer without cutouts draws the material whole.
    */
  def createMaterial(
      texture: Option[Texture2D], emissive: Float, baseColor: Color, @scala.annotation.unused alphaCutoff: Float
  )(using Scope): Material = {
    StaticChecks.require(alphaCutoff >= 0f && alphaCutoff.isFinite)
    createMaterial(texture, emissive, baseColor)
  }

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

  def resize(width: Int, height: Int): Unit = { StaticChecks.require(width >= 0 && height >= 0); () }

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

  /** What the last frame that ended drew of its meshes, to measure what a
    * change costs or saves. All zeros before the first frame, and from a
    * renderer that does not count.
    */
  def stats3D: RenderStats3D = RenderStats3D.Empty

  def dispose(): Unit = {}
}
