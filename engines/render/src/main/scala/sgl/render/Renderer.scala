package sgl.render

import sgl.assets.{DrawableAsset, RawImageAsset}
import sgl.geometry.Vec2
import sgl.util.Loader

/** Uploads what is drawn and draws frames, for any engine.
  *
  * What it creates stays until it is released, or until the renderer is
  * disposed: an engine ties these to its own lifetimes. Releasing twice is
  * harmless.
  *
  * A frame goes from [[beginFrame]] to [[endFrame]]: drawings are submitted to
  * [[render2D]] and [[render3D]] in between, and drawn when it ends. Several
  * frames can be drawn one after the other, into different targets: a game
  * into a texture, then an editor on the screen that shows that texture.
  */
trait Renderer {

  /** Loads the image of an asset, for sprites, tiles and materials alike. The
    * texture can be used right away, and shows its image once it has loaded:
    * see [[whenReady]].
    *
    * An image is uploaded once however many textures show it, and a drawable
    * packed in an atlas is drawn from its page. The image or page leaves the
    * GPU with the last texture using it.
    */
  def loadTexture2D(asset: DrawableAsset): Texture2D
  def loadTexture2D(asset: RawImageAsset): Texture2D

  /** Completes with the texture once its image is loaded and usable, or fails
    * with what went wrong.
    */
  def whenReady(texture: Texture2D): Loader[Texture2D]

  /** The size in pixels of the image a texture shows, once it is known: when
    * the image has loaded, or right away for a part of an atlas page or the
    * texture of a target. None for a texture that was released.
    */
  def textureSize(texture: Texture2D): Option[Vec2] = None

  /** Releases a loaded texture. The texture of a [[TextureTarget]] goes with
    * its target instead.
    */
  def releaseTexture(texture: Texture2D): Unit

  /** A texture of that many pixels, to draw frames into.
    *
    * @param smooth how it is shown at another size than its own: blended
    *   between its pixels, or, when false, with each pixel kept sharp, for a
    *   pixel-art game shown zoomed in.
    * @throws IllegalArgumentException for a size that is not positive, or
    *   larger than the GPU accepts.
    */
  def createRenderTarget(width: Int, height: Int, smooth: Boolean = true): TextureTarget

  /** Changes the size of a target. Its texture stays the same handle, and
    * shows nothing until a frame is drawn into it again. A size it cannot have
    * is an error that leaves the target as it was.
    */
  def resizeRenderTarget(target: TextureTarget, width: Int, height: Int): Unit

  def releaseRenderTarget(target: TextureTarget): Unit

  /** Keeps a drawing on the GPU, to be drawn with `Painter2D.baked`. Its points
    * are in the space of the drawing it is drawn in, before the offset. It
    * cannot draw another baked drawing.
    */
  def bake2D(draw: Painter2D => Unit): Baked2D
  def releaseBaked(baked: Baked2D): Unit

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
  def createEffect2D(source: String): Effect2D
  def releaseEffect2D(effect: Effect2D): Unit

  def createMesh(data: MeshData): Mesh
  def releaseMesh(mesh: Mesh): Unit

  /** A material from any texture. Coordinates of a mesh outside of 0 to 1 are
    * clamped to the edge of the image, an atlas region included.
    */
  def createMaterial(texture: Texture2D, emissive: Float): Material
  def releaseMaterial(material: Material): Unit

  /** Opens a frame: makes its target the one drawn into, and clears it.
    *
    * Frames do not nest: opening one while another is open, or from a drawing
    * of another frame, is an error that leaves the other frame whole. A frame
    * shown by another is drawn first, before the other is opened.
    */
  def beginFrame(frame: Frame): Unit

  /** Where 2D drawings are submitted during a frame. */
  def render2D: Render2D

  /** Where 3D drawings are submitted during a frame. They are drawn before the
    * 2D ones.
    */
  def render3D: Render3D

  /** Closes the frame: draws what was submitted, 3D first, then drawings go
    * to the screen again. What was submitted is dropped even if drawing
    * fails.
    */
  def endFrame(): Unit

  /** A whole frame: `submit` submits its drawings to [[render2D]] and
    * [[render3D]]. The frame is closed even if `submit` fails.
    */
  final def draw(frame: Frame)(submit: => Unit): Unit = {
    beginFrame(frame)
    try submit
    finally endFrame()
  }

  /** The size of the screen in pixels, as the platform reports it on a resize. */
  def resize(width: Int, height: Int): Unit

  def dispose(): Unit
}
