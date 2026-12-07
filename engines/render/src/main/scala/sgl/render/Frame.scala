package sgl.render

import sgl.geometry.{Mat4, Vec2}

/** What a frame is drawn into: the screen, or a texture. */
sealed trait RenderTarget

object RenderTarget {
  /** The window, or what the platform shows. Its size is that of the window. */
  case object Screen extends RenderTarget
}

/** A texture that frames are drawn into, made by
  * [[Renderer.createRenderTarget]].
  *
  * What a frame draws into it can be shown by later drawings, through
  * [[texture]], for as long as the target is not released: an editor panel
  * shows a game this way. A frame must not show the texture of the target it
  * is drawn into. Its coordinates are those of any image: (0, 0) is its top
  * left.
  *
  * Clear a target with an opaque color to show it correctly. Its pixels are
  * premultiplied by their alpha, and drawings showing its texture take them
  * as not premultiplied: where a target is opaque the two are the same, but
  * where it is translucent or transparent, translucent drawings show darker
  * and additive ones do not show at all.
  *
  * It has no depth buffer: meshes drawn into it are drawn in the order they
  * are submitted, without hiding one another.
  */
final class TextureTarget private[sgl] (
    private[sgl] val id: Int,
    /** Shows what was drawn into the target. It goes with the target. */
    val texture: Texture2D,
    private var currentWidth: Int,
    private var currentHeight: Int,
    /** Shown blended between its pixels, or with each pixel kept sharp. */
    val smooth: Boolean = true
) extends RenderTarget {
  /** Size in pixels. */
  def width: Int = currentWidth
  def height: Int = currentHeight

  private[sgl] def resized(width: Int, height: Int): Unit = {
    currentWidth = width
    currentHeight = height
  }

  override def toString: String = s"TextureTarget(${width}x$height)"
}

/** Where 3D drawings are seen from: a perspective camera placed in the world
  * by `transform`. It looks along its local -Z axis, with +Y up and +X to the
  * right, and sees `fovRadians` vertically. The aspect is that of the target.
  * Keep the transform unscaled, as a scale would distort the view.
  */
final case class View3D(transform: Mat4, fovRadians: Float, near: Float, far: Float)

/** A frame, as an engine describes it to the renderer.
  *
  * @param target what it is drawn into.
  * @param clear what the target is filled with before anything is drawn, or
  *   `None` to draw over what is there. Depth is cleared either way.
  * @param camera the point of the world in the middle of the target, for 2D
  *   drawings in world units.
  * @param viewport how much of the world the target shows, in world units.
  *   By default, one unit per pixel of the target.
  * @param bloom makes the bright parts of the 2D world glow.
  * @param view3D where 3D drawings are seen from. Without one, nothing is drawn
  *   in 3D.
  */
final case class Frame(
    target: RenderTarget = RenderTarget.Screen,
    clear: Option[Color] = Some(Color.Black),
    camera: Vec2 = Vec2(0f, 0f),
    viewport: Option[Vec2] = None,
    bloom: Option[Bloom] = None,
    view3D: Option[View3D] = None
)
